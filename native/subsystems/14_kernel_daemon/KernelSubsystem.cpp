#include "subsystems/14_kernel_daemon/KernelSubsystem.hpp"

#include "core/NodeSafetyValidator.hpp"

#include <cstdint>
#include <dirent.h>
#include <limits>
#include <memory>
#include <optional>
#include <string>
#include <string_view>
#include <sys/utsname.h>
#include <utility>

namespace gb::subsystems {
namespace {

void increment(std::uint64_t& value) noexcept {
    if (value != std::numeric_limits<std::uint64_t>::max()) ++value;
}

std::optional<bool> readBinaryFlag(
    core::NodeSafetyValidator& validator, const char* path) {
    std::int64_t raw{};
    if (!validator.readNodeInt64(path, raw) || (raw != 0 && raw != 1))
        return std::nullopt;
    return raw == 1;
}

bool safeRelease(std::string_view release) noexcept {
    if (release.empty() || release.size() > 128) return false;
    for (const unsigned char c : release)
        if (c < 33 || c > 126) return false;
    return true;
}

// /sys/module is an inventory of sysfs module entries, which may represent
// built-in modules too. Do not describe it as "loaded module count".
std::optional<std::pair<std::uint32_t, bool>> exposedModuleEntries() {
    std::unique_ptr<DIR, decltype(&::closedir)> dir(
        ::opendir("/sys/module"), &::closedir);
    if (!dir) return std::nullopt;
    constexpr std::uint32_t kBudget = 4096;
    std::uint32_t count = 0;
    bool truncated = false;
    while (const auto* entry = ::readdir(dir.get())) {
        const std::string_view name(entry->d_name);
        if (name == "." || name == "..") continue;
        if (count == kBudget) {
            truncated = true;
            break;
        }
        ++count;
    }
    return std::pair{count, truncated};
}

std::optional<KernelObservation> inspectKernel(
    core::NodeSafetyValidator& validator) {
    KernelObservation reading;
    struct utsname kernel {};
    if (::uname(&kernel) == 0 &&
        safeRelease(kernel.release)) {
        reading.release = kernel.release;
    }
    reading.schedAutogroup = readBinaryFlag(
        validator, "/proc/sys/kernel/sched_autogroup_enabled");
    reading.schedChildRunsFirst = readBinaryFlag(
        validator, "/proc/sys/kernel/sched_child_runs_first");
    reading.moduleLoadingDisabled = readBinaryFlag(
        validator, "/proc/sys/kernel/modules_disabled");

    // Checking access to the registry does not parse or reveal module names.
    reading.moduleListReadable = validator.canRead("/proc/modules");
    if (auto entries = exposedModuleEntries()) {
        reading.exposedModuleDirectories = entries->first;
        reading.modulesTruncated = entries->second;
    }

    if (reading.release.empty() && !reading.schedAutogroup &&
        !reading.schedChildRunsFirst && !reading.moduleLoadingDisabled &&
        !reading.exposedModuleDirectories && !reading.moduleListReadable.value_or(false))
        return std::nullopt;
    return reading;
}

std::string stateOf(std::optional<bool> value) {
    return !value ? "unknown" : (*value ? "true" : "false");
}

} // namespace

KernelSubsystem::KernelSubsystem(Sampler sampler)
    : sampler_(std::move(sampler)) {}

core::SubsystemId KernelSubsystem::id() const noexcept {
    return core::SubsystemId::Kernel;
}

std::string_view KernelSubsystem::name() const noexcept {
    return "read_only_kernel";
}

bool KernelSubsystem::initialize(
    const core::HardwareTopologySnapshot& topology,
    core::NodeSafetyValidator& validator) {
    static_cast<void>(topology);
    std::lock_guard guard(mutex_);
    if (initialized_ || state_ != core::SubsystemState::Uninitialized)
        return false;
    if (!sampler_) sampler_ = [&validator] {
        return inspectKernel(validator);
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

bool KernelSubsystem::start() {
    std::lock_guard guard(mutex_);
    if (!initialized_ || state_ == core::SubsystemState::Stopped)
        return false;
    state_ = core::SubsystemState::Running;
    return true;
}

void KernelSubsystem::stop() noexcept {
    std::lock_guard guard(mutex_);
    state_ = core::SubsystemState::Stopped;
}

void KernelSubsystem::onSessionUpdated(
    const core::SessionTargetContext& session) {
    static_cast<void>(session);
}

bool KernelSubsystem::handleCommand(
    std::uint16_t opcode, std::span<const std::uint8_t> payload,
    std::vector<std::uint8_t>& reply) {
    static_cast<void>(opcode);
    static_cast<void>(payload);
    reply.clear();
    return false;
}

void KernelSubsystem::sampleLocked(
    std::chrono::steady_clock::time_point now) const {
    sampledAt_ = now;
    increment(cycles_);
    try {
        auto reading = sampler_ ? sampler_() : std::nullopt;
        if (!reading ||
            (!reading->release.empty() && !safeRelease(reading->release)) ||
            (reading->exposedModuleDirectories &&
             *reading->exposedModuleDirectories > 4096)) {
            observation_.reset();
            increment(errors_);
        } else {
            observation_ = std::move(reading);
        }
    } catch (...) {
        observation_.reset();
        increment(errors_);
    }
    supported_ = observation_.has_value();
}

core::SubsystemDiagnostics KernelSubsystem::diagnostics() const {
    std::lock_guard guard(mutex_);
    if (state_ == core::SubsystemState::Running) {
        const auto now = std::chrono::steady_clock::now();
        if (now >= sampledAt_ && now - sampledAt_ >= kSampleInterval)
            sampleLocked(now);
    }
    core::SubsystemDiagnostics diagnostics;
    diagnostics.id = id();
    diagnostics.state = state_;
    diagnostics.supported = supported_;
    diagnostics.writePermission = false;
    diagnostics.cycles = cycles_;
    diagnostics.errors = errors_;
    diagnostics.summary = "read-only; ";
    if (!observation_) {
        diagnostics.summary += "live=unavailable";
        return diagnostics;
    }
    diagnostics.summary += "kernel_release=" +
        (observation_->release.empty()
            ? std::string("unknown") : observation_->release);
    diagnostics.summary += "; sched_autogroup=" +
        stateOf(observation_->schedAutogroup);
    diagnostics.summary += "; sched_child_runs_first=" +
        stateOf(observation_->schedChildRunsFirst);
    diagnostics.summary += "; modules_disabled=" +
        stateOf(observation_->moduleLoadingDisabled);
    diagnostics.summary += "; proc_modules_readable=" +
        stateOf(observation_->moduleListReadable);
    diagnostics.summary += "; sysfs_module_entries=" +
        (observation_->exposedModuleDirectories
            ? std::to_string(*observation_->exposedModuleDirectories)
            : "unknown");
    diagnostics.summary += "; module_inventory_truncated=" +
        std::string(observation_->modulesTruncated ? "true" : "false");
    return diagnostics;
}

} // namespace gb::subsystems
