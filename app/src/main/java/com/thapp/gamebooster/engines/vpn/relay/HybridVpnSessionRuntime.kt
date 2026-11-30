package com.thapp.gamebooster.engines.vpn.relay

import android.net.VpnService
import android.os.ParcelFileDescriptor
import com.thapp.gamebooster.core.net.DnsDomainRules
import com.thapp.gamebooster.core.net.UnderlayMtuEpoch
import com.thapp.gamebooster.core.net.VpnTunSourceGuard
import com.thapp.gamebooster.core.net.VpnTransportReadiness
import com.thapp.gamebooster.engines.vpn.dns.DnsPacketGateway
import com.thapp.gamebooster.engines.vpn.policy.VpnForwardingPolicyVerifier
import java.io.Closeable
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest
import kotlin.coroutines.coroutineContext

/**
 * Full experimental transport lifecycle, separate from the production
 * BLOCK-only VPN service.
 *
 * This is the missing reader/monitor/coordinator assembly. It accepts only
 * an ALREADY established TUN and the exact packages added to Builder.
 * It does not grant VPN consent, VIP, protocol coverage or real-device
 * validation. All those gates must be truthfully validated by its owner.
 *
 * start() is suspending because physical Android Network callbacks arrive
 * asynchronously. It MUST be called off the UI thread. The caller owns
 * and closes the original TUN descriptor; runtime closes only duplicates.
 */
class HybridVpnSessionRuntime(
    private val service: VpnService,
    private val tun: ParcelFileDescriptor,
    private val configuredMtu: Int,
    expectedIpv4Address: ByteArray,
    expectedIpv6Address: ByteArray,
    private val appliedPackages: Set<String>,
    private val scope: VpnForwardingPolicyVerifier.Scope,
    private val verifier: VpnForwardingPolicyVerifier,
    private val dnsRules: DnsDomainRules,
    private val dnsPolicyUpdates: Flow<DnsDomainRules>,
    private val readiness: () -> VpnTransportReadiness,
    private val onFatal: (IOException) -> Unit,
    private val debugExperiment: Boolean = false,
    private val debugNativeRequested: Boolean = false,
    private val debugNativeMixedRequested: Boolean = false,
) : Closeable {
    init {
        require(!debugNativeMixedRequested || debugNativeRequested)
        require(!debugNativeRequested || debugExperiment)
        require(configuredMtu in 1280..1500)
        require(appliedPackages.isNotEmpty())
        require(appliedPackages == scope.capturedPackages)
    }

    data class Snapshot(
        val running: Boolean,
        val underlayGeneration: Long?,
        val underlayNetworkHandle: Long?,
        val input: HybridTunPacketReader.Snapshot?,
        val transport: HybridVpnTransportCoordinator.Counters?,
        val native: NativeCounters? = null,
    )

    data class NativeCounters(
        val active: Boolean,
        val forwardedToNative: Long,
        val deliveredToAndroid: Long,
        val refusedLocally: Long,
        val dropped: Long,
        val shapedUploadBytes: Long = 0L,
        val shapedDownloadBytes: Long = 0L,
        val limitedUidCount: Int = 0,
        val delayedIngress: Long = 0L,
        val delayedReplies: Long = 0L,
        val pendingUploadPackets: Int = 0,
        val pendingDownloadPackets: Int = 0,
        val pendingUploadUids: Int = 0,
        val pendingDownloadUids: Int = 0,
        val queueOverflows: Long = 0L,
        val inspectedBytes: Long = 0L,
        val forwardedBytes: Long = 0L,
        val deliveredBytes: Long = 0L,
    )

    private val sourceGuard = VpnTunSourceGuard(expectedIpv4Address, expectedIpv6Address)
    private val nativeV4Address = expectedIpv4Address.copyOf()
    private val nativeV6Address = expectedIpv6Address.copyOf()
    private val ownershipLock = Any()
    private val started = AtomicBoolean(false)
    private val closed = AtomicBoolean(false)
    private val faultSent = AtomicBoolean(false)
    private val watchdogScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    @Volatile private var watchdog: Job? = null
    @Volatile private var dnsWatcher: Job? = null
    private val epoch = UnderlayMtuEpoch(configuredMtu)
    @Volatile private var boundGeneration: Long? = null
    @Volatile private var transport: HybridVpnTransportCoordinator? = null
    @Volatile private var nativeSession: NativeDebugVpnSession? = null
    @Volatile private var input: HybridTunPacketReader? = null

    private val monitor = UnderlayConnectivityMonitor(service, epoch) { state ->
        val bound = boundGeneration
        if (bound != null && bound != state.generation && !closed.get()) {
            notifyFatal(IOException("El enlace físico de la VPN ha cambiado."))
        }
    }

    suspend fun start(): Boolean = try {
        withContext(Dispatchers.IO) {
        if (!started.compareAndSet(false, true) || closed.get()) {
            return@withContext false
        }
        // All booleans default to false. Neither a debug build nor
        // successful compilation upgrades readiness to true.
        if (!isReady() || !monitor.start()) {
            if (com.thapp.gamebooster.BuildConfig.DEBUG)
                android.util.Log.w("GBVpnLab", "startup rejected: readiness or network monitor")
            close()
            return@withContext false
        }
        val selected = withTimeoutOrNull(UNDERLAY_DISCOVERY_MILLIS) {
            var result: Pair<UnderlayMtuEpoch.State, android.net.Network>? = null
            while (coroutineContext.isActive && !closed.get() && isReady()) {
                val state = epoch.snapshot()
                val network = monitor.verifiedNetworkForEpoch(state.generation)
                if (network != null && state.validated &&
                    state.effectiveTunMtu != null &&
                    state.effectiveTunMtu in 1280..configuredMtu) {
                    result = state to network
                    break
                }
                delay(DISCOVERY_POLL_MILLIS)
            }
            result
        }
        if (selected == null || closed.get()) {
            if (com.thapp.gamebooster.BuildConfig.DEBUG)
                android.util.Log.w("GBVpnLab", "startup rejected: physical underlay unavailable")
            close()
            return@withContext false
        }

        val (networkEpoch, network) = selected
        // Keep Android's VPN underlay accounting aligned with the exact
        // physical network to which the protected sockets are bound.
        if (!runCatching {
                service.setUnderlyingNetworks(arrayOf(network))
            }.getOrDefault(false)) {
            if (com.thapp.gamebooster.BuildConfig.DEBUG)
                android.util.Log.w("GBVpnLab", "startup rejected: underlying network not accepted")
            close()
            return@withContext false
        }
        if (debugNativeRequested) {
            // Only the explicit one-app DEBUG diagnostic can enter this
            // path. The release backend is an inert stub, not a fallback.
            val instance = NativeDebugVpnBackend.start(
                service = service,
                tunnel = tun,
                mtu = configuredMtu,
                ipv4Source = nativeV4Address,
                ipv6Source = nativeV6Address,
                captured = appliedPackages,
                scope = scope,
                verifier = verifier,
                physicalNetwork = network,
                epoch = epoch,
                expectedGeneration = networkEpoch.generation,
                rules = dnsRules,
                ready = {
                    !closed.get() && isReady() &&
                        epoch.snapshot().generation == networkEpoch.generation
                },
                onFatal = ::notifyFatal,
                mixed = debugNativeMixedRequested,
            )
            if (instance == null) {
                if (com.thapp.gamebooster.BuildConfig.DEBUG)
                    android.util.Log.w("GBVpnLab", "startup rejected: native backend unavailable")
                close()
                return@withContext false
            }
            val acceptedNative = synchronized(ownershipLock) {
                if (closed.get()) false else {
                    nativeSession = instance
                    boundGeneration = networkEpoch.generation
                    true
                }
            }
            if (!acceptedNative) {
                instance.close()
                return@withContext false
            }
            dnsWatcher = watchdogScope.launch {
                try {
                    dnsPolicyUpdates.collectLatest { rules ->
                        if (!closed.get()) instance.updateDnsRules(rules)
                    }
                } catch (_: CancellationException) {
                    // Normal stop.
                } catch (_: Exception) {
                    notifyFatal(IOException("No se pudo actualizar DNS nativo."))
                }
            }
            watchdog = watchdogScope.launch {
                while (isActive && !closed.get()) {
                    delay(WATCHDOG_INTERVAL_MILLIS)
                    if (closed.get()) break
                    if (!isReady() ||
                        !verifier.isScopeStillCurrent(scope.revision) ||
                        epoch.snapshot().generation != networkEpoch.generation ||
                        !instance.isOperational()) {
                        notifyFatal(IOException(
                            "La VPN nativa perdió permiso, red o transporte."))
                        break
                    }
                }
            }
            return@withContext true
        }

        val binder = VerifiedUnderlaySocketBinder(
            service, network, epoch, networkEpoch.generation)
        val instance = HybridVpnTransportCoordinator(
            tun = tun,
            mtu = configuredMtu,
            configuredAllowedPackages = appliedPackages,
            scope = scope,
            verifier = verifier,
            dnsGateway = DnsPacketGateway(dnsRules),
            underlayMtu = epoch,
            readiness = readiness,
            debugExperiment = debugExperiment,
            socketBinder = binder,
            sourceGuard = sourceGuard,
            fatalError = ::notifyFatal,
        )
        val acceptedTransport = synchronized(ownershipLock) {
            if (closed.get()) false else {
                transport = instance
                boundGeneration = networkEpoch.generation
                true
            }
        }
        if (!acceptedTransport) {
            instance.close()
            return@withContext false
        }
        if (closed.get() || !isReady() || !instance.start() ||
            epoch.snapshot().generation != networkEpoch.generation) {
            close()
            return@withContext false
        }
        val reader = try {
            HybridTunPacketReader(
                tun, configuredMtu,
                transportReady = {
                    !closed.get() && isReady() &&
                        epoch.snapshot().generation == networkEpoch.generation &&
                        verifier.isScopeStillCurrent(scope.revision) &&
                        instance.counters().running
                },
                acceptPacket = instance::offerTunPacket,
                onStoppedUnexpectedly = ::notifyFatal,
            )
        } catch (_: IOException) {
            close()
            return@withContext false
        }
        val acceptedReader = synchronized(ownershipLock) {
            if (closed.get()) false else { input = reader; true }
        }
        if (!acceptedReader) {
            reader.close()
            return@withContext false
        }
        if (closed.get() || !reader.start() ||
            epoch.snapshot().generation != networkEpoch.generation) {
            close()
            return@withContext false
        }
        // Revocation must stop a quiet TUN as well as a busy one. No
        // incoming packet is required to detect expiry or policy edits.
        // DNS suffix changes apply to the running selector immediately;
        // no old positive DNS cache is reused across a policy edit.
        dnsWatcher = watchdogScope.launch {
            try {
                dnsPolicyUpdates.collectLatest { rules ->
                    if (!closed.get()) instance.updateDnsRules(rules)
                }
            } catch (_: CancellationException) {
                // Normal shutdown.
            } catch (_: Exception) {
                notifyFatal(IOException("No se pudo actualizar la política DNS."))
            }
        }
        watchdog = watchdogScope.launch {
            while (isActive && !closed.get()) {
                delay(WATCHDOG_INTERVAL_MILLIS)
                if (closed.get()) break
                if (!isReady() ||
                    !verifier.isScopeStillCurrent(scope.revision) ||
                    epoch.snapshot().generation != networkEpoch.generation ||
                    instance.counters().running != true ||
                    reader.snapshot().running != true) {
                    notifyFatal(IOException(
                        "La autorización, el enlace o el túnel VPN se perdió."))
                    break
                }
            }
        }
        true
        }
    } catch (error: CancellationException) {
        close()
        throw error
    } catch (_: RuntimeException) {
        close()
        false
    }

    fun snapshot(): Snapshot {
        val native = nativeSession?.snapshot()
        return Snapshot(
            running = !closed.get() && if (debugNativeRequested)
                nativeSession?.isOperational() == true
            else input?.snapshot()?.running == true &&
                transport?.counters()?.running == true,
            underlayGeneration = boundGeneration,
            underlayNetworkHandle = epoch.snapshot().networkHandle,
            input = input?.snapshot(),
            transport = transport?.counters(),
            native = native?.let {
                NativeCounters(
                    it.active, it.forwardedToNative,
                    it.deliveredToAndroid, it.refusedLocally, it.dropped,
                    it.shapedUploadBytes, it.shapedDownloadBytes,
                    it.limitedUidCount, it.delayedIngress, it.delayedReplies,
                    it.pendingUploadPackets, it.pendingDownloadPackets,
                    it.pendingUploadUids, it.pendingDownloadUids,
                    it.queueOverflows,
                    it.inspectedBytes, it.forwardedBytes, it.deliveredBytes,
                )
            },
        )
    }

    private fun isReady(): Boolean = runCatching {
        val snapshot = readiness()
        // The isolated native DEBUG lab is a staged bootstrap: the exact
        // allowlist is checked by the assembler and installed by the native
        // policy verifier, while TCP/UDP relays are created only in start().
        // Requiring those relays to be ready before start() deadlocks the lab.
        // Never set production certification booleans or bypass consent.
        when {
            debugExperiment && debugNativeRequested ->
                snapshot.userConsentedToVpn && snapshot.vipAuthorized
            debugExperiment -> snapshot.canRunDebugExperiment
            else -> snapshot.canForwardNetworkTraffic
        }
    }.getOrDefault(false)

    /**
     * Only one asynchronous teardown is scheduled; callbacks from Android
     * ConnectivityManager and the TUN writer must never block each other.
     */
    private fun notifyFatal(reason: IOException) {
        if (!closed.get() && faultSent.compareAndSet(false, true)) {
            Thread({
                close()
                runCatching { onFatal(reason) }
            }, "gb-vpn-hybrid-failsafe").apply {
                isDaemon = true
                start()
            }
        }
    }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        boundGeneration = null
        watchdog?.cancel()
        watchdog = null
        dnsWatcher?.cancel()
        dnsWatcher = null
        watchdogScope.cancel()
        verifier.revokeIfRevision(scope.revision)
        val (reader, coordinator, native) = synchronized(ownershipLock) {
            val owned = Triple(input, transport, nativeSession)
            input = null
            transport = null
            nativeSession = null
            owned
        }
        runCatching { reader?.close() }
        runCatching { coordinator?.close() }
        runCatching { native?.close() }
        runCatching { monitor.close() }
        // VpnService retains ownership of tun. Its service lifecycle closes
        // tun and the foreground notification after this runtime stops.
    }

    private companion object {
        const val UNDERLAY_DISCOVERY_MILLIS = 4_000L
        const val DISCOVERY_POLL_MILLIS = 50L
        const val WATCHDOG_INTERVAL_MILLIS = 250L
    }
}
