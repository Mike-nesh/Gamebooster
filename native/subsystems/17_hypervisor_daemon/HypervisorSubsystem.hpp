#pragma once

#include "core/ISubsystem.hpp"

#include <cstdint>
#include <functional>
#include <mutex>
#include <optional>
#include <span>
#include <string_view>
#include <vector>

namespace gb::subsystems {

struct HypervisorInventory {
    bool kvmCharNodePresent{};
    bool osReadPermissionHint{};
};

// Presence of /dev/kvm is NOT proof of a usable virtualization API.
// No file descriptor is opened and NO KVM_GET_API_VERSION or VM ioctl is
// performed by this automatically initialized component.
class HypervisorSubsystem final : public core::ISubsystem {
public:
    using Sampler = std::function<std::optional<HypervisorInventory>(
        const core::HardwareTopologySnapshot&)>;
    explicit HypervisorSubsystem(Sampler sampler = {});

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
    mutable std::mutex mutex_;
    Sampler sampler_;
    core::SubsystemState state_{core::SubsystemState::Uninitialized};
    bool initialized_{};
    bool inventoryAvailable_{};
    HypervisorInventory inventory_{};
    std::uint64_t cycles_{};
    std::uint64_t errors_{};
};

} // namespace gb::subsystems
