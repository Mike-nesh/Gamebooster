package com.thapp.gamebooster.infrastructure.adb_wireless

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.ArrayDeque
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Discovers modern ADB pairing and TLS ports on the current LAN.
 * Discovery is an observation, never proof of an authenticated endpoint.
 * Legacy adb tcpip (API 24+) is opt-in and is NOT enabled by this manager.
 */
@Singleton
class AdbMdnsDiscoveryManager @Inject constructor(
    @param:ApplicationContext private val context: Context,
) {
    private val manager: NsdManager? get() = context.getSystemService(NsdManager::class.java)
    private val wifi: WifiManager? get() = context.applicationContext.getSystemService(WifiManager::class.java)
    private val mutable = MutableStateFlow<List<AdbDiscoveredService>>(emptyList())
    val services = mutable.asStateFlow()

    private data class Candidate(val service: NsdServiceInfo, val pairing: Boolean, val epoch: Long)
    private val pending = ArrayDeque<Candidate>()
    private val listeners = ArrayList<NsdManager.DiscoveryListener>(2)
    private var resolving = false
    private var epoch = 0L
    private var multicastLock: WifiManager.MulticastLock? = null

    @Synchronized
    fun start(): Boolean {
        if (listeners.isNotEmpty()) return true
        val nsd = manager ?: return false
        epoch++
        val current = epoch
        return try {
            // Multicast reception is needed by Android 7–12 NSD and by
            // various OEM implementations even on later Android versions.
            val lock = wifi?.createMulticastLock("gb-adb-mdns")
            lock?.setReferenceCounted(false)
            lock?.acquire()
            multicastLock = lock
            for (type in TYPES) {
                val pairing = type.contains("pairing")
                val listener = object : NsdManager.DiscoveryListener {
                    override fun onDiscoveryStarted(serviceType: String) = Unit
                    override fun onDiscoveryStopped(serviceType: String) = Unit
                    override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
                        synchronized(this@AdbMdnsDiscoveryManager) {
                            if (current == epoch) stop()
                        }
                    }
                    override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) = Unit
                    override fun onServiceFound(info: NsdServiceInfo) {
                        if (!info.serviceType.trimEnd('.').equals(type.trimEnd('.'), true)) return
                        synchronized(this@AdbMdnsDiscoveryManager) {
                            if (current != epoch || listeners.isEmpty()) return
                            // Prevent a malicious/misbehaving LAN from filling memory.
                            if (pending.size < 32) pending.addLast(Candidate(info, pairing, current))
                            resolveNext()
                        }
                    }
                    override fun onServiceLost(info: NsdServiceInfo) {
                        synchronized(this@AdbMdnsDiscoveryManager) {
                            if (current != epoch) return
                            mutable.value = mutable.value.filterNot {
                                it.instance == info.serviceName && it.pairing == pairing
                            }
                        }
                    }
                }
                // Register the listener before discoverServices: callbacks may be immediate.
                listeners.add(listener)
                nsd.discoverServices(type, NsdManager.PROTOCOL_DNS_SD, listener)
            }
            true
        } catch (_: Exception) {
            stop()
            false
        }
    }

    @Synchronized
    private fun resolveNext() {
        if (resolving || pending.isEmpty()) return
        val nsd = manager ?: return
        val candidate = pending.removeFirst()
        if (candidate.epoch != epoch) { resolveNext(); return }
        resolving = true
        val callback = object : NsdManager.ResolveListener {
            override fun onResolveFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
                complete(null)
            }
            override fun onServiceResolved(serviceInfo: NsdServiceInfo) {
                complete(serviceInfo)
            }
            private fun complete(resolved: NsdServiceInfo?) {
                synchronized(this@AdbMdnsDiscoveryManager) {
                    // Do not let an obsolete resolve callback corrupt a new scan.
                    if (candidate.epoch != epoch) return
                    resolving = false
                    if (resolved != null && resolved.port in 1..65535 &&
                        resolved.serviceName.length <= 200 &&
                        isLocalService(resolved)) {
                        val entry = AdbDiscoveredService(
                            instance = resolved.serviceName,
                            port = resolved.port,
                            pairing = candidate.pairing,
                            hostAddress = resolved.host?.hostAddress,
                        )
                        mutable.value = (mutable.value.filterNot {
                            it.instance == entry.instance && it.pairing == entry.pairing
                        } + entry).takeLast(32)
                    }
                    resolveNext()
                }
            }
        }
        try {
            nsd.resolveService(candidate.service, callback)
        } catch (_: Exception) {
            resolving = false
            resolveNext()
        }
    }


    /**
     * ADB connects through 127.0.0.1. A neighbouring phone's mDNS record
     * must never be mistaken for this device's pairing/connect service.
     */
    private fun isLocalService(service: NsdServiceInfo): Boolean {
        val host = service.host ?: return false
        if (host.isLoopbackAddress) return true
        return runCatching {
            val interfaces = java.net.NetworkInterface.getNetworkInterfaces()
                ?: return@runCatching false
            while (interfaces.hasMoreElements()) {
                val addresses = interfaces.nextElement().inetAddresses
                while (addresses.hasMoreElements()) {
                    if (addresses.nextElement().address.contentEquals(host.address)) {
                        return@runCatching true
                    }
                }
            }
            false
        }.getOrDefault(false)
    }
    @Synchronized
    fun stop() {
        epoch++
        val nsd = manager
        for (listener in listeners) runCatching { nsd?.stopServiceDiscovery(listener) }
        listeners.clear()
        pending.clear()
        // An obsolete resolve callback will be discarded by its epoch check.
        resolving = false
        mutable.value = emptyList()
        runCatching { multicastLock?.let { if (it.isHeld) it.release() } }
        multicastLock = null
    }

    companion object {
        const val PAIRING_SERVICE = "_adb-tls-pairing._tcp."
        const val CONNECT_SERVICE = "_adb-tls-connect._tcp."
        private val TYPES = listOf(PAIRING_SERVICE, CONNECT_SERVICE)
    }
}
