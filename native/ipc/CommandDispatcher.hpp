#pragma once
#include "core/ISubsystem.hpp"
#include "ipc/PacketFraming.hpp"
#include <cstddef>
#include <cstdint>
#include <memory>
#include <mutex>
#include <optional>
#include <vector>

namespace gb::ipc {

enum class Operation : std::uint8_t {
    Ping = 1,
    Status = 2,
    Shutdown = 3
};

// These values MUST originate from getsockopt(SOL_SOCKET, SO_PEERCRED).
// They are not provided by the IPC packet or any caller-controlled header.
struct PeerCredentials {
    std::int32_t pid{-1};
    std::uint32_t uid{};
    std::uint32_t gid{};
};

struct DispatchResult {
    std::vector<std::uint8_t> reply;
    bool shutdown{false};
};

class CommandDispatcher final {
public:
    [[nodiscard]] bool registerSubsystem(std::unique_ptr<core::ISubsystem> subsystem);
    [[nodiscard]] std::size_t initializeAll(
        const core::HardwareTopologySnapshot& topology,
        core::NodeSafetyValidator& validator);
    [[nodiscard]] std::size_t startAll();
    void stopAll() noexcept;
    void onSessionUpdated(const core::SessionTargetContext& session);
    [[nodiscard]] std::vector<core::SubsystemDiagnostics> diagnostics() const;
    [[nodiscard]] std::size_t registeredCount() const noexcept;

    // Production's only dispatch entry point. Caller must authenticate the
    // actual UNIX socket peer; no packet field can substitute credentials.
    // On denial returns no reply and never signals shutdown.
    [[nodiscard]] DispatchResult dispatchPacket(
        const std::vector<std::uint8_t>& request,
        std::uint64_t uptimeSeconds,
        const PeerCredentials& peer,
        std::uint32_t authorizedAppUid,
        bool allowShutdown = true) const;

    // GBMD/v2 is available on the same authenticated UNIX socket, but
    // remains strictly read-only. This API never calls ISubsystem::handleCommand:
    // only explicit, side-effect-free diagnostics are currently permitted.
    // Returns nullopt for an unauthenticated client; no error reply leaks.
    [[nodiscard]] std::optional<V2Packet> dispatchV2Packet(
        const V2Packet& request,
        const PeerCredentials& peer,
        std::uint32_t authorizedAppUid) const;

private:
    mutable std::mutex mutex_;
    std::vector<std::unique_ptr<core::ISubsystem>> subsystems_;
    std::vector<bool> initialized_;
};

} // namespace gb::ipc
