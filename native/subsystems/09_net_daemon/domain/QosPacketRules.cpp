#include "subsystems/09_net_daemon/domain/QosPacketRules.hpp"
#include <algorithm>

namespace gamebooster::native {

bool QosPacketRules::validApplicationUid(
    std::uint32_t uid) noexcept {
    return uid >= 10000U && uid <= 999999999U;
}

bool QosPacketRules::validDscp(
    std::uint8_t dscp) noexcept {
    return dscp == 0 || dscp == 18 ||
           dscp == 26 || dscp == 34;
}

bool QosPacketRules::isLatencySensitive(
    std::uint32_t uid,
    const std::vector<std::uint32_t>& gameUids) const noexcept {
    return validApplicationUid(uid) &&
           std::find(gameUids.begin(), gameUids.end(), uid) != gameUids.end();
}

std::optional<QosRecommendation> QosPacketRules::classify(
    const QosTrafficContext& traffic,
    std::span<const std::uint32_t> approvedGameUids) const noexcept {
    if (!validApplicationUid(traffic.uid) ||
        std::find(approvedGameUids.begin(), approvedGameUids.end(),
                  traffic.uid) == approvedGameUids.end())
        return std::nullopt;
    if (traffic.protocol != 6 && traffic.protocol != 17)
        return std::nullopt;
    if (traffic.remotePort == 0 ||
        traffic.transport == NetworkTransport::Unknown)
        return std::nullopt;

    QosRecommendation result;
    result.latencySensitive = traffic.protocol == 17;
    result.requiresUserApproval = true;
    if (traffic.thermalConstrained) result.dscp = 0;
    else if (traffic.metered) result.dscp = 18;
    else if (result.latencySensitive) result.dscp = 34;
    else result.dscp = 26;
    return result;
}

}
