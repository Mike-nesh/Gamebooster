#include "ipc/SubsystemCommandPolicy.hpp"

namespace gb::ipc {

NativePrivilege SubsystemCommandPolicy::fromEffectiveUid(
    std::uint32_t uid) noexcept {
    if (uid == 0) return NativePrivilege::Root;
    if (uid == 2000) return NativePrivilege::AdbShell;
    return NativePrivilege::Unprivileged;
}

bool SubsystemCommandPolicy::mayInspectFromAdb(
    core::SubsystemId id) noexcept {
    // This permits only metadata already exposed by diagnostics(), never
    // invoking handleCommand() or reading/writing additional kernel nodes.
    // Privilege restriction is not a claim that the hardware supports a
    // feature; support is always probed independently at runtime.
    switch (id) {
        case core::SubsystemId::Cpu:
        case core::SubsystemId::Power:
        case core::SubsystemId::Memory:
        case core::SubsystemId::VirtualMemory:
        case core::SubsystemId::Input:
        case core::SubsystemId::Graphics:
        case core::SubsystemId::Network:
        case core::SubsystemId::Audio:
        case core::SubsystemId::Telemetry:
        case core::SubsystemId::Adaptive:
        case core::SubsystemId::Kernel:
        case core::SubsystemId::Modem:
            return true;

        // These classes may expose process isolation or privileged hardware
        // details. Even read-only access is restricted to verified Root.
        case core::SubsystemId::Io:
        case core::SubsystemId::Freezer:
        case core::SubsystemId::Isolation:
        case core::SubsystemId::TrustedExecution:
        case core::SubsystemId::Hypervisor:
            return false;
    }
    return false;
}

SubsystemCommandStatus SubsystemCommandPolicy::evaluate(
    const SubsystemCommandContext& request) noexcept {
    // These are IDs of the 17 software subsystems, NOT hardware indices.
    // Their availability is validated separately using the hardware probe.
    if (request.subsystemId <
            static_cast<std::uint16_t>(core::SubsystemId::Cpu) ||
        request.subsystemId >
            static_cast<std::uint16_t>(core::SubsystemId::Hypervisor)) {
        return SubsystemCommandStatus::UnknownSubsystem;
    }

    // Reserved GBMD response flags and future extensions are rejected
    // here instead of being treated as privileges or arbitrary commands.
    if (request.flags != 0 || request.payloadBytes != 0)
        return SubsystemCommandStatus::InvalidRequest;

    // Explicit enumeration: unknown, high-valued or 'write' opcodes
    // remain disabled even when the daemon is running as root.
    if (request.opcode !=
        static_cast<std::uint16_t>(SubsystemOpcode::ReadDiagnostics)) {
        return SubsystemCommandStatus::UnknownOperation;
    }

    // Fail closed even if an invalid enum value reaches the policy.
    if (request.daemonPrivilege != NativePrivilege::Root &&
        request.daemonPrivilege != NativePrivilege::AdbShell)
        return SubsystemCommandStatus::InsufficientPrivilege;

    const auto subsystem = static_cast<core::SubsystemId>(request.subsystemId);
    if (request.daemonPrivilege == NativePrivilege::AdbShell &&
        !mayInspectFromAdb(subsystem)) {
        return SubsystemCommandStatus::InsufficientPrivilege;
    }

    if (!request.registered || !request.initialized || !request.supported)
        return SubsystemCommandStatus::CapabilityUnavailable;

    return SubsystemCommandStatus::Ok;
}

} // namespace gb::ipc
