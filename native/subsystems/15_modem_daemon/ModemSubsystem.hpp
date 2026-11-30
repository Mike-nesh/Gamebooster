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

// Evidence that the Linux kernel published a WWAN-class device or rfkill
// WWAN switch. Does NOT imply a SIM, cellular connection, modem control,
// a cellular subscription or availability of Android telephony services.
struct ModemObservation {
    std::uint32_t wwanClassNodes{};
    std::uint32_t rfkillNodesRead{};
    std::uint32_t rfkillWwanNodes{};
    bool scanTruncated{};
};

// Passive inventory only. Do not fetch subscriber identifiers, SIM state,
// signal strength, roaming, cell IDs, RIL properties, or AT commands.
class ModemSubsystem final : public core::ISubsystem {
public:
    using Sampler = std::function<std::optional<ModemObservation>()>;
    explicit ModemSubsystem(Sampler sampler = {});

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
    static constexpr auto kSampleInterval = std::chrono::seconds{30};

    Sampler sampler_;
    mutable std::mutex mutex_;
    core::SubsystemState state_{core::SubsystemState::Uninitialized};
    bool initialized_{};
    mutable bool supported_{};
    mutable std::optional<ModemObservation> observation_;
    mutable std::chrono::steady_clock::time_point sampledAt_{};
    mutable std::uint64_t cycles_{};
    mutable std::uint64_t errors_{};
};

} // namespace gb::subsystems
