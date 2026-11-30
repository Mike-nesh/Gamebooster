package com.thapp.gamebooster.engines.network

import android.content.Context
import com.thapp.gamebooster.R

enum class GamingLatencyTier(
    @androidx.annotation.StringRes val badgeLabelRes: Int,
    @androidx.annotation.StringRes val summaryRes: Int,
) {
    COMPETITIVE_EXCELLENT(
        badgeLabelRes = R.string.models_message_optimal_35_ms_0,
        summaryRes = R.string.models_message_latency_and_jitter_suitable_for_competitive_shooters_an_1,
    ),
    PLAYABLE_GOOD(
        badgeLabelRes = R.string.models_message_stable_70_ms_2,
        summaryRes = R.string.models_message_smooth_connection_for_online_multiplayer_3,
    ),
    MODERATE_WARNING(
        badgeLabelRes = R.string.models_message_moderate_70_120_ms_4,
        summaryRes = R.string.models_message_playable_with_possible_delays_during_fast_actions_5,
    ),
    HIGH_JITTER_OR_LAG(
        badgeLabelRes = R.string.models_message_unstable_120_ms_or_high_jitter_6,
        summaryRes = R.string.models_message_risk_of_rubberbanding_or_loss_of_synchronization_7,
    ),
    OFFLINE_OR_UNREACHABLE(
        badgeLabelRes = R.string.models_message_unmeasured_8,
        summaryRes = R.string.models_message_no_active_connection_or_no_response_from_the_reference_9,
    ),
}

enum class DnsProviderPreset(
    @androidx.annotation.StringRes val displayNameRes: Int,
    val hostnameSpecifier: String,
    val primaryIpv4: String,
) {
    CLOUDFLARE(
        displayNameRes = R.string.models_message_cloudflare_gaming_dns_1_1_1_1_10,
        hostnameSpecifier = "one.one.one.one",
        primaryIpv4 = "1.1.1.1",
    ),
    GOOGLE(
        displayNameRes = R.string.models_message_google_public_dns_8_8_8_8_13,
        hostnameSpecifier = "dns.google",
        primaryIpv4 = "8.8.8.8",
    ),
    QUAD9(
        displayNameRes = R.string.models_message_quad9_security_dns_9_9_9_9_16,
        hostnameSpecifier = "dns.quad9.net",
        primaryIpv4 = "9.9.9.9",
    ),
}

fun NetworkQualityReport.classifyLatencyTier(): GamingLatencyTier {
    if (!snapshot.isConnected || !ping.hasAnySuccess) {
        return GamingLatencyTier.OFFLINE_OR_UNREACHABLE
    }

    val rtt = jitter?.meanRttMillis ?: ping.averageMillis ?: return GamingLatencyTier.OFFLINE_OR_UNREACHABLE
    val pdv = jitter?.packetDelayVariationMillis ?: 0.0

    return when {
        rtt <= 35.0 && pdv <= 10.0 -> GamingLatencyTier.COMPETITIVE_EXCELLENT
        rtt <= 70.0 && pdv <= 25.0 -> GamingLatencyTier.PLAYABLE_GOOD
        rtt <= 120.0 && pdv <= 40.0 -> GamingLatencyTier.MODERATE_WARNING
        else -> GamingLatencyTier.HIGH_JITTER_OR_LAG
    }
}

fun NetworkSnapshot.describeTransportLabel(context: Context): String {
    val base = when (transport) {
        NetworkTransport.WIFI -> context.getString(R.string.models_message_wi_fi_19)
        NetworkTransport.CELLULAR -> context.getString(R.string.models_message_mobile_data_20)
        NetworkTransport.ETHERNET -> context.getString(R.string.models_message_ethernet_wired_21)
        NetworkTransport.VPN -> context.getString(R.string.models_message_vpn_tunnel_22)
        NetworkTransport.BLUETOOTH -> context.getString(R.string.models_message_bluetooth_pan_23)
        NetworkTransport.OTHER -> context.getString(R.string.models_message_other_network_24)
        NetworkTransport.NONE -> context.getString(R.string.models_message_offline_25)
    }
    val meteredTag = if (isMetered && isConnected) context.getString(R.string.models_message_metered_26) else ""
    return "$base$meteredTag"
}
