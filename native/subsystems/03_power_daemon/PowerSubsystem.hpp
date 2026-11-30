#pragma once

#include "core/ISubsystem.hpp"
#include <chrono>
#include <cstdint>
#include <functional>
#include <mutex>
#include <optional>
#include <span>
#include <string_view>
#include <vector>

namespace gb::subsystems {

struct PowerObservation {
    std::uint32_t readableSupplies{};
    std::uint32_t batterySupplies{};
    std::uint32_t onlineSupplies{};
    std::uint32_t knownOnlineSupplies{};
    std::optional<std::uint32_t> batteryPercent;
};

// Exclusively queries public kernel power_supply attributes; the class
// has no mutator, bypass switch or charging-current control.
class PowerSubsystem final : public core::ISubsystem {
public:
    using Sampler = std::function<std::optional<PowerObservation>()>;
    explicit PowerSubsystem(Sampler sampler = {});

    [[nodiscard]] core::SubsystemId id() const noexcept override;
    [[nodiscard]] std::string_view name() const noexcept override;
    bool initialize(const core::HardwareTopologySnapshot& topology,
                    core::NodeSafetyValidator& validator) override;
    bool start() override;
    void stop() noexcept override;
    void onSessionUpdated(const core::SessionTargetContext& session) override;
    bool handleCommand(std::uint16_t opcode,
                       std::span<const std::uint8_t> payload,
                       std::vector<std::uint8_t>& reply) override;
    [[nodiscard]] core::SubsystemDiagnostics diagnostics() const override;

private:
    void sampleLocked(std::chrono::steady_clock::time_point now) const;

    static constexpr auto kMinimumSampleInterval = std::chrono::seconds{8};

    Sampler sampler_;
    mutable std::mutex mutex_;
    core::SubsystemState state_{core::SubsystemState::Uninitialized};
    bool initialized_{false};
    mutable bool supported_{false};
    mutable std::optional<PowerObservation> current_;
    mutable std::chrono::steady_clock::time_point sampledAt_{};
    mutable std::uint64_t cycles_{};
    mutable std::uint64_t errors_{};
};

} // namespace gb::subsystems
