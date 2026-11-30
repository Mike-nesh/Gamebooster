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

struct FreezerInventory {
    bool v2ControllersReadable{};
    bool v2RootFreezeReadable{};
    bool v1FreezerMountVisible{};
    bool selfCgroupReadable{};
};

// Metadata for the local cgroup filesystem only. Does not inspect another
// process, authorize a target, create threads or freeze/thaw any task.
class FreezerSubsystem final : public core::ISubsystem {
public:
    using Sampler = std::function<std::optional<FreezerInventory>()>;
    explicit FreezerSubsystem(Sampler sampler = {});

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
    bool metadataAvailable_{};
    FreezerInventory inventory_{};
    std::uint64_t cycles_{};
    std::uint64_t errors_{};
};

} // namespace gb::subsystems
