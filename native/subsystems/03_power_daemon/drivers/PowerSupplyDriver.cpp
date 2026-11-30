#include "subsystems/03_power_daemon/drivers/PowerSupplyDriver.hpp"
#include "core/SafeStringOps.hpp"
#include <algorithm>
#include <array>
#include <cstdint>
#include <string>
#include <utility>

namespace gamebooster::native {
namespace {

std::string nodePath(std::string_view supply, std::string_view attribute) {
    return "/sys/class/power_supply/" + std::string(supply) +
           "/" + std::string(attribute);
}

}

PowerSupplyDriver::PowerSupplyDriver(
    gb::core::NodeSafetyValidator& validator) noexcept
    : validator_(validator) {}

bool PowerSupplyDriver::validSupply(
    std::string_view supplyName) noexcept {
    if (supplyName.empty() || supplyName.size() > 48) return false;
    return std::all_of(
        supplyName.begin(), supplyName.end(), [](unsigned char character) {
            return (character >= 'a' && character <= 'z') ||
                   (character >= 'A' && character <= 'Z') ||
                   (character >= '0' && character <= '9') ||
                   character == '_' || character == '-';
        });
}

std::optional<std::string> PowerSupplyDriver::readText(
    std::string_view node) const {
    std::string result;
    if (!validator_.readNodeString(node, result) || result.empty())
        return std::nullopt;
    return result;
}

std::optional<std::int64_t> PowerSupplyDriver::readInt(
    std::string_view node) const {
    std::int64_t value{};
    if (!validator_.readNodeInt64(node, value)) return std::nullopt;
    return value;
}

std::optional<std::int64_t> PowerSupplyDriver::readCurrentLimitMicroamps(
    std::string_view node) const {
    if (!BypassRules::validPowerNode(node)) return std::nullopt;
    const auto value = readInt(node);
    if (!value || *value < 0 || *value > 20000000) return std::nullopt;
    return value;
}

std::optional<ChargingSafetySample> PowerSupplyDriver::readSafetySample() const {
    const auto percentage = readInt(nodePath("battery", "capacity"));
    const auto temperature = readInt(nodePath("battery", "temp"));
    const auto voltage = readInt(nodePath("battery", "voltage_now"));
    if (!percentage || !temperature || !voltage ||
        *percentage < 0 || *percentage > 100 ||
        *temperature < -200 || *temperature > 1500 ||
        *voltage < 1000000 || *voltage > 6000000) return std::nullopt;

    ChargingSafetySample sample;
    sample.batteryPercent = static_cast<std::int32_t>(*percentage);
    sample.temperatureDeciC = static_cast<std::int32_t>(*temperature);
    sample.voltageMicrovolts = *voltage;
    sample.thermalEmergency = *temperature >= 400;

    constexpr std::array<std::string_view, 5> chargers{
        "usb", "ac", "wireless", "dc", "main"};
    bool chargerKnown = false;
    for (const auto supply : chargers) {
        const auto online = readInt(nodePath(supply, "online"));
        if (!online) continue;
        if (*online != 0 && *online != 1) return std::nullopt;
        chargerKnown = true;
        sample.chargerOnline = sample.chargerOnline || *online == 1;
    }
    if (!chargerKnown) {
        const auto status = readText(nodePath("battery", "status"));
        if (!status) return std::nullopt;
        sample.chargerOnline = *status == "Charging" || *status == "Full";
    }
    return sample;
}

std::optional<PowerSupplyReading> PowerSupplyDriver::inspectSupply(
    std::string_view supplyName) const {
    if (!validSupply(supplyName)) return std::nullopt;
    const auto type = readText(nodePath(supplyName, "type"));
    if (!type) return std::nullopt;
    PowerSupplyReading reading;
    reading.supplyName = std::string(supplyName);
    reading.supplyType = *type;
    const auto online = readInt(nodePath(supplyName, "online"));
    if (online && (*online == 0 || *online == 1))
        reading.online = *online == 1;
    const auto limit = readCurrentLimitMicroamps(
        nodePath(supplyName, "current_max"));
    if (limit) reading.currentLimitMicroamps = *limit;
    const auto voltage = readInt(nodePath(supplyName, "voltage_now"));
    if (voltage && *voltage >= 0 && *voltage <= 20000000)
        reading.voltageMicrovolts = *voltage;
    return reading;
}

std::vector<PowerSupplyReading> PowerSupplyDriver::discoverSupplies(
    const std::vector<std::string>& supplyNames) const {
    std::vector<PowerSupplyReading> detected;
    detected.reserve(supplyNames.size());
    for (const auto& name : supplyNames) {
        auto reading = inspectSupply(name);
        if (reading) detected.push_back(std::move(*reading));
    }
    return detected;
}

bool PowerSupplyDriver::writeCurrentLimitMicroamps(
    std::string_view node, std::int64_t value) const {
    if (!BypassRules::validPowerNode(node)) return false;
    const auto current = readCurrentLimitMicroamps(node);
    const auto safety = readSafetySample();
    if (!current || !safety ||
        !rules_.permitsCurrentReduction(*safety, *current, value))
        return false;
    return validator_.writeNodeInt64WithBackup(node, value);
}

bool PowerSupplyDriver::setChargingBypass(
    std::string_view verifiedModel,
    std::string_view controlNode,
    bool enabled) const {
    static_cast<void>(enabled);
    static_cast<void>(verifiedModel);
    static_cast<void>(controlNode);
    return false;
}

}
