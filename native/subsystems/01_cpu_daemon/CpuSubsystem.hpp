#pragma once

#include "core/ISubsystem.hpp"

#include <chrono>
#include <cstddef>
#include <cstdint>
#include <functional>
#include <mutex>
#include <optional>
#include <span>
#include <string_view>
#include <vector>

namespace gb::subsystems {

struct CpuObservation {
    std::optional<std::uint32_t> onlineCount;
    std::uint32_t discoveredPolicies{};
    std::uint32_t readablePolicies{};
    std::optional<std::uint64_t> highestCurrentKhz;
    std::optional<std::uint64_t> highestHardwareMaxKhz;
};

// No affinity, governor, priority or cpufreq changes are possible through
// this class. The write-capable CpuFreqDriver is deliberately not used.
class CpuSubsystem final : public core::ISubsystem {
public:
    using Sampler = std::function<std::optional<CpuObservation>()>;
    explicit CpuSubsystem(Sampler sampler = {});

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

    static constexpr auto kMinimumSampleInterval = std::chrono::seconds{7};

    Sampler sampler_;
    mutable std::mutex mutex_;
    core::SubsystemState state_{core::SubsystemState::Uninitialized};
    bool initialized_{false};
    bool initialCpuKnown_{false};
    std::uint32_t initialCpuCount_{};
    mutable bool supported_{false};
    mutable std::optional<CpuObservation> current_;
    mutable std::chrono::steady_clock::time_point sampledAt_{};
    mutable std::uint64_t cycles_{};
    mutable std::uint64_t errors_{};
};

} // namespace gb::subsystems
