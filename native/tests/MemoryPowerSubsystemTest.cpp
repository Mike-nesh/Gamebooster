#include "core/ISubsystem.hpp"
#include "core/NodeSafetyValidator.hpp"
#include "ipc/CommandDispatcher.hpp"
#include "ipc/SubsystemCommandPolicy.hpp"
#include "subsystems/03_power_daemon/PowerSubsystem.hpp"
#include "subsystems/04_mem_daemon/MemorySubsystem.hpp"
#include "subsystems/11_telemetry_daemon/TelemetrySubsystem.hpp"

#include <cstdint>
#include <exception>
#include <iostream>
#include <memory>
#include <optional>
#include <span>
#include <stdexcept>
#include <string>
#include <string_view>
#include <vector>

namespace {
void require(bool ok, std::string_view label) {
    if (!ok) throw std::runtime_error(std::string(label));
}

gb::subsystems::MemoryObservation memoryReading() {
    gb::subsystems::MemoryObservation value;
    // Test fixture only; no assertion that real devices have 2 GiB.
    value.totalKiB = 2ULL * 1024ULL * 1024ULL;
    value.availableKiB = value.totalKiB / 4;
    value.swapTotalKiB = 512ULL * 1024ULL;
    value.swapFreeKiB = 256ULL * 1024ULL;
    value.psiSomeAverage10 = 0.12;
    return value;
}

gb::subsystems::PowerObservation powerReading() {
    gb::subsystems::PowerObservation value;
    value.readableSupplies = 2;
    value.batterySupplies = 1;
    value.knownOnlineSupplies = 1;
    value.onlineSupplies = 1;
    value.batteryPercent = 76;
    return value;
}

void testMemoryReadOnlyAndUnavailable() {
    gb::core::NodeSafetyValidator validator;
    auto fixture = memoryReading();
    gb::subsystems::MemorySubsystem module(
        [fixture]() { return std::optional{fixture}; });
    gb::core::HardwareTopologySnapshot topology;
    require(module.id() == gb::core::SubsystemId::Memory,
            "memory ID stable");
    require(module.initialize(topology, validator),
            "memory can initialize from valid passive runtime reading");
    require(module.start(), "memory starts with no worker of its own");

    const auto status = module.diagnostics();
    require(status.supported && !status.writePermission &&
            status.summary.find("source=/proc/meminfo") != std::string::npos &&
            status.summary.find("psi_some_avg10=") != std::string::npos,
            "memory reports only read-only bounded diagnostics");
    std::vector<std::uint8_t> reply{4, 5};
    require(!module.handleCommand(0xFFFF, std::span<const std::uint8_t>{},
                                  reply) && reply.empty(),
            "memory refuses unknown or active commands");
    module.stop();
    require(module.diagnostics().state == gb::core::SubsystemState::Stopped,
            "memory stops without system modifications");

    gb::subsystems::MemorySubsystem missing(
        []() -> std::optional<gb::subsystems::MemoryObservation> {
            return std::nullopt;
        });
    require(!missing.initialize(topology, validator) && !missing.start() &&
            !missing.diagnostics().supported,
            "missing memory data fails closed");

    topology.ramKnown = true;
    topology.totalRamKb = 3ULL * 1024ULL * 1024ULL;
    gb::subsystems::MemorySubsystem snapshotOnly(
        []() -> std::optional<gb::subsystems::MemoryObservation> {
            return std::nullopt;
        });
    require(snapshotOnly.initialize(topology, validator) &&
            snapshotOnly.diagnostics().supported &&
            snapshotOnly.diagnostics().summary.find(
                "live=unavailable") != std::string::npos,
            "snapshot-only fallback is explicitly labeled as stale");
}

void testPowerReadOnlyAndHotplugModel() {
    gb::core::NodeSafetyValidator validator;
    gb::core::HardwareTopologySnapshot topology;
    unsigned polls = 0;
    gb::subsystems::PowerSubsystem module(
        [&polls]() -> std::optional<gb::subsystems::PowerObservation> {
            ++polls;
            return powerReading();
        });

    require(module.id() == gb::core::SubsystemId::Power,
            "power ID stable");
    require(module.initialize(topology, validator) &&
            module.start() && polls == 1,
            "power initializes with dynamically supplied reading");
    auto status = module.diagnostics();
    require(status.supported && !status.writePermission &&
            status.summary.find("battery_percent=76") != std::string::npos &&
            polls == 1, "power diagnostics are throttled and read only");
    gb::core::SessionTargetContext session;
    session.active = true;
    module.onSessionUpdated(session);
    std::vector<std::uint8_t> reply{12};
    require(!module.handleCommand(3, std::span<const std::uint8_t>{},
                                  reply) && reply.empty(),
            "power never executes charging or current change commands");
    module.stop();
    require(module.diagnostics().state == gb::core::SubsystemState::Stopped,
            "power can stop without rollback because no node changed");

    gb::subsystems::PowerSubsystem unknown(
        []() -> std::optional<gb::subsystems::PowerObservation> {
            return std::nullopt;
        });
    require(!unknown.initialize(topology, validator) && !unknown.start() &&
            !unknown.diagnostics().supported,
            "tablet with no readable supplies fails closed");

    gb::subsystems::PowerSubsystem invalid(
        []() -> std::optional<gb::subsystems::PowerObservation> {
            auto value = powerReading();
            value.onlineSupplies = 10;
            return value;
        });
    require(!invalid.initialize(topology, validator) &&
            !invalid.diagnostics().supported,
            "contradictory supply counters are never published");
}

void testRegistryThreePassiveSubsystems() {
    gb::core::NodeSafetyValidator validator;
    gb::core::HardwareTopologySnapshot topology;
    topology.ramKnown = true;
    topology.totalRamKb = 4ULL * 1024ULL * 1024ULL;
    gb::ipc::CommandDispatcher dispatcher;

    require(dispatcher.registerSubsystem(
                std::make_unique<gb::subsystems::PowerSubsystem>(
                    [](){ return std::optional{powerReading()}; })),
            "register power only once");
    require(dispatcher.registerSubsystem(
                std::make_unique<gb::subsystems::MemorySubsystem>(
                    [](){ return std::optional{memoryReading()}; })),
            "register memory only once");
    require(dispatcher.registerSubsystem(
                std::make_unique<gb::subsystems::TelemetrySubsystem>()),
            "register existing telemetry safely");
    require(dispatcher.registeredCount() == 3 &&
            dispatcher.initializeAll(topology, validator) == 3 &&
            dispatcher.startAll() == 3,
            "all three passive components register and initialize");

    const auto readings = dispatcher.diagnostics();
    require(readings.size() == 3,
            "no other native subsystem is registered");
    for (const auto& reading : readings) {
        require(reading.supported && !reading.writePermission,
                "all registered modules are passive and supported");
    }

    const gb::ipc::SubsystemCommandContext bad{
        gb::ipc::NativePrivilege::Root,
        static_cast<std::uint16_t>(gb::core::SubsystemId::Power),
        2, 0, 0, true, true, true
    };
    require(gb::ipc::SubsystemCommandPolicy::evaluate(bad) ==
                gb::ipc::SubsystemCommandStatus::UnknownOperation,
            "root cannot write through a new subsystem");
    gb::ipc::V2Packet request;
    request.subsystemId = static_cast<std::uint16_t>(
        gb::core::SubsystemId::Power);
    request.opcode = 1;
    constexpr std::uint32_t appUid = 10977U;
    require(!dispatcher.dispatchV2Packet(
                request, gb::ipc::PeerCredentials{18, 2000, 2000}, appUid),
            "unauthorized shell peer cannot impersonate the app");
    dispatcher.stopAll();
}

} // namespace

int main() {
    try {
        testMemoryReadOnlyAndUnavailable();
        testPowerReadOnlyAndHotplugModel();
        testRegistryThreePassiveSubsystems();
        std::cout << "PASS memory/power passive subsystem cases\n";
        return 0;
    } catch (const std::exception& error) {
        std::cerr << "FAIL " << error.what() << '\n';
        return 1;
    }
}
