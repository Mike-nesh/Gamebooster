#include "subsystems/15_modem_daemon/ModemSubsystem.hpp"

#include "core/NodeSafetyValidator.hpp"
#include "core/SafeStringOps.hpp"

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

void increment(std::uint64_t& value) noexcept {
    if (value != std::numeric_limits<std::uint64_t>::max()) ++value;
}

bool safeName(std::string_view name) noexcept {
    if (name.empty() || name.size() > 128 ||
        name == "." || name == "..") return false;
    for (const unsigned char c : name)
        if (!((c >= 'a' && c <= 'z') ||
              (c >= 'A' && c <= 'Z') ||
              (c >= '0' && c <= '9') ||
              c == '_' || c == '-' || c == '.' || c == ':'))
            return false;
    return true;
}

bool rfkillIndex(std::string_view name) noexcept {
    if (!name.starts_with("rfkill")) return false;
    const auto digits = name.substr(6);
    if (digits.empty() || digits.size() > 10) return false;
    for (const unsigned char digit : digits)
        if (digit < '0' || digit > '9') return false;
    std::uint64_t index{};
    return core::SafeStringOps::parseUnsigned(digits, index) &&
           index <= std::numeric_limits<std::uint32_t>::max();
}

void countWwanNodes(ModemObservation& result) {
    std::unique_ptr<DIR, decltype(&::closedir)> dir(
        ::opendir("/sys/class/wwan"), &::closedir);
    if (!dir) return; // No WWAN class is common on Android; not a failure.
    constexpr std::size_t kScanBudget = 4096;
    constexpr std::uint32_t kNodeBudget = 128;
    std::size_t scanned = 0;

    while (const auto* item = ::readdir(dir.get())) {
        if (++scanned > kScanBudget ||
            result.wwanClassNodes >= kNodeBudget) {
            result.scanTruncated = true;
            break;
        }
        if (safeName(item->d_name)) ++result.wwanClassNodes;
    }
}

void countWwanRfkill(core::NodeSafetyValidator& validator,
                    ModemObservation& result) {
    std::unique_ptr<DIR, decltype(&::closedir)> dir(
        ::opendir("/sys/class/rfkill"), &::closedir);
    if (!dir) return;
    constexpr std::size_t kScanBudget = 4096;
    constexpr std::uint32_t kNodeBudget = 128;
    std::size_t scanned = 0;
    std::uint32_t observedNodes = 0;

    while (const auto* item = ::readdir(dir.get())) {
        if (++scanned > kScanBudget ||
            observedNodes >= kNodeBudget) {
            result.scanTruncated = true;
            break;
        }
        if (!rfkillIndex(item->d_name)) continue;
        ++observedNodes;

        std::string type;
        if (!validator.readNodeString(
                "/sys/class/rfkill/" + std::string(item->d_name) + "/type",
                type)) continue;
        ++result.rfkillNodesRead;
        if (type == "wwan") ++result.rfkillWwanNodes;
    }
}

std::optional<ModemObservation> inspectModem(
    core::NodeSafetyValidator& validator) {
    ModemObservation observed;
    countWwanNodes(observed);
    countWwanRfkill(validator, observed);

    // A WLAN rfkill node is NOT evidence of a cellular modem. Neither
    // interface names like rmnet0 nor GSM properties are relied on here.
    if (observed.wwanClassNodes == 0 &&
        observed.rfkillWwanNodes == 0) return std::nullopt;
    return observed;
}

} // namespace

ModemSubsystem::ModemSubsystem(Sampler sampler)
    : sampler_(std::move(sampler)) {}

core::SubsystemId ModemSubsystem::id() const noexcept {
    return core::SubsystemId::Modem;
}

std::string_view ModemSubsystem::name() const noexcept {
    return "read_only_wwan_inventory";
}

bool ModemSubsystem::initialize(
    const core::HardwareTopologySnapshot& topology,
    core::NodeSafetyValidator& validator) {
    static_cast<void>(topology);
    std::lock_guard guard(mutex_);
    if (initialized_ || state_ != core::SubsystemState::Uninitialized)
        return false;
    if (!sampler_) sampler_ = [&validator] {
        return inspectModem(validator);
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

bool ModemSubsystem::start() {
    std::lock_guard guard(mutex_);
    if (!initialized_ || state_ == core::SubsystemState::Stopped)
        return false;
    state_ = core::SubsystemState::Running;
    return true;
}

void ModemSubsystem::stop() noexcept {
    std::lock_guard guard(mutex_);
    state_ = core::SubsystemState::Stopped;
}

void ModemSubsystem::onSessionUpdated(
    const core::SessionTargetContext& session) {
    static_cast<void>(session);
}

bool ModemSubsystem::handleCommand(
    std::uint16_t opcode, std::span<const std::uint8_t> payload,
    std::vector<std::uint8_t>& reply) {
    static_cast<void>(opcode);
    static_cast<void>(payload);
    reply.clear();
    return false;
}

void ModemSubsystem::sampleLocked(
    std::chrono::steady_clock::time_point now) const {
    sampledAt_ = now;
    increment(cycles_);
    try {
        auto reading = sampler_ ? sampler_() : std::nullopt;
        if (!reading ||
            (reading->wwanClassNodes == 0 &&
             reading->rfkillWwanNodes == 0) ||
            reading->wwanClassNodes > 128 ||
            reading->rfkillNodesRead > 128 ||
            reading->rfkillWwanNodes > reading->rfkillNodesRead) {
            observation_.reset();
            increment(errors_);
        } else {
            observation_ = std::move(reading);
        }
    } catch (...) {
        observation_.reset();
        increment(errors_);
    }
    supported_ = observation_.has_value();
}

core::SubsystemDiagnostics ModemSubsystem::diagnostics() const {
    std::lock_guard guard(mutex_);
    if (state_ == core::SubsystemState::Running) {
        const auto now = std::chrono::steady_clock::now();
        if (now >= sampledAt_ && now - sampledAt_ >= kSampleInterval)
            sampleLocked(now);
    }
    core::SubsystemDiagnostics diagnostics;
    diagnostics.id = id();
    diagnostics.state = state_;
    diagnostics.supported = supported_;
    diagnostics.writePermission = false;
    diagnostics.cycles = cycles_;
    diagnostics.errors = errors_;
    diagnostics.summary = "read-only; evidence=kernel_wwan_only; ";
    if (!observation_) {
        diagnostics.summary += "status=unavailable_or_hidden";
        return diagnostics;
    }
    diagnostics.summary += "wwan_class_nodes=" +
        std::to_string(observation_->wwanClassNodes);
    diagnostics.summary += "; rfkill_entries_read=" +
        std::to_string(observation_->rfkillNodesRead);
    diagnostics.summary += "; wwan_rfkill_entries=" +
        std::to_string(observation_->rfkillWwanNodes);
    diagnostics.summary += "; scan_truncated=" +
        std::string(observation_->scanTruncated ? "true" : "false");
    return diagnostics;
}

} // namespace gb::subsystems
