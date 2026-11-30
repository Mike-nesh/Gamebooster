#pragma once

#include "core/ISubsystem.hpp"
#include "core/NodeSafetyValidator.hpp"
#include <cstdint>
#include <optional>
#include <string>
#include <string_view>
#include <vector>

namespace gamebooster::native {

struct CpuPolicyReading {
    std::string policyPath;
    std::string governor;
    std::vector<std::string> supportedGovernors;
    std::uint64_t currentKhz{};
    std::uint64_t scalingMinimumKhz{};
    std::uint64_t scalingMaximumKhz{};
    std::uint64_t hardwareMinimumKhz{};
    std::uint64_t hardwareMaximumKhz{};
};

class CpuFreqDriver final {
public:
    explicit CpuFreqDriver(gb::core::NodeSafetyValidator& validator) noexcept;

    [[nodiscard]] std::optional<std::string> readGovernor(
        std::string_view policyPath) const;

    [[nodiscard]] std::optional<CpuPolicyReading> inspectPolicy(
        std::string_view policyPath) const;

    [[nodiscard]] std::vector<CpuPolicyReading> discoverPolicies(
        const gb::core::HardwareTopologySnapshot& topology) const;

    [[nodiscard]] bool writeGovernor(
        std::string_view policyPath,
        std::string_view governor) const;

    [[nodiscard]] bool setMinimumKhz(
        std::string_view policyPath,
        std::uint64_t khz) const;

    [[nodiscard]] bool setMaximumKhz(
        std::string_view policyPath,
        std::uint64_t khz) const;

    [[nodiscard]] static bool validPolicyPath(
        std::string_view path) noexcept;

private:
    gb::core::NodeSafetyValidator& validator_;
};

}
