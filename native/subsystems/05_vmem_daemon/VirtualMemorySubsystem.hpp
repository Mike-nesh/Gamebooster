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

struct VirtualMemoryObservation {
    std::uint32_t detectedZramDevices{};
    std::uint32_t readableZramDevices{};
    std::uint32_t configuredZramDevices{};
    std::optional<std::uint64_t> configuredZramBytes;
    std::optional<std::uint32_t> activeSwapEntries;
    std::optional<std::uint32_t> activeZramSwapEntries;
};

// Monitors ZRAM and swap only. No swapon/swapoff, disk resize, algorithm
// change, zram reset, or root sysfs writes can be triggered by this module.
class VirtualMemorySubsystem final : public core::ISubsystem {
public:
    using Sampler = std::function<std::optional<VirtualMemoryObservation>()>;
    explicit VirtualMemorySubsystem(Sampler sampler = {});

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
    mutable std::optional<VirtualMemoryObservation> current_;
    mutable std::chrono::steady_clock::time_point sampledAt_{};
    mutable std::uint64_t cycles_{};
    mutable std::uint64_t errors_{};
};

} // namespace gb::subsystems
