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

struct TeeInventory {
    std::uint32_t genericCharNodes{};
    std::uint32_t qseecomCharNodes{};
    std::uint32_t readPermissionHints{};
};

// This subsystem inventories char nodes already found by topology probing.
// It does NOT open /dev/tee*, use TEE_IOC_VERSION, access trusted applets,
// exchange secure-world messages or claim cryptographic capability.
class TeeSubsystem final : public core::ISubsystem {
public:
    using Sampler = std::function<std::optional<TeeInventory>(
        const core::HardwareTopologySnapshot&)>;
    explicit TeeSubsystem(Sampler sampler = {});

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
    TeeInventory inventory_{};
    std::uint64_t cycles_{};
    std::uint64_t errors_{};
};

} // namespace gb::subsystems
