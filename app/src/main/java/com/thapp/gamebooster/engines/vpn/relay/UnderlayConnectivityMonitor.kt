package com.thapp.gamebooster.engines.vpn.relay

import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import com.thapp.gamebooster.core.net.PathMtuPolicy
import com.thapp.gamebooster.core.net.UnderlayMtuEpoch
import java.io.Closeable

/**
 * Tracks a physical, validated underlay for a FUTURE full VPN proxy.
 *
 * IMPORTANT: registerDefaultNetworkCallback() is wrong after establishing
 * a VpnService TUN: Android may report that VPN as the *default* network,
 * which would invalidate the proxy immediately. Observe only NOT_VPN
 * networks with internet capability and preserve a healthy chosen network
 * while other physical radios appear or disappear.
 *
 * Changes to the selected network or its physical MTU invalidate the
 * underlay epoch; duplicate capability callbacks do not.
 *
 * Callback work is bounded and never closes sockets on ConnectivityManager's
 * callback thread. The service owner still needs to bind protected sockets
 * to the selected underlay before enabling this transport.
 *
 * NOT installed by the production BLOCK-only VPN.
 */
class UnderlayConnectivityMonitor(
    context: Context,
    private val epoch: UnderlayMtuEpoch,
    private val onEpochChanged: (UnderlayMtuEpoch.State) -> Unit,
) : Closeable {
    private val connectivity = context.getSystemService(
        Context.CONNECTIVITY_SERVICE) as ConnectivityManager

    private class Candidate {
        var caps: NetworkCapabilities? = null
        var links: LinkProperties? = null
    }

    private val lock = Any()
    private val candidates = LinkedHashMap<Network, Candidate>(MAX_NETWORKS)
    private var selected: Network? = null
    private var registered = false
    private var callback: ConnectivityManager.NetworkCallback? = null
    @Volatile private var shutDown = false

    fun start(): Boolean {
        synchronized(lock) {
            if (shutDown) return false
            if (registered) return true
            val request = NetworkRequest.Builder()
                .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                .addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
                .build()
            val observer = object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    val changed = synchronized(lock) {
                        if (shutDown || !registered) null
                        else {
                            // API 24-25 may not immediately deliver separate
                            // capability/link callbacks after onAvailable().
                            // Query THIS exact physical candidate as a fallback;
                            // usable() still requires validated, NOT_VPN + MTU.
                            addCandidate(network)?.also { candidate ->
                                candidate.caps = runCatching {
                                    connectivity.getNetworkCapabilities(network)
                                }.getOrNull()
                                candidate.links = runCatching {
                                    connectivity.getLinkProperties(network)
                                }.getOrNull()
                            }
                            evaluate()
                        }
                    }
                    changed?.let(::notifyChange)
                }

                override fun onCapabilitiesChanged(
                    network: Network, caps: NetworkCapabilities,
                ) {
                    val changed = synchronized(lock) {
                        if (shutDown || !registered) null
                        else {
                            val candidate = addCandidate(network)
                            candidate?.caps = caps
                            evaluate()
                        }
                    }
                    changed?.let(::notifyChange)
                }

                override fun onLinkPropertiesChanged(
                    network: Network, properties: LinkProperties,
                ) {
                    val changed = synchronized(lock) {
                        if (shutDown || !registered) null
                        else {
                            val candidate = addCandidate(network)
                            candidate?.links = properties
                            evaluate()
                        }
                    }
                    changed?.let(::notifyChange)
                }

                override fun onLost(network: Network) {
                    val changed = synchronized(lock) {
                        if (shutDown || !registered) null
                        else {
                            candidates.remove(network)
                            if (selected == network) selected = null
                            evaluate()
                        }
                    }
                    changed?.let(::notifyChange)
                }

                override fun onUnavailable() {
                    val changed = synchronized(lock) {
                        if (shutDown || !registered) null
                        else {
                            candidates.clear()
                            selected = null
                            evaluate()
                        }
                    }
                    changed?.let(::notifyChange)
                }
            }
            callback = observer
            registered = true
            try {
                connectivity.registerNetworkCallback(request, observer)
            } catch (_: RuntimeException) {
                callback = null
                registered = false
                candidates.clear()
                selected = null
                epoch.changed(null, null, false)
                return false
            }
            return true
        }
    }

    /** Must be invoked with lock held. Ignore unknown excess networks. */
    private fun addCandidate(network: Network): Candidate? {
        candidates[network]?.let { return it }
        if (candidates.size >= MAX_NETWORKS) return null
        return Candidate().also { candidates[network] = it }
    }

    private fun usable(value: Candidate?): Boolean {
        val cap = value?.caps ?: return false
        val props = value.links ?: return false
        return cap.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
            cap.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) &&
            cap.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN) &&
            !cap.hasTransport(NetworkCapabilities.TRANSPORT_VPN) &&
            PathMtuPolicy.safeTunMtu(
                readPhysicalMtu(props), ipv6Required = true) != null
    }

    /**
     * Some Android 16 OEM Wi-Fi implementations expose LinkProperties.mtu
     * as 0 despite a healthy validated Network. Read the MTU of the EXACT
     * OS-reported network interface in that case, never a guessed 1500.
     * A genuinely invalid or unavailable MTU still fails closed.
     */
    private fun readPhysicalMtu(properties: LinkProperties): Int? =
        PhysicalUnderlayMtu.read(properties)

    private fun preference(cap: NetworkCapabilities?): Int = when {
        cap?.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) == true -> 3
        cap?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true -> 2
        cap?.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) == true -> 1
        else -> 0
    }

    /** Return null when nothing changed; the callback must not be spammed. */
    private fun evaluate(): UnderlayMtuEpoch.State? {
        // Keep an already validated physical network to avoid gratuitous
        // handovers when mobile data stays up alongside Wi-Fi.
        val retained = selected?.takeIf { usable(candidates[it]) }
        val winner = retained ?: candidates.entries
            .asSequence()
            .filter { usable(it.value) }
            .maxWithOrNull(compareBy<Map.Entry<Network, Candidate>> {
                preference(it.value.caps)
            }.thenBy { it.key.networkHandle })
            ?.key
        selected = winner
        val mtu = winner?.let { candidates[it]?.links?.let(::readPhysicalMtu) }
        val before = epoch.snapshot()
        val after = epoch.changed(
            networkHandle = winner?.networkHandle,
            physicalMtu = mtu,
            internetValidated = winner != null,
        )
        return after.takeIf { it.generation != before.generation }
    }

    private fun notifyChange(state: UnderlayMtuEpoch.State) {
        // Caller should only enqueue a teardown, never block callbacks.
        runCatching { onEpochChanged(state) }
    }

    fun snapshot(): UnderlayMtuEpoch.State = epoch.snapshot()

    /**
     * Resolve the actual physical Network only for a verified generation.
     * Never return the current system default blindly: after starting the
     * VPN it may be our own virtual tunnel, not Wi-Fi or mobile data.
     */
    fun verifiedNetworkForEpoch(generation: Long): Network? =
        synchronized(lock) {
            if (shutDown || !registered) return@synchronized null
            val network = selected ?: return@synchronized null
            if (!usable(candidates[network])) return@synchronized null
            val current = epoch.snapshot()
            if (!current.validated || current.generation != generation ||
                current.networkHandle != network.networkHandle) null
            else network
        }

    override fun close() {
        val oldCallback: ConnectivityManager.NetworkCallback?
        val changed: UnderlayMtuEpoch.State?
        synchronized(lock) {
            if (shutDown) return
            shutDown = true
            oldCallback = callback
            callback = null
            registered = false
            candidates.clear()
            selected = null
            changed = evaluate()
        }
        oldCallback?.let { runCatching { connectivity.unregisterNetworkCallback(it) } }
        changed?.let(::notifyChange)
    }

    private companion object {
        const val MAX_NETWORKS = 8
    }
}
