#include "subsystems/06_freezer_daemon/FreezerSubsystem.hpp"

#include "core/NodeSafetyValidator.hpp"

#include <cstdint>
#include <limits>
#include <optional>
#include <string>
#include <sys/stat.h>
#include <utility>

namespace gb::subsystems {
namespace {

bool realDirectory(const char* path) noexcept {
    struct stat status {};
    return ::lstat(path, &status) == 0 && S_ISDIR(status.st_mode);
}

std::optional<FreezerInventory> inspectFreezer(
    core::NodeSafetyValidator& validator) {
    FreezerInventory sample;
    std::string value;
    sample.v2ControllersReadable = validator.readNodeString(
        "/sys/fs/cgroup/cgroup.controllers", value);
    value.clear();
    sample.v2RootFreezeReadable = validator.readNodeString(
        "/sys/fs/cgroup/cgroup.freeze", value) &&
        (value == "0" || value == "1");
    sample.v1FreezerMountVisible =
        realDirectory("/sys/fs/cgroup/freezer");
    value.clear();
    sample.selfCgroupReadable = validator.readNodeString(
        "/proc/self/cgroup", value);
    // Self membership is not by itself evidence of freezer support.
    if (!sample.v2ControllersReadable && !sample.v2RootFreezeReadable &&
        !sample.v1FreezerMountVisible) return std::nullopt;
    return sample;
}

} // namespace

FreezerSubsystem::FreezerSubsystem(Sampler sampler)
    : sampler_(std::move(sampler)) {}

core::SubsystemId FreezerSubsystem::id() const noexcept {
    return core::SubsystemId::Freezer;
}

std::string_view FreezerSubsystem::name() const noexcept {
    return "passive_cgroup_freezer_inventory";
}

bool FreezerSubsystem::initialize(
    const core::HardwareTopologySnapshot& topology,
    core::NodeSafetyValidator& validator) {
    static_cast<void>(topology);
    std::lock_guard lock(mutex_);
    if (state_ != core::SubsystemState::Uninitialized) return false;
    if (!sampler_) sampler_ = [&validator] {
        return inspectFreezer(validator);
    };
    if (cycles_ != std::numeric_limits<std::uint64_t>::max()) ++cycles_;
    try {
        const auto reading = sampler_();
        if (!reading ||
            (!reading->v2ControllersReadable &&
             !reading->v2RootFreezeReadable &&
             !reading->v1FreezerMountVisible)) {
            ++errors_;
            state_ = core::SubsystemState::Degraded;
            return false;
        }
        inventory_ = *reading;
        metadataAvailable_ = true;
        initialized_ = true;
        state_ = core::SubsystemState::Initialized;
        return true;
    } catch (...) {
        ++errors_;
        state_ = core::SubsystemState::Degraded;
        return false;
    }
}

bool FreezerSubsystem::start() {
    std::lock_guard lock(mutex_);
    if (!initialized_ || state_ == core::SubsystemState::Stopped)
        return false;
    state_ = core::SubsystemState::Running;
    return true;
}

void FreezerSubsystem::stop() noexcept {
    std::lock_guard lock(mutex_);
    state_ = core::SubsystemState::Stopped;
}

void FreezerSubsystem::onSessionUpdated(
    const core::SessionTargetContext& session) {
    static_cast<void>(session);
}

bool FreezerSubsystem::handleCommand(
    std::uint16_t operation, std::span<const std::uint8_t> request,
    std::vector<std::uint8_t>& reply) {
    static_cast<void>(operation);
    static_cast<void>(request);
    reply.clear();
    return false;
}

core::SubsystemDiagnostics FreezerSubsystem::diagnostics() const {
    std::lock_guard lock(mutex_);
    core::SubsystemDiagnostics report;
    report.id = id();
    report.state = state_;
    report.supported = metadataAvailable_; // ONLY inventory availability
    report.writePermission = false;
    report.cycles = cycles_;
    report.errors = errors_;
    report.summary = "read-only; operation_authorized=false; ";
    if (!metadataAvailable_) {
        report.summary += "inventory=unavailable";
        return report;
    }
    report.summary += "cgroup_v2_controllers_readable=" +
        std::string(inventory_.v2ControllersReadable ? "true" : "false");
    report.summary += "; cgroup_v2_freeze_readable=" +
        std::string(inventory_.v2RootFreezeReadable ? "true" : "false");
    report.summary += "; cgroup_v1_freezer_mount=" +
        std::string(inventory_.v1FreezerMountVisible ? "true" : "false");
    report.summary += "; self_cgroup_readable=" +
        std::string(inventory_.selfCgroupReadable ? "true" : "false");
    return report;
}

} // namespace gb::subsystems
