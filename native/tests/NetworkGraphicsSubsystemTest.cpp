#include "core/ISubsystem.hpp"
#include "core/NodeSafetyValidator.hpp"
#include "ipc/CommandDispatcher.hpp"
#include "ipc/SubsystemCommandPolicy.hpp"
#include "subsystems/08_gfx_daemon/GraphicsSubsystem.hpp"
#include "subsystems/09_net_daemon/NetworkSubsystem.hpp"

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

void check(bool condition, std::string_view label) {
    if (!condition) throw std::runtime_error(std::string(label));
}

gb::subsystems::NetworkObservation networkFixture() {
    gb::subsystems::NetworkObservation reading;
    // Numbers are only test fixtures, never assumed in production.
    reading.discoveredInterfaces = 5;
    reading.knownLinkStates = 3;
    reading.upInterfaces = 2;
    reading.wirelessInterfaces = 1;
    reading.readableCounterPairs = 2;
    return reading;
}

gb::subsystems::GraphicsObservation graphicsFixture() {
    gb::subsystems::GraphicsObservation reading;
    reading.discoveredGpuNodes = 2;
    reading.readableGpuNodes = 1;
    reading.readableCurrentFrequencies = 1;
    reading.readableMaximumFrequencies = 0;
    reading.firstCurrentFrequencyRaw = 650000000;
    return reading;
}

void testNetworkFailClosed() {
    gb::core::NodeSafetyValidator validator;
    gb::core::HardwareTopologySnapshot topology;
    gb::subsystems::NetworkSubsystem network([] {
        return std::optional{networkFixture()};
    });
    check(network.id() == gb::core::SubsystemId::Network,
          "Network has stable subsystem ID 9");
    check(network.initialize(topology, validator) &&
          !network.initialize(topology, validator) &&
          network.start(), "Network initializes exactly once");
    const auto diag = network.diagnostics();
    check(diag.supported && !diag.writePermission &&
          diag.summary.find("interfaces=5") != std::string::npos &&
          diag.summary.find("link_states_known=3") != std::string::npos,
          "Network exposes read-only interface counts");

    std::vector<std::uint8_t> reply{1};
    check(!network.handleCommand(44, std::span<const std::uint8_t>{},
                                 reply) && reply.empty(),
          "Network denies every control opcode");
    network.stop();
    check(network.diagnostics().state == gb::core::SubsystemState::Stopped &&
          !network.start(), "Network stops without modifying network state");

    gb::subsystems::NetworkSubsystem missing(
        []() -> std::optional<gb::subsystems::NetworkObservation> {
            return std::nullopt;
        });
    check(!missing.initialize(topology, validator) &&
          !missing.diagnostics().supported,
          "no network data is not interpreted as online");

    gb::subsystems::NetworkSubsystem invalid([] {
        auto reading = networkFixture();
        reading.upInterfaces = 4;
        return std::optional{reading};
    });
    check(!invalid.initialize(topology, validator),
          "impossible interface count combinations are rejected");
}

void testGraphicsFailClosed() {
    gb::core::NodeSafetyValidator validator;
    gb::core::HardwareTopologySnapshot topology;
    gb::subsystems::GraphicsSubsystem graphics([] {
        return std::optional{graphicsFixture()};
    });
    check(graphics.id() == gb::core::SubsystemId::Graphics,
          "Graphics has stable subsystem ID 8");
    check(graphics.initialize(topology, validator) &&
          graphics.start(), "Graphics supports injected passive reading");
    const auto diag = graphics.diagnostics();
    check(diag.supported && !diag.writePermission &&
          diag.summary.find("gpu_nodes_readable=1") != std::string::npos &&
          diag.summary.find("raw_units=driver_defined") != std::string::npos,
          "GPU frequency units are not guessed");

    std::vector<std::uint8_t> reply{1};
    check(!graphics.handleCommand(2, std::span<const std::uint8_t>{},
                                  reply) && reply.empty(),
          "Graphics never changes frame rates or GPU clocks");
    graphics.stop();
    check(graphics.diagnostics().state ==
              gb::core::SubsystemState::Stopped,
          "Graphics stops without kernel writes");

    gb::subsystems::GraphicsSubsystem noGpu(
        []() -> std::optional<gb::subsystems::GraphicsObservation> {
            return std::nullopt;
        });
    check(!noGpu.initialize(topology, validator) &&
          !noGpu.diagnostics().supported,
          "unreadable GPU stays unsupported");

    gb::subsystems::GraphicsSubsystem invalid([] {
        auto reading = graphicsFixture();
        reading.readableGpuNodes = 3;
        return std::optional{reading};
    });
    check(!invalid.initialize(topology, validator),
          "contradictory GPU observations rejected");
}

void testRegistryAndIpc() {
    gb::core::NodeSafetyValidator validator;
    gb::core::HardwareTopologySnapshot topology;
    gb::ipc::CommandDispatcher dispatcher;
    check(dispatcher.registerSubsystem(
              std::make_unique<gb::subsystems::GraphicsSubsystem>(
                  [] { return std::optional{graphicsFixture()}; })),
          "Graphics registration permitted");
    check(dispatcher.registerSubsystem(
              std::make_unique<gb::subsystems::NetworkSubsystem>(
                  [] { return std::optional{networkFixture()}; })),
          "Network registration permitted");
    check(!dispatcher.registerSubsystem(
              std::make_unique<gb::subsystems::NetworkSubsystem>()),
          "duplicate Network registration rejected");
    check(dispatcher.registeredCount() == 2 &&
          dispatcher.initializeAll(topology, validator) == 2 &&
          dispatcher.startAll() == 2,
          "two read-only test modules initialize and start");
    for (const auto& diagnostic : dispatcher.diagnostics())
        check(diagnostic.supported && !diagnostic.writePermission,
              "only passive diagnostics exposed");

    gb::ipc::SubsystemCommandContext request;
    request.daemonPrivilege = gb::ipc::NativePrivilege::Root;
    request.subsystemId = static_cast<std::uint16_t>(
        gb::core::SubsystemId::Graphics);
    request.opcode = 999;
    request.registered = true;
    request.initialized = true;
    request.supported = true;
    check(gb::ipc::SubsystemCommandPolicy::evaluate(request) ==
              gb::ipc::SubsystemCommandStatus::UnknownOperation,
          "even ROOT cannot mutate GPU through IPC");

    gb::ipc::V2Packet packet;
    packet.subsystemId = static_cast<std::uint16_t>(
        gb::core::SubsystemId::Network);
    packet.opcode = 1;
    check(!dispatcher.dispatchV2Packet(
              packet, gb::ipc::PeerCredentials{78, 2000, 2000},
              10333).has_value(),
          "shell peer cannot impersonate application client UID");
    dispatcher.stopAll();
}

} // namespace

int main() {
    try {
        testNetworkFailClosed();
        testGraphicsFailClosed();
        testRegistryAndIpc();
        std::cout << "PASS passive Network and Graphics tests\n";
        return 0;
    } catch (const std::exception& failure) {
        std::cerr << "FAIL " << failure.what() << '\n';
        return 1;
    }
}
