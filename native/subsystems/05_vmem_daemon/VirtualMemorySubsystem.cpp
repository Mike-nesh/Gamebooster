#include "subsystems/05_vmem_daemon/VirtualMemorySubsystem.hpp"

#include "core/NodeSafetyValidator.hpp"
#include "core/SafeStringOps.hpp"

#include <algorithm>
#include <cstddef>
#include <cstdint>
#include <dirent.h>
#include <limits>
#include <memory>
#include <optional>
#include <sstream>
#include <string>
#include <string_view>
#include <utility>

namespace gb::subsystems {
namespace {

void increment(std::uint64_t& count) noexcept {
    if (count != std::numeric_limits<std::uint64_t>::max()) ++count;
}

bool validZramName(std::string_view name) noexcept {
    if (!name.starts_with("zram")) return false;
    const auto suffix = name.substr(4);
    if (suffix.empty() || suffix.size() > 10) return false;
    for (const unsigned char ch : suffix)
        if (ch < '0' || ch > '9') return false;
    std::uint64_t number{};
    return core::SafeStringOps::parseUnsigned(suffix, number) &&
           number <= std::numeric_limits<std::uint32_t>::max();
}

std::optional<std::uint64_t> readUnsigned(
    core::NodeSafetyValidator& validator, const std::string& path) {
    std::string contents;
    std::uint64_t number{};
    if (!validator.readNodeString(path, contents) ||
        !core::SafeStringOps::parseUnsigned(contents, number))
        return std::nullopt;
    return number;
}

bool isZramSwapPath(std::string_view source) noexcept {
    const auto slash = source.rfind('/');
    return slash != std::string_view::npos &&
           validZramName(source.substr(slash + 1));
}

struct SwapInformation {
    std::uint32_t totalEntries{};
    std::uint32_t zramEntries{};
};

// The proc format includes a header and one row per active swap. Values can
// have OEM-specific locations: inspect only the filename, never assume
// /dev/block/zram0 or another fixed Android path.
std::optional<SwapInformation> parseSwaps(
    core::NodeSafetyValidator& validator) {
    std::string contents;
    if (!validator.readNodeString("/proc/swaps", contents))
        return std::nullopt;
    std::istringstream stream(contents);
    std::string line;
    SwapInformation result;
    std::size_t scanned = 0;
    constexpr std::size_t kMaxLines = 4096;
    while (std::getline(stream, line)) {
        if (++scanned > kMaxLines) return std::nullopt;
        std::istringstream columns(line);
        std::string name;
        if (!(columns >> name) || name == "Filename") continue;
        if (result.totalEntries ==
            std::numeric_limits<std::uint32_t>::max())
            return std::nullopt;
        ++result.totalEntries;
        if (isZramSwapPath(name)) ++result.zramEntries;
    }
    return result;
}

std::optional<VirtualMemoryObservation> inspectVirtualMemory(
    core::NodeSafetyValidator& validator) {
    VirtualMemoryObservation result;
    const auto swaps = parseSwaps(validator);
    if (swaps) {
        result.activeSwapEntries = swaps->totalEntries;
        result.activeZramSwapEntries = swaps->zramEntries;
    }

    // Live discovery: module load/unload and hotplug can change nodes.
    std::unique_ptr<DIR, decltype(&::closedir)> dir(
        ::opendir("/sys/block"), &::closedir);
    if (dir) {
        std::size_t scanned = 0;
        constexpr std::size_t kScanBudget = 4096;
        constexpr std::uint32_t kDeviceBudget = 64;
        std::uint64_t diskBytes = 0;
        bool anyDiskSizeKnown = false;
        bool overflow = false;

        while (const auto* entry = ::readdir(dir.get())) {
            if (++scanned > kScanBudget ||
                result.detectedZramDevices >= kDeviceBudget) break;
            const std::string_view name(entry->d_name);
            if (!validZramName(name)) continue;
            ++result.detectedZramDevices;
            const auto size = readUnsigned(validator,
                "/sys/block/" + std::string(name) + "/disksize");
            if (!size) continue;
            ++result.readableZramDevices;
            anyDiskSizeKnown = true;
            if (*size > 0) ++result.configuredZramDevices;
            // If the total overflows, report unknown instead of wrapping.
            if (diskBytes <= std::numeric_limits<std::uint64_t>::max() - *size)
                diskBytes += *size;
            else
                overflow = true;
        }
        if (anyDiskSizeKnown && !overflow)
            result.configuredZramBytes = diskBytes;
    }

    // If both sysfs and procfs are inaccessible, do not advertise support.
    if (result.readableZramDevices == 0 &&
        (!swaps || swaps->totalEntries == 0)) return std::nullopt;
    return result;
}

} // namespace

VirtualMemorySubsystem::VirtualMemorySubsystem(Sampler sampler)
    : sampler_(std::move(sampler)) {}

core::SubsystemId VirtualMemorySubsystem::id() const noexcept {
    return core::SubsystemId::VirtualMemory;
}

std::string_view VirtualMemorySubsystem::name() const noexcept {
    return "read_only_virtual_memory";
}

bool VirtualMemorySubsystem::initialize(
    const core::HardwareTopologySnapshot& topology,
    core::NodeSafetyValidator& validator) {
    static_cast<void>(topology);
    std::lock_guard guard(mutex_);
    if (initialized_ || state_ != core::SubsystemState::Uninitialized)
        return false;
    if (!sampler_) sampler_ = [&validator] {
        return inspectVirtualMemory(validator);
    };
    sampleLocked(std::chrono::steady_clock::now());
    if (!supported_) {
        state_ = core::SubsystemState::Degraded;
        return false;
    }
    initialized_ = true;
    state_ = core::SubsystemState::Initialized;
    return true;
}

bool VirtualMemorySubsystem::start() {
    std::lock_guard guard(mutex_);
    if (!initialized_ || state_ == core::SubsystemState::Stopped)
        return false;
    state_ = core::SubsystemState::Running;
    return true;
}

void VirtualMemorySubsystem::stop() noexcept {
    std::lock_guard guard(mutex_);
    state_ = core::SubsystemState::Stopped;
}

void VirtualMemorySubsystem::onSessionUpdated(
    const core::SessionTargetContext& session) {
    static_cast<void>(session);
}

bool VirtualMemorySubsystem::handleCommand(
    std::uint16_t opcode, std::span<const std::uint8_t> payload,
    std::vector<std::uint8_t>& reply) {
    static_cast<void>(opcode);
    static_cast<void>(payload);
    reply.clear();
    return false;
}

void VirtualMemorySubsystem::sampleLocked(
    std::chrono::steady_clock::time_point now) const {
    sampledAt_ = now;
    increment(cycles_);
    try {
        auto reading = sampler_ ? sampler_() : std::nullopt;
        if (!reading ||
            reading->readableZramDevices > reading->detectedZramDevices ||
            reading->configuredZramDevices > reading->readableZramDevices ||
            (reading->activeSwapEntries &&
             reading->activeZramSwapEntries &&
             *reading->activeZramSwapEntries > *reading->activeSwapEntries)) {
            current_.reset();
            increment(errors_);
        } else {
            current_ = std::move(reading);
        }
    } catch (...) {
        current_.reset();
        increment(errors_);
    }
    supported_ = current_.has_value();
}

core::SubsystemDiagnostics VirtualMemorySubsystem::diagnostics() const {
    std::lock_guard guard(mutex_);
    if (state_ == core::SubsystemState::Running) {
        const auto now = std::chrono::steady_clock::now();
        if (now >= sampledAt_ && now - sampledAt_ >= kMinimumSampleInterval)
            sampleLocked(now);
    }
    core::SubsystemDiagnostics data;
    data.id = id();
    data.state = state_;
    data.supported = supported_;
    data.writePermission = false;
    data.cycles = cycles_;
    data.errors = errors_;
    data.summary = "read-only; ";
    if (current_) {
        data.summary += "zram_detected=" +
            std::to_string(current_->detectedZramDevices);
        data.summary += "; zram_readable=" +
            std::to_string(current_->readableZramDevices);
        data.summary += "; zram_configured=" +
            std::to_string(current_->configuredZramDevices);
        data.summary += "; configured_bytes=" +
            (current_->configuredZramBytes
                ? std::to_string(*current_->configuredZramBytes) : "unknown");
        data.summary += "; active_swap_entries=" +
            (current_->activeSwapEntries
                ? std::to_string(*current_->activeSwapEntries) : "unknown");
        data.summary += "; active_zram_entries=" +
            (current_->activeZramSwapEntries
                ? std::to_string(*current_->activeZramSwapEntries) : "unknown");
    } else {
        data.summary += "live=unavailable";
    }
    return data;
}

} // namespace gb::subsystems
