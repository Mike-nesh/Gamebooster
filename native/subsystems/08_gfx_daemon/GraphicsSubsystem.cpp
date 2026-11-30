#include "subsystems/08_gfx_daemon/GraphicsSubsystem.hpp"

#include "core/NodeSafetyValidator.hpp"
#include "core/SafeStringOps.hpp"

#include <algorithm>
#include <cstdint>
#include <limits>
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

bool safeGpuPath(std::string_view path) noexcept {
    constexpr std::string_view roots[] = {
        "/sys/class/devfreq/", "/sys/class/kgsl/"};
    for (const auto root : roots) {
        if (!path.starts_with(root)) continue;
        const auto leaf = path.substr(root.size());
        if (leaf.empty() || leaf.size() > 120 ||
            leaf == "." || leaf == "..") return false;
        for (const unsigned char ch : leaf) {
            if (!((ch >= 'a' && ch <= 'z') ||
                  (ch >= 'A' && ch <= 'Z') ||
                  (ch >= '0' && ch <= '9') ||
                  ch == '_' || ch == '-' || ch == '.' || ch == ':'))
                return false;
        }
        return true;
    }
    return false;
}

std::optional<std::uint64_t> readRawFrequency(
    core::NodeSafetyValidator& validator, const std::string& path) {
    std::string value;
    std::uint64_t result{};
    if (!validator.readNodeString(path, value) ||
        !core::SafeStringOps::parseUnsigned(value, result) ||
        result == 0) return std::nullopt;
    return result;
}

std::optional<GraphicsObservation> inspectGraphics(
    core::NodeSafetyValidator& validator,
    const std::vector<std::string>& paths) {
    GraphicsObservation sample;
    constexpr std::size_t kGpuNodeBudget = 64;

    for (const auto& base : paths) {
        if (sample.discoveredGpuNodes >= kGpuNodeBudget) break;
        if (!safeGpuPath(base)) continue;

        ++sample.discoveredGpuNodes;
        const bool kgsl = base.starts_with("/sys/class/kgsl/");
        auto current = readRawFrequency(
            validator, base + (kgsl ? "/gpuclk" : "/cur_freq"));
        auto maximum = readRawFrequency(
            validator, base + (kgsl ? "/max_gpuclk" : "/max_freq"));

        // Some KGSL kernels expose devfreq-style attributes under the
        // same kernel-discovered node; probe, do not assume manufacturer.
        if (kgsl && !current)
            current = readRawFrequency(validator, base + "/cur_freq");
        if (kgsl && !maximum)
            maximum = readRawFrequency(validator, base + "/max_freq");

        bool readable = current.has_value() || maximum.has_value();
        if (!readable && !kgsl) {
            std::string label;
            readable = validator.readNodeString(base + "/name", label) &&
                       !label.empty();
        }
        if (!readable) continue;

        ++sample.readableGpuNodes;
        if (current) {
            ++sample.readableCurrentFrequencies;
            if (!sample.firstCurrentFrequencyRaw)
                sample.firstCurrentFrequencyRaw = *current;
        }
        if (maximum) ++sample.readableMaximumFrequencies;
    }

    // A device exposed only as a hidden or SELinux-protected path is not
    // declared supported just because the topology had a label.
    if (sample.readableGpuNodes == 0) return std::nullopt;
    return sample;
}

} // namespace

GraphicsSubsystem::GraphicsSubsystem(Sampler sampler)
    : sampler_(std::move(sampler)) {}

core::SubsystemId GraphicsSubsystem::id() const noexcept {
    return core::SubsystemId::Graphics;
}

std::string_view GraphicsSubsystem::name() const noexcept {
    return "read_only_graphics";
}

bool GraphicsSubsystem::initialize(
    const core::HardwareTopologySnapshot& topology,
    core::NodeSafetyValidator& validator) {
    std::lock_guard guard(mutex_);
    if (initialized_ || state_ != core::SubsystemState::Uninitialized)
        return false;
    if (!sampler_) {
        std::vector<std::string> candidates;
        candidates.reserve(std::min<std::size_t>(
            topology.gpuDevices.size(), 64));
        // HardwareTopologyProbe detects actual GPU candidates by driver
        // hints; never insert a fixed SoC-specific /sys path here.
        for (const auto& gpu : topology.gpuDevices) {
            if (candidates.size() >= 64) break;
            if (safeGpuPath(gpu.sysfsPath) &&
                std::find(candidates.begin(), candidates.end(),
                          gpu.sysfsPath) == candidates.end())
                candidates.push_back(gpu.sysfsPath);
        }
        sampler_ = [&validator, paths = std::move(candidates)] {
            return inspectGraphics(validator, paths);
        };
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

bool GraphicsSubsystem::start() {
    std::lock_guard guard(mutex_);
    if (!initialized_ || state_ == core::SubsystemState::Stopped)
        return false;
    state_ = core::SubsystemState::Running;
    return true;
}

void GraphicsSubsystem::stop() noexcept {
    std::lock_guard guard(mutex_);
    state_ = core::SubsystemState::Stopped;
}

void GraphicsSubsystem::onSessionUpdated(
    const core::SessionTargetContext& session) {
    static_cast<void>(session);
}

bool GraphicsSubsystem::handleCommand(
    std::uint16_t opcode, std::span<const std::uint8_t> payload,
    std::vector<std::uint8_t>& reply) {
    static_cast<void>(opcode);
    static_cast<void>(payload);
    reply.clear();
    return false;
}

void GraphicsSubsystem::sampleLocked(
    std::chrono::steady_clock::time_point now) const {
    sampledAt_ = now;
    increment(cycles_);
    try {
        auto sample = sampler_ ? sampler_() : std::nullopt;
        if (!sample || sample->readableGpuNodes == 0 ||
            sample->readableGpuNodes > sample->discoveredGpuNodes ||
            sample->readableCurrentFrequencies > sample->readableGpuNodes ||
            sample->readableMaximumFrequencies > sample->readableGpuNodes ||
            (sample->firstCurrentFrequencyRaw &&
             sample->readableCurrentFrequencies == 0)) {
            current_.reset();
            increment(errors_);
        } else {
            current_ = std::move(sample);
        }
    } catch (...) {
        current_.reset();
        increment(errors_);
    }
    supported_ = current_.has_value();
}

core::SubsystemDiagnostics GraphicsSubsystem::diagnostics() const {
    std::lock_guard guard(mutex_);
    if (state_ == core::SubsystemState::Running) {
        const auto now = std::chrono::steady_clock::now();
        if (now >= sampledAt_ && now - sampledAt_ >= kMinimumSampleInterval)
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
    if (current_) {
        info.summary += "gpu_nodes_detected=" +
                        std::to_string(current_->discoveredGpuNodes);
        info.summary += "; gpu_nodes_readable=" +
                        std::to_string(current_->readableGpuNodes);
        info.summary += "; current_frequency_nodes=" +
                        std::to_string(current_->readableCurrentFrequencies);
        info.summary += "; max_frequency_nodes=" +
                        std::to_string(current_->readableMaximumFrequencies);
        info.summary += "; first_current_frequency_raw=" +
            (current_->firstCurrentFrequencyRaw
                ? std::to_string(*current_->firstCurrentFrequencyRaw)
                : "unknown");
        info.summary += "; raw_units=driver_defined";
    } else {
        info.summary += "live=unavailable";
    }
    return info;
}

} // namespace gb::subsystems
