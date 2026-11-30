#include "subsystems/04_mem_daemon/MemorySubsystem.hpp"

#include "core/NodeSafetyValidator.hpp"
#include "core/SafeStringOps.hpp"
#include "subsystems/04_mem_daemon/domain/PsiPressureMath.hpp"

#include <algorithm>
#include <cstdint>
#include <limits>
#include <optional>
#include <string>
#include <string_view>
#include <utility>

namespace gb::subsystems {
namespace {

void increment(std::uint64_t& n) noexcept {
    if (n != std::numeric_limits<std::uint64_t>::max()) ++n;
}

std::optional<std::uint64_t> readMeminfoKey(
    std::string_view content, std::string_view key) {
    std::size_t start = 0;
    while (start < content.size()) {
        const auto end = content.find('\n', start);
        const auto line = content.substr(start,
            end == std::string_view::npos ? content.size() - start : end - start);
        if (line.size() > key.size() && line.starts_with(key) &&
            line[key.size()] == ':') {
            const auto value = core::SafeStringOps::trim(line.substr(key.size() + 1));
            const auto last = value.find_first_of(" \t\r");
            std::uint64_t number{};
            if (core::SafeStringOps::parseUnsigned(value.substr(0, last), number))
                return number;
            return std::nullopt;
        }
        if (end == std::string_view::npos) break;
        start = end + 1;
    }
    return std::nullopt;
}

std::optional<MemoryObservation> readPassiveMemory(
    core::NodeSafetyValidator& validator) {
    std::string data;
    if (!validator.readNodeString("/proc/meminfo", data))
        return std::nullopt;

    const auto total = readMeminfoKey(data, "MemTotal");
    if (!total || *total == 0) return std::nullopt;
    MemoryObservation observed;
    observed.totalKiB = *total;
    const auto available = readMeminfoKey(data, "MemAvailable");
    // On old kernels MemAvailable may not exist; unknown is not "0 KiB".
    if (available && *available <= *total)
        observed.availableKiB = *available;

    const auto swap = readMeminfoKey(data, "SwapTotal");
    const auto swapFree = readMeminfoKey(data, "SwapFree");
    if (swap && swapFree && *swapFree <= *swap) {
        observed.swapTotalKiB = *swap;
        observed.swapFreeKiB = *swapFree;
    }

    std::string pressure;
    if (validator.readNodeString("/proc/pressure/memory", pressure)) {
        const gamebooster::native::PsiPressureMath math;
        const auto psi = math.parsePsi(pressure);
        if (psi) {
            if (psi->some) observed.psiSomeAverage10 = psi->some->average10;
            if (psi->full) observed.psiFullAverage10 = psi->full->average10;
        }
    }
    return observed;
}

} // namespace

MemorySubsystem::MemorySubsystem(Sampler sampler)
    : sampler_(std::move(sampler)) {}

core::SubsystemId MemorySubsystem::id() const noexcept {
    return core::SubsystemId::Memory;
}

std::string_view MemorySubsystem::name() const noexcept {
    return "read_only_memory";
}

bool MemorySubsystem::initialize(
    const core::HardwareTopologySnapshot& topology,
    core::NodeSafetyValidator& validator) {
    std::lock_guard lock(mutex_);
    if (state_ != core::SubsystemState::Uninitialized || initialized_)
        return false;

    initialRamKnown_ = topology.ramKnown && topology.totalRamKb > 0;
    initialTotalKiB_ = initialRamKnown_ ? topology.totalRamKb : 0;
    // Capturing a validator reference does not activate privileged writes.
    if (!sampler_) {
        sampler_ = [&validator]() { return readPassiveMemory(validator); };
    }
    sampleLocked(std::chrono::steady_clock::now());
    supported_ = initialRamKnown_ || current_.has_value();
    if (!supported_) {
        state_ = core::SubsystemState::Degraded;
        return false;
    }
    initialized_ = true;
    state_ = core::SubsystemState::Initialized;
    return true;
}

bool MemorySubsystem::start() {
    std::lock_guard lock(mutex_);
    if (!initialized_ || state_ == core::SubsystemState::Stopped)
        return false;
    state_ = core::SubsystemState::Running;
    return true;
}

void MemorySubsystem::stop() noexcept {
    std::lock_guard lock(mutex_);
    state_ = core::SubsystemState::Stopped;
}

void MemorySubsystem::onSessionUpdated(
    const core::SessionTargetContext& session) {
    static_cast<void>(session); // No optimization, cache drop or OOM adjustment.
}

bool MemorySubsystem::handleCommand(
    std::uint16_t opcode, std::span<const std::uint8_t> payload,
    std::vector<std::uint8_t>& reply) {
    static_cast<void>(opcode);
    static_cast<void>(payload);
    reply.clear();
    return false; // All requests go through authenticated diagnostics().
}

void MemorySubsystem::sampleLocked(
    std::chrono::steady_clock::time_point now) const {
    sampledAt_ = now;
    increment(cycles_);
    try {
        auto reading = sampler_ ? sampler_() : std::nullopt;
        if (!reading || reading->totalKiB == 0 ||
            (reading->availableKiB &&
             *reading->availableKiB > reading->totalKiB) ||
            (reading->swapTotalKiB && reading->swapFreeKiB &&
             *reading->swapFreeKiB > *reading->swapTotalKiB)) {
            current_.reset();
            increment(errors_);
        } else {
            current_ = std::move(reading);
        }
    } catch (...) {
        current_.reset();
        increment(errors_);
    }
    supported_ = initialRamKnown_ || current_.has_value();
}

core::SubsystemDiagnostics MemorySubsystem::diagnostics() const {
    std::lock_guard lock(mutex_);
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
    // For local diagnostics only; GBMD replies expose fixed-size counters.
    info.summary = "read-only; ";
    if (current_) {
        info.summary += "source=/proc/meminfo; total_KiB=" +
                        std::to_string(current_->totalKiB);
        info.summary += "; available_KiB=" +
                        (current_->availableKiB
                            ? std::to_string(*current_->availableKiB)
                            : "unknown");
        info.summary += "; swap_total_KiB=" +
                        (current_->swapTotalKiB
                            ? std::to_string(*current_->swapTotalKiB)
                            : "unknown");
        info.summary += "; psi_some_avg10=" +
                        (current_->psiSomeAverage10
                            ? std::to_string(*current_->psiSomeAverage10)
                            : "unknown");
    } else {
        info.summary += "live=unavailable; initial_total_KiB=" +
                        (initialRamKnown_
                            ? std::to_string(initialTotalKiB_) : "unknown");
    }
    return info;
}

} // namespace gb::subsystems
