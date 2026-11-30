#include "subsystems/01_cpu_daemon/drivers/CpuFreqDriver.hpp"
#include "subsystems/01_cpu_daemon/domain/GovernorPolicy.hpp"
#include "core/SafeStringOps.hpp"
#include <algorithm>
#include <cstdint>
#include <limits>
#include <string>
#include <utility>

namespace gamebooster::native {
namespace {

std::string node(std::string_view policyPath, std::string_view name) {
    return gb::core::SafeStringOps::joinPath(policyPath, name);
}

bool readUnsigned(
    gb::core::NodeSafetyValidator& validator,
    std::string_view path,
    std::uint64_t& result) {
    std::string text;
    return validator.readNodeString(path, text) &&
           gb::core::SafeStringOps::parseUnsigned(text, result);
}

std::vector<std::string> readAvailable(
    gb::core::NodeSafetyValidator& validator,
    std::string_view policyPath) {
    std::string text;
    if (!validator.readNodeString(node(policyPath, "scaling_available_governors"), text))
        return {};
    std::replace(text.begin(), text.end(), '\t', ' ');
    std::replace(text.begin(), text.end(), '\n', ' ');
    std::vector<std::string> values;
    for (const auto item : gb::core::SafeStringOps::split(text, ' ')) {
        if (GovernorPolicy::validName(item) &&
            std::find(values.begin(), values.end(), item) == values.end())
            values.emplace_back(item);
    }
    return values;
}

}

CpuFreqDriver::CpuFreqDriver(gb::core::NodeSafetyValidator& validator) noexcept
    : validator_(validator) {}

bool CpuFreqDriver::validPolicyPath(std::string_view path) noexcept {
    constexpr std::string_view prefix{
        "/sys/devices/system/cpu/cpufreq/policy"};
    if (!path.starts_with(prefix)) return false;
    const auto suffix = path.substr(prefix.size());
    return suffix.size() >= 1 && suffix.size() <= 4 &&
           std::all_of(suffix.begin(), suffix.end(), [](unsigned char value) {
               return value >= '0' && value <= '9';
           });
}

std::optional<std::string> CpuFreqDriver::readGovernor(
    std::string_view policyPath) const {
    if (!validPolicyPath(policyPath)) return std::nullopt;
    std::string text;
    if (!validator_.readNodeString(node(policyPath, "scaling_governor"), text) ||
        !GovernorPolicy::validName(text)) return std::nullopt;
    return text;
}

std::optional<CpuPolicyReading> CpuFreqDriver::inspectPolicy(
    std::string_view policyPath) const {
    if (!validPolicyPath(policyPath)) return std::nullopt;
    const auto current = readGovernor(policyPath);
    if (!current) return std::nullopt;
    CpuPolicyReading reading;
    reading.policyPath = std::string(policyPath);
    reading.governor = *current;
    reading.supportedGovernors = readAvailable(validator_, policyPath);
    static_cast<void>(readUnsigned(validator_, node(policyPath, "scaling_cur_freq"),
                                   reading.currentKhz));
    static_cast<void>(readUnsigned(validator_, node(policyPath, "scaling_min_freq"),
                                   reading.scalingMinimumKhz));
    static_cast<void>(readUnsigned(validator_, node(policyPath, "scaling_max_freq"),
                                   reading.scalingMaximumKhz));
    static_cast<void>(readUnsigned(validator_, node(policyPath, "cpuinfo_min_freq"),
                                   reading.hardwareMinimumKhz));
    static_cast<void>(readUnsigned(validator_, node(policyPath, "cpuinfo_max_freq"),
                                   reading.hardwareMaximumKhz));
    return reading;
}

std::vector<CpuPolicyReading> CpuFreqDriver::discoverPolicies(
    const gb::core::HardwareTopologySnapshot& topology) const {
    std::vector<CpuPolicyReading> detected;
    detected.reserve(topology.cpuClusters.size());
    for (const auto& cluster : topology.cpuClusters) {
        if (cluster.policyIndex > 9999) continue;
        const auto path = std::string(
            "/sys/devices/system/cpu/cpufreq/policy") +
            std::to_string(cluster.policyIndex);
        auto current = inspectPolicy(path);
        if (current) detected.push_back(std::move(*current));
    }
    return detected;
}

bool CpuFreqDriver::writeGovernor(
    std::string_view policyPath, std::string_view governor) const {
    if (!validPolicyPath(policyPath) || !GovernorPolicy::validName(governor))
        return false;
    const auto previous = readGovernor(policyPath);
    if (!previous) return false;
    if (*previous == governor) return true;
    const auto available = readAvailable(validator_, policyPath);
    if (available.empty()) return false;
    const GovernorPolicy policy;
    if (!policy.isSupported(governor, available)) return false;
    return validator_.writeNodeStringWithBackup(
        node(policyPath, "scaling_governor"), governor);
}

bool CpuFreqDriver::setMinimumKhz(
    std::string_view policyPath, std::uint64_t khz) const {
    if (!validPolicyPath(policyPath) ||
        khz > static_cast<std::uint64_t>(std::numeric_limits<std::int64_t>::max()))
        return false;
    const auto reading = inspectPolicy(policyPath);
    if (!reading || reading->hardwareMinimumKhz == 0 ||
        reading->hardwareMaximumKhz == 0 ||
        khz < reading->hardwareMinimumKhz ||
        khz > reading->hardwareMaximumKhz ||
        khz > reading->scalingMaximumKhz) return false;
    if (khz == reading->scalingMinimumKhz) return true;
    return validator_.writeNodeInt64WithBackup(
        node(policyPath, "scaling_min_freq"), static_cast<std::int64_t>(khz));
}

bool CpuFreqDriver::setMaximumKhz(
    std::string_view policyPath, std::uint64_t khz) const {
    if (!validPolicyPath(policyPath) ||
        khz > static_cast<std::uint64_t>(std::numeric_limits<std::int64_t>::max()))
        return false;
    const auto reading = inspectPolicy(policyPath);
    if (!reading || reading->hardwareMinimumKhz == 0 ||
        reading->hardwareMaximumKhz == 0 ||
        khz < reading->hardwareMinimumKhz ||
        khz > reading->hardwareMaximumKhz ||
        khz < reading->scalingMinimumKhz) return false;
    if (khz == reading->scalingMaximumKhz) return true;
    return validator_.writeNodeInt64WithBackup(
        node(policyPath, "scaling_max_freq"), static_cast<std::int64_t>(khz));
}

}
