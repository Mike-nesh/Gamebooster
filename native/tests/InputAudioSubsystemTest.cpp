#include "core/ISubsystem.hpp"
#include "core/NodeSafetyValidator.hpp"
#include "ipc/CommandDispatcher.hpp"
#include "ipc/SubsystemCommandPolicy.hpp"
#include "subsystems/07_input_daemon/InputSubsystem.hpp"
#include "subsystems/10_audio_daemon/AudioSubsystem.hpp"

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

void require(bool condition, std::string_view message) {
    if (!condition) throw std::runtime_error(std::string(message));
}

gb::subsystems::InputObservation inputFixture() {
    gb::subsystems::InputObservation result;
    result.eventNodes = 8; // Synthetic input data only.
    result.readableCapabilityNodes = 6;
    result.nodesWithKeys = 5;
    result.nodesWithAbsoluteAxes = 3;
    result.nodesWithRelativeAxes = 2;
    return result;
}

gb::subsystems::AudioObservation audioFixture() {
    gb::subsystems::AudioObservation result;
    result.pcmEndpoints = 4;
    result.playbackEndpoints = 3;
    result.captureEndpoints = 2; // A PCM endpoint may provide both.
    result.fromProcAsound = true;
    return result;
}

void testInputMetadataOnly() {
    gb::core::NodeSafetyValidator validator;
    gb::core::HardwareTopologySnapshot topology;
    gb::subsystems::InputSubsystem module(
        [] { return std::optional{inputFixture()}; });
    require(module.id() == gb::core::SubsystemId::Input,
            "Input subsystem has ID 7");
    require(module.initialize(topology, validator) &&
            !module.initialize(topology, validator) && module.start(),
            "Input starts exactly once without opening event streams");
    const auto diagnostics = module.diagnostics();
    require(diagnostics.supported && !diagnostics.writePermission &&
            diagnostics.summary.find("readable_capability_nodes=6") !=
                std::string::npos, "Input only reports aggregate metadata");
    std::vector<std::uint8_t> reply{5};
    require(!module.handleCommand(42, {}, reply) && reply.empty(),
            "Input refuses injection or interception commands");
    module.stop();
    require(module.diagnostics().state == gb::core::SubsystemState::Stopped &&
            !module.start(), "stopped Input remains stopped");

    gb::subsystems::InputSubsystem missing(
        []() -> std::optional<gb::subsystems::InputObservation> {
            return std::nullopt;
        });
    require(!missing.initialize(topology, validator) &&
            !missing.diagnostics().supported,
            "unreadable event capabilities are unavailable");

    gb::subsystems::InputSubsystem invalid([] {
        auto result = inputFixture();
        result.nodesWithKeys = 7;
        return std::optional{result};
    });
    require(!invalid.initialize(topology, validator),
            "inconsistent input counts fail closed");
}

void testAudioMetadataOnly() {
    gb::core::NodeSafetyValidator validator;
    gb::core::HardwareTopologySnapshot topology;
    gb::subsystems::AudioSubsystem module(
        [] { return std::optional{audioFixture()}; });
    require(module.id() == gb::core::SubsystemId::Audio,
            "Audio subsystem has ID 10");
    require(module.initialize(topology, validator) && module.start(),
            "Audio enumerates capabilities without recording");
    const auto diagnostics = module.diagnostics();
    require(diagnostics.supported && !diagnostics.writePermission &&
            diagnostics.summary.find("pcm_endpoints=4") != std::string::npos &&
            diagnostics.summary.find("source=proc_asound") != std::string::npos,
            "Audio only reports source and counts");
    std::vector<std::uint8_t> reply{9};
    require(!module.handleCommand(999, {}, reply) && reply.empty(),
            "Audio rejects every stream control opcode");
    module.stop();
    require(module.diagnostics().state == gb::core::SubsystemState::Stopped,
            "Audio stops without mixer changes");

    gb::subsystems::AudioSubsystem missing(
        []() -> std::optional<gb::subsystems::AudioObservation> {
            return std::nullopt;
        });
    require(!missing.initialize(topology, validator) &&
            !missing.diagnostics().supported,
            "hidden PCM inventory does not imply no Android audio");

    gb::subsystems::AudioSubsystem inconsistent([] {
        auto result = audioFixture();
        result.playbackEndpoints = 5;
        return std::optional{result};
    });
    require(!inconsistent.initialize(topology, validator),
            "invalid PCM endpoint counts fail closed");
}

void testRegistrationAndIpcDenials() {
    gb::core::NodeSafetyValidator validator;
    gb::core::HardwareTopologySnapshot topology;
    gb::ipc::CommandDispatcher dispatcher;
    require(dispatcher.registerSubsystem(
                std::make_unique<gb::subsystems::InputSubsystem>(
                    [] { return std::optional{inputFixture()}; })),
            "Input registered");
    require(dispatcher.registerSubsystem(
                std::make_unique<gb::subsystems::AudioSubsystem>(
                    [] { return std::optional{audioFixture()}; })),
            "Audio registered");
    require(!dispatcher.registerSubsystem(
                std::make_unique<gb::subsystems::AudioSubsystem>()),
            "duplicate Audio registration rejected");
    require(dispatcher.registeredCount() == 2 &&
            dispatcher.initializeAll(topology, validator) == 2 &&
            dispatcher.startAll() == 2,
            "both passive subsystems initialize");
    for (const auto& item : dispatcher.diagnostics()) {
        require(item.supported && !item.writePermission,
                "neither Input nor Audio permits writing");
    }

    for (const std::uint16_t id : {std::uint16_t{7}, std::uint16_t{10}}) {
        gb::ipc::SubsystemCommandContext request;
        request.daemonPrivilege = gb::ipc::NativePrivilege::Root;
        request.subsystemId = id;
        request.opcode = 2; // Not the one permitted diagnostic opcode.
        request.registered = true;
        request.initialized = true;
        request.supported = true;
        require(gb::ipc::SubsystemCommandPolicy::evaluate(request) ==
                    gb::ipc::SubsystemCommandStatus::UnknownOperation,
                "Root cannot activate input/audio operations through IPC");
        gb::ipc::V2Packet packet;
        packet.subsystemId = id;
        packet.opcode = 1;
        require(!dispatcher.dispatchV2Packet(
                    packet, gb::ipc::PeerCredentials{91, 2000, 2000},
                    10555).has_value(),
                "foreign UID rejected before dispatcher");
    }
    dispatcher.stopAll();
}

} // namespace

int main() {
    try {
        testInputMetadataOnly();
        testAudioMetadataOnly();
        testRegistrationAndIpcDenials();
        std::cout << "PASS Input/Audio metadata-only tests\n";
        return 0;
    } catch (const std::exception& error) {
        std::cerr << "FAIL " << error.what() << '\n';
        return 1;
    }
}
