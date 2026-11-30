#include "subsystems/11_telemetry_daemon/TelemetrySubsystem.hpp"

#include <algorithm>
#include <chrono>
#include <cstddef>
#include <cstdint>
#include <limits>
#include <string>
#include <utility>

namespace gb::subsystems {
namespace {

void incrementSaturating(std::uint64_t& counter) noexcept {
    if (counter != std::numeric_limits<std::uint64_t>::max()) ++counter;
}

} // namespace

core::SubsystemId TelemetrySubsystem::id() const noexcept {
    return core::SubsystemId::Telemetry;
}

std::string_view TelemetrySubsystem::name() const noexcept {
    return "read_only_telemetry";
}

bool TelemetrySubsystem::initialize(
    const core::HardwareTopologySnapshot& topology,
    core::NodeSafetyValidator& validator) {
    // No writes, privilege changes or side effects. The validator is
    // intentionally not used: all reads are delegated to ThermalZoneReader.
    static_cast<void>(validator);
    std::lock_guard guard(mutex_);
    if (initialized_ || state_ != core::SubsystemState::Uninitialized)
        return false;

    ramKnown_ = topology.ramKnown && topology.totalRamKb != 0;
    totalRamKiB_ = ramKnown_ ? topology.totalRamKb : 0;
    thermalNamespacePresent_ = !topology.thermalZones.empty();
    if (thermalNamespacePresent_) {
        refreshThermalLocked(std::chrono::steady_clock::now());
    }
    supported_ = ramKnown_ || readableSensors_ != 0;
    if (!supported_) {
        state_ = core::SubsystemState::Degraded;
        return false;
    }

    initialized_ = true;
    state_ = core::SubsystemState::Initialized;
    return true;
}

bool TelemetrySubsystem::start() {
    std::lock_guard guard(mutex_);
    if (!initialized_ || state_ == core::SubsystemState::Stopped)
        return false;
    state_ = core::SubsystemState::Running;
    return true;
}

void TelemetrySubsystem::stop() noexcept {
    std::lock_guard guard(mutex_);
    state_ = core::SubsystemState::Stopped;
}

void TelemetrySubsystem::onSessionUpdated(
    const core::SessionTargetContext& session) {
    // Session changes do not trigger shell commands or hardware mutations.
    static_cast<void>(session);
}

bool TelemetrySubsystem::handleCommand(
    std::uint16_t opcode, std::span<const std::uint8_t> payload,
    std::vector<std::uint8_t>& response) {
    // The only supported request is dispatcher-owned ReadDiagnostics.
    // Do not add an alternative command path that bypasses authorization.
    static_cast<void>(opcode);
    static_cast<void>(payload);
    response.clear();
    return false;
}

void TelemetrySubsystem::refreshThermalLocked(
    std::chrono::steady_clock::time_point now) const {
    sampledAt_ = now;
    try {
        const auto samples = reader_.sampleAll(kSampleBudget);
        incrementSaturating(cycles_);
        readableSensors_ = samples.size();
        hasTemperature_ = !samples.empty();
        firstTemperatureMilliCelsius_ =
            hasTemperature_ ? samples.front().milliCelsius : 0;
        if (samples.empty() && thermalNamespacePresent_)
            incrementSaturating(errors_);
    } catch (...) {
        // Fail closed if the OEM/kernel hides or changes thermal nodes.
        readableSensors_ = 0;
        hasTemperature_ = false;
        firstTemperatureMilliCelsius_ = 0;
        incrementSaturating(errors_);
    }
    supported_ = ramKnown_ || readableSensors_ != 0;
}

core::SubsystemDiagnostics TelemetrySubsystem::diagnostics() const {
    std::lock_guard guard(mutex_);
    if (initialized_ && state_ == core::SubsystemState::Running &&
        thermalNamespacePresent_) {
        const auto now = std::chrono::steady_clock::now();
        if (now >= sampledAt_ && now - sampledAt_ >= kMinimumSampleInterval)
            refreshThermalLocked(now);
    }

    core::SubsystemDiagnostics result;
    result.id = core::SubsystemId::Telemetry;
    result.state = state_;
    result.supported = supported_;
    result.writePermission = false;
    result.cycles = cycles_;
    result.errors = errors_;
    // This string is only for local diagnostics. The GBMD response has a
    // bounded binary schema and does not expose arbitrary strings/paths.
    result.summary = "read-only; ram_total_KiB=" +
                     (ramKnown_ ? std::to_string(totalRamKiB_) : "unknown") +
                     "; thermal_readable=" + std::to_string(readableSensors_);
    if (hasTemperature_)
        result.summary += "; first_zone_mC=" +
                          std::to_string(firstTemperatureMilliCelsius_);
    return result;
}

} // namespace gb::subsystems
