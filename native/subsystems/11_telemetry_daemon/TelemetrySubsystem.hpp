#pragma once

#include "core/ISubsystem.hpp"
#include "subsystems/11_telemetry_daemon/drivers/ThermalZoneReader.hpp"

#include <chrono>
#include <cstddef>
#include <cstdint>
#include <mutex>
#include <span>
#include <string>
#include <string_view>
#include <vector>

namespace gb::subsystems {

// Passive, capability-gated telemetry. Never changes kernel state, never
// starts a background process/thread, and never invokes shell commands.
class TelemetrySubsystem final : public core::ISubsystem {
public:
    [[nodiscard]] core::SubsystemId id() const noexcept override;
    [[nodiscard]] std::string_view name() const noexcept override;
    bool initialize(const core::HardwareTopologySnapshot& topology,
                    core::NodeSafetyValidator& validator) override;
    bool start() override;
    void stop() noexcept override;
    void onSessionUpdated(const core::SessionTargetContext& session) override;
    bool handleCommand(std::uint16_t opcode,
                       std::span<const std::uint8_t> payload,
                       std::vector<std::uint8_t>& response) override;
    [[nodiscard]] core::SubsystemDiagnostics diagnostics() const override;

private:
    void refreshThermalLocked(std::chrono::steady_clock::time_point now) const;

    // A sampling budget is a resource bound, NOT a maximum number of thermal
    // zones assumed to exist on an Android device.
    static constexpr std::size_t kSampleBudget = 128;
    static constexpr auto kMinimumSampleInterval = std::chrono::seconds{3};

    gamebooster::native::ThermalZoneReader reader_;
    mutable std::mutex mutex_;
    core::SubsystemState state_{core::SubsystemState::Uninitialized};
    bool initialized_{false};
    bool ramKnown_{false};
    bool thermalNamespacePresent_{false};
    mutable bool supported_{false};
    std::uint64_t totalRamKiB_{0};
    mutable std::size_t readableSensors_{0};
    mutable std::int64_t firstTemperatureMilliCelsius_{0};
    mutable bool hasTemperature_{false};
    mutable std::uint64_t cycles_{0};
    mutable std::uint64_t errors_{0};
    mutable std::chrono::steady_clock::time_point sampledAt_{};
};

} // namespace gb::subsystems
