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

// Metadata about ALSA PCM endpoints. Does not describe active recordings
// or reveal stream contents, PCM names, device paths or microphone data.
struct AudioObservation {
    std::uint32_t pcmEndpoints{};
    std::uint32_t playbackEndpoints{};
    std::uint32_t captureEndpoints{};
    bool fromProcAsound{};
    bool truncated{};
};

class AudioSubsystem final : public core::ISubsystem {
public:
    using Sampler = std::function<std::optional<AudioObservation>()>;
    explicit AudioSubsystem(Sampler sampler = {});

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
    mutable std::optional<AudioObservation> observation_;
    mutable std::chrono::steady_clock::time_point sampledAt_{};
    mutable std::uint64_t cycles_{};
    mutable std::uint64_t errors_{};
};

} // namespace gb::subsystems
