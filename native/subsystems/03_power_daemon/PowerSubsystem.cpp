#include "subsystems/03_power_daemon/PowerSubsystem.hpp"

#include "core/NodeSafetyValidator.hpp"
#include "core/SafeStringOps.hpp"

#include <algorithm>
#include <cctype>
#include <cstddef>
#include <cstdint>
#include <dirent.h>
#include <limits>
#include <memory>
#include <optional>
#include <string>
#include <string_view>
#include <utility>

namespace gb::subsystems {
namespace {

void increment(std::uint64_t& n) noexcept {
    if (n != std::numeric_limits<std::uint64_t>::max()) ++n;
}

bool validSupplyName(std::string_view name) noexcept {
    if (name.empty() || name.size() > 128 ||
        name == "." || name == "..") return false;
    for (const unsigned char ch : name)
        if (!((ch >= 'a' && ch <= 'z') ||
              (ch >= 'A' && ch <= 'Z') ||
              (ch >= '0' && ch <= '9') ||
              ch == '-' || ch == '_' || ch == '.'))
            return false;
    return true;
}

std::optional<std::uint64_t> readNumber(
    core::NodeSafetyValidator& validator, const std::string& path) {
    std::string value;
    std::uint64_t number{};
    if (!validator.readNodeString(path, value) ||
        !core::SafeStringOps::parseUnsigned(value, number))
        return std::nullopt;
    return number;
}

std::optional<PowerObservation> readPassivePower(
    core::NodeSafetyValidator& validator) {
    // Re-enumerate on every throttled poll: external power supplies can
    // appear/disappear after the daemon's initial topology snapshot.
    std::unique_ptr<DIR, decltype(&::closedir)> opened(
        ::opendir("/sys/class/power_supply"), &::closedir);
    if (!opened) return std::nullopt;

    PowerObservation result;
    std::size_t scanned = 0;
    constexpr std::size_t kMaxEntriesScanned = 2048;
    constexpr std::size_t kMaxReadableSupplies = 128;

    // All names are discovered from the kernel; there are no fixed names
    // like battery, usb, ac, main, or wireless.
    while (const auto* entry = ::readdir(opened.get())) {
        if (++scanned > kMaxEntriesScanned ||
            result.readableSupplies >= kMaxReadableSupplies)
            break;
        const std::string_view name(entry->d_name);
        if (!validSupplyName(name)) continue;
        const std::string base = "/sys/class/power_supply/" +
                                 std::string(name) + "/";

        std::string type;
        if (!validator.readNodeString(base + "type", type) ||
            type.empty() || type.size() > 64) continue;

        ++result.readableSupplies;
        std::transform(type.begin(), type.end(), type.begin(),
                       [](unsigned char ch) {
                           return static_cast<char>(std::tolower(ch));
                       });
        const bool isBattery = type == "battery";
        if (isBattery) {
            ++result.batterySupplies;
            // Only use a battery-specific attribute for a supply whose
            // actual type says Battery. Absent capacity remains unknown.
            const auto percent = readNumber(validator, base + "capacity");
            if (percent && *percent <= 100 &&
                !result.batteryPercent) {
                result.batteryPercent =
                    static_cast<std::uint32_t>(*percent);
            }
        } else {
            const auto online = readNumber(validator, base + "online");
            if (online && *online <= 1) {
                ++result.knownOnlineSupplies;
                if (*online == 1) ++result.onlineSupplies;
            }
        }
    }
    if (result.readableSupplies == 0) return std::nullopt;
    return result;
}

} // namespace

PowerSubsystem::PowerSubsystem(Sampler sampler)
    : sampler_(std::move(sampler)) {}

core::SubsystemId PowerSubsystem::id() const noexcept {
    return core::SubsystemId::Power;
}

std::string_view PowerSubsystem::name() const noexcept {
    return "read_only_power";
}

bool PowerSubsystem::initialize(
    const core::HardwareTopologySnapshot& topology,
    core::NodeSafetyValidator& validator) {
    // The topology supply list is not used as a fixed whitelist: hardware
    // hotplug requires fresh enumeration. No write-capable driver is used.
    static_cast<void>(topology);
    std::lock_guard lock(mutex_);
    if (initialized_ || state_ != core::SubsystemState::Uninitialized)
        return false;
    if (!sampler_) {
        sampler_ = [&validator]() { return readPassivePower(validator); };
    }
    sampleLocked(std::chrono::steady_clock::now());
    if (!supported_) {
        state_ = core::SubsystemState::Degraded;
        return false;
    }
    initialized_ = true;
    state_ = core::SubsystemState::Initialized;
    return true;
}

bool PowerSubsystem::start() {
    std::lock_guard lock(mutex_);
    if (!initialized_ || state_ == core::SubsystemState::Stopped)
        return false;
    state_ = core::SubsystemState::Running;
    return true;
}

void PowerSubsystem::stop() noexcept {
    std::lock_guard lock(mutex_);
    state_ = core::SubsystemState::Stopped;
}

void PowerSubsystem::onSessionUpdated(
    const core::SessionTargetContext& session) {
    static_cast<void>(session); // No charger toggles or battery overrides.
}

bool PowerSubsystem::handleCommand(
    std::uint16_t opcode, std::span<const std::uint8_t> payload,
    std::vector<std::uint8_t>& reply) {
    static_cast<void>(opcode);
    static_cast<void>(payload);
    reply.clear();
    return false; // No control opcode can bypass the IPC policy.
}

void PowerSubsystem::sampleLocked(
    std::chrono::steady_clock::time_point now) const {
    sampledAt_ = now;
    increment(cycles_);
    try {
        auto reading = sampler_ ? sampler_() : std::nullopt;
        if (!reading || reading->readableSupplies == 0 ||
            reading->knownOnlineSupplies > reading->readableSupplies ||
            reading->onlineSupplies > reading->knownOnlineSupplies ||
            reading->batterySupplies > reading->readableSupplies ||
            (reading->batteryPercent && *reading->batteryPercent > 100)) {
            current_.reset();
            increment(errors_);
        } else {
            current_ = std::move(reading);
        }
    } catch (...) {
        current_.reset();
        increment(errors_);
    }
    supported_ = current_.has_value();
}

core::SubsystemDiagnostics PowerSubsystem::diagnostics() const {
    std::lock_guard lock(mutex_);
    if (state_ == core::SubsystemState::Running) {
        const auto now = std::chrono::steady_clock::now();
        if (now >= sampledAt_ && now - sampledAt_ >= kMinimumSampleInterval)
            sampleLocked(now);
    }

    core::SubsystemDiagnostics result;
    result.id = id();
    result.state = state_;
    result.supported = supported_;
    result.writePermission = false;
    result.cycles = cycles_;
    result.errors = errors_;
    result.summary = "read-only; power_supply=";
    if (!current_) {
        result.summary += "unavailable";
    } else {
        result.summary += std::to_string(current_->readableSupplies);
        result.summary += "; batteries=" +
                          std::to_string(current_->batterySupplies);
        result.summary += "; charger_online=" +
            (current_->knownOnlineSupplies
                ? std::to_string(current_->onlineSupplies)
                : "unknown");
        result.summary += "; battery_percent=" +
            (current_->batteryPercent
                ? std::to_string(*current_->batteryPercent)
                : "unknown");
    }
    return result;
}

} // namespace gb::subsystems
