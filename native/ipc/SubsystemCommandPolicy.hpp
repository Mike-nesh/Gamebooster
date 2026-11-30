#pragma once

#include "core/ISubsystem.hpp"
#include <cstddef>
#include <cstdint>

namespace gb::ipc {

// Derived exclusively from geteuid() in the daemon, never from the packet.
// Normal Android apps must use Android's public APIs, not native IPC.
enum class NativePrivilege : std::uint8_t {
    Unprivileged = 0,
    AdbShell = 1,
    Root = 2
};

// Reserved GBMD subsystem command namespace. No mutations are exposed yet.
enum class SubsystemOpcode : std::uint16_t {
    ReadDiagnostics = 1
};

// The first byte of each authenticated GBMD subsystem reply.
enum class SubsystemCommandStatus : std::uint8_t {
    Ok = 0,
    InvalidRequest = 1,
    UnknownSubsystem = 2,
    UnknownOperation = 3,
    InsufficientPrivilege = 4,
    CapabilityUnavailable = 5,
    InternalFailure = 6
};

// A transport-level request must have an authenticated SO_PEERCRED gate
// BEFORE this policy is consulted. 'supported' reflects capability probing
// from the actual device; 'initialized' must come from the registered module.
struct SubsystemCommandContext {
    NativePrivilege daemonPrivilege{NativePrivilege::Unprivileged};
    std::uint16_t subsystemId{};
    std::uint16_t opcode{};
    std::uint8_t flags{};
    std::size_t payloadBytes{};
    bool registered{};
    bool initialized{};
    bool supported{};
};

class SubsystemCommandPolicy final {
public:
    [[nodiscard]] static NativePrivilege fromEffectiveUid(
        std::uint32_t uid) noexcept;

    [[nodiscard]] static SubsystemCommandStatus evaluate(
        const SubsystemCommandContext& request) noexcept;

    [[nodiscard]] static bool mayInspectFromAdb(
        core::SubsystemId id) noexcept;
};

} // namespace gb::ipc
