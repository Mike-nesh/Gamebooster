#include "subsystems/09_net_daemon/NetworkSubsystem.hpp"

#include "core/NodeSafetyValidator.hpp"
#include "core/SafeStringOps.hpp"

#include <cstdint>
#include <limits>
#include <memory>
#include <net/if.h>
#include <optional>
#include <string>
#include <string_view>
#include <sys/stat.h>
#include <utility>

namespace gb::subsystems {
namespace {

void increment(std::uint64_t& count) noexcept {
    if (count != std::numeric_limits<std::uint64_t>::max()) ++count;
}

bool validInterface(std::string_view name) noexcept {
    if (name.empty() || name.size() >= IFNAMSIZ ||
        name == "." || name == "..") return false;
    for (const unsigned char ch : name) {
        if (!((ch >= 'a' && ch <= 'z') ||
              (ch >= 'A' && ch <= 'Z') ||
              (ch >= '0' && ch <= '9') ||
              ch == '_' || ch == '-' || ch == '.' || ch == ':'))
            return false;
    }
    return true;
}

bool exists(const std::string& path) noexcept {
    struct stat info {};
    return ::stat(path.c_str(), &info) == 0;
}

std::optional<std::uint64_t> readUnsigned(
    core::NodeSafetyValidator& validator, const std::string& path) {
    std::string raw;
    std::uint64_t parsed{};
    if (!validator.readNodeString(path, raw) ||
        !core::SafeStringOps::parseUnsigned(raw, parsed))
        return std::nullopt;
    return parsed;
}

std::optional<NetworkObservation> inspectInterfaces(
    core::NodeSafetyValidator& validator) {
    // Interface names and indexes come from the kernel, never from a
    // fixed wlan/rmnet/ccmni prefix. The enumeration allocates a list
    // which is released even if a read throws.
    std::unique_ptr<struct if_nameindex, decltype(&::if_freenameindex)> list(
        ::if_nameindex(), &::if_freenameindex);
    if (!list) return std::nullopt;

    NetworkObservation result;
    constexpr std::uint32_t kInterfaceBudget = 256;
    // POSIX interface lists terminate at {0, nullptr}.
    for (const struct if_nameindex* item = list.get();
         item->if_index != 0 && item->if_name != nullptr; ++item) {
        if (result.discoveredInterfaces >= kInterfaceBudget) break;
        const std::string_view name(item->if_name);
        if (!validInterface(name)) continue;
        ++result.discoveredInterfaces;
        const std::string base = "/sys/class/net/" + std::string(name) + "/";

        // A link reporting "unknown" is not equivalent to "up".
        std::string operational;
        if (validator.readNodeString(base + "operstate", operational) &&
            (operational == "up" || operational == "down" ||
             operational == "dormant" || operational == "lowerlayerdown" ||
             operational == "notpresent" || operational == "testing")) {
            ++result.knownLinkStates;
            if (operational == "up") ++result.upInterfaces;
        }

        // Only an exposed wireless/phy80211 directory indicates a WLAN
        // interface. Prefixes (wlan0, wifi0, etc.) are never guessed.
        if (exists(base + "wireless") || exists(base + "phy80211"))
            ++result.wirelessInterfaces;

        const auto received = readUnsigned(
            validator, base + "statistics/rx_bytes");
        const auto transmitted = readUnsigned(
            validator, base + "statistics/tx_bytes");
        if (received && transmitted) ++result.readableCounterPairs;
    }

    if (result.discoveredInterfaces == 0) return std::nullopt;
    return result;
}

} // namespace

NetworkSubsystem::NetworkSubsystem(Sampler sampler)
    : sampler_(std::move(sampler)) {}

core::SubsystemId NetworkSubsystem::id() const noexcept {
    return core::SubsystemId::Network;
}

std::string_view NetworkSubsystem::name() const noexcept {
    return "read_only_network";
}

bool NetworkSubsystem::initialize(
    const core::HardwareTopologySnapshot& topology,
    core::NodeSafetyValidator& validator) {
    static_cast<void>(topology);
    std::lock_guard guard(mutex_);
    if (initialized_ || state_ != core::SubsystemState::Uninitialized)
        return false;
    if (!sampler_) sampler_ = [&validator] {
        return inspectInterfaces(validator);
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

bool NetworkSubsystem::start() {
    std::lock_guard guard(mutex_);
    if (!initialized_ || state_ == core::SubsystemState::Stopped)
        return false;
    state_ = core::SubsystemState::Running;
    return true;
}

void NetworkSubsystem::stop() noexcept {
    std::lock_guard guard(mutex_);
    state_ = core::SubsystemState::Stopped;
}

void NetworkSubsystem::onSessionUpdated(
    const core::SessionTargetContext& session) {
    static_cast<void>(session); // Never change network routing or QoS.
}

bool NetworkSubsystem::handleCommand(
    std::uint16_t opcode, std::span<const std::uint8_t> payload,
    std::vector<std::uint8_t>& reply) {
    static_cast<void>(opcode);
    static_cast<void>(payload);
    reply.clear();
    return false;
}

void NetworkSubsystem::sampleLocked(
    std::chrono::steady_clock::time_point now) const {
    sampledAt_ = now;
    increment(cycles_);
    try {
        auto sample = sampler_ ? sampler_() : std::nullopt;
        if (!sample || sample->discoveredInterfaces == 0 ||
            sample->knownLinkStates > sample->discoveredInterfaces ||
            sample->upInterfaces > sample->knownLinkStates ||
            sample->wirelessInterfaces > sample->discoveredInterfaces ||
            sample->readableCounterPairs > sample->discoveredInterfaces) {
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

core::SubsystemDiagnostics NetworkSubsystem::diagnostics() const {
    std::lock_guard guard(mutex_);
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
    result.summary = "read-only; ";
    if (current_) {
        result.summary += "interfaces=" +
            std::to_string(current_->discoveredInterfaces);
        result.summary += "; link_states_known=" +
            std::to_string(current_->knownLinkStates);
        result.summary += "; up=" +
            std::to_string(current_->upInterfaces);
        result.summary += "; wireless_evidenced=" +
            std::to_string(current_->wirelessInterfaces);
        result.summary += "; counter_pairs_readable=" +
            std::to_string(current_->readableCounterPairs);
    } else {
        result.summary += "live=unavailable";
    }
    return result;
}

} // namespace gb::subsystems
