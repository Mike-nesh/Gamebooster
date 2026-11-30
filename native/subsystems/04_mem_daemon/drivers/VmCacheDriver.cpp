#include "subsystems/04_mem_daemon/drivers/VmCacheDriver.hpp"
#include "core/SafeStringOps.hpp"
#include <algorithm>
#include <array>
#include <cerrno>
#include <cstdint>
#include <fcntl.h>
#include <limits>
#include <sstream>
#include <string>
#include <string_view>
#include <sys/stat.h>
#include <unistd.h>
#include <utility>

namespace gamebooster::native {
namespace {

std::optional<std::string> readSmallFile(const std::string& path) {
    const int fd = ::open(path.c_str(), O_RDONLY | O_CLOEXEC | O_NOFOLLOW);
    if (fd < 0) return std::nullopt;
    std::string data;
    std::array<char, 1024> buffer{};
    bool valid = true;
    for (;;) {
        const ssize_t amount = ::read(fd, buffer.data(), buffer.size());
        if (amount < 0 && errno == EINTR) continue;
        if (amount < 0) valid = false;
        if (amount <= 0) break;
        data.append(buffer.data(), static_cast<std::size_t>(amount));
        if (data.size() > 16384) { valid = false; break; }
    }
    ::close(fd);
    if (!valid) return std::nullopt;
    return data;
}

std::optional<std::uint64_t> meminfoValue(
    std::string_view text, std::string_view name) {
    for (const auto line : gb::core::SafeStringOps::split(text, '\n')) {
        const auto separator = line.find(':');
        if (separator == std::string_view::npos ||
            line.substr(0, separator) != name) continue;
        for (const auto field : gb::core::SafeStringOps::split(
                 gb::core::SafeStringOps::trim(line.substr(separator + 1)), ' ')) {
            std::uint64_t value{};
            if (gb::core::SafeStringOps::parseUnsigned(field, value)) return value;
        }
    }
    return std::nullopt;
}

bool writeAll(int fd, std::string_view value) {
    while (!value.empty()) {
        const ssize_t count = ::write(fd, value.data(), value.size());
        if (count < 0 && errno == EINTR) continue;
        if (count <= 0) return false;
        value.remove_prefix(static_cast<std::size_t>(count));
    }
    return true;
}

bool trustedParent(std::string_view path) {
    const auto slash = path.rfind('/');
    if (slash == std::string_view::npos) return false;
    const int fd = ::open(std::string(path.substr(0, slash)).c_str(),
                          O_DIRECTORY | O_RDONLY | O_CLOEXEC | O_NOFOLLOW);
    if (fd < 0) return false;
    struct stat info {};
    const bool okay = ::fstat(fd, &info) == 0 && S_ISDIR(info.st_mode) &&
                      info.st_uid == ::geteuid() && (info.st_mode & 0022) == 0;
    ::close(fd);
    return okay;
}

bool syncParent(std::string_view path) {
    const auto slash = path.rfind('/');
    if (slash == std::string_view::npos) return false;
    const int fd = ::open(std::string(path.substr(0, slash)).c_str(),
                          O_DIRECTORY | O_RDONLY | O_CLOEXEC | O_NOFOLLOW);
    if (fd < 0) return false;
    const bool okay = ::fsync(fd) == 0;
    ::close(fd);
    return okay;
}

}

VmCacheDriver::VmCacheDriver(gb::core::NodeSafetyValidator& validator) noexcept
    : validator_(validator) {}

VmCacheDriver::~VmCacheDriver() {
    static_cast<void>(restoreOomScoreAdj());
}

bool VmCacheDriver::tunableRange(
    std::string_view node, std::int64_t value) noexcept {
    if (node == "/proc/sys/vm/swappiness") return value >= 0 && value <= 100;
    if (node == "/proc/sys/vm/page-cluster") return value >= 0 && value <= 3;
    if (node == "/proc/sys/vm/vfs_cache_pressure") return value >= 50 && value <= 200;
    return false;
}

std::optional<std::int64_t> VmCacheDriver::readTunable(
    std::string_view node) const {
    if (!tunableRange(node, 0) &&
        node != "/proc/sys/vm/vfs_cache_pressure") return std::nullopt;
    std::int64_t value{};
    if (!validator_.readNodeInt64(node, value)) return std::nullopt;
    return value;
}

bool VmCacheDriver::writeTunable(
    std::string_view node, std::int64_t value) const {
    if (!tunableRange(node, value)) return false;
    const auto original = readTunable(node);
    if (!original) return false;
    if (*original == value) return true;
    return validator_.writeNodeInt64WithBackup(node, value);
}

std::optional<MemoryRuntimeSnapshot> VmCacheDriver::inspectMemory() const {
    std::string meminfo;
    if (!validator_.readNodeString("/proc/meminfo", meminfo)) return std::nullopt;
    const auto total = meminfoValue(meminfo, "MemTotal");
    if (!total || *total == 0) return std::nullopt;
    MemoryRuntimeSnapshot snapshot;
    snapshot.totalKb = *total;
    snapshot.freeKb = meminfoValue(meminfo, "MemFree").value_or(0);
    snapshot.cachedKb = meminfoValue(meminfo, "Cached").value_or(0);
    const auto available = meminfoValue(meminfo, "MemAvailable");
    if (available) snapshot.availableKb = *available;
    else snapshot.availableKb = snapshot.freeKb >= snapshot.totalKb ||
        snapshot.cachedKb >= snapshot.totalKb - snapshot.freeKb
            ? snapshot.totalKb : snapshot.freeKb + snapshot.cachedKb;
    if (snapshot.availableKb > snapshot.totalKb) return std::nullopt;
    snapshot.swapTotalKb = meminfoValue(meminfo, "SwapTotal").value_or(0);
    snapshot.swapFreeKb = meminfoValue(meminfo, "SwapFree").value_or(0);
    if (snapshot.swapFreeKb > snapshot.swapTotalKb) return std::nullopt;
    std::string pressure;
    if (validator_.readNodeString("/proc/pressure/memory", pressure))
        snapshot.psi = pressureMath_.parsePsi(pressure);
    snapshot.pressure = pressureMath_.estimate(
        snapshot.psi, snapshot.availableKb, snapshot.totalKb);
    return snapshot;
}

std::optional<std::uint32_t> VmCacheDriver::processOwner(
    std::int32_t processId) {
    if (processId <= 1 || processId == ::getpid()) return std::nullopt;
    const std::string path = "/proc/" + std::to_string(processId);
    struct stat info {};
    if (::stat(path.c_str(), &info) != 0 || !S_ISDIR(info.st_mode) ||
        info.st_uid < 10000) return std::nullopt;
    return static_cast<std::uint32_t>(info.st_uid);
}

std::optional<std::uint64_t> VmCacheDriver::startTicks(
    std::int32_t processId) {
    const auto data = readSmallFile(
        "/proc/" + std::to_string(processId) + "/stat");
    if (!data) return std::nullopt;
    const auto end = data->rfind(')');
    if (end == std::string::npos) return std::nullopt;
    std::istringstream fields(data->substr(end + 1));
    std::string field;
    for (int index = 3; index <= 22; ++index) {
        if (!(fields >> field)) return std::nullopt;
        if (index == 22) {
            std::uint64_t value{};
            if (!gb::core::SafeStringOps::parseUnsigned(field, value))
                return std::nullopt;
            return value;
        }
    }
    return std::nullopt;
}

std::optional<std::int32_t> VmCacheDriver::readOomScoreAdj(
    std::int32_t processId, std::uint32_t expectedUid) const {
    const auto uid = processOwner(processId);
    if (!uid || *uid != expectedUid || expectedUid < 10000) return std::nullopt;
    const auto begin = startTicks(processId);
    if (!begin) return std::nullopt;
    std::int64_t score{};
    if (!validator_.readNodeInt64(
            "/proc/" + std::to_string(processId) + "/oom_score_adj", score) ||
        score < -1000 || score > 1000) return std::nullopt;
    if (startTicks(processId) != begin) return std::nullopt;
    return static_cast<std::int32_t>(score);
}

bool VmCacheDriver::validJournal(std::string_view path) noexcept {
    constexpr std::string_view prefix{
        "/data/local/tmp/gamebooster/oom-"};
    if (!path.starts_with(prefix) || !path.ends_with(".journal") ||
        path.size() >= 120) return false;
    const auto name = path.substr(
        prefix.size(), path.size() - prefix.size() - 8);
    return !name.empty() &&
        std::all_of(name.begin(), name.end(), [](unsigned char value) {
            return (value >= 'a' && value <= 'z') ||
                   (value >= 'A' && value <= 'Z') ||
                   (value >= '0' && value <= '9') ||
                   value == '-' || value == '_';
        });
}

bool VmCacheDriver::journalSave(const OomAdjustmentSnapshot& snapshot) {
    if (!validJournal(snapshot.journalPath) ||
        !trustedParent(snapshot.journalPath)) return false;
    const std::string payload =
        std::to_string(snapshot.processId) + "\n" +
        std::to_string(snapshot.ownerUid) + "\n" +
        std::to_string(snapshot.startTicks) + "\n" +
        std::to_string(snapshot.originalScore) + "\n" +
        std::to_string(snapshot.appliedScore) + "\n";
    const std::string temporary = snapshot.journalPath +
        ".tmp." + std::to_string(::getpid());
    const int fd = ::open(temporary.c_str(),
        O_WRONLY | O_CREAT | O_EXCL | O_CLOEXEC | O_NOFOLLOW, 0600);
    if (fd < 0) return false;
    const bool saved = writeAll(fd, payload) && ::fsync(fd) == 0;
    ::close(fd);
    if (!saved) {
        ::unlink(temporary.c_str());
        return false;
    }
    if (::rename(temporary.c_str(), snapshot.journalPath.c_str()) != 0) {
        ::unlink(temporary.c_str());
        return false;
    }
    return syncParent(snapshot.journalPath);
}

std::optional<OomAdjustmentSnapshot> VmCacheDriver::journalLoad(
    std::string_view path) {
    if (!validJournal(path) || !trustedParent(path)) return std::nullopt;
    const std::string name(path);
    struct stat info {};
    if (::lstat(name.c_str(), &info) != 0 || !S_ISREG(info.st_mode) ||
        info.st_uid != ::geteuid() || (info.st_mode & 0077) != 0 ||
        info.st_size < 1 || info.st_size > 256) return std::nullopt;
    const auto contents = readSmallFile(name);
    if (!contents) return std::nullopt;
    std::istringstream input(*contents);
    std::string field;
    std::int64_t pid{}, original{}, applied{};
    std::uint64_t uid{}, ticks{};
    if (!std::getline(input, field) ||
        !gb::core::SafeStringOps::parseSigned(field, pid) ||
        pid <= 1 || pid > std::numeric_limits<std::int32_t>::max())
        return std::nullopt;
    if (!std::getline(input, field) ||
        !gb::core::SafeStringOps::parseUnsigned(field, uid) ||
        uid < 10000 || uid > std::numeric_limits<std::uint32_t>::max())
        return std::nullopt;
    if (!std::getline(input, field) ||
        !gb::core::SafeStringOps::parseUnsigned(field, ticks))
        return std::nullopt;
    if (!std::getline(input, field) ||
        !gb::core::SafeStringOps::parseSigned(field, original) ||
        original < -1000 || original > 1000) return std::nullopt;
    if (!std::getline(input, field) ||
        !gb::core::SafeStringOps::parseSigned(field, applied) ||
        applied < -100 || applied > 500 || applied > original)
        return std::nullopt;
    OomAdjustmentSnapshot result;
    result.processId = static_cast<std::int32_t>(pid);
    result.ownerUid = static_cast<std::uint32_t>(uid);
    result.startTicks = ticks;
    result.originalScore = static_cast<std::int32_t>(original);
    result.appliedScore = static_cast<std::int32_t>(applied);
    result.journalPath = name;
    return result;
}

bool VmCacheDriver::journalErase(std::string_view path) noexcept {
    if (!validJournal(path)) return false;
    if (::unlink(std::string(path).c_str()) != 0 && errno != ENOENT)
        return false;
    return syncParent(path);
}

bool VmCacheDriver::writeOom(std::int32_t processId, std::int32_t score) {
    if (processId <= 1 || score < -1000 || score > 1000) return false;
    const auto path =
        "/proc/" + std::to_string(processId) + "/oom_score_adj";
    const int fd = ::open(path.c_str(), O_WRONLY | O_CLOEXEC | O_NOFOLLOW);
    if (fd < 0) return false;
    struct stat info {};
    const bool regular = ::fstat(fd, &info) == 0 && S_ISREG(info.st_mode);
    const bool written = regular && writeAll(fd, std::to_string(score));
    ::close(fd);
    return written;
}

bool VmCacheDriver::identityMatches(
    const OomAdjustmentSnapshot& snapshot) const {
    return processOwner(snapshot.processId) == snapshot.ownerUid &&
           startTicks(snapshot.processId) == snapshot.startTicks;
}

bool VmCacheDriver::prepareOomAdjustment(
    std::int32_t processId, std::uint32_t expectedUid,
    std::string journalPath) {
    if (!validJournal(journalPath) || !trustedParent(journalPath))
        return false;
    const auto original = readOomScoreAdj(processId, expectedUid);
    const auto ticks = startTicks(processId);
    if (!original || !ticks) return false;
    std::lock_guard guard(mutex_);
    if (session_ || ::access(journalPath.c_str(), F_OK) == 0) return false;
    session_ = OomAdjustmentSnapshot{
        processId, expectedUid, *ticks, *original, *original,
        std::move(journalPath)};
    if (!identityMatches(*session_)) {
        session_.reset();
        return false;
    }
    return true;
}

bool VmCacheDriver::writeOomScoreAdj(std::int32_t score) {
    std::lock_guard guard(mutex_);
    if (!session_ || score < -100 || score > 500 ||
        score > session_->originalScore || !identityMatches(*session_))
        return false;
    if (score == session_->originalScore) return true;
    if (session_->appliedScore != session_->originalScore) return false;
    const auto current = readOomScoreAdj(
        session_->processId, session_->ownerUid);
    if (!current || *current != session_->originalScore) return false;
    session_->appliedScore = score;
    if (!journalSave(*session_)) {
        session_->appliedScore = session_->originalScore;
        return false;
    }
    if (!identityMatches(*session_) ||
        !writeOom(session_->processId, score) ||
        readOomScoreAdj(session_->processId, session_->ownerUid) != score) {
        static_cast<void>(restoreLocked());
        return false;
    }
    return true;
}

bool VmCacheDriver::restoreLocked() noexcept {
    if (!session_) return true;
    if (session_->appliedScore == session_->originalScore) {
        session_.reset();
        return true;
    }
    if (!processOwner(session_->processId) ||
        !startTicks(session_->processId)) {
        if (!journalErase(session_->journalPath)) return false;
        session_.reset();
        return true;
    }
    if (!identityMatches(*session_)) return false;
    const auto current = readOomScoreAdj(
        session_->processId, session_->ownerUid);
    if (!current) return false;
    if (*current != session_->originalScore) {
        if (*current != session_->appliedScore ||
            !writeOom(session_->processId, session_->originalScore) ||
            readOomScoreAdj(session_->processId, session_->ownerUid) !=
                session_->originalScore) return false;
    }
    if (!journalErase(session_->journalPath)) return false;
    session_.reset();
    return true;
}

bool VmCacheDriver::restoreOomScoreAdj() noexcept {
    std::lock_guard guard(mutex_);
    return restoreLocked();
}

bool VmCacheDriver::recoverOomScoreAdj(std::string journalPath) {
    std::lock_guard guard(mutex_);
    if (session_) return false;
    const auto loaded = journalLoad(journalPath);
    if (!loaded) return false;
    session_ = *loaded;
    return restoreLocked();
}

bool VmCacheDriver::dropCaches() const noexcept {
    return false;
}

}
