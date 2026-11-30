#include "core/NodeSafetyValidator.hpp"
#include "core/SafeStringOps.hpp"

#include <algorithm>
#include <array>
#include <cerrno>
#include <cctype>
#include <cstdint>
#include <cstdio>
#include <cstdlib>
#include <fcntl.h>
#include <limits.h>
#include <limits>
#include <string>
#include <string_view>
#include <sys/stat.h>
#include <unistd.h>
#include <utility>
#include <vector>

namespace gb::core {
namespace {

constexpr std::size_t kNodeReadLimit = 65536;
constexpr std::size_t kJournalLimit = 131072;
constexpr std::string_view kJournalHeader{"GBNJ1\n"};

// Check exact path components, not a generic /sys or /proc prefix.
bool validPathSyntax(std::string_view path) noexcept {
    if (path.size() < 2 || path.size() > 240 || path.front() != '/' ||
        path.back() == '/') return false;
    std::size_t cursor = 1;
    while (cursor < path.size()) {
        const auto end = path.find('/', cursor);
        const auto component = path.substr(cursor,
            end == std::string_view::npos ? path.size() - cursor : end - cursor);
        if (component.empty() || component == "." || component == "..") return false;
        for (const unsigned char symbol : component)
            if (symbol < 33 || symbol > 126 || symbol == '\\') return false;
        if (end == std::string_view::npos) break;
        cursor = end + 1;
    }
    return true;
}

bool tokenName(std::string_view token) noexcept {
    if (token.empty() || token.size() > 64) return false;
    for (const unsigned char c : token) {
        if (!((c >= 'a' && c <= 'z') ||
              (c >= 'A' && c <= 'Z') ||
              (c >= '0' && c <= '9') || c == '_' || c == '-' || c == '.'))
            return false;
    }
    return true;
}

bool decimal(std::string_view value) noexcept {
    if (value.empty() || value.size() > 10) return false;
    for (const unsigned char c : value)
        if (c < '0' || c > '9') return false;
    std::uint64_t parsed{};
    return SafeStringOps::parseUnsigned(value, parsed) &&
           parsed <= std::numeric_limits<std::uint32_t>::max();
}

bool indexName(std::string_view name, std::string_view prefix) noexcept {
    return name.starts_with(prefix) && decimal(name.substr(prefix.size()));
}

bool validatedCpuNode(std::string_view path) noexcept {
    constexpr std::string_view root{"/sys/devices/system/cpu/cpufreq/"};
    if (!path.starts_with(root)) return false;
    const auto tail = path.substr(root.size());
    const auto slash = tail.find('/');
    if (slash == std::string_view::npos ||
        !indexName(tail.substr(0, slash), "policy")) return false;
    const auto field = tail.substr(slash + 1);
    return field == "scaling_governor" || field == "scaling_min_freq" ||
           field == "scaling_max_freq";
}

bool validatedBlockNode(std::string_view path) noexcept {
    constexpr std::string_view root{"/sys/block/"};
    if (!path.starts_with(root)) return false;
    const auto tail = path.substr(root.size());
    const auto slash = tail.find('/');
    return slash != std::string_view::npos &&
           tokenName(tail.substr(0, slash)) &&
           tail.substr(slash) == "/queue/read_ahead_kb";
}

bool validatedPowerNode(std::string_view path) noexcept {
    constexpr std::string_view root{"/sys/class/power_supply/"};
    if (!path.starts_with(root)) return false;
    const auto tail = path.substr(root.size());
    const auto slash = tail.find('/');
    return slash != std::string_view::npos &&
           tokenName(tail.substr(0, slash)) &&
           tail.substr(slash) == "/current_max";
}

bool validatedCgroupNode(std::string_view path) noexcept {
    constexpr std::string_view root{"/sys/fs/cgroup/"};
    if (!path.starts_with(root)) return false;
    auto tail = path.substr(root.size());
    const bool legacy = tail.starts_with("freezer/");
    if (legacy) tail.remove_prefix(sizeof("freezer/") - 1);
    const auto firstSlash = tail.find('/');
    if (firstSlash == std::string_view::npos ||
        !indexName(tail.substr(0, firstSlash), "uid_")) return false;
    tail.remove_prefix(firstSlash + 1);
    const auto secondSlash = tail.find('/');
    if (secondSlash == std::string_view::npos ||
        !indexName(tail.substr(0, secondSlash), "pid_")) return false;
    return tail.substr(secondSlash + 1) ==
        (legacy ? "freezer.state" : "cgroup.freeze");
}

bool validatedWritableNode(std::string_view path) noexcept {
    return validPathSyntax(path) &&
        (validatedCpuNode(path) || validatedBlockNode(path) ||
         validatedPowerNode(path) || validatedCgroupNode(path) ||
         path == "/proc/sys/kernel/sched_autogroup_enabled" ||
         path == "/proc/sys/kernel/sched_child_runs_first");
}

bool permittedScope(std::string_view path, bool write) noexcept {
    return validPathSyntax(path) &&
        (path.starts_with("/sys/") ||
         (write ? path.starts_with("/proc/sys/") : path.starts_with("/proc/")));
}

// Follow OEM-created sysfs directory aliases only when they resolve back
// into the same trusted virtual filesystem. We subsequently walk the resolved
// path with O_NOFOLLOW on every directory and the final node.
std::string canonicalKernelPath(std::string_view path, bool write) {
    if (!permittedScope(path, write)) return {};
    std::array<char, PATH_MAX> resolved{};
    const std::string input(path);
    if (::realpath(input.c_str(), resolved.data()) == nullptr) return {};
    const std::string canonical(resolved.data());
    if (!permittedScope(canonical, write)) return {};
    if (path.starts_with("/sys/") && !canonical.starts_with("/sys/"))
        return {};
    if (path.starts_with("/proc/") && !canonical.starts_with("/proc/"))
        return {};
    return canonical;
}

// Returns an owned dir fd. Walking from / rejects symlinks in every
// intermediate component. trusted=true checks ownership and write permissions
// for the entire journal ancestry, including /data/local/tmp when present.
int openParent(std::string_view path, bool trusted) noexcept {
    if (!validPathSyntax(path)) return -1;
    const auto slash = path.rfind('/');
    if (slash == std::string_view::npos || slash == 0) return -1;
    int dir = ::open("/", O_RDONLY | O_DIRECTORY | O_CLOEXEC | O_NOFOLLOW);
    if (dir < 0) return -1;
    std::size_t cursor = 1;
    while (cursor < slash) {
        const auto end = path.find('/', cursor);
        const auto limit = end == std::string_view::npos ? slash : end;
        if (limit <= cursor || limit > slash) {
            ::close(dir);
            return -1;
        }
        const std::string component(path.substr(cursor, limit - cursor));
        const int next = ::openat(dir, component.c_str(),
            O_RDONLY | O_DIRECTORY | O_CLOEXEC | O_NOFOLLOW);
        ::close(dir);
        if (next < 0) return -1;
        if (trusted) {
            struct stat info {};
            if (::fstat(next, &info) != 0 || !S_ISDIR(info.st_mode) ||
                info.st_uid != 0 || (info.st_mode & 0022) != 0) {
                ::close(next);
                return -1;
            }
        }
        dir = next;
        cursor = limit + 1;
    }
    if (trusted) {
        struct stat info {};
        if (::fstat(dir, &info) != 0 || !S_ISDIR(info.st_mode) ||
            info.st_uid != 0 || (info.st_mode & 0077) != 0) {
            ::close(dir);
            return -1;
        }
    }
    return dir;
}

int openKernelNode(const std::string& canonical, int mode) noexcept {
    if (!permittedScope(canonical, mode == O_WRONLY)) return -1;
    const int dir = openParent(canonical, false);
    if (dir < 0) return -1;
    const auto slash = canonical.rfind('/');
    const std::string leaf = canonical.substr(slash + 1);
    const int fd = ::openat(dir, leaf.c_str(),
        mode | O_NONBLOCK | O_CLOEXEC | O_NOFOLLOW);
    ::close(dir);
    if (fd < 0) return -1;
    struct stat info {};
    if (::fstat(fd, &info) != 0 || !S_ISREG(info.st_mode) ||
        info.st_uid != 0) {
        ::close(fd);
        return -1;
    }
    return fd;
}

bool readFd(int fd, std::string& text, std::size_t maxBytes) {
    std::array<char, 1024> chunk{};
    std::string data;
    for (;;) {
        const ssize_t amount = ::read(fd, chunk.data(), chunk.size());
        if (amount < 0 && errno == EINTR) continue;
        if (amount < 0) return false;
        if (amount == 0) break;
        if (static_cast<std::size_t>(amount) > maxBytes - data.size())
            return false;
        data.append(chunk.data(), static_cast<std::size_t>(amount));
    }
    text = std::move(data);
    return true;
}

bool readCanonical(const std::string& canonical, std::string& output) {
    const int fd = openKernelNode(canonical, O_RDONLY);
    if (fd < 0) return false;
    std::string raw;
    const bool success = readFd(fd, raw, kNodeReadLimit);
    const int closed = ::close(fd);
    if (!success || closed != 0) return false;
    output = std::string(SafeStringOps::trim(raw));
    return true;
}

bool writeAll(int fd, std::string_view text) noexcept {
    while (!text.empty()) {
        const ssize_t amount = ::write(fd, text.data(), text.size());
        if (amount < 0 && errno == EINTR) continue;
        if (amount <= 0) return false;
        text.remove_prefix(static_cast<std::size_t>(amount));
    }
    return true;
}

bool validAsciiValue(std::string_view text) noexcept {
    if (text.empty() || text.size() > 128) return false;
    for (const unsigned char c : text)
        if (c < 32 || c > 126) return false;
    return true;
}

bool numericRange(std::string_view text, std::uint64_t maximum,
                  std::uint64_t minimum = 0) noexcept {
    std::uint64_t value{};
    return SafeStringOps::parseUnsigned(text, value) &&
           value >= minimum && value <= maximum;
}

bool allowedNodeValue(std::string_view path, std::string_view text) {
    if (!validAsciiValue(text)) return false;
    if (path == "/proc/sys/kernel/sched_autogroup_enabled" ||
        path == "/proc/sys/kernel/sched_child_runs_first" ||
        path.ends_with("/cgroup.freeze"))
        return text == "0" || text == "1";
    if (path.ends_with("/freezer.state"))
        return text == "FROZEN" || text == "THAWED";
    if (path.ends_with("/queue/read_ahead_kb"))
        return numericRange(text, 65536);
    if (path.ends_with("/current_max"))
        return numericRange(text, 20000000);
    if (path.ends_with("/scaling_governor")) {
        if (!tokenName(text) || text.size() > 32) return false;
        const auto last = path.rfind('/');
        if (last == std::string_view::npos) return false;
        const auto availablePath = std::string(path.substr(0, last)) +
                                   "/scaling_available_governors";
        const auto canonical = canonicalKernelPath(availablePath, false);
        std::string governors;
        if (canonical.empty() || !readCanonical(canonical, governors))
            return false;
        for (const auto candidate : SafeStringOps::split(governors, ' '))
            if (candidate == text) return true;
        return false;
    }
    if (path.ends_with("/scaling_min_freq") ||
        path.ends_with("/scaling_max_freq")) {
        const auto last = path.rfind('/');
        if (last == std::string_view::npos) return false;
        const std::string policy(path.substr(0, last));
        auto lowerPath = canonicalKernelPath(policy + "/cpuinfo_min_freq", false);
        auto upperPath = canonicalKernelPath(policy + "/cpuinfo_max_freq", false);
        std::string lowerText, upperText;
        std::uint64_t lower{}, upper{}, requested{};
        if (lowerPath.empty() || upperPath.empty() ||
            !readCanonical(lowerPath, lowerText) ||
            !readCanonical(upperPath, upperText) ||
            !SafeStringOps::parseUnsigned(lowerText, lower) ||
            !SafeStringOps::parseUnsigned(upperText, upper) ||
            !SafeStringOps::parseUnsigned(text, requested) ||
            lower == 0 || upper < lower ||
            requested < lower || requested > upper) return false;
        return true;
    }
    return false;
}

bool journalPathAllowed(std::string_view path) noexcept {
    constexpr std::string_view rootOne{"/data/adb/gamebooster/"};
    constexpr std::string_view rootTwo{"/data/local/tmp/gamebooster/"};
    if (!validPathSyntax(path) ||
        (!path.starts_with(rootOne) && !path.starts_with(rootTwo)) ||
        !path.ends_with(".journal")) return false;
    const auto basename = path.substr(path.rfind('/') + 1);
    return basename.size() >= 9 && basename.size() <= 96 &&
           tokenName(basename);
}

bool trustedJournal(int& parent, std::string_view filename) noexcept {
    parent = -1;
    if (!journalPathAllowed(filename)) return false;
    parent = openParent(filename, true);
    return parent >= 0;
}

bool existingJournalSafe(int dir, const std::string& leaf) noexcept {
    struct stat info {};
    if (::fstatat(dir, leaf.c_str(), &info, AT_SYMLINK_NOFOLLOW) != 0)
        return errno == ENOENT;
    return S_ISREG(info.st_mode) && info.st_uid == 0 &&
           (info.st_mode & 0077) == 0 && info.st_nlink == 1 &&
           info.st_size >= 0 &&
           static_cast<std::uint64_t>(info.st_size) <= kJournalLimit;
}

} // namespace

NodeSafetyValidator::~NodeSafetyValidator() {
    static_cast<void>(restoreAllBackups());
}

bool NodeSafetyValidator::validReadablePath(std::string_view path) noexcept {
    return permittedScope(path, false);
}

bool NodeSafetyValidator::validWritablePath(std::string_view path) noexcept {
    return validatedWritableNode(path);
}

bool NodeSafetyValidator::validValue(std::string_view value) noexcept {
    return validAsciiValue(value);
}

NodeAccessStatus NodeSafetyValidator::probeNode(std::string_view path) const noexcept {
    NodeAccessStatus info;
    try {
        if (!validPathSyntax(path)) return info;
        if (path.starts_with("/dev/")) {
            const std::string name(path);
            struct stat node {};
            if (::lstat(name.c_str(), &node) != 0) return info;
            info.exists = true;
            info.regularFile = S_ISREG(node.st_mode);
            info.characterDevice = S_ISCHR(node.st_mode);
            info.readable = ::access(name.c_str(), R_OK) == 0;
            // Probe does not authorize writes to device character nodes.
            return info;
        }
        if (!validReadablePath(path)) return info;
        const auto canonical = canonicalKernelPath(path, false);
        if (canonical.empty()) return info;
        struct stat node {};
        if (::lstat(canonical.c_str(), &node) != 0) return info;
        info.exists = true;
        info.regularFile = S_ISREG(node.st_mode);
        info.characterDevice = S_ISCHR(node.st_mode);
        info.readable = canRead(path);
        info.writable = canWrite(path);
    } catch (...) {
        return NodeAccessStatus{};
    }
    return info;
}

bool NodeSafetyValidator::canRead(std::string_view path) const noexcept {
    try {
        if (!validReadablePath(path)) return false;
        const auto canonical = canonicalKernelPath(path, false);
        if (canonical.empty()) return false;
        const int fd = openKernelNode(canonical, O_RDONLY);
        if (fd < 0) return false;
        ::close(fd);
        return true;
    } catch (...) { return false; }
}

bool NodeSafetyValidator::canWrite(std::string_view path) const noexcept {
    try {
        if (::geteuid() != 0 || !validWritablePath(path)) return false;
        std::lock_guard guard(mutex_);
        if (!writesEnabled_ || !writablePaths_.contains(std::string(path)))
            return false;
        const auto found = canonicalPaths_.find(std::string(path));
        if (found == canonicalPaths_.end() ||
            canonicalKernelPath(path, true) != found->second)
            return false;
        const int fd = openKernelNode(found->second, O_WRONLY);
        if (fd < 0) return false;
        ::close(fd);
        return true;
    } catch (...) { return false; }
}

bool NodeSafetyValidator::readNodeString(std::string_view path,
                                         std::string& value) const {
    if (!validReadablePath(path)) return false;
    const auto canonical = canonicalKernelPath(path, false);
    return !canonical.empty() && readCanonical(canonical, value);
}

bool NodeSafetyValidator::readNodeInt64(std::string_view path,
                                        std::int64_t& value) const {
    std::string source;
    return readNodeString(path, source) &&
           SafeStringOps::parseSigned(source, value);
}

bool NodeSafetyValidator::directWrite(std::string_view canonicalPath,
                                      std::string_view value) noexcept {
    if (::geteuid() != 0 || !validValue(value) ||
        !permittedScope(canonicalPath, true)) return false;
    try {
        const int fd = openKernelNode(std::string(canonicalPath), O_WRONLY);
        if (fd < 0) return false;
        const bool written = writeAll(fd, value);
        const int closed = ::close(fd);
        return written && closed == 0;
    } catch (...) { return false; }
}

bool NodeSafetyValidator::configureWrites(
    std::string journalFile, const std::vector<std::string>& allowlist) {
    if (::geteuid() != 0 || !journalPathAllowed(journalFile) ||
        allowlist.empty() || allowlist.size() > 256) return false;
    std::lock_guard guard(mutex_);
    if (writesEnabled_ || !originalValues_.empty()) return false;
    int journalDir = -1;
    if (!trustedJournal(journalDir, journalFile)) return false;
    ::close(journalDir);

    std::unordered_set<std::string> approved;
    std::unordered_map<std::string, std::string> canonical;
    for (const auto& path : allowlist) {
        if (!validWritablePath(path) || !approved.insert(path).second)
            return false;
        const std::string resolved = canonicalKernelPath(path, true);
        if (resolved.empty()) return false;
        // Sysfs files often reject O_RDWR; check read and write separately.
        const int readFdValue = openKernelNode(resolved, O_RDONLY);
        if (readFdValue < 0) return false;
        ::close(readFdValue);
        const int writeFdValue = openKernelNode(resolved, O_WRONLY);
        if (writeFdValue < 0) return false;
        ::close(writeFdValue);
        canonical.emplace(path, resolved);
    }

    journalFile_ = std::move(journalFile);
    writablePaths_ = std::move(approved);
    canonicalPaths_ = std::move(canonical);
    if (!loadJournalLocked()) return false;
    if (!originalValues_.empty()) static_cast<void>(restoreLocked());
    if (!originalValues_.empty() || !persistJournalLocked()) return false;
    writesEnabled_ = true;
    return true;
}

bool NodeSafetyValidator::loadJournalLocked() {
    if (::geteuid() != 0 || !originalValues_.empty()) return false;
    int parent = -1;
    if (!trustedJournal(parent, journalFile_)) return false;
    const std::string leaf = journalFile_.substr(journalFile_.rfind('/') + 1);
    if (!existingJournalSafe(parent, leaf)) {
        ::close(parent);
        return false;
    }
    const int fd = ::openat(parent, leaf.c_str(),
                            O_RDONLY | O_CLOEXEC | O_NOFOLLOW | O_NONBLOCK);
    const int openError = errno;
    ::close(parent);
    if (fd < 0) return openError == ENOENT;
    struct stat info {};
    if (::fstat(fd, &info) != 0 || !S_ISREG(info.st_mode) ||
        info.st_uid != 0 || (info.st_mode & 0077) != 0 ||
        info.st_nlink != 1 || info.st_size < 0 ||
        static_cast<std::uint64_t>(info.st_size) > kJournalLimit) {
        ::close(fd);
        return false;
    }
    std::string contents;
    const bool loaded = readFd(fd, contents, kJournalLimit);
    ::close(fd);
    if (!loaded || !contents.starts_with(kJournalHeader)) return false;

    std::unordered_map<std::string, NodeBackup> recovered;
    std::size_t cursor = kJournalHeader.size();
    while (cursor < contents.size()) {
        const auto end = contents.find('\n', cursor);
        if (end == std::string::npos) return false;
        const std::string_view row(contents.data() + cursor, end - cursor);
        const auto a = row.find('\t');
        const auto b = a == std::string_view::npos ? a : row.find('\t', a + 1);
        const auto c = b == std::string_view::npos ? b : row.find('\t', b + 1);
        if (a == std::string_view::npos || b == std::string_view::npos ||
            c == std::string_view::npos ||
            row.find('\t', c + 1) != std::string_view::npos) return false;
        std::string path(row.substr(0, a));
        const std::string canonical(row.substr(a + 1, b - a - 1));
        const std::string original(row.substr(b + 1, c - b - 1));
        const std::string applied(row.substr(c + 1));
        const auto current = canonicalPaths_.find(path);
        if (current == canonicalPaths_.end() ||
            current->second != canonical ||
            !writablePaths_.contains(path) ||
            !allowedNodeValue(path, original) ||
            !allowedNodeValue(path, applied) ||
            !recovered.emplace(std::move(path),
                 NodeBackup{canonical, original, applied}).second)
            return false;
        cursor = end + 1;
    }
    originalValues_ = std::move(recovered);
    return true;
}

bool NodeSafetyValidator::persistJournalLocked() const {
    if (::geteuid() != 0) return false;
    int parent = -1;
    if (!trustedJournal(parent, journalFile_)) return false;
    const std::string leaf = journalFile_.substr(journalFile_.rfind('/') + 1);
    if (!existingJournalSafe(parent, leaf)) {
        ::close(parent);
        return false;
    }
    if (originalValues_.empty()) {
        if (::unlinkat(parent, leaf.c_str(), 0) != 0 && errno != ENOENT) {
            ::close(parent);
            return false;
        }
        const bool done = ::fsync(parent) == 0;
        ::close(parent);
        return done;
    }

    std::string contents(kJournalHeader);
    for (const auto& [path, backup] : originalValues_) {
        contents.append(path).push_back('\t');
        contents.append(backup.canonicalPath).push_back('\t');
        contents.append(backup.original).push_back('\t');
        contents.append(backup.applied).push_back('\n');
        if (contents.size() > kJournalLimit) {
            ::close(parent);
            return false;
        }
    }

    const std::string temp = leaf + ".tmp." + std::to_string(::getpid());
    const int fd = ::openat(parent, temp.c_str(),
                            O_WRONLY | O_CREAT | O_EXCL | O_CLOEXEC |
                            O_NOFOLLOW, 0600);
    if (fd < 0) { ::close(parent); return false; }
    const bool written = writeAll(fd, contents) && ::fsync(fd) == 0;
    const int closed = ::close(fd);
    if (!written || closed != 0) {
        ::unlinkat(parent, temp.c_str(), 0);
        ::close(parent);
        return false;
    }
    if (::renameat(parent, temp.c_str(), parent, leaf.c_str()) != 0) {
        ::unlinkat(parent, temp.c_str(), 0);
        ::close(parent);
        return false;
    }
    const bool synced = ::fsync(parent) == 0;
    ::close(parent);
    return synced;
}

bool NodeSafetyValidator::writeNodeStringWithBackup(
    std::string_view path, std::string_view value) {
    if (::geteuid() != 0 || !validWritablePath(path) ||
        !validValue(value) || !allowedNodeValue(path, value)) return false;
    std::lock_guard guard(mutex_);
    const std::string key(path);
    const auto approved = canonicalPaths_.find(key);
    if (!writesEnabled_ || !writablePaths_.contains(key) ||
        approved == canonicalPaths_.end()) return false;
    const auto currentCanonical = canonicalKernelPath(path, true);
    if (currentCanonical.empty() || currentCanonical != approved->second)
        return false;
    const int writable = openKernelNode(currentCanonical, O_WRONLY);
    if (writable < 0) return false;
    ::close(writable);

    std::string current;
    if (!readCanonical(currentCanonical, current) ||
        !allowedNodeValue(path, current)) return false;
    if (current == value) return true;

    auto existing = originalValues_.find(key);
    if (existing != originalValues_.end() &&
        (existing->second.canonicalPath != currentCanonical ||
         existing->second.applied != current)) return false;
    const bool freshBackup = existing == originalValues_.end();
    const std::string previousApplied =
        freshBackup ? std::string{} : existing->second.applied;
    if (freshBackup) {
        const auto [inserted, ok] = originalValues_.emplace(
            key, NodeBackup{currentCanonical, current, std::string(value)});
        if (!ok) return false;
        existing = inserted;
    } else {
        existing->second.applied = std::string(value);
    }
    // Write-ahead journal must become durable before any kernel modification.
    if (!persistJournalLocked()) {
        // No kernel write occurred. Keep our in-memory view consistent with
        // the actual current value, even if a late fsync failed.
        if (freshBackup) originalValues_.erase(existing);
        else existing->second.applied = previousApplied;
        writesEnabled_ = false;
        return false;
    }
    if (!directWrite(currentCanonical, value)) {
        static_cast<void>(restoreLocked());
        writesEnabled_ = false;
        return false;
    }
    std::string observed;
    if (!readCanonical(currentCanonical, observed) || observed != value) {
        static_cast<void>(restoreLocked());
        writesEnabled_ = false;
        return false;
    }
    return true;
}

bool NodeSafetyValidator::writeNodeInt64WithBackup(
    std::string_view path, std::int64_t value) {
    return writeNodeStringWithBackup(path, std::to_string(value));
}

std::size_t NodeSafetyValidator::restoreLocked() noexcept {
    if (::geteuid() != 0) return 0;
    std::size_t count = 0;
    try {
        for (auto it = originalValues_.begin(); it != originalValues_.end();) {
            const auto& path = it->first;
            const auto& backup = it->second;
            // Recover only when the originally approved node is still the
            // exact same canonical sysfs/procfs path.
            if (canonicalKernelPath(path, true) != backup.canonicalPath) {
                ++it;
                continue;
            }
            std::string current;
            if (!readCanonical(backup.canonicalPath, current)) {
                ++it;
                continue;
            }
            if (current != backup.original) {
                // An unrelated writer or a new boot may have changed it.
                // Never overwrite an unrecognized current value.
                if (current != backup.applied ||
                    !directWrite(backup.canonicalPath, backup.original)) {
                    ++it;
                    continue;
                }
                std::string readback;
                if (!readCanonical(backup.canonicalPath, readback) ||
                    readback != backup.original) {
                    ++it;
                    continue;
                }
            }
            ++count;
            it = originalValues_.erase(it);
        }
        if (!persistJournalLocked()) writesEnabled_ = false;
    } catch (...) {
        writesEnabled_ = false;
    }
    return count;
}

std::size_t NodeSafetyValidator::restoreAllBackups() noexcept {
    try {
        std::lock_guard guard(mutex_);
        return restoreLocked();
    } catch (...) { return 0; }
}

bool NodeSafetyValidator::recoverPendingBackups() noexcept {
    try {
        std::lock_guard guard(mutex_);
        if (::geteuid() != 0 || journalFile_.empty()) return false;
        if (originalValues_.empty() && !loadJournalLocked()) return false;
        static_cast<void>(restoreLocked());
        return originalValues_.empty() && persistJournalLocked();
    } catch (...) { return false; }
}

} // namespace gb::core
