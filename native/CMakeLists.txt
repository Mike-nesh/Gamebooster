cmake_minimum_required(VERSION 3.22)
project(GameboosterMasterDaemon LANGUAGES CXX)

add_executable(gb_masterd
    main.cpp
    core/EpollReactor.cpp
    core/ThreadPoolManager.cpp
    core/NativeLogger.cpp
    core/SafeStringOps.cpp
    core/HardwareTopologyProbe.cpp
    core/NodeSafetyValidator.cpp
    ipc/LocalSocketServer.cpp
    ipc/PacketFraming.cpp
    ipc/CommandDispatcher.cpp
    ipc/SubsystemCommandPolicy.cpp
    subsystems/01_cpu_daemon/CpuSubsystem.cpp
    subsystems/01_cpu_daemon/domain/GovernorPolicy.cpp
    subsystems/01_cpu_daemon/drivers/CpuFreqDriver.cpp
    subsystems/01_cpu_daemon/drivers/CgroupTaskDriver.cpp
    subsystems/02_io_daemon/IoSubsystem.cpp
    subsystems/02_io_daemon/domain/IoQueuePolicy.cpp
    subsystems/02_io_daemon/drivers/BlockQueueDriver.cpp
    subsystems/03_power_daemon/PowerSubsystem.cpp
    subsystems/03_power_daemon/domain/BypassRules.cpp
    subsystems/03_power_daemon/drivers/PowerSupplyDriver.cpp
    subsystems/04_mem_daemon/MemorySubsystem.cpp
    subsystems/04_mem_daemon/domain/PsiPressureMath.cpp
    subsystems/04_mem_daemon/drivers/VmCacheDriver.cpp
    subsystems/05_vmem_daemon/VirtualMemorySubsystem.cpp
    subsystems/05_vmem_daemon/domain/ZramSwapPolicy.cpp
    subsystems/05_vmem_daemon/drivers/ZramSysFsDriver.cpp
    subsystems/06_freezer_daemon/FreezerSubsystem.cpp
    subsystems/06_freezer_daemon/domain/FreezeTargetList.cpp
    subsystems/06_freezer_daemon/drivers/CgroupFreezerDriver.cpp
    subsystems/07_input_daemon/InputSubsystem.cpp
    subsystems/07_input_daemon/domain/TouchMapperMath.cpp
    subsystems/07_input_daemon/drivers/EvdevReader.cpp
    subsystems/07_input_daemon/drivers/UinputInjector.cpp
    subsystems/08_gfx_daemon/GraphicsSubsystem.cpp
    subsystems/08_gfx_daemon/domain/FramePacingMath.cpp
    subsystems/08_gfx_daemon/drivers/SurfaceControlDriver.cpp
    subsystems/09_net_daemon/NetworkSubsystem.cpp
    subsystems/09_net_daemon/domain/QosPacketRules.cpp
    subsystems/09_net_daemon/drivers/EbpfTcLoader.cpp
    subsystems/09_net_daemon/drivers/IptablesDriver.cpp
    subsystems/10_audio_daemon/AudioSubsystem.cpp
    subsystems/10_audio_daemon/domain/FootstepFilterMath.cpp
    subsystems/10_audio_daemon/drivers/AlsaDirectDriver.cpp
    subsystems/11_telemetry_daemon/TelemetrySubsystem.cpp
    subsystems/11_telemetry_daemon/drivers/ThermalZoneReader.cpp
    subsystems/11_telemetry_daemon/drivers/SurfaceFlingerProbe.cpp
    subsystems/12_ai_daemon/AdaptiveSubsystem.cpp
    subsystems/12_ai_daemon/domain/ThermalPredictor.cpp
    subsystems/12_ai_daemon/drivers/NnapiRuntimeDriver.cpp
    subsystems/13_stealth_daemon/IsolationSubsystem.cpp
    subsystems/13_stealth_daemon/drivers/ProcessCloaker.cpp
    subsystems/13_stealth_daemon/drivers/NamespaceIsolator.cpp
    subsystems/14_kernel_daemon/KernelSubsystem.cpp
    subsystems/14_kernel_daemon/drivers/ModuleSyscallLoader.cpp
    subsystems/15_modem_daemon/ModemSubsystem.cpp
    subsystems/15_modem_daemon/drivers/RilPagingDriver.cpp
    subsystems/16_tee_daemon/TeeSubsystem.cpp
    subsystems/16_tee_daemon/drivers/TeeClientDriver.cpp
    subsystems/17_hypervisor_daemon/HypervisorSubsystem.cpp
    subsystems/17_hypervisor_daemon/drivers/KvmPartitionDriver.cpp
)

# The Android Gradle variant asset task builds this PIE executable with
# NDK r28, Android API 24 and the ABI-specific Android toolchain.
# Keep a deterministic output path for both NDK configurations and the
# generated assets manifest. No host binary is ever used as an APK payload.
set_target_properties(gb_masterd PROPERTIES
    OUTPUT_NAME "gb_masterd"
    RUNTIME_OUTPUT_DIRECTORY "${CMAKE_CURRENT_BINARY_DIR}"
    POSITION_INDEPENDENT_CODE ON
)
target_compile_features(gb_masterd PRIVATE cxx_std_20)
target_compile_options(gb_masterd PRIVATE -Wall -Wextra -Wpedantic)
target_include_directories(gb_masterd PRIVATE ".")

if(ANDROID)
    # Android requires PIE. Explicitly align both 32-bit and 64-bit
    # PT_LOAD ELF segments for 16 KiB pages (also works with 4 KiB pages).
    # NDK r28 defaults differ by ABI; do not rely on linker defaults.
    target_link_options(gb_masterd PRIVATE
        "-pie" "-Wl,-z,relro" "-Wl,-z,now"
        "-Wl,-z,max-page-size=16384"
        "-Wl,-z,common-page-size=16384")
endif()

if(ANDROID)
    target_link_libraries(gb_masterd PRIVATE log dl)
endif()

option(GB_BUILD_TESTS "Build protocol regression tests" OFF)

if(GB_BUILD_TESTS)
    # Optional socketpair framing regression, never built or run by default.
    add_executable(gb_dual_protocol_transport_test
        tests/DualProtocolTransportTest.cpp
        ipc/PacketFraming.cpp
        ipc/CommandDispatcher.cpp
        ipc/SubsystemCommandPolicy.cpp
    )
    target_compile_features(gb_dual_protocol_transport_test PRIVATE cxx_std_20)
    target_compile_options(gb_dual_protocol_transport_test
        PRIVATE -Wall -Wextra -Wpedantic)
    target_include_directories(gb_dual_protocol_transport_test PRIVATE ".")

    add_executable(gb_packet_framing_test
        tests/PacketFramingTest.cpp
        ipc/PacketFraming.cpp
        ipc/CommandDispatcher.cpp
        ipc/SubsystemCommandPolicy.cpp
    )
    target_compile_features(gb_packet_framing_test PRIVATE cxx_std_20)
    target_include_directories(gb_packet_framing_test PRIVATE ".")

    # Read-only telemetry regression. Not built unless GB_BUILD_TESTS=ON.
    add_executable(gb_telemetry_subsystem_test
        tests/TelemetrySubsystemTest.cpp
        subsystems/11_telemetry_daemon/TelemetrySubsystem.cpp
        subsystems/11_telemetry_daemon/drivers/ThermalZoneReader.cpp
        ipc/CommandDispatcher.cpp
        ipc/SubsystemCommandPolicy.cpp
        core/NodeSafetyValidator.cpp
        core/SafeStringOps.cpp
    )
    target_compile_features(gb_telemetry_subsystem_test PRIVATE cxx_std_20)
    target_compile_options(gb_telemetry_subsystem_test PRIVATE -Wall -Wextra -Wpedantic)
    target_include_directories(gb_telemetry_subsystem_test PRIVATE ".")

    # Memory/Power tests use injected observations, never live sysfs.
    # Only built when GB_BUILD_TESTS=ON; not executed in this stage.
    add_executable(gb_memory_power_subsystem_test
        tests/MemoryPowerSubsystemTest.cpp
        subsystems/03_power_daemon/PowerSubsystem.cpp
        subsystems/04_mem_daemon/MemorySubsystem.cpp
        subsystems/04_mem_daemon/domain/PsiPressureMath.cpp
        subsystems/11_telemetry_daemon/TelemetrySubsystem.cpp
        subsystems/11_telemetry_daemon/drivers/ThermalZoneReader.cpp
        ipc/CommandDispatcher.cpp
        ipc/SubsystemCommandPolicy.cpp
        core/NodeSafetyValidator.cpp
        core/SafeStringOps.cpp
    )
    target_compile_features(gb_memory_power_subsystem_test PRIVATE cxx_std_20)
    target_compile_options(gb_memory_power_subsystem_test
        PRIVATE -Wall -Wextra -Wpedantic)
    target_include_directories(gb_memory_power_subsystem_test PRIVATE ".")

    # CPU/VMem diagnostics tests with injected synthetic observations.
    # This target is OFF by default and is not executed in stage 8.
    add_executable(gb_cpu_virtual_memory_subsystem_test
        tests/CpuVirtualMemorySubsystemTest.cpp
        subsystems/01_cpu_daemon/CpuSubsystem.cpp
        subsystems/05_vmem_daemon/VirtualMemorySubsystem.cpp
        ipc/CommandDispatcher.cpp
        ipc/SubsystemCommandPolicy.cpp
        core/NodeSafetyValidator.cpp
        core/SafeStringOps.cpp
    )
    target_compile_features(gb_cpu_virtual_memory_subsystem_test PRIVATE cxx_std_20)
    target_compile_options(gb_cpu_virtual_memory_subsystem_test
        PRIVATE -Wall -Wextra -Wpedantic)
    target_include_directories(gb_cpu_virtual_memory_subsystem_test PRIVATE ".")

    # Network/Graphics use synthetic observations and do not touch hardware.
    # Build option remains OFF until the user explicitly authorizes testing.
    add_executable(gb_network_graphics_subsystem_test
        tests/NetworkGraphicsSubsystemTest.cpp
        subsystems/08_gfx_daemon/GraphicsSubsystem.cpp
        subsystems/09_net_daemon/NetworkSubsystem.cpp
        ipc/CommandDispatcher.cpp
        ipc/SubsystemCommandPolicy.cpp
        core/NodeSafetyValidator.cpp
        core/SafeStringOps.cpp
    )
    target_compile_features(gb_network_graphics_subsystem_test PRIVATE cxx_std_20)
    target_compile_options(gb_network_graphics_subsystem_test
        PRIVATE -Wall -Wextra -Wpedantic)
    target_include_directories(gb_network_graphics_subsystem_test PRIVATE ".")

    # Synthetic metadata-only Input/Audio cases. Disabled by default.
    # Do not execute until the user explicitly authorizes testing.
    add_executable(gb_input_audio_subsystem_test
        tests/InputAudioSubsystemTest.cpp
        subsystems/07_input_daemon/InputSubsystem.cpp
        subsystems/10_audio_daemon/AudioSubsystem.cpp
        ipc/CommandDispatcher.cpp
        ipc/SubsystemCommandPolicy.cpp
        core/NodeSafetyValidator.cpp
        core/SafeStringOps.cpp
    )
    target_compile_features(gb_input_audio_subsystem_test PRIVATE cxx_std_20)
    target_compile_options(gb_input_audio_subsystem_test
        PRIVATE -Wall -Wextra -Wpedantic)
    target_include_directories(gb_input_audio_subsystem_test PRIVATE ".")

    # I/O and Adaptive use synthetic observations; no sysfs writes or NNAPI.
    # The target is gated behind GB_BUILD_TESTS (OFF by default).
    add_executable(gb_io_adaptive_subsystem_test
        tests/IoAdaptiveSubsystemTest.cpp
        subsystems/02_io_daemon/IoSubsystem.cpp
        subsystems/12_ai_daemon/AdaptiveSubsystem.cpp
        subsystems/12_ai_daemon/domain/ThermalPredictor.cpp
        ipc/CommandDispatcher.cpp
        ipc/SubsystemCommandPolicy.cpp
        core/NodeSafetyValidator.cpp
        core/SafeStringOps.cpp
    )
    target_compile_features(gb_io_adaptive_subsystem_test PRIVATE cxx_std_20)
    target_compile_options(gb_io_adaptive_subsystem_test
        PRIVATE -Wall -Wextra -Wpedantic)
    target_include_directories(gb_io_adaptive_subsystem_test PRIVATE ".")

    # Kernel/Modem tests inject synthetic observations. They never call
    # RIL APIs or module-loading syscalls. GB_BUILD_TESTS defaults OFF.
    add_executable(gb_kernel_modem_subsystem_test
        tests/KernelModemSubsystemTest.cpp
        subsystems/14_kernel_daemon/KernelSubsystem.cpp
        subsystems/15_modem_daemon/ModemSubsystem.cpp
        ipc/CommandDispatcher.cpp
        ipc/SubsystemCommandPolicy.cpp
        core/NodeSafetyValidator.cpp
        core/SafeStringOps.cpp
    )
    target_compile_features(gb_kernel_modem_subsystem_test PRIVATE cxx_std_20)
    target_compile_options(gb_kernel_modem_subsystem_test
        PRIVATE -Wall -Wextra -Wpedantic)
    target_include_directories(gb_kernel_modem_subsystem_test PRIVATE ".")

    # Stage 13: synthetic-only regression tests for sensitive inventories.
    # No clone(), freeze(), TEE/KVM ioctl or hardware access is performed.
    # Target exists only under GB_BUILD_TESTS (OFF by default).
    add_executable(gb_sensitive_inventory_test
        tests/SensitiveInventorySubsystemTest.cpp
        subsystems/06_freezer_daemon/FreezerSubsystem.cpp
        subsystems/13_stealth_daemon/IsolationSubsystem.cpp
        subsystems/16_tee_daemon/TeeSubsystem.cpp
        subsystems/17_hypervisor_daemon/HypervisorSubsystem.cpp
        ipc/CommandDispatcher.cpp
        ipc/SubsystemCommandPolicy.cpp
        core/NodeSafetyValidator.cpp
        core/SafeStringOps.cpp
    )
    target_compile_features(gb_sensitive_inventory_test PRIVATE cxx_std_20)
    target_compile_options(gb_sensitive_inventory_test
        PRIVATE -Wall -Wextra -Wpedantic)
    target_include_directories(gb_sensitive_inventory_test PRIVATE ".")

    add_executable(gb_unauthorized_client_test
        tests/UnauthorizedClientTest.cpp
        ipc/PacketFraming.cpp
    )
    target_compile_features(gb_unauthorized_client_test PRIVATE cxx_std_20)
    target_include_directories(gb_unauthorized_client_test PRIVATE ".")

    add_executable(gb_authorized_uid_client_test
        tests/AuthorizedUidClientTest.cpp
        ipc/PacketFraming.cpp
    )
    target_compile_features(gb_authorized_uid_client_test PRIVATE cxx_std_20)
    target_include_directories(gb_authorized_uid_client_test PRIVATE ".")
endif()
