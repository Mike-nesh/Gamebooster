#include "subsystems/05_vmem_daemon/drivers/ZramSysFsDriver.hpp"
#include "subsystems/05_vmem_daemon/domain/ZramSwapPolicy.hpp"
#include "core/SafeStringOps.hpp"
#include <algorithm>
#include <array>
#include <cstdint>
#include <sstream>
#include <string>
#include <utility>

namespace gamebooster::native {
namespace {

bool activeSwap(const std::string& procSwaps, std::string_view device) {
    const auto target = "/dev/block/" + std::string(device);
    const auto alias = "/dev/" + std::string(device);
    std::istringstream lines(procSwaps);
    std::string line;
    while (std::getline(lines, line)) {
        std::istringstream fields(line);
        std::string path;
        if (!(fields >> path)) continue;
        if (path == target || path == alias) return true;
        if (path.size() >= device.size() + 1 &&
            path.substr(path.size() - device.size()) == device &&
            path[path.size() - device.size() - 1] == '/') return true;
    }
    return false;
}

std::vector<std::string> algorithms(
    std::string_view line, std::string& active) {
    std::string copy(line);
    std::replace(copy.begin(), copy.end(), '\t', ' ');
    std::vector<std::string> available;
    for (auto token : gb::core::SafeStringOps::split(copy, ' ')) {
        bool selected = token.size() > 2 &&
                        token.front() == '[' && token.back() == ']';
        if (selected) token = token.substr(1, token.size() - 2);
        if (!ZramSwapPolicy::validAlgorithm(token)) continue;
        if (std::find(available.begin(), available.end(), token) == available.end())
            available.emplace_back(token);
        if (selected) active = std::string(token);
    }
    return available;
}

}

ZramSysFsDriver::ZramSysFsDriver(
    gb::core::NodeSafetyValidator& validator) noexcept
    : validator_(validator) {}

bool ZramSysFsDriver::validDevicePath(
    std::string_view path) noexcept {
    constexpr std::string_view prefix{"/sys/block/zram"};
    if (!path.starts_with(prefix)) return false;
    const auto suffix = path.substr(prefix.size());
    if (suffix.empty() || suffix.size() > 2) return false;
    std::uint64_t index{};
    return gb::core::SafeStringOps::parseUnsigned(suffix, index) && index <= 31;
}

bool ZramSysFsDriver::readBytes(
    std::string_view path, std::uint64_t& value) const {
    std::string text;
    return validator_.readNodeString(path, text) &&
           gb::core::SafeStringOps::parseUnsigned(text, value);
}

std::optional<std::uint64_t> ZramSysFsDriver::readDisksizeBytes(
    std::string_view devicePath) const {
    if (!validDevicePath(devicePath)) return std::nullopt;
    std::uint64_t bytes{};
    if (!readBytes(std::string(devicePath) + "/disksize", bytes))
        return std::nullopt;
    return bytes;
}

std::optional<ZramDeviceReading> ZramSysFsDriver::inspectDevice(
    std::string_view devicePath) const {
    const auto bytes = readDisksizeBytes(devicePath);
    if (!bytes) return std::nullopt;
    ZramDeviceReading result;
    result.devicePath = std::string(devicePath);
    result.disksizeBytes = *bytes;
    std::string stats;
    if (validator_.readNodeString(
            result.devicePath + "/mm_stat", stats)) {
        std::istringstream fields(stats);
        result.memoryStatsAvailable = static_cast<bool>(
            fields >> result.originalBytes >>
            result.compressedBytes >> result.usedMemoryBytes);
    }
    std::string algorithmsText;
    if (validator_.readNodeString(
            result.devicePath + "/comp_algorithm", algorithmsText)) {
        result.availableAlgorithms = algorithms(
            algorithmsText, result.currentAlgorithm);
    }
    std::string swaps;
    if (validator_.readNodeString("/proc/swaps", swaps)) {
        result.swapActivityKnown = true;
        const auto separator = result.devicePath.find_last_of('/');
        result.swapActive = activeSwap(
            swaps, result.devicePath.substr(separator + 1));
    }
    return result;
}

std::vector<ZramDeviceReading> ZramSysFsDriver::discover(
    const std::vector<std::string>& blockDevices) const {
    std::vector<ZramDeviceReading> devices;
    for (const auto& name : blockDevices) {
        const auto path = "/sys/block/" + name;
        auto data = inspectDevice(path);
        if (data) devices.push_back(std::move(*data));
    }
    return devices;
}

bool ZramSysFsDriver::setDisksizeBytes(
    std::string_view devicePath,
    std::uint64_t sizeBytes) const {
    const auto reading = inspectDevice(devicePath);
    if (!reading || !reading->swapActivityKnown) return false;
    const ZramSwapPolicy policy;
    return policy.canResize(
        reading->disksizeBytes, sizeBytes, reading->swapActive);
}

bool ZramSysFsDriver::selectCompressionAlgorithm(
    std::string_view devicePath,
    std::string_view algorithm) const {
    const auto reading = inspectDevice(devicePath);
    if (!reading || !reading->swapActivityKnown ||
        std::find(reading->availableAlgorithms.begin(),
                  reading->availableAlgorithms.end(), algorithm) ==
            reading->availableAlgorithms.end()) return false;
    const ZramSwapPolicy policy;
    return policy.canChangeAlgorithm(
        reading->currentAlgorithm, algorithm,
        reading->swapActive, reading->disksizeBytes);
}

}
