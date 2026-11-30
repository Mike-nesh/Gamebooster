#include "core/ISubsystem.hpp"
#include "core/NodeSafetyValidator.hpp"
#include "ipc/CommandDispatcher.hpp"
#include "ipc/SubsystemCommandPolicy.hpp"
#include "subsystems/01_cpu_daemon/CpuSubsystem.hpp"
#include "subsystems/05_vmem_daemon/VirtualMemorySubsystem.hpp"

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

void require(bool condition, std::string_view reason) {
    if (!condition) throw std::runtime_error(std::string(reason));
}

gb::subsystems::CpuObservation cpuFixture() {
    gb::subsystems::CpuObservation data;
    data.onlineCount = 8;
    data.discoveredPolicies = 3;
    data.readablePolicies = 2;
    data.highestCurrentKhz = 2200000;
    data.highestHardwareMaxKhz = 3100000;
    return data;
}

gb::subsystems::VirtualMemoryObservation zramFixture() {
    gb::subsystems::VirtualMemoryObservation data;
    data.detectedZramDevices = 2;
    data.readableZramDevices = 2;
    data.configuredZramDevices = 1;
    data.configuredZramBytes = 3ULL * 1024 * 1024 * 1024;
    data.activeSwapEntries = 2;
    data.activeZramSwapEntries = 1;
    return data;
}

void testCpuPassive() {
    gb::core::NodeSafetyValidator validator;
    gb::core::HardwareTopologySnapshot topology;
    gb::subsystems::CpuSubsystem cpu([] {
        return std::optional{cpuFixture()};
    });
    require(cpu.id() == gb::core::SubsystemId::Cpu,
            "CPU subsystem has ID 1");
    require(cpu.initialize(topology, validator) &&
            !cpu.initialize(topology, validator) && cpu.start(),
            "CPU initializes once and starts without changing affinity");

    const auto diagnostics = cpu.diagnostics();
    require(diagnostics.supported && !diagnostics.writePermission &&
            diagnostics.summary.find("online_cpus=8") != std::string::npos &&
            diagnostics.summary.find("readable_policies=2") != std::string::npos,
            "CPU reports capabilities without implying unknown values");
    std::vector<std::uint8_t> reply{0x41};
    require(!cpu.handleCommand(100, std::span<const std::uint8_t>{}, reply) &&
            reply.empty(), "CPU denies all control opcodes");
    cpu.stop();
    require(cpu.diagnostics().state == gb::core::SubsystemState::Stopped,
            "CPU stop requires no rollback");

    gb::subsystems::CpuSubsystem missing(
        []() -> std::optional<gb::subsystems::CpuObservation> {
            return std::nullopt;
        });
    require(!missing.initialize(topology, validator) &&
            !missing.start() && !missing.diagnostics().supported,
            "unknown CPU topology is not invented");

    topology.cpuCount = 4;
    gb::subsystems::CpuSubsystem snapshotOnly(
        []() -> std::optional<gb::subsystems::CpuObservation> {
            return std::nullopt;
        });
    require(snapshotOnly.initialize(topology, validator) &&
            snapshotOnly.diagnostics().summary.find("live=unavailable") !=
                std::string::npos,
            "initial CPU count does not claim live frequency");

    gb::subsystems::CpuSubsystem inconsistent(
        []() -> std::optional<gb::subsystems::CpuObservation> {
            auto bad = cpuFixture();
            bad.readablePolicies = 4;
            return bad;
        });
    require(!inconsistent.initialize({}, validator),
            "invalid CPU policy counters fail closed");
}

void testVirtualMemoryPassive() {
    gb::core::NodeSafetyValidator validator;
    gb::core::HardwareTopologySnapshot topology;
    gb::subsystems::VirtualMemorySubsystem vmem([] {
        return std::optional{zramFixture()};
    });
    require(vmem.id() == gb::core::SubsystemId::VirtualMemory,
            "VMem subsystem has ID 5");
    require(vmem.initialize(topology, validator) &&
            vmem.start(), "VMem starts without modifying ZRAM or swap");

    const auto status = vmem.diagnostics();
    require(status.supported && !status.writePermission &&
            status.summary.find("zram_detected=2") != std::string::npos &&
            status.summary.find("active_zram_entries=1") != std::string::npos,
            "VMem uses observed counts, not fixed zram0");
    std::vector<std::uint8_t> reply{0x21};
    require(!vmem.handleCommand(2, std::span<const std::uint8_t>{},
                                reply) && reply.empty(),
            "VMem does not resize, reset or alter swap");
    vmem.stop();
    require(vmem.diagnostics().state == gb::core::SubsystemState::Stopped,
            "VMem stops without persistent mutations");

    gb::subsystems::VirtualMemorySubsystem inaccessible(
        []() -> std::optional<gb::subsystems::VirtualMemoryObservation> {
            return std::nullopt;
        });
    require(!inaccessible.initialize(topology, validator) &&
            !inaccessible.start() && !inaccessible.diagnostics().supported,
            "missing ZRAM/Swap capabilities fail closed");

    gb::subsystems::VirtualMemorySubsystem inconsistent(
        []() -> std::optional<gb::subsystems::VirtualMemoryObservation> {
            auto data = zramFixture();
            data.activeZramSwapEntries = 3;
            return data;
        });
    require(!inconsistent.initialize(topology, validator),
            "invalid swap counters rejected");
}

void testRegistryAndAuthorization() {
    gb::core::NodeSafetyValidator validator;
    gb::core::HardwareTopologySnapshot topology;
    gb::ipc::CommandDispatcher dispatcher;
    require(dispatcher.registerSubsystem(
                std::make_unique<gb::subsystems::CpuSubsystem>(
                    [] { return std::optional{cpuFixture()}; })),
            "CPU registration succeeds");
    require(dispatcher.registerSubsystem(
                std::make_unique<gb::subsystems::VirtualMemorySubsystem>(
                    [] { return std::optional{zramFixture()}; })),
            "VMem registration succeeds");
    require(!dispatcher.registerSubsystem(
                std::make_unique<gb::subsystems::CpuSubsystem>()),
            "duplicate CPU is rejected");
    require(dispatcher.registeredCount() == 2 &&
            dispatcher.initializeAll(topology, validator) == 2 &&
            dispatcher.startAll() == 2,
            "both registered passive components initialize");
    for (const auto& status : dispatcher.diagnostics()) {
        require(status.supported && !status.writePermission,
                "all new subsystems are read-only");
    }

    gb::ipc::SubsystemCommandContext request;
    request.daemonPrivilege = gb::ipc::NativePrivilege::Root;
    request.subsystemId = static_cast<std::uint16_t>(
        gb::core::SubsystemId::VirtualMemory);
    request.opcode = 9;
    request.registered = true;
    request.initialized = true;
    request.supported = true;
    require(gb::ipc::SubsystemCommandPolicy::evaluate(request) ==
                gb::ipc::SubsystemCommandStatus::UnknownOperation,
            "ROOT cannot invoke VM mutation through IPC");

    gb::ipc::V2Packet packet;
    packet.subsystemId = static_cast<std::uint16_t>(
        gb::core::SubsystemId::Cpu);
    packet.opcode = 1;
    require(!dispatcher.dispatchV2Packet(
                packet, gb::ipc::PeerCredentials{42, 2000, 2000},
                10567).has_value(), "untrusted shell peer gets no result");
    dispatcher.stopAll();
}

} // namespace

int main() {
    try {
        testCpuPassive();
        testVirtualMemoryPassive();
        testRegistryAndAuthorization();
        std::cout << "PASS passive CPU and VirtualMemory cases\n";
        return 0;
    } catch (const std::exception& failure) {
        std::cerr << "FAIL " << failure.what() << '\n';
        return 1;
    }
}
