#include "subsystems/02_io_daemon/IoSubsystem.hpp"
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

bool safeBlockName(std::string_view name) noexcept {
    if (name.empty() || name.size() > 127 ||
        name == "." || name == "..") return false;
    for (const unsigned char c : name) {
        if (!((c >= 'a' && c <= 'z') ||
              (c >= 'A' && c <= 'Z') ||
              (c >= '0' && c <= '9') ||
              c == '_' || c == '-' || c == '.'))
            return false;
    }
    return true;
}

bool readableScheduler(std::string_view value) noexcept {
    // A scheduler inventory contains whitespace-separated options and an
    // active [scheduler], but some drivers expose no scheduler attribute.
    // This is presence checking only; the actual name is never published.
    if (value.empty() || value.size() > 512) return false;
    bool hasToken = false;
    for (const unsigned char ch : value) {
        if ((ch >= 'a' && ch <= 'z') ||
            (ch >= 'A' && ch <= 'Z') ||
            (ch >= '0' && ch <= '9') ||
            ch == '_' || ch == '-' || ch == '.' ||
            ch == '[' || ch == ']') hasToken = true;
        else if (ch != ' ' && ch != '\t' && ch != '\r' && ch != '\n')
            return false;
    }
    return hasToken;
}

std::optional<std::uint64_t> readNumber(
    core::NodeSafetyValidator& validator, const std::string& path) {
    std::string value;
    std::uint64_t parsed{};
    if (!validator.readNodeString(path, value) ||
        !core::SafeStringOps::parseUnsigned(value, parsed))
        return std::nullopt;
    return parsed;
}

std::optional<IoObservation> inspectBlockQueues(
    core::NodeSafetyValidator& validator) {
    // Enumerate kernel-published block devices without excluding dm, loop,
    // zram or OEM-specific names. Every device is an observation, not a
    // promise that its scheduler can be tuned.
    std::unique_ptr<DIR, decltype(&::closedir)> directory(
        ::opendir("/sys/block"), &::closedir);
    if (!directory) return std::nullopt;

    constexpr std::size_t kMaxEntriesScanned = 4096;
    constexpr std::uint32_t kMaxBlockNodesSampled = 256;
    std::size_t scanned = 0;
    IoObservation result;
    while (const auto* entry = ::readdir(directory.get())) {
        if (++scanned > kMaxEntriesScanned ||
            result.discoveredBlockNodes >= kMaxBlockNodesSampled) {
            result.truncated = true;
            break;
        }
        const std::string_view name(entry->d_name);
        if (!safeBlockName(name)) continue;
        ++result.discoveredBlockNodes;
        const std::string base = "/sys/block/" + std::string(name) +
                                 "/queue/";

        std::string scheduler;
        const bool hasScheduler =
            validator.readNodeString(base + "scheduler", scheduler) &&
            readableScheduler(scheduler);
        const auto ahead = readNumber(validator, base + "read_ahead_kb");
        const auto rotational = readNumber(validator, base + "rotational");
        const bool hasAhead = ahead && *ahead <= 1048576;
        const bool hasRotational = rotational && *rotational <= 1;
        if (hasScheduler) ++result.readableSchedulers;
        if (hasAhead) ++result.readableReadAhead;
        if (hasRotational) ++result.readableRotational;
        if (hasScheduler || hasAhead || hasRotational)
            ++result.readableQueueNodes;
    }
    // Reading no queue attribute is different from discovering devices.
    if (result.readableQueueNodes == 0) return std::nullopt;
    return result;
}

} // namespace

IoSubsystem::IoSubsystem(Sampler sampler)
    : sampler_(std::move(sampler)) {}

core::SubsystemId IoSubsystem::id() const noexcept {
    return core::SubsystemId::Io;
}

std::string_view IoSubsystem::name() const noexcept {
    return "read_only_io";
}

bool IoSubsystem::initialize(
    const core::HardwareTopologySnapshot& topology,
    core::NodeSafetyValidator& validator) {
    static_cast<void>(topology);
    std::lock_guard guard(mutex_);
    if (initialized_ || state_ != core::SubsystemState::Uninitialized)
        return false;
    if (!sampler_) sampler_ = [&validator] {
        return inspectBlockQueues(validator);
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

bool IoSubsystem::start() {
    std::lock_guard guard(mutex_);
    if (!initialized_ || state_ == core::SubsystemState::Stopped)
        return false;
    state_ = core::SubsystemState::Running;
    return true;
}

void IoSubsystem::stop() noexcept {
    std::lock_guard guard(mutex_);
    state_ = core::SubsystemState::Stopped;
}

void IoSubsystem::onSessionUpdated(
    const core::SessionTargetContext& session) {
    static_cast<void>(session);
}

bool IoSubsystem::handleCommand(
    std::uint16_t opcode, std::span<const std::uint8_t> payload,
    std::vector<std::uint8_t>& reply) {
    static_cast<void>(opcode);
    static_cast<void>(payload);
    reply.clear();
    return false;
}

void IoSubsystem::sampleLocked(
    std::chrono::steady_clock::time_point now) const {
    sampledAt_ = now;
    increment(cycles_);
    try {
        auto reading = sampler_ ? sampler_() : std::nullopt;
        if (!reading || reading->readableQueueNodes == 0 ||
            reading->readableQueueNodes > reading->discoveredBlockNodes ||
            reading->readableSchedulers > reading->readableQueueNodes ||
            reading->readableReadAhead > reading->readableQueueNodes ||
            reading->readableRotational > reading->readableQueueNodes) {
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

core::SubsystemDiagnostics IoSubsystem::diagnostics() const {
    std::lock_guard guard(mutex_);
    if (state_ == core::SubsystemState::Running) {
        const auto now = std::chrono::steady_clock::now();
        if (now >= sampledAt_ && now - sampledAt_ >= kSampleInterval)
            sampleLocked(now);
    }
    core::SubsystemDiagnostics info;
    info.id = id();
    info.state = state_;
    info.supported = supported_;
    info.writePermission = false;
    info.cycles = cycles_;
    info.errors = errors_;
    info.summary = "read-only; ";
    if (observation_) {
        info.summary += "block_nodes=" +
            std::to_string(observation_->discoveredBlockNodes);
        info.summary += "; readable_queues=" +
            std::to_string(observation_->readableQueueNodes);
        info.summary += "; schedulers_visible=" +
            std::to_string(observation_->readableSchedulers);
        info.summary += "; read_ahead_visible=" +
            std::to_string(observation_->readableReadAhead);
        info.summary += "; rotational_visible=" +
            std::to_string(observation_->readableRotational);
        info.summary += "; sample_truncated=" +
            std::string(observation_->truncated ? "true" : "false");
    } else {
        info.summary += "live=unavailable";
    }
    return info;
}

} // namespace gb::subsystems
