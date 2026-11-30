#include "core/ISubsystem.hpp"
#include "core/NodeSafetyValidator.hpp"
#include "ipc/CommandDispatcher.hpp"
#include "ipc/SubsystemCommandPolicy.hpp"
#include "subsystems/11_telemetry_daemon/TelemetrySubsystem.hpp"

#include <cstdint>
#include <exception>
#include <iostream>
#include <memory>
#include <span>
#include <stdexcept>
#include <string>
#include <string_view>
#include <unistd.h>
#include <vector>

namespace {

void require(bool value, std::string_view explanation) {
    if (!value) throw std::runtime_error(std::string(explanation));
}

gb::core::HardwareTopologySnapshot simulatedMemoryDevice() {
    gb::core::HardwareTopologySnapshot snapshot;
    // Test-only simulated capability; it does not assume real device RAM.
    snapshot.ramKnown = true;
    snapshot.totalRamKb = 2ULL * 1024 * 1024;
    // No kernel paths means the test does not read or write sysfs.
    return snapshot;
}

void testPassiveTelemetry() {
    gb::core::NodeSafetyValidator validator;
    gb::subsystems::TelemetrySubsystem telemetry;
    require(telemetry.id() == gb::core::SubsystemId::Telemetry,
            "telemetry has subsystem ID 11");
    require(!telemetry.diagnostics().supported &&
            !telemetry.diagnostics().writePermission,
            "telemetry starts unavailable and read-only");

    const auto capability = simulatedMemoryDevice();
    require(telemetry.initialize(capability, validator),
            "memory-only hardware can provide passive diagnostics");
    require(!telemetry.initialize(capability, validator),
            "initialization cannot be repeated");
    require(telemetry.start(), "telemetry starts without a worker process");
    require(telemetry.diagnostics().state == gb::core::SubsystemState::Running,
            "running status visible");

    gb::core::SessionTargetContext session;
    session.active = true;
    telemetry.onSessionUpdated(session);
    std::vector<std::uint8_t> response{1, 2, 3};
    require(!telemetry.handleCommand(5, std::span<const std::uint8_t>{},
                                    response) && response.empty(),
            "arbitrary subsystem commands are denied, no response emitted");

    const auto diagnostics = telemetry.diagnostics();
    require(diagnostics.supported && !diagnostics.writePermission &&
            diagnostics.summary.find("ram_total_KiB=") != std::string::npos,
            "read-only RAM capability is exposed as local diagnostics");

    telemetry.stop();
    require(telemetry.diagnostics().state == gb::core::SubsystemState::Stopped,
            "telemetry stops without rollback because it never writes");
    require(!telemetry.start(), "stopped telemetry stays stopped");
}

void testNoCapabilitiesFailsClosed() {
    gb::core::NodeSafetyValidator validator;
    gb::subsystems::TelemetrySubsystem telemetry;
    const gb::core::HardwareTopologySnapshot unavailable;
    require(!telemetry.initialize(unavailable, validator),
            "unknown hardware is not invented");
    require(!telemetry.start(),
            "unavailable telemetry never starts");
    require(!telemetry.diagnostics().supported &&
            !telemetry.diagnostics().writePermission,
            "unavailable telemetry never advertises write access");
}

void testRegistryAndPolicy() {
    gb::core::NodeSafetyValidator validator;
    gb::ipc::CommandDispatcher dispatcher;
    require(dispatcher.registerSubsystem(
                std::make_unique<gb::subsystems::TelemetrySubsystem>()),
            "only audited passive telemetry registered");
    require(!dispatcher.registerSubsystem(
                std::make_unique<gb::subsystems::TelemetrySubsystem>()),
            "duplicate telemetry registration rejected");
    require(dispatcher.registeredCount() == 1,
            "no other subsystems registered");
    const auto capability = simulatedMemoryDevice();
    require(dispatcher.initializeAll(capability, validator) == 1 &&
            dispatcher.startAll() == 1,
            "registered passive telemetry initializes and starts");
    const auto statuses = dispatcher.diagnostics();
    require(statuses.size() == 1 &&
            statuses.front().id == gb::core::SubsystemId::Telemetry &&
            statuses.front().supported &&
            !statuses.front().writePermission,
            "registry diagnostics preserve telemetry read-only status");

    gb::ipc::V2Packet request;
    request.subsystemId = static_cast<std::uint16_t>(
        gb::core::SubsystemId::Telemetry);
    request.opcode = static_cast<std::uint16_t>(
        gb::ipc::SubsystemOpcode::ReadDiagnostics);
    request.sequence = 0xFEEDU;
    constexpr std::uint32_t kMockAppUid = 10678;

    const auto rejected = dispatcher.dispatchV2Packet(
        request, gb::ipc::PeerCredentials{42, 2000, 2000}, kMockAppUid);
    require(!rejected.has_value(), "kernel peer UID mismatch denied");
    const auto reply = dispatcher.dispatchV2Packet(
        request,
        gb::ipc::PeerCredentials{42, kMockAppUid, kMockAppUid},
        kMockAppUid);
    require(reply.has_value() && reply->sequence == request.sequence &&
            reply->payload.size() >= 1, "authenticated reply is bounded");

    const auto executingLevel = gb::ipc::SubsystemCommandPolicy::fromEffectiveUid(
        static_cast<std::uint32_t>(::geteuid()));
    const bool nativePrivileged =
        executingLevel != gb::ipc::NativePrivilege::Unprivileged;
    require(reply->payload[0] ==
                static_cast<std::uint8_t>(nativePrivileged
                    ? gb::ipc::SubsystemCommandStatus::Ok
                    : gb::ipc::SubsystemCommandStatus::InsufficientPrivilege),
            "daemon effective UID, not simulated peer, decides privileges");
    if (nativePrivileged)
        require(reply->payload.size() == 19,
                "read-only GBMD diagnostics have fixed 19-byte payload");

    dispatcher.stopAll();
}

} // namespace

int main() {
    try {
        testPassiveTelemetry();
        testNoCapabilitiesFailsClosed();
        testRegistryAndPolicy();
        std::cout << "PASS passive telemetry registration and fail-closed IPC\n";
        return 0;
    } catch (const std::exception& error) {
        std::cerr << "FAIL " << error.what() << '\n';
        return 1;
    }
}
