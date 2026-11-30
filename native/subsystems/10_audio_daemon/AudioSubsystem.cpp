#include "subsystems/10_audio_daemon/AudioSubsystem.hpp"
#include "core/NodeSafetyValidator.hpp"
#include "core/SafeStringOps.hpp"

#include <cstdint>
#include <dirent.h>
#include <limits>
#include <memory>
#include <optional>
#include <sstream>
#include <string>
#include <string_view>
#include <utility>

namespace gb::subsystems {
namespace {

void increment(std::uint64_t& value) noexcept {
    if (value < std::numeric_limits<std::uint64_t>::max()) ++value;
}

bool index(std::string_view part) noexcept {
    if (part.empty() || part.size() > 10) return false;
    for (const unsigned char c : part)
        if (c < '0' || c > '9') return false;
    std::uint64_t parsed{};
    return core::SafeStringOps::parseUnsigned(part, parsed) &&
           parsed <= std::numeric_limits<std::uint32_t>::max();
}

// ALSA's published PCM index uses <card>-<pcm>, with no assumptions
// about a particular SoC, audio codec, or maximum card/PCM number.
bool pcmLabel(std::string_view label) noexcept {
    const auto hyphen = label.find('-');
    return hyphen != std::string_view::npos &&
           label.find('-', hyphen + 1) == std::string_view::npos &&
           index(label.substr(0, hyphen)) &&
           index(label.substr(hyphen + 1));
}

bool sysfsPcmName(std::string_view name, bool& playback) noexcept {
    if (!name.starts_with("pcmC") || name.size() < 8) return false;
    const auto suffix = name.back();
    if (suffix != 'p' && suffix != 'c') return false;
    const auto separator = name.find('D', 4);
    if (separator == std::string_view::npos) return false;
    if (!index(name.substr(4, separator - 4)) ||
        !index(name.substr(separator + 1,
                           name.size() - separator - 2))) return false;
    playback = suffix == 'p';
    return true;
}

std::optional<std::uint32_t> streams(
    std::string_view segment, std::string_view prefix) noexcept {
    segment = core::SafeStringOps::trim(segment);
    if (!segment.starts_with(prefix)) return std::nullopt;
    segment.remove_prefix(prefix.size());
    if (!segment.empty() && segment.front() != ' ' &&
        segment.front() != '\t') return std::nullopt;
    segment = core::SafeStringOps::trim(segment);
    std::uint64_t count{};
    if (!index(segment) ||
        !core::SafeStringOps::parseUnsigned(segment, count))
        return std::nullopt;
    return static_cast<std::uint32_t>(count);
}

std::optional<AudioObservation> fromProc(
    core::NodeSafetyValidator& validator) {
    // Never open /dev/snd or read a PCM stream. /proc/asound/pcm is only
    // the ALSA inventory; endpoint names are discarded immediately.
    std::string content;
    if (!validator.readNodeString("/proc/asound/pcm", content))
        return std::nullopt;
    std::istringstream lines(content);
    std::string line;
    AudioObservation result;
    result.fromProcAsound = true;
    constexpr std::size_t kMaxScannedLines = 2048;
    constexpr std::uint32_t kEndpointBudget = 256;
    std::size_t scanned = 0;

    while (std::getline(lines, line)) {
        if (++scanned > kMaxScannedLines ||
            result.pcmEndpoints >= kEndpointBudget) {
            result.truncated = true;
            break;
        }
        const auto colon = line.find(':');
        if (colon == std::string::npos ||
            !pcmLabel(core::SafeStringOps::trim(
                std::string_view(line).substr(0, colon))))
            continue;
        bool playback = false;
        bool capture = false;
        for (const auto field : core::SafeStringOps::split(
                 std::string_view(line).substr(colon + 1), ':')) {
            if (const auto count = streams(field, "playback"); count && *count > 0)
                playback = true;
            if (const auto count = streams(field, "capture"); count && *count > 0)
                capture = true;
        }
        ++result.pcmEndpoints;
        if (playback) ++result.playbackEndpoints;
        if (capture) ++result.captureEndpoints;
    }

    return result.pcmEndpoints ? std::optional<AudioObservation>(result)
                               : std::nullopt;
}

std::optional<AudioObservation> fromSysfs() {
    // /sys/class/sound is an inventory only. Do not access device nodes.
    std::unique_ptr<DIR, decltype(&::closedir)> dir(
        ::opendir("/sys/class/sound"), &::closedir);
    if (!dir) return std::nullopt;

    AudioObservation result;
    constexpr std::size_t kMaxScannedEntries = 2048;
    constexpr std::uint32_t kEndpointBudget = 256;
    std::size_t scanned = 0;

    while (const auto* entry = ::readdir(dir.get())) {
        if (++scanned > kMaxScannedEntries ||
            result.pcmEndpoints >= kEndpointBudget) {
            result.truncated = true;
            break;
        }
        bool playback = false;
        if (!sysfsPcmName(entry->d_name, playback)) continue;
        ++result.pcmEndpoints;
        if (playback) ++result.playbackEndpoints;
        else ++result.captureEndpoints;
    }

    return result.pcmEndpoints ? std::optional<AudioObservation>(result)
                               : std::nullopt;
}

std::optional<AudioObservation> observeAudio(
    core::NodeSafetyValidator& validator) {
    if (auto proc = fromProc(validator)) return proc;
    return fromSysfs();
}

} // namespace

AudioSubsystem::AudioSubsystem(Sampler sampler)
    : sampler_(std::move(sampler)) {}

core::SubsystemId AudioSubsystem::id() const noexcept {
    return core::SubsystemId::Audio;
}

std::string_view AudioSubsystem::name() const noexcept {
    return "read_only_audio_endpoints";
}

bool AudioSubsystem::initialize(
    const core::HardwareTopologySnapshot& topology,
    core::NodeSafetyValidator& validator) {
    static_cast<void>(topology);
    std::lock_guard guard(mutex_);
    if (initialized_ || state_ != core::SubsystemState::Uninitialized)
        return false;
    if (!sampler_) sampler_ = [&validator] {
        return observeAudio(validator);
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

bool AudioSubsystem::start() {
    std::lock_guard guard(mutex_);
    if (!initialized_ || state_ == core::SubsystemState::Stopped)
        return false;
    state_ = core::SubsystemState::Running;
    return true;
}

void AudioSubsystem::stop() noexcept {
    std::lock_guard guard(mutex_);
    state_ = core::SubsystemState::Stopped;
}

void AudioSubsystem::onSessionUpdated(
    const core::SessionTargetContext& session) {
    static_cast<void>(session);
}

bool AudioSubsystem::handleCommand(
    std::uint16_t opcode, std::span<const std::uint8_t> payload,
    std::vector<std::uint8_t>& reply) {
    static_cast<void>(opcode);
    static_cast<void>(payload);
    reply.clear();
    return false;
}

void AudioSubsystem::sampleLocked(
    std::chrono::steady_clock::time_point now) const {
    sampledAt_ = now;
    increment(cycles_);
    try {
        auto reading = sampler_ ? sampler_() : std::nullopt;
        if (!reading || reading->pcmEndpoints == 0 ||
            reading->playbackEndpoints > reading->pcmEndpoints ||
            reading->captureEndpoints > reading->pcmEndpoints) {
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

core::SubsystemDiagnostics AudioSubsystem::diagnostics() const {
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
        diagnostics.summary += "pcm_endpoints=" +
            std::to_string(observation_->pcmEndpoints);
        diagnostics.summary += "; playback_endpoints=" +
            std::to_string(observation_->playbackEndpoints);
        diagnostics.summary += "; capture_capable_endpoints=" +
            std::to_string(observation_->captureEndpoints);
        diagnostics.summary += "; source=" +
            std::string(observation_->fromProcAsound ? "proc_asound" : "sys_class_sound");
        diagnostics.summary += "; sample_truncated=" +
            std::string(observation_->truncated ? "true" : "false");
    } else {
        diagnostics.summary += "live=unavailable";
    }
    return diagnostics;
}

} // namespace gb::subsystems
