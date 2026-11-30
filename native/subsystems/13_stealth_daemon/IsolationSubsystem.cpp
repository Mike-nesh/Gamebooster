#include "subsystems/13_stealth_daemon/IsolationSubsystem.hpp"

#include "core/NodeSafetyValidator.hpp"

#include <array>
#include <cstdint>
#include <limits>
#include <optional>
#include <string>
#include <unistd.h>
#include <utility>

namespace gb::subsystems {
namespace {

// The paths are constant and always refer to the CURRENT daemon process.
// No namespace identifiers, inode numbers or UID maps cross IPC.
bool selfNamespaceVisible(const char* path) noexcept {
    std::array<char, 128> target{};
    const auto length = ::readlink(path, target.data(), target.size());
    return length > 0 &&
           static_cast<std::size_t>(length) < target.size();
}

std::optional<IsolationInventory> inspectSelfNamespaces(
    core::NodeSafetyValidator& validator) {
    IsolationInventory report;
    report.selfMountNamespaceVisible =
        selfNamespaceVisible("/proc/self/ns/mnt");
    report.selfPidNamespaceVisible =
        selfNamespaceVisible("/proc/self/ns/pid");
    report.selfUserNamespaceVisible =
        selfNamespaceVisible("/proc/self/ns/user");
    report.selfUidMappingReadable = validator.canRead(
        "/proc/self/uid_map");
    if (!report.selfMountNamespaceVisible &&
        !report.selfPidNamespaceVisible &&
        !report.selfUserNamespaceVisible) return std::nullopt;
    return report;
}

} // namespace

IsolationSubsystem::IsolationSubsystem(Sampler sampler)
    : sampler_(std::move(sampler)) {}

core::SubsystemId IsolationSubsystem::id() const noexcept {
    return core::SubsystemId::Isolation;
}

std::string_view IsolationSubsystem::name() const noexcept {
    return "passive_self_namespace_inventory";
}

bool IsolationSubsystem::initialize(
    const core::HardwareTopologySnapshot& topology,
    core::NodeSafetyValidator& validator) {
    static_cast<void>(topology);
    std::lock_guard lock(mutex_);
    if (state_ != core::SubsystemState::Uninitialized) return false;
    if (!sampler_) sampler_ = [&validator] {
        return inspectSelfNamespaces(validator);
    };
    if (cycles_ != std::numeric_limits<std::uint64_t>::max()) ++cycles_;
    try {
        const auto reading = sampler_();
        if (!reading ||
            (!reading->selfMountNamespaceVisible &&
             !reading->selfPidNamespaceVisible &&
             !reading->selfUserNamespaceVisible)) {
            if (errors_ != std::numeric_limits<std::uint64_t>::max())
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
        if (errors_ != std::numeric_limits<std::uint64_t>::max())
            ++errors_;
        state_ = core::SubsystemState::Degraded;
        return false;
    }
}

bool IsolationSubsystem::start() {
    std::lock_guard lock(mutex_);
    if (!initialized_ || state_ == core::SubsystemState::Stopped)
        return false;
    state_ = core::SubsystemState::Running;
    return true;
}

void IsolationSubsystem::stop() noexcept {
    std::lock_guard lock(mutex_);
    state_ = core::SubsystemState::Stopped;
}

void IsolationSubsystem::onSessionUpdated(
    const core::SessionTargetContext& session) {
    static_cast<void>(session);
}

bool IsolationSubsystem::handleCommand(
    std::uint16_t operation, std::span<const std::uint8_t> request,
    std::vector<std::uint8_t>& reply) {
    static_cast<void>(operation);
    static_cast<void>(request);
    reply.clear();
    return false;
}

core::SubsystemDiagnostics IsolationSubsystem::diagnostics() const {
    std::lock_guard lock(mutex_);
    core::SubsystemDiagnostics report;
    report.id = id();
    report.state = state_;
    report.supported = metadataAvailable_;
    report.writePermission = false;
    report.cycles = cycles_;
    report.errors = errors_;
    report.summary = "read-only; namespace_creation_verified=false; ";
    if (!metadataAvailable_) {
        report.summary += "self_namespace_inventory=unavailable";
        return report;
    }
    report.summary += "self_mount_namespace_visible=" +
        std::string(inventory_.selfMountNamespaceVisible ? "true" : "false");
    report.summary += "; self_pid_namespace_visible=" +
        std::string(inventory_.selfPidNamespaceVisible ? "true" : "false");
    report.summary += "; self_user_namespace_visible=" +
        std::string(inventory_.selfUserNamespaceVisible ? "true" : "false");
    report.summary += "; self_uid_map_readable=" +
        std::string(inventory_.selfUidMappingReadable ? "true" : "false");
    return report;
}

} // namespace gb::subsystems
