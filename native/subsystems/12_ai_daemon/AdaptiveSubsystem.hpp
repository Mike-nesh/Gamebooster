#pragma once

#include "core/ISubsystem.hpp"
#include "subsystems/12_ai_daemon/domain/ThermalPredictor.hpp"

#include <chrono>
#include <cstdint>
#include <functional>
#include <mutex>
#include <optional>
#include <span>
#include <string>
#include <string_view>
#include <utility>
#include <vector>

namespace gb::subsystems {

struct AdaptiveThermalReading {
    std::string zone; // Kernel-discovered identity; never sent over IPC.
    double celsius{};
};

// Passive thermal trend estimator. This is a statistical predictor, NOT
// a device-specific ML model. It never invokes NNAPI or changes governors.
class AdaptiveSubsystem final : public core::ISubsystem {
public:
    using Sampler = std::function<std::optional<AdaptiveThermalReading>()>;
    explicit AdaptiveSubsystem(Sampler sampler = {});

    [[nodiscard]] core::SubsystemId id() const noexcept override;
    [[nodiscard]] std::string_view name() const noexcept override;
    bool initialize(const core::HardwareTopologySnapshot&,
                    core::NodeSafetyValidator&) override;
    bool start() override;
    void stop() noexcept override;
    void onSessionUpdated(const core::SessionTargetContext&) override;
    bool handleCommand(std::uint16_t, std::span<const std::uint8_t>,
                       std::vector<std::uint8_t>&) override;
    [[nodiscard]] core::SubsystemDiagnostics diagnostics() const override;

private:
    using TimePoint = std::chrono::steady_clock::time_point;
    void sampleLocked(TimePoint now) const;

    static constexpr auto kSampleInterval = std::chrono::seconds{10};
    static constexpr std::size_t kHistoryLimit = 16;

    Sampler sampler_;
    gamebooster::native::ThermalPredictor predictor_;
    mutable std::mutex mutex_;
    core::SubsystemState state_{core::SubsystemState::Uninitialized};
    bool initialized_{};
    mutable bool supported_{};
    mutable std::string selectedZone_;
    mutable std::vector<std::pair<TimePoint, double>> history_;
    mutable std::optional<gamebooster::native::ThermalProjection> projection_;
    mutable std::optional<double> currentCelsius_;
    mutable TimePoint sampledAt_{};
    mutable std::uint64_t cycles_{};
    mutable std::uint64_t errors_{};
};

} // namespace gb::subsystems
