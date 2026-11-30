#pragma once

#include <cstdint>
#include <optional>
#include <span>
#include <vector>

namespace gamebooster::native {

enum class NetworkTransport : std::uint8_t {
    Unknown,
    WiFi,
    Cellular,
    Ethernet
};

struct QosTrafficContext {
    std::uint32_t uid{};
    std::uint8_t protocol{};
    std::uint16_t remotePort{};
    NetworkTransport transport{NetworkTransport::Unknown};
    bool metered{};
    bool thermalConstrained{};
};

struct QosRecommendation {
    std::uint8_t dscp{};
    bool latencySensitive{};
    bool requiresUserApproval{};
};

class QosPacketRules final {
public:
    [[nodiscard]] bool isLatencySensitive(
        std::uint32_t uid,
        const std::vector<std::uint32_t>& gameUids) const noexcept;

    [[nodiscard]] std::optional<QosRecommendation> classify(
        const QosTrafficContext& traffic,
        std::span<const std::uint32_t> approvedGameUids) const noexcept;

    [[nodiscard]] static bool validApplicationUid(
        std::uint32_t uid) noexcept;
    [[nodiscard]] static bool validDscp(
        std::uint8_t dscp) noexcept;
};

}
