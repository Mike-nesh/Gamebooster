#include "subsystems/17_hypervisor_daemon/HypervisorSubsystem.hpp"

#include <cstdint>
#include <limits>
#include <optional>
#include <string>
#include <utility>

namespace gb::subsystems {
namespace {

std::optional<HypervisorInventory> inventoryFromTopology(
    const core::HardwareTopologySnapshot& topology) {
    HypervisorInventory reading;
    for (const auto& node : topology.securityDevices) {
        if (node.kind != core::SecurityDeviceKind::Kvm) continue;
        // HardwareTopologyProbe checks a genuine char node via lstat().
        // An access(R_OK) hint may still be denied by SELinux at open/ioctl.
        reading.kvmCharNodePresent = true;
        reading.osReadPermissionHint = node.readable;
        break;
    }
    if (!reading.kvmCharNodePresent) return std::nullopt;
    return reading;
}

} // namespace

HypervisorSubsystem::HypervisorSubsystem(Sampler sampler)
    : sampler_(std::move(sampler)) {}

core::SubsystemId HypervisorSubsystem::id() const noexcept {
    return core::SubsystemId::Hypervisor;
}

std::string_view HypervisorSubsystem::name() const noexcept {
    return "passive_kvm_node_inventory";
}

bool HypervisorSubsystem::initialize(
    const core::HardwareTopologySnapshot& topology,
    core::NodeSafetyValidator& validator) {
    static_cast<void>(validator);
    std::lock_guard lock(mutex_);
    if (state_ != core::SubsystemState::Uninitialized) return false;
    if (!sampler_) sampler_ = inventoryFromTopology;
    if (cycles_ != std::numeric_limits<std::uint64_t>::max()) ++cycles_;
    try {
        const auto reading = sampler_(topology);
        if (!reading || !reading->kvmCharNodePresent) {
            if (errors_ != std::numeric_limits<std::uint64_t>::max())
                ++errors_;
            state_ = core::SubsystemState::Degraded;
            return false;
        }
        inventory_ = *reading;
        inventoryAvailable_ = true; // no KVM ioctls were executed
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

bool HypervisorSubsystem::start() {
    std::lock_guard lock(mutex_);
    if (!initialized_ || state_ == core::SubsystemState::Stopped)
        return false;
    state_ = core::SubsystemState::Running;
    return true;
}

void HypervisorSubsystem::stop() noexcept {
    std::lock_guard lock(mutex_);
    state_ = core::SubsystemState::Stopped;
}

void HypervisorSubsystem::onSessionUpdated(
    const core::SessionTargetContext& session) {
    static_cast<void>(session);
}

bool HypervisorSubsystem::handleCommand(
    std::uint16_t operation, std::span<const std::uint8_t> request,
    std::vector<std::uint8_t>& reply) {
    static_cast<void>(operation);
    static_cast<void>(request);
    reply.clear();
    return false;
}

core::SubsystemDiagnostics HypervisorSubsystem::diagnostics() const {
    std::lock_guard lock(mutex_);
    core::SubsystemDiagnostics report;
    report.id = id();
    report.state = state_;
    report.supported = inventoryAvailable_;
    report.writePermission = false;
    report.cycles = cycles_;
    report.errors = errors_;
    report.summary =
        "read-only; snapshot_only=true; kvm_api_verified=false; "
        "vm_creation_authorized=false; ";
    if (!inventoryAvailable_) {
        report.summary += "device_inventory=unavailable";
        return report;
    }
    report.summary += "kvm_character_node_present=" +
        std::string(inventory_.kvmCharNodePresent ? "true" : "false");
    report.summary += "; access_R_OK_hint=" +
        std::string(inventory_.osReadPermissionHint ? "true" : "false");
    return report;
}

} // namespace gb::subsystems
