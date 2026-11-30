#include "core/ISubsystem.hpp"
#include "core/NodeSafetyValidator.hpp"
#include "ipc/CommandDispatcher.hpp"
#include "ipc/SubsystemCommandPolicy.hpp"
#include "subsystems/02_io_daemon/IoSubsystem.hpp"
#include "subsystems/12_ai_daemon/AdaptiveSubsystem.hpp"
#include "subsystems/12_ai_daemon/domain/ThermalPredictor.hpp"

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

void require(bool ok, std::string_view message) {
    if (!ok) throw std::runtime_error(std::string(message));
}

gb::subsystems::IoObservation ioFixture() {
    gb::subsystems::IoObservation result;
    result.discoveredBlockNodes = 8; // Synthetic, never a device assumption.
    result.readableQueueNodes = 5;
    result.readableSchedulers = 4;
    result.readableReadAhead = 3;
    result.readableRotational = 5;
    return result;
}

gb::subsystems::AdaptiveThermalReading thermalFixture() {
    return gb::subsystems::AdaptiveThermalReading{
        "thermal_zone_example", 39.25}; // Synthetic; not a real sensor.
}

void testIoSafe() {
    gb::core::NodeSafetyValidator validator;
    gb::core::HardwareTopologySnapshot topology;
    gb::subsystems::IoSubsystem io(
        [] { return std::optional{ioFixture()}; });
    require(io.id() == gb::core::SubsystemId::Io,
            "I/O uses subsystem ID 2");
    require(io.initialize(topology, validator) &&
            !io.initialize(topology, validator) && io.start(),
            "I/O initializes once and starts in read-only mode");
    const auto diagnostics = io.diagnostics();
    require(diagnostics.supported && !diagnostics.writePermission &&
            diagnostics.summary.find("block_nodes=8") != std::string::npos &&
            diagnostics.summary.find("schedulers_visible=4") !=
                std::string::npos,
            "I/O returns aggregate queue metadata only");
    std::vector<std::uint8_t> response{7};
    require(!io.handleCommand(111, {}, response) && response.empty(),
            "I/O refuses scheduler and queue mutation opcodes");
    io.stop();
    require(io.diagnostics().state == gb::core::SubsystemState::Stopped &&
            !io.start(), "I/O remains stopped");

    gb::subsystems::IoSubsystem missing(
        []() -> std::optional<gb::subsystems::IoObservation> {
            return std::nullopt;
        });
    require(!missing.initialize(topology, validator) &&
            !missing.diagnostics().supported,
            "I/O with hidden queues fails closed");

    gb::subsystems::IoSubsystem invalid([] {
        auto reading = ioFixture();
        reading.readableSchedulers = 6;
        return std::optional{reading};
    });
    require(!invalid.initialize(topology, validator),
            "inconsistent I/O counters fail closed");
}

void testAdaptiveSafe() {
    gb::core::NodeSafetyValidator validator;
    gb::core::HardwareTopologySnapshot topology;
    gb::subsystems::AdaptiveSubsystem adaptive(
        [] { return std::optional{thermalFixture()}; });
    require(adaptive.id() == gb::core::SubsystemId::Adaptive,
            "Adaptive uses subsystem ID 12");
    require(adaptive.initialize(topology, validator) &&
            adaptive.start(), "Adaptive starts without NNAPI or boosting");
    const auto diagnostics = adaptive.diagnostics();
    require(diagnostics.supported && !diagnostics.writePermission &&
            diagnostics.summary.find("current_C=39.250000") !=
                std::string::npos &&
            diagnostics.summary.find("projection=insufficient_history") !=
                std::string::npos,
            "Adaptive does not invent a forecast from a single sample");
    std::vector<std::uint8_t> response{8};
    require(!adaptive.handleCommand(200, {}, response) &&
            response.empty(), "Adaptive rejects active tuning commands");
    adaptive.stop();
    require(adaptive.diagnostics().state == gb::core::SubsystemState::Stopped,
            "Adaptive stops without altering device state");

    gb::subsystems::AdaptiveSubsystem absent(
        []() -> std::optional<gb::subsystems::AdaptiveThermalReading> {
            return std::nullopt;
        });
    require(!absent.initialize(topology, validator) &&
            !absent.diagnostics().supported,
            "inaccessible thermal sensor cannot be invented");

    gb::subsystems::AdaptiveSubsystem impossible([] {
        auto sample = thermalFixture();
        sample.celsius = 999.0;
        return std::optional{sample};
    });
    require(!impossible.initialize(topology, validator),
            "implausible temperature is rejected");
}

void testPureThermalProjection() {
    gamebooster::native::ThermalPredictor predictor;
    const std::vector<double> rising{36.0, 36.4, 36.8, 37.2};
    const auto projected = predictor.predict(
        std::span<const double>(rising.data(), rising.size()), 10.0, 10.0);
    require(projected.has_value() &&
            projected->trend == gamebooster::native::ThermalTrend::Heating &&
            projected->nextCelsius >= rising.back() &&
            projected->nextCelsius <= 130.0,
            "pure trend calculation is bounded and read-only");
    const std::vector<double> tooShort{37.0, 37.1};
    require(!predictor.predict(
                std::span<const double>(tooShort.data(), tooShort.size())),
            "less than three samples never produces a thermal projection");
}

void testRegistrationAndIpcPolicy() {
    gb::core::NodeSafetyValidator validator;
    gb::core::HardwareTopologySnapshot topology;
    gb::ipc::CommandDispatcher dispatcher;
    require(dispatcher.registerSubsystem(
                std::make_unique<gb::subsystems::IoSubsystem>(
                    [] { return std::optional{ioFixture()}; })),
            "register I/O");
    require(dispatcher.registerSubsystem(
                std::make_unique<gb::subsystems::AdaptiveSubsystem>(
                    [] { return std::optional{thermalFixture()}; })),
            "register Adaptive");
    require(!dispatcher.registerSubsystem(
                std::make_unique<gb::subsystems::IoSubsystem>()),
            "reject duplicate I/O");
    require(dispatcher.registeredCount() == 2 &&
            dispatcher.initializeAll(topology, validator) == 2 &&
            dispatcher.startAll() == 2,
            "both passive subsystems initialize");
    for (const auto& status : dispatcher.diagnostics())
        require(status.supported && !status.writePermission,
                "neither subsystems grants write permission");

    gb::ipc::SubsystemCommandContext context;
    context.daemonPrivilege = gb::ipc::NativePrivilege::Root;
    context.subsystemId = 2;
    context.opcode = 2; // Reserved/invalid operation.
    context.registered = true;
    context.initialized = true;
    context.supported = true;
    require(gb::ipc::SubsystemCommandPolicy::evaluate(context) ==
                gb::ipc::SubsystemCommandStatus::UnknownOperation,
            "ROOT still cannot write I/O values");
    context.opcode = 1;
    context.daemonPrivilege = gb::ipc::NativePrivilege::AdbShell;
    require(gb::ipc::SubsystemCommandPolicy::evaluate(context) ==
                gb::ipc::SubsystemCommandStatus::InsufficientPrivilege,
            "I/O diagnostics remain root-restricted by existing policy");
    context.subsystemId = 12;
    require(gb::ipc::SubsystemCommandPolicy::evaluate(context) ==
                gb::ipc::SubsystemCommandStatus::Ok,
            "Adaptive diagnostics are permitted for verified shell daemon");

    gb::ipc::V2Packet request;
    request.subsystemId = 12;
    request.opcode = 1;
    require(!dispatcher.dispatchV2Packet(
                request, gb::ipc::PeerCredentials{91, 2000, 2000},
                10644).has_value(),
            "untrusted shell peer cannot impersonate application");
    dispatcher.stopAll();
}

} // namespace

int main() {
    try {
        testIoSafe();
        testAdaptiveSafe();
        testPureThermalProjection();
        testRegistrationAndIpcPolicy();
        std::cout << "PASS passive I/O and Adaptive cases\n";
        return 0;
    } catch (const std::exception& e) {
        std::cerr << "FAIL " << e.what() << '\n';
        return 1;
    }
}
