package com.thapp.gamebooster.engines.network

import com.thapp.gamebooster.R

import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.NetworkCapabilities
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private const val PLAYABLE_AVG_RTT_MILLIS = 80.0
private const val PLAYABLE_JITTER_MILLIS = 25.0
private const val DEFAULT_ATTEMPTS_PER_HOST = 5
private val DEFAULT_REFERENCE_HOSTS: List<String> = listOf("1.1.1.1", "8.8.8.8")

enum class NetworkTransport {
    WIFI,
    CELLULAR,
    ETHERNET,
    VPN,
    BLUETOOTH,
    OTHER,
    NONE,
}

data class DnsServerEntry(
    val address: String,
    val isPrivate: Boolean,
)

data class NetworkSnapshot(
    val transport: NetworkTransport,
    val isConnected: Boolean,
    val isValidated: Boolean,
    val isMetered: Boolean,
    val linkDownstreamKbps: Int?,
    val linkUpstreamKbps: Int?,
    val dnsServers: List<DnsServerEntry>,
    val vpnActive: Boolean,
    val capturedAtMillis: Long,
)

data class NetworkQualityReport(
    val ping: PingResult,
    val jitter: JitterReport?,
    val snapshot: NetworkSnapshot,
) {
    val isPlayable: Boolean
        get() {
            val currentJitter = jitter ?: return false
            return ping.hasAnySuccess &&
                    currentJitter.isReliable &&
                    currentJitter.meanRttMillis < PLAYABLE_AVG_RTT_MILLIS &&
                    currentJitter.packetDelayVariationMillis < PLAYABLE_JITTER_MILLIS
        }

    fun recommendation(context: Context): String {
            val currentJitter = jitter
            return when {
                !ping.hasAnySuccess ->
                    context.getString(R.string
                        .legacy_message_no_reference_host_responded_the_network_cannot_be_measu_28)

                currentJitter == null || !currentJitter.isReliable ->
                    context.getString(R.string.legacy_message_too_few_samples_to_estimate_jitter_reliably_repeat_the_29)

                isPlayable ->
                    context.getString(R.string
                        .legacy_message_network_conditions_are_suitable_for_online_play_average_30) +
                            context.getString(R.string.legacy_message_1_s_ms_and_jitter_31, "%.0f".format(
                                currentJitter.meanRttMillis)) +
                            context.getString(R.string.legacy_message_1_s_ms_32, "%.0f".format(currentJitter
                                .packetDelayVariationMillis))

                currentJitter.packetDelayVariationMillis >= PLAYABLE_JITTER_MILLIS ->
                    context.getString(R.string.legacy_message_average_latency_is_acceptable_but_jitter_is_high_33) +
                            context.getString(R.string.legacy_message_1_s_ms_34, "%.0f".format(currentJitter
                                .packetDelayVariationMillis)) +
                            context.getString(R.string.legacy_message_consider_5_ghz_wi_fi_or_ethernet_35)

                else ->
                    context.getString(R.string.legacy_message_high_average_latency_1_s_ms_36, "%.0f".format(
                        currentJitter.meanRttMillis)) +
                            context.getString(R.string.legacy_message_close_background_apps_that_use_the_network_37)
            }
        }
}

@Singleton
class NetworkEngine @Inject constructor(
    @ApplicationContext private val context: Context,
    private val pingMeter: PingMeter,
) {

    private val connectivityManager: ConnectivityManager?
        get() = context.getSystemService(ConnectivityManager::class.java)

    fun readSnapshot(nowMillis: Long = System.currentTimeMillis()): NetworkSnapshot {
        val manager = connectivityManager
            ?: return emptySnapshot(NetworkTransport.NONE, nowMillis)

        val activeNetwork = try { manager.activeNetwork } catch (_: Exception) { null }
            ?: return emptySnapshot(NetworkTransport.NONE, nowMillis)

        val capabilities = try { manager.getNetworkCapabilities(activeNetwork) } catch (_: Exception) { null }
            ?: return emptySnapshot(NetworkTransport.NONE, nowMillis)

        val linkProperties = try { manager.getLinkProperties(activeNetwork) } catch (_: Exception) { null }

        return NetworkSnapshot(
            transport = resolveTransport(capabilities),
            isConnected = capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET),
            isValidated = capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED),
            isMetered = !capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED),
            linkDownstreamKbps = capabilities.linkDownstreamBandwidthKbps.takeIf { it > 0 },
            linkUpstreamKbps = capabilities.linkUpstreamBandwidthKbps.takeIf { it > 0 },
            dnsServers = readDnsServers(linkProperties),
            vpnActive = capabilities.hasTransport(NetworkCapabilities.TRANSPORT_VPN),
            capturedAtMillis = nowMillis,
        )
    }

    suspend fun measureQuality(
        referenceHosts: List<String> = DEFAULT_REFERENCE_HOSTS,
        attemptsPerHost: Int = DEFAULT_ATTEMPTS_PER_HOST,
    ): NetworkQualityReport = withContext(Dispatchers.IO) {
        val target = referenceHosts.firstOrNull { host -> host.isNotBlank() }
            ?: DEFAULT_REFERENCE_HOSTS.first()

        val ping = pingMeter.measure(
            host = target,
            attempts = attemptsPerHost,
        )
        val jitter = JitterCalculator.fromResult(ping)

        NetworkQualityReport(
            ping = ping,
            jitter = jitter,
            snapshot = readSnapshot(),
        )
    }

    private fun resolveTransport(capabilities: NetworkCapabilities): NetworkTransport {
        return when {
            capabilities.hasTransport(NetworkCapabilities.TRANSPORT_VPN) -> NetworkTransport.VPN
            capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> NetworkTransport.WIFI
            capabilities.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> NetworkTransport.CELLULAR
            capabilities.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> NetworkTransport.ETHERNET
            capabilities.hasTransport(NetworkCapabilities.TRANSPORT_BLUETOOTH) -> NetworkTransport.BLUETOOTH
            else -> NetworkTransport.OTHER
        }
    }

    private fun readDnsServers(linkProperties: LinkProperties?): List<DnsServerEntry> {
        val properties = linkProperties ?: return emptyList()
        return properties.dnsServers.map { address ->
            DnsServerEntry(
                address = address.hostAddress.orEmpty(),
                isPrivate = address.isSiteLocalAddress || address.isLoopbackAddress,
            )
        }
    }

    private fun emptySnapshot(
        transport: NetworkTransport,
        nowMillis: Long,
    ): NetworkSnapshot {
        return NetworkSnapshot(
            transport = transport,
            isConnected = false,
            isValidated = false,
            isMetered = false,
            linkDownstreamKbps = null,
            linkUpstreamKbps = null,
            dnsServers = emptyList(),
            vpnActive = false,
            capturedAtMillis = nowMillis,
        )
    }
}
