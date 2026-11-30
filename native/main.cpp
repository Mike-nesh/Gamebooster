#include "core/HardwareTopologyProbe.hpp"
#include "core/NativeLogger.hpp"
#include "core/NodeSafetyValidator.hpp"
#include "core/ThreadPoolManager.hpp"
#include "ipc/CommandDispatcher.hpp"
#include "ipc/LocalSocketServer.hpp"
#include "subsystems/01_cpu_daemon/CpuSubsystem.hpp"
#include "subsystems/02_io_daemon/IoSubsystem.hpp"
#include "subsystems/03_power_daemon/PowerSubsystem.hpp"
#include "subsystems/04_mem_daemon/MemorySubsystem.hpp"
#include "subsystems/05_vmem_daemon/VirtualMemorySubsystem.hpp"
#include "subsystems/06_freezer_daemon/FreezerSubsystem.hpp"
#include "subsystems/07_input_daemon/InputSubsystem.hpp"
#include "subsystems/08_gfx_daemon/GraphicsSubsystem.hpp"
#include "subsystems/09_net_daemon/NetworkSubsystem.hpp"
#include "subsystems/10_audio_daemon/AudioSubsystem.hpp"
#include "subsystems/11_telemetry_daemon/TelemetrySubsystem.hpp"
#include "subsystems/12_ai_daemon/AdaptiveSubsystem.hpp"
#include "subsystems/13_stealth_daemon/IsolationSubsystem.hpp"
#include "subsystems/14_kernel_daemon/KernelSubsystem.hpp"
#include "subsystems/15_modem_daemon/ModemSubsystem.hpp"
#include "subsystems/16_tee_daemon/TeeSubsystem.hpp"
#include "subsystems/17_hypervisor_daemon/HypervisorSubsystem.hpp"
#include <atomic>
#include <cstddef>
#include <cerrno>
#include <csignal>
#include <cstdint>
#include <cstdlib>
#include <cstring>
#include <limits>
#include <memory>
#include <string>
#include <thread>
#include <unistd.h>

namespace {
std::atomic<bool> shutdownRequested{false};

extern "C" void handleShutdownSignal(int) {
    shutdownRequested.store(true, std::memory_order_relaxed);
}
}

int main(int argc, char** argv) {
    static_assert(std::atomic<bool>::is_always_lock_free);
    if (argc != 3 || std::strcmp(argv[1], "--client-uid") != 0) return 2;
    if (::geteuid() != 0 && ::geteuid() != 2000) return 3;

    errno = 0;
    char* end = nullptr;
    const unsigned long long input = std::strtoull(argv[2], &end, 10);
    if (errno != 0 || end == argv[2] || *end != '\0' ||
        input < 10000ULL || input > std::numeric_limits<std::uint32_t>::max())
        return 4;

    struct sigaction action {};
    action.sa_handler = handleShutdownSignal;
    ::sigemptyset(&action.sa_mask);
    if (::sigaction(SIGTERM, &action, nullptr) != 0 ||
        ::sigaction(SIGINT, &action, nullptr) != 0) return 5;

    gb::core::HardwareTopologyProbe probe;
    const gb::core::HardwareTopologySnapshot topology = probe.probe();
    gb::core::NodeSafetyValidator nodeValidator;
    gb::ipc::CommandDispatcher dispatcher;

    // All 17 IDs are registered as passive inventory/diagnostics ONLY.
    // Freezer, Isolation, TEE and Hypervisor do not invoke their active
    // drivers. Registration is NOT permission to mutate hardware or proof
    // that privileged operations are supported; every write opcode is denied.
    if (!dispatcher.registerSubsystem(
            std::make_unique<gb::subsystems::CpuSubsystem>()) ||
        !dispatcher.registerSubsystem(
            std::make_unique<gb::subsystems::IoSubsystem>()) ||
        !dispatcher.registerSubsystem(
            std::make_unique<gb::subsystems::PowerSubsystem>()) ||
        !dispatcher.registerSubsystem(
            std::make_unique<gb::subsystems::MemorySubsystem>()) ||
        !dispatcher.registerSubsystem(
            std::make_unique<gb::subsystems::VirtualMemorySubsystem>()) ||
        !dispatcher.registerSubsystem(
            std::make_unique<gb::subsystems::FreezerSubsystem>()) ||
        !dispatcher.registerSubsystem(
            std::make_unique<gb::subsystems::InputSubsystem>()) ||
        !dispatcher.registerSubsystem(
            std::make_unique<gb::subsystems::GraphicsSubsystem>()) ||
        !dispatcher.registerSubsystem(
            std::make_unique<gb::subsystems::NetworkSubsystem>()) ||
        !dispatcher.registerSubsystem(
            std::make_unique<gb::subsystems::AudioSubsystem>()) ||
        !dispatcher.registerSubsystem(
            std::make_unique<gb::subsystems::TelemetrySubsystem>()) ||
        !dispatcher.registerSubsystem(
            std::make_unique<gb::subsystems::AdaptiveSubsystem>()) ||
        !dispatcher.registerSubsystem(
            std::make_unique<gb::subsystems::IsolationSubsystem>()) ||
        !dispatcher.registerSubsystem(
            std::make_unique<gb::subsystems::KernelSubsystem>()) ||
        !dispatcher.registerSubsystem(
            std::make_unique<gb::subsystems::ModemSubsystem>()) ||
        !dispatcher.registerSubsystem(
            std::make_unique<gb::subsystems::TeeSubsystem>()) ||
        !dispatcher.registerSubsystem(
            std::make_unique<gb::subsystems::HypervisorSubsystem>())) {
        return 7;
    }
    static_cast<void>(dispatcher.initializeAll(topology, nodeValidator));
    static_cast<void>(dispatcher.startAll());

    const unsigned int available = std::thread::hardware_concurrency();
    const std::size_t workers = available == 0 ? 2 :
        static_cast<std::size_t>(available > 4 ? 4 : available);
    gb::core::ThreadPoolManager workerPool(workers);

    gb::core::NativeLogger::instance().write(
        gb::core::LogLevel::Info, "gb.master",
        "native daemon starting with authorized local IPC");

    gb::ipc::LocalSocketServer server(
        static_cast<std::uint32_t>(input), workerPool, dispatcher);
    const bool cleanExit = server.run(shutdownRequested);
    dispatcher.stopAll();
    static_cast<void>(nodeValidator.restoreAllBackups());
    gb::core::NativeLogger::instance().write(
        gb::core::LogLevel::Info, "gb.master", "native daemon stopped");
    return cleanExit ? 0 : 6;
}
