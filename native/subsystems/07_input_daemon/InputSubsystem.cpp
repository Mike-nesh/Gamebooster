#include "subsystems/07_input_daemon/InputSubsystem.hpp"
#include "core/NodeSafetyValidator.hpp"
#include "core/SafeStringOps.hpp"

#include <cctype>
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
    if (value < std::numeric_limits<std::uint64_t>::max()) ++value;
}

bool eventName(std::string_view name) noexcept {
    if (!name.starts_with("event")) return false;
    const auto suffix = name.substr(5);
    if (suffix.empty() || suffix.size() > 10) return false;
    for (const unsigned char c : suffix)
        if (c < '0' || c > '9') return false;
    std::uint64_t parsed{};
    return core::SafeStringOps::parseUnsigned(suffix, parsed) &&
           parsed <= std::numeric_limits<std::uint32_t>::max();
}

// The kernel exposes event device bitfields as hex strings. Only whether a
// capability bitmap is nonzero is recorded; individual keycodes are not.
std::optional<bool> nonzeroBitmap(std::string_view text) noexcept {
    if (text.empty() || text.size() > 16384) return std::nullopt;
    bool sawDigit = false;
    bool nonzero = false;
    for (const unsigned char c : text) {
        if (c >= '0' && c <= '9') {
            sawDigit = true;
            if (c != '0') nonzero = true;
        } else if ((c >= 'a' && c <= 'f') ||
                   (c >= 'A' && c <= 'F')) {
            sawDigit = true;
            if (c != '0') nonzero = true;
        } else if (c != ' ' && c != '\t' && c != '\n' && c != '\r') {
            return std::nullopt;
        }
    }
    return sawDigit ? std::optional<bool>(nonzero) : std::nullopt;
}

std::optional<bool> capability(core::NodeSafetyValidator& validator,
                               const std::string& path) {
    std::string value;
    if (!validator.readNodeString(path, value)) return std::nullopt;
    return nonzeroBitmap(value);
}

std::optional<InputObservation> readInputCapabilities(
    core::NodeSafetyValidator& validator) {
    std::unique_ptr<DIR, decltype(&::closedir)> directory(
        ::opendir("/sys/class/input"), &::closedir);
    if (!directory) return std::nullopt;

    InputObservation observed;
    constexpr std::uint32_t kMaxEventsPerSample = 256;
    constexpr std::uint32_t kMaxEntriesScanned = 4096;
    std::uint32_t scanned = 0;

    while (const auto* entry = ::readdir(directory.get())) {
        if (++scanned > kMaxEntriesScanned ||
            observed.eventNodes >= kMaxEventsPerSample) {
            observed.truncated = true;
            break;
        }
        if (!eventName(entry->d_name)) continue;
        ++observed.eventNodes;

        const std::string base = "/sys/class/input/" +
            std::string(entry->d_name) + "/device/capabilities/";
        const auto keys = capability(validator, base + "key");
        const auto absolute = capability(validator, base + "abs");
        const auto relative = capability(validator, base + "rel");
        if (keys || absolute || relative) ++observed.readableCapabilityNodes;
        if (keys.value_or(false)) ++observed.nodesWithKeys;
        if (absolute.value_or(false)) ++observed.nodesWithAbsoluteAxes;
        if (relative.value_or(false)) ++observed.nodesWithRelativeAxes;
    }

    // A directory entry alone is not proof that sysfs can be inspected.
    if (observed.readableCapabilityNodes == 0) return std::nullopt;
    return observed;
}

} // namespace

InputSubsystem::InputSubsystem(Sampler sampler)
    : sampler_(std::move(sampler)) {}

core::SubsystemId InputSubsystem::id() const noexcept {
    return core::SubsystemId::Input;
}

std::string_view InputSubsystem::name() const noexcept {
    return "read_only_input_capabilities";
}

bool InputSubsystem::initialize(
    const core::HardwareTopologySnapshot& topology,
    core::NodeSafetyValidator& validator) {
    static_cast<void>(topology);
    std::lock_guard guard(mutex_);
    if (initialized_ || state_ != core::SubsystemState::Uninitialized)
        return false;
    if (!sampler_) sampler_ = [&validator] {
        return readInputCapabilities(validator);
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

bool InputSubsystem::start() {
    std::lock_guard guard(mutex_);
    if (!initialized_ || state_ == core::SubsystemState::Stopped)
        return false;
    state_ = core::SubsystemState::Running;
    return true;
}

void InputSubsystem::stop() noexcept {
    std::lock_guard guard(mutex_);
    state_ = core::SubsystemState::Stopped;
}

void InputSubsystem::onSessionUpdated(
    const core::SessionTargetContext& session) {
    static_cast<void>(session);
}

bool InputSubsystem::handleCommand(
    std::uint16_t opcode, std::span<const std::uint8_t> payload,
    std::vector<std::uint8_t>& reply) {
    static_cast<void>(opcode);
    static_cast<void>(payload);
    reply.clear();
    return false;
}

void InputSubsystem::sampleLocked(
    std::chrono::steady_clock::time_point now) const {
    sampledAt_ = now;
    increment(cycles_);
    try {
        auto reading = sampler_ ? sampler_() : std::nullopt;
        if (!reading || reading->readableCapabilityNodes == 0 ||
            reading->readableCapabilityNodes > reading->eventNodes ||
            reading->nodesWithKeys > reading->readableCapabilityNodes ||
            reading->nodesWithAbsoluteAxes > reading->readableCapabilityNodes ||
            reading->nodesWithRelativeAxes > reading->readableCapabilityNodes) {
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

core::SubsystemDiagnostics InputSubsystem::diagnostics() const {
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
    diagnostics.summary = "read-only; ";
    if (observation_) {
        diagnostics.summary += "event_nodes=" +
            std::to_string(observation_->eventNodes);
        diagnostics.summary += "; readable_capability_nodes=" +
            std::to_string(observation_->readableCapabilityNodes);
        diagnostics.summary += "; nodes_with_keys=" +
            std::to_string(observation_->nodesWithKeys);
        diagnostics.summary += "; nodes_with_abs=" +
            std::to_string(observation_->nodesWithAbsoluteAxes);
        diagnostics.summary += "; nodes_with_rel=" +
            std::to_string(observation_->nodesWithRelativeAxes);
        diagnostics.summary += "; sample_truncated=" +
            std::string(observation_->truncated ? "true" : "false");
    } else {
        diagnostics.summary += "live=unavailable";
    }
    return diagnostics;
}

} // namespace gb::subsystems
