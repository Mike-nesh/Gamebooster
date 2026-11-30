#include "core/ISubsystem.hpp"
#include "core/NodeSafetyValidator.hpp"
#include "ipc/CommandDispatcher.hpp"
#include "ipc/SubsystemCommandPolicy.hpp"
#include "subsystems/06_freezer_daemon/FreezerSubsystem.hpp"
#include "subsystems/13_stealth_daemon/IsolationSubsystem.hpp"
#include "subsystems/16_tee_daemon/TeeSubsystem.hpp"
#include "subsystems/17_hypervisor_daemon/HypervisorSubsystem.hpp"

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

void require(bool ok, std::string_view description) {
    if (!ok) throw std::runtime_error(std::string(description));
}

gb::subsystems::FreezerInventory freezerFixture() {
    gb::subsystems::FreezerInventory data;
    data.v2ControllersReadable = true;
    data.v2RootFreezeReadable = false;
    data.selfCgroupReadable = true;
    return data;
}

gb::subsystems::IsolationInventory isolationFixture() {
    gb::subsystems::IsolationInventory data;
    data.selfMountNamespaceVisible = true;
    data.selfPidNamespaceVisible = true;
    data.selfUidMappingReadable = false;
    return data;
}

gb::subsystems::TeeInventory teeFixture() {
    gb::subsystems::TeeInventory data;
    data.genericCharNodes = 1;
    data.qseecomCharNodes = 0;
    data.readPermissionHints = 1;
    return data;
}

gb::subsystems::HypervisorInventory hypervisorFixture() {
    gb::subsystems::HypervisorInventory data;
    data.kvmCharNodePresent = true;
    data.osReadPermissionHint = false;
    return data;
}

void testFreezerPassiveInventory() {
    gb::core::NodeSafetyValidator validator;
    gb::core::HardwareTopologySnapshot topology;
    gb::subsystems::FreezerSubsystem module(
        [] { return std::optional{freezerFixture()}; });
    require(module.id() == gb::core::SubsystemId::Freezer,
            "Freezer uses ID 6");
    require(module.initialize(topology, validator) &&
            !module.initialize(topology, validator) &&
            module.start(), "Freezer inventory initializes once");
    const auto info = module.diagnostics();
    require(info.supported && !info.writePermission &&
            info.summary.find("operation_authorized=false") !=
                std::string::npos,
            "cgroup inventory cannot authorize freeze/thaw");
    std::vector<std::uint8_t> response{1};
    require(!module.handleCommand(99, {}, response) && response.empty(),
            "Freezer rejects commands even when root would be available");
    module.stop();
    require(!module.start(), "Freezer remains stopped");

    gb::subsystems::FreezerSubsystem unknown(
        []() -> std::optional<gb::subsystems::FreezerInventory> {
            auto onlySelfCgroup = freezerFixture();
            onlySelfCgroup.v2ControllersReadable = false;
            onlySelfCgroup.v2RootFreezeReadable = false;
            onlySelfCgroup.v1FreezerMountVisible = false;
            return onlySelfCgroup;
        });
    require(!unknown.initialize(topology, validator) &&
            !unknown.diagnostics().supported,
            "self membership is not evidence freezer exists");
}

void testIsolationDoesNotClone() {
    gb::core::NodeSafetyValidator validator;
    gb::core::HardwareTopologySnapshot topology;
    gb::subsystems::IsolationSubsystem module(
        [] { return std::optional{isolationFixture()}; });
    require(module.id() == gb::core::SubsystemId::Isolation,
            "Isolation uses ID 13");
    require(module.initialize(topology, validator) && module.start(),
            "Self namespace inventory initializes");
    const auto info = module.diagnostics();
    require(info.supported && !info.writePermission &&
            info.summary.find("namespace_creation_verified=false") !=
                std::string::npos,
            "visibility of namespace does not imply ability to create one");
    std::vector<std::uint8_t> response{2};
    require(!module.handleCommand(100, {}, response) && response.empty(),
            "Isolation rejects mutation/opsec commands");
    module.stop();

    gb::subsystems::IsolationSubsystem noSelfNamespace(
        []() -> std::optional<gb::subsystems::IsolationInventory> {
            gb::subsystems::IsolationInventory sample;
            sample.selfUidMappingReadable = true;
            return sample;
        });
    require(!noSelfNamespace.initialize(topology, validator) &&
            !noSelfNamespace.diagnostics().supported,
            "UID map alone is not proof of namespace visibility");
}

void testTeeInventoryIsNotVerification() {
    gb::core::NodeSafetyValidator validator;
    gb::core::HardwareTopologySnapshot topology;
    gb::subsystems::TeeSubsystem module(
        [](const gb::core::HardwareTopologySnapshot&) {
            return std::optional{teeFixture()};
        });
    require(module.id() == gb::core::SubsystemId::TrustedExecution,
            "TEE uses ID 16");
    require(module.initialize(topology, validator) && module.start(),
            "TEE inventory initializes without device ioctls");
    const auto status = module.diagnostics();
    require(status.supported && !status.writePermission &&
            status.summary.find("tee_ioctl_verified=false") !=
                std::string::npos &&
            status.summary.find("secure_operations_authorized=false") !=
                std::string::npos,
            "device node presence does not authorize secure operations");
    std::vector<std::uint8_t> response{3};
    require(!module.handleCommand(123, {}, response) && response.empty(),
            "TEE rejects all operations");
    module.stop();

    gb::subsystems::TeeSubsystem noTee;
    require(!noTee.initialize(topology, validator) &&
            !noTee.diagnostics().supported,
            "no TEE char devices produces unavailable inventory");

    gb::subsystems::TeeSubsystem invalid(
        [](const gb::core::HardwareTopologySnapshot&) {
            auto sample = teeFixture();
            sample.readPermissionHints = 2;
            return std::optional{sample};
        });
    require(!invalid.initialize(topology, validator),
            "TEE permission hints must not exceed discovered nodes");
}

void testKvmInventoryIsNotHypervisorControl() {
    gb::core::NodeSafetyValidator validator;
    gb::core::HardwareTopologySnapshot topology;
    gb::subsystems::HypervisorSubsystem module(
        [](const gb::core::HardwareTopologySnapshot&) {
            return std::optional{hypervisorFixture()};
        });
    require(module.id() == gb::core::SubsystemId::Hypervisor,
            "Hypervisor uses ID 17");
    require(module.initialize(topology, validator) && module.start(),
            "KVM inventory initializes without opening the device");
    const auto status = module.diagnostics();
    require(status.supported && !status.writePermission &&
            status.summary.find("kvm_api_verified=false") !=
                std::string::npos &&
            status.summary.find("vm_creation_authorized=false") !=
                std::string::npos,
            "presence of KVM does not prove virtual machine capability");
    std::vector<std::uint8_t> response{4};
    require(!module.handleCommand(200, {}, response) && response.empty(),
            "Hypervisor refuses virtual machine creation");
    module.stop();

    gb::subsystems::HypervisorSubsystem noDevice;
    require(!noDevice.initialize(topology, validator) &&
            !noDevice.diagnostics().supported,
            "no KVM char node stays unavailable");
}

void testPrivilegePolicyAndRegistry() {
    gb::core::NodeSafetyValidator validator;
    gb::core::HardwareTopologySnapshot topology;
    gb::ipc::CommandDispatcher dispatcher;
    require(dispatcher.registerSubsystem(
                std::make_unique<gb::subsystems::FreezerSubsystem>(
                    [] { return std::optional{freezerFixture()}; })),
            "Freezer inventory registered");
    require(dispatcher.registerSubsystem(
                std::make_unique<gb::subsystems::IsolationSubsystem>(
                    [] { return std::optional{isolationFixture()}; })),
            "Isolation inventory registered");
    require(dispatcher.registerSubsystem(
                std::make_unique<gb::subsystems::TeeSubsystem>(
                    [](const gb::core::HardwareTopologySnapshot&) {
                        return std::optional{teeFixture()};
                    })),
            "TEE inventory registered");
    require(dispatcher.registerSubsystem(
                std::make_unique<gb::subsystems::HypervisorSubsystem>(
                    [](const gb::core::HardwareTopologySnapshot&) {
                        return std::optional{hypervisorFixture()};
                    })),
            "Hypervisor inventory registered");

    require(dispatcher.registeredCount() == 4 &&
            dispatcher.initializeAll(topology, validator) == 4 &&
            dispatcher.startAll() == 4,
            "all four test inventories can be initialized");
    for (const auto& report : dispatcher.diagnostics()) {
        require(report.supported && !report.writePermission,
                "metadata inventory never has write permission");
    }
    for (const std::uint16_t id : {
            std::uint16_t{6}, std::uint16_t{13},
            std::uint16_t{16}, std::uint16_t{17}}) {
        gb::ipc::SubsystemCommandContext input;
        input.subsystemId = id;
        input.opcode = 1;
        input.registered = true;
        input.initialized = true;
        input.supported = true;
        input.daemonPrivilege = gb::ipc::NativePrivilege::AdbShell;
        require(gb::ipc::SubsystemCommandPolicy::evaluate(input) ==
                    gb::ipc::SubsystemCommandStatus::InsufficientPrivilege,
                "shell cannot inspect sensitive subsystem inventories");

        input.daemonPrivilege = gb::ipc::NativePrivilege::Root;
        require(gb::ipc::SubsystemCommandPolicy::evaluate(input) ==
                    gb::ipc::SubsystemCommandStatus::Ok,
                "authenticated root may inspect metadata only");
        input.opcode = 2;
        require(gb::ipc::SubsystemCommandPolicy::evaluate(input) ==
                    gb::ipc::SubsystemCommandStatus::UnknownOperation,
                "even root cannot invoke a mutating subsystem opcode");

        gb::ipc::V2Packet packet;
        packet.subsystemId = id;
        packet.opcode = 1;
        require(!dispatcher.dispatchV2Packet(
                    packet, gb::ipc::PeerCredentials{98, 2000, 2000},
                    10234).has_value(),
                "foreign socket UID rejected before any diagnostic");
    }
    dispatcher.stopAll();
}

} // namespace

int main() {
    try {
        testFreezerPassiveInventory();
        testIsolationDoesNotClone();
        testTeeInventoryIsNotVerification();
        testKvmInventoryIsNotHypervisorControl();
        testPrivilegePolicyAndRegistry();
        std::cout << "PASS security-sensitive inventories\n";
        return 0;
    } catch (const std::exception& error) {
        std::cerr << "FAIL " << error.what() << '\n';
        return 1;
    }
}
