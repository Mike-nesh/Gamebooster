#include "subsystems/01_cpu_daemon/CpuSubsystem.hpp"

#include "core/NodeSafetyValidator.hpp"
#include "core/SafeStringOps.hpp"

#include <algorithm>
#include <cstddef>
#include <cstdint>
#include <dirent.h>
#include <limits>
#include <memory>
#include <optional>
#include <string>
#include <string_view>
#include <unistd.h>
#include <utility>

namespace gb::subsystems {
namespace {

void increment(std::uint64_t& count) noexcept {
    if (count != std::numeric_limits<std::uint64_t>::max()) ++count;
}

std::optional<std::uint32_t> parsePolicyIndex(std::string_view name) {
    if (!name.starts_with("policy")) return std::nullopt;
    const auto value = name.substr(6);
    if (value.empty() || value.size() > 10) return std::nullopt;
    for (const unsigned char ch : value)
        if (ch < '0' || ch > '9') return std::nullopt;
    std::uint64_t parsed{};
    if (!core::SafeStringOps::parseUnsigned(value, parsed) ||
        parsed > std::numeric_limits<std::uint32_t>::max())
        return std::nullopt;
    return static_cast<std::uint32_t>(parsed);
}

std::optional<std::uint64_t> readKhz(
    core::NodeSafetyValidator& validator, const std::string& path) {
    std::string value;
    std::uint64_t number{};
    if (!validator.readNodeString(path, value) ||
        !core::SafeStringOps::parseUnsigned(value, number) ||
        number == 0) return std::nullopt;
    return number;
}

std::optional<CpuObservation> inspectCpu(
    core::NodeSafetyValidator& validator) {
    CpuObservation observed;
    const long online = ::sysconf(_SC_NPROCESSORS_ONLN);
    if (online > 0 &&
        static_cast<std::uint64_t>(online) <=
            std::numeric_limits<std::uint32_t>::max())
        observed.onlineCount = static_cast<std::uint32_t>(online);

    constexpr const char* kBase = "/sys/devices/system/cpu/cpufreq";
    std::unique_ptr<DIR, decltype(&::closedir)> dir(
        ::opendir(kBase), &::closedir);
    if (dir) {
        constexpr std::size_t kMaxEntries = 4096;
        constexpr std::uint32_t kPolicyBudget = 128;
        std::size_t visited = 0;
        while (const auto* entry = ::readdir(dir.get())) {
            if (++visited > kMaxEntries ||
                observed.discoveredPolicies >= kPolicyBudget) break;
            const std::string_view name(entry->d_name);
            if (!parsePolicyIndex(name)) continue;
            ++observed.discoveredPolicies;
            const std::string path = std::string(kBase) + "/" +
                                     std::string(name) + "/";
            const auto current = readKhz(
                validator, path + "scaling_cur_freq");
            const auto hardware = readKhz(
                validator, path + "cpuinfo_max_freq");
            // A policy with no readable attributes is not declared usable.
            if (current || hardware) ++observed.readablePolicies;
            if (current &&
                (!observed.highestCurrentKhz ||
                 *current > *observed.highestCurrentKhz))
                observed.highestCurrentKhz = *current;
            if (hardware &&
                (!observed.highestHardwareMaxKhz ||
                 *hardware > *observed.highestHardwareMaxKhz))
                observed.highestHardwareMaxKhz = *hardware;
        }
    }
    // On some OEM kernels cpufreq is entirely hidden by SELinux; the online
    // CPU count remains a valid read-only diagnostic in that case.
    if (!observed.onlineCount && observed.readablePolicies == 0)
        return std::nullopt;
    return observed;
}

} // namespace

CpuSubsystem::CpuSubsystem(Sampler sampler)
    : sampler_(std::move(sampler)) {}

core::SubsystemId CpuSubsystem::id() const noexcept {
    return core::SubsystemId::Cpu;
}

std::string_view CpuSubsystem::name() const noexcept {
    return "read_only_cpu";
}

bool CpuSubsystem::initialize(
    const core::HardwareTopologySnapshot& topology,
    core::NodeSafetyValidator& validator) {
    std::lock_guard guard(mutex_);
    if (initialized_ || state_ != core::SubsystemState::Uninitialized)
        return false;
    // This is a snapshot of CPU capacity, not a live CPU-frequency claim.
    initialCpuKnown_ = topology.cpuCount != 0;
    initialCpuCount_ = initialCpuKnown_ ? topology.cpuCount : 0;
    if (!sampler_)
        sampler_ = [&validator] { return inspectCpu(validator); };
    sampleLocked(std::chrono::steady_clock::now());
    supported_ = current_.has_value() || initialCpuKnown_;
    if (!supported_) {
        state_ = core::SubsystemState::Degraded;
        return false;
    }
    initialized_ = true;
    state_ = core::SubsystemState::Initialized;
    return true;
}

bool CpuSubsystem::start() {
    std::lock_guard guard(mutex_);
    if (!initialized_ || state_ == core::SubsystemState::Stopped)
        return false;
    state_ = core::SubsystemState::Running;
    return true;
}

void CpuSubsystem::stop() noexcept {
    std::lock_guard guard(mutex_);
    state_ = core::SubsystemState::Stopped;
}

void CpuSubsystem::onSessionUpdated(
    const core::SessionTargetContext& session) {
    static_cast<void>(session);
}

bool CpuSubsystem::handleCommand(
    std::uint16_t opcode, std::span<const std::uint8_t> payload,
    std::vector<std::uint8_t>& reply) {
    static_cast<void>(opcode);
    static_cast<void>(payload);
    reply.clear();
    return false;
}

void CpuSubsystem::sampleLocked(
    std::chrono::steady_clock::time_point now) const {
    sampledAt_ = now;
    increment(cycles_);
    try {
        auto sample = sampler_ ? sampler_() : std::nullopt;
        if (!sample ||
            sample->readablePolicies > sample->discoveredPolicies ||
            (sample->onlineCount && *sample->onlineCount == 0)) {
            current_.reset();
            increment(errors_);
        } else {
            current_ = std::move(sample);
        }
    } catch (...) {
        current_.reset();
        increment(errors_);
    }
    supported_ = initialCpuKnown_ || current_.has_value();
}

core::SubsystemDiagnostics CpuSubsystem::diagnostics() const {
    std::lock_guard guard(mutex_);
    if (state_ == core::SubsystemState::Running) {
        const auto now = std::chrono::steady_clock::now();
        if (now >= sampledAt_ && now - sampledAt_ >= kMinimumSampleInterval)
            sampleLocked(now);
    }
    core::SubsystemDiagnostics data;
    data.id = id();
    data.state = state_;
    data.supported = supported_;
    data.writePermission = false;
    data.cycles = cycles_;
    data.errors = errors_;
    data.summary = "read-only; initial_cpus=" +
        (initialCpuKnown_ ? std::to_string(initialCpuCount_) : "unknown");
    if (current_) {
        data.summary += "; online_cpus=" +
            (current_->onlineCount
                ? std::to_string(*current_->onlineCount) : "unknown");
        data.summary += "; discovered_policies=" +
            std::to_string(current_->discoveredPolicies);
        data.summary += "; readable_policies=" +
            std::to_string(current_->readablePolicies);
        data.summary += "; highest_current_kHz=" +
            (current_->highestCurrentKhz
                ? std::to_string(*current_->highestCurrentKhz) : "unknown");
        data.summary += "; highest_hardware_max_kHz=" +
            (current_->highestHardwareMaxKhz
                ? std::to_string(*current_->highestHardwareMaxKhz) : "unknown");
    } else {
        data.summary += "; live=unavailable";
    }
    return data;
}

} // namespace gb::subsystems
