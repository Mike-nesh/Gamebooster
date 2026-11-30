#include "core/ISubsystem.hpp"
#include "core/NodeSafetyValidator.hpp"
#include "ipc/CommandDispatcher.hpp"
#include "ipc/SubsystemCommandPolicy.hpp"
#include "subsystems/14_kernel_daemon/KernelSubsystem.hpp"
#include "subsystems/15_modem_daemon/ModemSubsystem.hpp"

#include <cstdint>
#include <exception>
#include <iostream>
#include <memory>
#include <optional>
#include <stdexcept>
#include <string>
#include <string_view>
#include <vector>

namespace {

void require(bool condition, std::string_view message) {
    if (!condition) throw std::runtime_error(std::string(message));
}

gb::subsystems::KernelObservation kernelFixture() {
    gb::subsystems::KernelObservation sample;
    sample.release = "6.1.0-fixture";
    sample.schedAutogroup = false;
    sample.schedChildRunsFirst = true;
    sample.moduleLoadingDisabled = true;
    sample.moduleListReadable = false;
    sample.exposedModuleDirectories = 13;
    return sample;
}

gb::subsystems::ModemObservation modemFixture() {
    gb::subsystems::ModemObservation sample;
    sample.wwanClassNodes = 2;
    sample.rfkillNodesRead = 3;
    sample.rfkillWwanNodes = 1;
    return sample;
}

void testKernelMetadataOnly() {
    gb::core::NodeSafetyValidator validator;
    gb::core::HardwareTopologySnapshot topology;
    gb::subsystems::KernelSubsystem module(
        [] { return std::optional{kernelFixture()}; });
    require(module.id() == gb::core::SubsystemId::Kernel,
            "kernel subsystem ID remains 14");
    require(module.initialize(topology, validator) &&
            !module.initialize(topology, validator) &&
            module.start(), "kernel initializes once without loading modules");
    const auto report = module.diagnostics();
    require(report.supported && !report.writePermission &&
            report.summary.find("sched_autogroup=false") != std::string::npos &&
            report.summary.find("modules_disabled=true") != std::string::npos &&
            report.summary.find("sysfs_module_entries=13") !=
                std::string::npos,
            "kernel diagnostics do not assume module count means loaded");

    std::vector<std::uint8_t> response{9, 8};
    require(!module.handleCommand(200, {}, response) && response.empty(),
            "kernel rejects every control command");
    module.stop();
    require(module.diagnostics().state == gb::core::SubsystemState::Stopped &&
            !module.start(), "kernel stops with no rollback requirements");

    gb::subsystems::KernelSubsystem unknown(
        []() -> std::optional<gb::subsystems::KernelObservation> {
            return std::nullopt;
        });
    require(!unknown.initialize(topology, validator) &&
            !unknown.diagnostics().supported,
            "missing kernel metadata is unavailable");

    gb::subsystems::KernelSubsystem invalid([] {
        auto value = kernelFixture();
        value.exposedModuleDirectories = 5000;
        return std::optional{value};
    });
    require(!invalid.initialize(topology, validator),
            "impossible count outside inspection budget fails closed");
}

void testModemEvidenceOnly() {
    gb::core::NodeSafetyValidator validator;
    gb::core::HardwareTopologySnapshot topology;
    gb::subsystems::ModemSubsystem modem(
        [] { return std::optional{modemFixture()}; });
    require(modem.id() == gb::core::SubsystemId::Modem,
            "modem subsystem ID remains 15");
    require(modem.initialize(topology, validator) && modem.start(),
            "modem initializes only with real-pattern WWAN evidence");
    const auto report = modem.diagnostics();
    require(report.supported && !report.writePermission &&
            report.summary.find("wwan_class_nodes=2") != std::string::npos &&
            report.summary.find("wwan_rfkill_entries=1") !=
                std::string::npos &&
            report.summary.find("evidence=kernel_wwan_only") !=
                std::string::npos,
            "modem returns counts only, no SIM or mobile identifiers");
    std::vector<std::uint8_t> response{1};
    require(!modem.handleCommand(999, {}, response) && response.empty(),
            "modem refuses radio modifications");
    modem.stop();
    require(modem.diagnostics().state == gb::core::SubsystemState::Stopped,
            "modem stops without changing radio state");

    gb::subsystems::ModemSubsystem hidden(
        []() -> std::optional<gb::subsystems::ModemObservation> {
            return std::nullopt;
        });
    require(!hidden.initialize(topology, validator) &&
            !hidden.diagnostics().supported,
            "hidden modem does not imply cellular features unavailable");

    gb::subsystems::ModemSubsystem wifiOnly([] {
        gb::subsystems::ModemObservation value;
        value.rfkillNodesRead = 2;
        return std::optional{value};
    });
    require(!wifiOnly.initialize(topology, validator),
            "WLAN rfkill inventory is not modem evidence");

    gb::subsystems::ModemSubsystem inconsistent([] {
        auto value = modemFixture();
        value.rfkillWwanNodes = 4;
        return std::optional{value};
    });
    require(!inconsistent.initialize(topology, validator),
            "inconsistent WWAN rfkill counts rejected");
}

void testRegistryAndIpc() {
    gb::core::NodeSafetyValidator validator;
    gb::core::HardwareTopologySnapshot topology;
    gb::ipc::CommandDispatcher dispatcher;
    require(dispatcher.registerSubsystem(
                std::make_unique<gb::subsystems::KernelSubsystem>(
                    [] { return std::optional{kernelFixture()}; })),
            "kernel registration succeeds");
    require(dispatcher.registerSubsystem(
                std::make_unique<gb::subsystems::ModemSubsystem>(
                    [] { return std::optional{modemFixture()}; })),
            "modem registration succeeds");
    require(!dispatcher.registerSubsystem(
                std::make_unique<gb::subsystems::ModemSubsystem>()),
            "duplicate modem registration fails");
    require(dispatcher.registeredCount() == 2 &&
            dispatcher.initializeAll(topology, validator) == 2 &&
            dispatcher.startAll() == 2,
            "two passive modules register and initialize");
    for (const auto& info : dispatcher.diagnostics()) {
        require(info.supported && !info.writePermission,
                "no Kernel or Modem write capability");
    }

    gb::ipc::SubsystemCommandContext request;
    request.daemonPrivilege = gb::ipc::NativePrivilege::AdbShell;
    request.opcode = 1;
    request.registered = true;
    request.initialized = true;
    request.supported = true;
    for (const std::uint16_t id : {std::uint16_t{14}, std::uint16_t{15}}) {
        request.subsystemId = id;
        require(gb::ipc::SubsystemCommandPolicy::evaluate(request) ==
                    gb::ipc::SubsystemCommandStatus::Ok,
                "existing ADB policy allows only verified metadata");
        request.opcode = 2;
        require(gb::ipc::SubsystemCommandPolicy::evaluate(request) ==
                    gb::ipc::SubsystemCommandStatus::UnknownOperation,
                "ADB/Root cannot modify kernel or radio via this route");
        request.opcode = 1;

        gb::ipc::V2Packet packet;
        packet.subsystemId = id;
        packet.opcode = 1;
        require(!dispatcher.dispatchV2Packet(
                    packet, gb::ipc::PeerCredentials{112, 2000, 2000},
                    10778).has_value(),
                "untrusted socket peer cannot impersonate app");
    }
    dispatcher.stopAll();
}

} // namespace

int main() {
    try {
        testKernelMetadataOnly();
        testModemEvidenceOnly();
        testRegistryAndIpc();
        std::cout << "PASS passive Kernel and Modem observations\n";
        return 0;
    } catch (const std::exception& e) {
        std::cerr << "FAIL " << e.what() << '\n';
        return 1;
    }
}
