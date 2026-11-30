#include "subsystems/16_tee_daemon/TeeSubsystem.hpp"

#include <cstdint>
#include <limits>
#include <optional>
#include <string>
#include <utility>

namespace gb::subsystems {
namespace {

constexpr std::uint32_t kInventoryBudget = 64;

std::optional<TeeInventory> inventoryFromTopology(
    const core::HardwareTopologySnapshot& snapshot) {
    TeeInventory reading;
    for (const auto& node : snapshot.securityDevices) {
        if (node.kind == core::SecurityDeviceKind::Tee) {
            // Snapshot discovery checked lstat() and S_ISCHR(). A detected
            // character node is NOT a verified TEE ioctl implementation.
            if (reading.genericCharNodes == kInventoryBudget)
                return std::nullopt;
            ++reading.genericCharNodes;
        } else if (node.kind == core::SecurityDeviceKind::Qseecom) {
            if (reading.qseecomCharNodes == kInventoryBudget)
                return std::nullopt;
            ++reading.qseecomCharNodes;
        } else {
            continue;
        }
        if (node.readable) ++reading.readPermissionHints;
    }
    if (reading.genericCharNodes == 0 &&
        reading.qseecomCharNodes == 0) return std::nullopt;
    return reading;
}

} // namespace

TeeSubsystem::TeeSubsystem(Sampler sampler)
    : sampler_(std::move(sampler)) {}

core::SubsystemId TeeSubsystem::id() const noexcept {
    return core::SubsystemId::TrustedExecution;
}

std::string_view TeeSubsystem::name() const noexcept {
    return "passive_tee_node_inventory";
}

bool TeeSubsystem::initialize(
    const core::HardwareTopologySnapshot& topology,
    core::NodeSafetyValidator& validator) {
    static_cast<void>(validator);
    std::lock_guard lock(mutex_);
    if (state_ != core::SubsystemState::Uninitialized) return false;
    if (!sampler_) sampler_ = inventoryFromTopology;
    if (cycles_ != std::numeric_limits<std::uint64_t>::max()) ++cycles_;
    try {
        const auto reading = sampler_(topology);
        if (!reading ||
            (reading->genericCharNodes == 0 &&
             reading->qseecomCharNodes == 0) ||
            reading->genericCharNodes > kInventoryBudget ||
            reading->qseecomCharNodes > kInventoryBudget ||
            reading->genericCharNodes + reading->qseecomCharNodes >
                kInventoryBudget ||
            reading->readPermissionHints >
                reading->genericCharNodes + reading->qseecomCharNodes) {
            if (errors_ != std::numeric_limits<std::uint64_t>::max())
                ++errors_;
            state_ = core::SubsystemState::Degraded;
            return false;
        }
        inventory_ = *reading;
        inventoryAvailable_ = true; // metadata ONLY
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

bool TeeSubsystem::start() {
    std::lock_guard lock(mutex_);
    if (!initialized_ || state_ == core::SubsystemState::Stopped)
        return false;
    state_ = core::SubsystemState::Running;
    return true;
}

void TeeSubsystem::stop() noexcept {
    std::lock_guard lock(mutex_);
    state_ = core::SubsystemState::Stopped;
}

void TeeSubsystem::onSessionUpdated(
    const core::SessionTargetContext& session) {
    static_cast<void>(session);
}

bool TeeSubsystem::handleCommand(
    std::uint16_t operation, std::span<const std::uint8_t> request,
    std::vector<std::uint8_t>& reply) {
    static_cast<void>(operation);
    static_cast<void>(request);
    reply.clear();
    return false;
}

core::SubsystemDiagnostics TeeSubsystem::diagnostics() const {
    std::lock_guard lock(mutex_);
    core::SubsystemDiagnostics report;
    report.id = id();
    report.state = state_;
    report.supported = inventoryAvailable_;
    report.writePermission = false;
    report.cycles = cycles_;
    report.errors = errors_;
    report.summary =
        "read-only; snapshot_only=true; tee_ioctl_verified=false; "
        "secure_operations_authorized=false; ";
    if (!inventoryAvailable_) {
        report.summary += "device_inventory=unavailable";
        return report;
    }
    report.summary += "generic_tee_char_nodes=" +
        std::to_string(inventory_.genericCharNodes);
    report.summary += "; qseecom_char_nodes=" +
        std::to_string(inventory_.qseecomCharNodes);
    report.summary += "; access_R_OK_hints=" +
        std::to_string(inventory_.readPermissionHints);
    return report;
}

} // namespace gb::subsystems
