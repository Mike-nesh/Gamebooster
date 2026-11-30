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

struct GraphicsObservation {
    // Counts kernel GPU-related nodes, not necessarily distinct physical GPUs.
    std::uint32_t discoveredGpuNodes{};
    std::uint32_t readableGpuNodes{};
    std::uint32_t readableCurrentFrequencies{};
    std::uint32_t readableMaximumFrequencies{};
    // Units are deliberately RAW: OEM devfreq drivers are not consistent.
    std::optional<std::uint64_t> firstCurrentFrequencyRaw;
};

// No ANativeWindow_setFrameRate, display overrides, sysfs writes, or GPU
// clocks are changed here. Display modes belong to Android DisplayManager.
class GraphicsSubsystem final : public core::ISubsystem {
public:
    using Sampler = std::function<std::optional<GraphicsObservation>()>;
    explicit GraphicsSubsystem(Sampler sampler = {});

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

    static constexpr auto kMinimumSampleInterval = std::chrono::seconds{10};
    Sampler sampler_;
    mutable std::mutex mutex_;
    core::SubsystemState state_{core::SubsystemState::Uninitialized};
    bool initialized_{false};
    mutable bool supported_{false};
    mutable std::optional<GraphicsObservation> current_;
    mutable std::chrono::steady_clock::time_point sampledAt_{};
    mutable std::uint64_t cycles_{};
    mutable std::uint64_t errors_{};
};

} // namespace gb::subsystems
