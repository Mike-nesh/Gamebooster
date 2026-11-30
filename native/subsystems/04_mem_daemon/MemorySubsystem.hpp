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

// A passive snapshot. All values are KiB as advertised by /proc/meminfo.
// Optional quantities are not inferred from memory tier or device model.
struct MemoryObservation {
    std::uint64_t totalKiB{};
    std::optional<std::uint64_t> availableKiB;
    std::optional<std::uint64_t> swapTotalKiB;
    std::optional<std::uint64_t> swapFreeKiB;
    std::optional<double> psiSomeAverage10;
    std::optional<double> psiFullAverage10;
};

class MemorySubsystem final : public core::ISubsystem {
public:
    // Injection exists for deterministic tests; production uses
    // NodeSafetyValidator::readNodeString, strictly read-only.
    using Sampler = std::function<std::optional<MemoryObservation>()>;
    explicit MemorySubsystem(Sampler sampler = {});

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

    static constexpr auto kMinimumSampleInterval = std::chrono::seconds{5};

    Sampler sampler_;
    mutable std::mutex mutex_;
    core::SubsystemState state_{core::SubsystemState::Uninitialized};
    bool initialized_{false};
    bool initialRamKnown_{false};
    std::uint64_t initialTotalKiB_{0};
    mutable bool supported_{false};
    mutable std::optional<MemoryObservation> current_;
    mutable std::chrono::steady_clock::time_point sampledAt_{};
    mutable std::uint64_t cycles_{};
    mutable std::uint64_t errors_{};
};

} // namespace gb::subsystems
