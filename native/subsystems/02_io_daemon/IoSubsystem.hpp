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

struct IoObservation {
    std::uint32_t discoveredBlockNodes{};
    std::uint32_t readableQueueNodes{};
    std::uint32_t readableSchedulers{};
    std::uint32_t readableReadAhead{};
    std::uint32_t readableRotational{};
    bool truncated{};
};

// Passive block queue metadata only. This class never calls the
// write-capable BlockQueueDriver, and never changes an I/O scheduler.
class IoSubsystem final : public core::ISubsystem {
public:
    using Sampler = std::function<std::optional<IoObservation>()>;
    explicit IoSubsystem(Sampler sampler = {});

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
    static constexpr auto kSampleInterval = std::chrono::seconds{12};
    Sampler sampler_;
    mutable std::mutex mutex_;
    core::SubsystemState state_{core::SubsystemState::Uninitialized};
    bool initialized_{};
    mutable bool supported_{};
    mutable std::optional<IoObservation> observation_;
    mutable std::chrono::steady_clock::time_point sampledAt_{};
    mutable std::uint64_t cycles_{};
    mutable std::uint64_t errors_{};
};

} // namespace gb::subsystems
