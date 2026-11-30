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

// Aggregated kernel capability metadata. No device names, keycodes, or
// physical input events are returned to callers.
struct InputObservation {
    std::uint32_t eventNodes{};
    std::uint32_t readableCapabilityNodes{};
    std::uint32_t nodesWithKeys{};
    std::uint32_t nodesWithAbsoluteAxes{};
    std::uint32_t nodesWithRelativeAxes{};
    bool truncated{};
};

class InputSubsystem final : public core::ISubsystem {
public:
    using Sampler = std::function<std::optional<InputObservation>()>;
    explicit InputSubsystem(Sampler sampler = {});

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
    void sampleLocked(std::chrono::steady_clock::time_point now) const;
    static constexpr auto kSampleInterval = std::chrono::seconds{15};

    Sampler sampler_;
    mutable std::mutex mutex_;
    core::SubsystemState state_{core::SubsystemState::Uninitialized};
    bool initialized_{};
    mutable bool supported_{};
    mutable std::optional<InputObservation> observation_;
    mutable std::chrono::steady_clock::time_point sampledAt_{};
    mutable std::uint64_t cycles_{};
    mutable std::uint64_t errors_{};
};

} // namespace gb::subsystems
