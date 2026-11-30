#include "subsystems/12_ai_daemon/AdaptiveSubsystem.hpp"

#include "core/NodeSafetyValidator.hpp"
#include "core/SafeStringOps.hpp"

#include <algorithm>
#include <chrono>
#include <cmath>
#include <cstdint>
#include <dirent.h>
#include <limits>
#include <memory>
#include <optional>
#include <string>
#include <string_view>
#include <utility>
#include <vector>

namespace gb::subsystems {
namespace {

void increment(std::uint64_t& count) noexcept {
    if (count != std::numeric_limits<std::uint64_t>::max()) ++count;
}

bool validThermalZone(std::string_view name) noexcept {
    constexpr std::string_view prefix{"thermal_zone"};
    if (!name.starts_with(prefix)) return false;
    const auto suffix = name.substr(prefix.size());
    if (suffix.empty() || suffix.size() > 10) return false;
    for (const unsigned char digit : suffix)
        if (digit < '0' || digit > '9') return false;
    std::uint64_t id{};
    return core::SafeStringOps::parseUnsigned(suffix, id) &&
           id <= std::numeric_limits<std::uint32_t>::max();
}

std::optional<AdaptiveThermalReading> observeThermal(
    core::NodeSafetyValidator& validator) {
    std::unique_ptr<DIR, decltype(&::closedir)> dir(
        ::opendir("/sys/class/thermal"), &::closedir);
    if (!dir) return std::nullopt;

    constexpr std::size_t kMaxEntries = 4096;
    constexpr std::size_t kMaxZones = 256;
    std::vector<std::string> candidates;
    std::size_t scanned = 0;
    while (const auto* entry = ::readdir(dir.get())) {
        if (++scanned > kMaxEntries) break;
        const std::string_view name(entry->d_name);
        if (!validThermalZone(name)) continue;
        candidates.emplace_back(name);
        if (candidates.size() >= kMaxZones) break;
    }
    // The chosen sensor must stay stable across polls, or the history is
    // cleared. Sort names so directory enumeration order cannot mix sensors.
    std::sort(candidates.begin(), candidates.end());
    for (const auto& name : candidates) {
        std::int64_t milliCelsius{};
        if (!validator.readNodeInt64(
                "/sys/class/thermal/" + name + "/temp", milliCelsius))
            continue;
        // Linux thermal sysfs ABI reports millidegrees Celsius. Drivers
        // deviating from that ABI remain unknown rather than guessed.
        if (milliCelsius < -30000 || milliCelsius > 130000) continue;
        const double celsius = static_cast<double>(milliCelsius) / 1000.0;
        if (!gamebooster::native::ThermalPredictor::validTemperature(celsius))
            continue;
        return AdaptiveThermalReading{name, celsius};
    }
    return std::nullopt;
}

} // namespace

AdaptiveSubsystem::AdaptiveSubsystem(Sampler sampler)
    : sampler_(std::move(sampler)) {}

core::SubsystemId AdaptiveSubsystem::id() const noexcept {
    return core::SubsystemId::Adaptive;
}

std::string_view AdaptiveSubsystem::name() const noexcept {
    return "read_only_thermal_trend";
}

bool AdaptiveSubsystem::initialize(
    const core::HardwareTopologySnapshot& topology,
    core::NodeSafetyValidator& validator) {
    static_cast<void>(topology);
    std::lock_guard guard(mutex_);
    if (initialized_ || state_ != core::SubsystemState::Uninitialized)
        return false;
    if (!sampler_) sampler_ = [&validator] {
        return observeThermal(validator);
    };
    sampleLocked(std::chrono::steady_clock::now());
    if (!supported_) {
        state_ = core::SubsystemState::Degraded;
        return false;
    }
    initialized_ = true;
    state_ = core::SubsystemState::Initialized;
    return true;
}

bool AdaptiveSubsystem::start() {
    std::lock_guard guard(mutex_);
    if (!initialized_ || state_ == core::SubsystemState::Stopped)
        return false;
    state_ = core::SubsystemState::Running;
    return true;
}

void AdaptiveSubsystem::stop() noexcept {
    std::lock_guard guard(mutex_);
    state_ = core::SubsystemState::Stopped;
    history_.clear();
    projection_.reset();
    currentCelsius_.reset();
}

void AdaptiveSubsystem::onSessionUpdated(
    const core::SessionTargetContext& session) {
    static_cast<void>(session); // Never change power/CPU/GPU performance.
}

bool AdaptiveSubsystem::handleCommand(
    std::uint16_t opcode, std::span<const std::uint8_t> payload,
    std::vector<std::uint8_t>& reply) {
    static_cast<void>(opcode);
    static_cast<void>(payload);
    reply.clear();
    return false;
}

void AdaptiveSubsystem::sampleLocked(TimePoint now) const {
    sampledAt_ = now;
    increment(cycles_);
    try {
        const auto reading = sampler_ ? sampler_() : std::nullopt;
        if (!reading || reading->zone.empty() ||
            reading->zone.size() > 128 ||
            !gamebooster::native::ThermalPredictor::validTemperature(
                reading->celsius)) {
            supported_ = false;
            selectedZone_.clear();
            history_.clear();
            projection_.reset();
            currentCelsius_.reset();
            increment(errors_);
            return;
        }
        if (reading->zone != selectedZone_) {
            selectedZone_ = reading->zone;
            history_.clear();
            projection_.reset();
        }
        // A long sampling gap invalidates a steady-time interval assumption.
        if (!history_.empty() &&
            now - history_.back().first > std::chrono::seconds{120}) {
            history_.clear();
            projection_.reset();
        }
        history_.emplace_back(now, reading->celsius);
        if (history_.size() > kHistoryLimit) history_.erase(history_.begin());
        currentCelsius_ = reading->celsius;
        supported_ = true;

        projection_.reset();
        if (history_.size() < 3) return;
        const double elapsed = std::chrono::duration<double>(
            history_.back().first - history_.front().first).count();
        const double step = elapsed /
            static_cast<double>(history_.size() - 1);
        if (!std::isfinite(step) || step < 0.1 || step > 120.0) return;
        std::vector<double> temperatures;
        temperatures.reserve(history_.size());
        for (const auto& [time, celsius] : history_) {
            static_cast<void>(time);
            temperatures.push_back(celsius);
        }
        projection_ = predictor_.predict(
            temperatures, step, static_cast<double>(kSampleInterval.count()));
    } catch (...) {
        supported_ = false;
        selectedZone_.clear();
        history_.clear();
        currentCelsius_.reset();
        projection_.reset();
        increment(errors_);
    }
}

core::SubsystemDiagnostics AdaptiveSubsystem::diagnostics() const {
    std::lock_guard guard(mutex_);
    if (state_ == core::SubsystemState::Running) {
        const auto now = std::chrono::steady_clock::now();
        if (now >= sampledAt_ && now - sampledAt_ >= kSampleInterval)
            sampleLocked(now);
    }
    core::SubsystemDiagnostics result;
    result.id = id();
    result.state = state_;
    result.supported = supported_;
    result.writePermission = false;
    result.cycles = cycles_;
    result.errors = errors_;
    result.summary = "read-only; estimator=thermal_linear_trend; ";
    if (!supported_ || !currentCelsius_) {
        result.summary += "live=unavailable";
        return result;
    }
    result.summary += "current_C=" + std::to_string(*currentCelsius_);
    result.summary += "; history_samples=" + std::to_string(history_.size());
    // A trend is informational and never used as a write authorization.
    if (!projection_) {
        result.summary += "; projection=insufficient_history";
        return result;
    }
    result.summary += "; estimated_next_C=" +
                      std::to_string(projection_->nextCelsius);
    result.summary += "; confidence=" +
                      std::to_string(projection_->fitConfidence);
    const char* trend =
        projection_->trend == gamebooster::native::ThermalTrend::Heating
            ? "heating"
            : projection_->trend == gamebooster::native::ThermalTrend::Cooling
              ? "cooling" : "stable";
    result.summary += "; trend=" + std::string(trend);
    return result;
}

} // namespace gb::subsystems
