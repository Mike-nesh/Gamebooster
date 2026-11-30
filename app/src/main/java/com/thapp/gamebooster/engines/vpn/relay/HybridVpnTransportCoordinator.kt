package com.thapp.gamebooster.engines.vpn.relay

import android.os.ParcelFileDescriptor
import com.thapp.gamebooster.core.net.TcpPacketCodec
import com.thapp.gamebooster.core.net.UdpPacketCodec
import com.thapp.gamebooster.core.net.UidBandwidthLimiter
import com.thapp.gamebooster.core.net.VpnIngressPreflight
import com.thapp.gamebooster.core.net.VpnTunSourceGuard
import com.thapp.gamebooster.core.net.FlowQosClass
import com.thapp.gamebooster.core.net.IcmpTooBigCodec
import com.thapp.gamebooster.core.net.UnderlayMtuEpoch
import com.thapp.gamebooster.core.net.DnsDomainRules
import com.thapp.gamebooster.engines.vpn.dns.DnsPacketGateway
import com.thapp.gamebooster.engines.vpn.PacketRefuser
import com.thapp.gamebooster.core.net.VpnTransportReadiness
import com.thapp.gamebooster.engines.vpn.policy.VpnForwardingPolicyVerifier
import java.io.Closeable
import java.io.IOException
 import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * Coordinates ONE TCP relay, ONE UDP relay and ONE serialized TUN writer.
 *
 * This class does NOT open a VPN, request consent, change the OS allowlist
 * or elevate privileges. It requires an already established TUN descriptor,
 * the exact allowlist used when that interface was established, and an
 * independently validated runtime policy/permission state.
 *
 * IMPORTANT: BLOCK-only production service does not instantiate this
 * coordinator. An unvalidated transport remains entirely disabled.
 */
class HybridVpnTransportCoordinator(
    private val tun: ParcelFileDescriptor,
    private val mtu: Int,
    private val configuredAllowedPackages: Set<String>,
    private val scope: VpnForwardingPolicyVerifier.Scope,
    private val verifier: VpnForwardingPolicyVerifier,
    private val dnsGateway: DnsPacketGateway,
    private val underlayMtu: UnderlayMtuEpoch,
    private val readiness: () -> VpnTransportReadiness = { VpnTransportReadiness() },
    private val debugExperiment: Boolean = false,
    // No arbitrary protect-only callback: every socket must be both
    // excluded from VPN recursion AND bound to the validated underlay.
    private val socketBinder: VerifiedUnderlaySocketBinder,
    private val sourceGuard: VpnTunSourceGuard,
    // The verifier, never a caller-supplied callback, classifies each
    // packet's OS-confirmed UID. THROTTLE requires an installed bucket.
    private val rateLimiter: UidBandwidthLimiter = UidBandwidthLimiter(),
    private val fatalError: (IOException) -> Unit = {},
) : Closeable {
    init {
        require(mtu in 1280..1500)
        require(configuredAllowedPackages.isNotEmpty())
        require(configuredAllowedPackages == scope.capturedPackages)
    }

    data class Counters(
        val running: Boolean,
        val tcpConnections: Int,
        val udpFlows: Int,
        val repliesWritten: Long,
        val repliesDropped: Long,
        val unknownProtocolsRejected: Long,
        val dnsCacheHits: Long,
        val dnsBlockedDomains: Long,
        val dnsInvalidResponses: Long,
        val icmpMtuResponses: Long,
        val oversizedRejected: Long,
        val qosUploadBytes: Long,
        val qosDownloadBytes: Long,
        val qosDeniedReservations: Long,
        val qosLimitedUids: Int,
        val malformedPacketsRejected: Long,
        val fragmentsRejected: Long,
        val ipv6ExtensionsRejected: Long,
        val spoofedSourceRejected: Long,
        val explicitlyBlockedPackets: Long,
        val explicitlyRefusedReplies: Long,
    )

    private val closed = AtomicBoolean(false)
    private val active = AtomicBoolean(false)
    private val rejectedProtocols = AtomicLong()
    private val rejectedMalformed = AtomicLong()
    private val rejectedFragments = AtomicLong()
    private val rejectedIpv6Extensions = AtomicLong()
    private val rejectedSpoofedSource = AtomicLong()
    private val blockedIngress = AtomicLong()
    private val blockedReplies = AtomicLong()
    private val mixedPolicyLock = Any()
    private val mixedTcpView = TcpPacketCodec.View()
    private val mixedUdpView = UdpPacketCodec.View()
    private val mixedUdpKey = UdpPacketCodec.FlowKey()
    private val blockedReply = ByteBuffer.allocateDirect(mtu)
    private val icmpMtuResponses = AtomicLong()
    private val oversizedRejected = AtomicLong()
    private val icmpBuffer = ByteBuffer.allocateDirect(
        IcmpTooBigCodec.MAX_OUTPUT_BYTES)
    @Volatile private var verifiedNetworkEpoch: Long? = null
    @Volatile private var replies: TunReplyQueue? = null
    @Volatile private var tcp: ProtectedTcpRelay? = null
    @Volatile private var udp: ProtectedUdpRelay? = null

    private fun authorizedTransport(): Boolean = runCatching {
        val state = readiness()
        if (debugExperiment) state.canRunDebugExperiment
        else state.canForwardNetworkTraffic
    }.getOrDefault(false)

    /**
     * This handshake can succeed only AFTER external instrumented testing
     * and coverage verification have been recorded as true by the caller.
     *
     * The source code in this phase does not assert any of those values.
     */
    @Synchronized
    fun start(): Boolean {
        if (closed.get()) return false
        if (active.get()) return true
        val authorized = try {
            authorizedTransport()
        } catch (_: RuntimeException) {
            false
        }
        if (!authorized) return false
        val link = underlayMtu.snapshot()
        val transportMtu = link.effectiveTunMtu ?: return false
        if (!link.validated || transportMtu !in 1280..mtu) return false
        verifiedNetworkEpoch = link.generation
        if (!verifier.installHybridVerified(
                scope,
                actualVpnAllowedPackages = configuredAllowedPackages,
                fullTransportReady = true,
                limiter = rateLimiter,
            )) {
            verifiedNetworkEpoch = null
            return false
        }

        try {
            val writer = TunReplyQueue(tun, mtu) { problem ->
                // No success/fallback claims on broken TUN writes.
                active.set(false)
                close()
                runCatching { fatalError(problem) }
            }
            replies = writer

            val gate = {
                active.get() && !closed.get() &&
                    underlayStillVerified() &&
                    verifier.isScopeStillCurrent(scope.revision) &&
                    runCatching {
                        authorizedTransport()
                    }.getOrDefault(false)
            }
            val tcpInstance = ProtectedTcpRelay(
                protectSocket = socketBinder::protectTcp,
                transportReady = gate,
                permitFlow = {
                    verifier.permitTcp(
                        key = it,
                        transportReady = gate(),
                        expectedRevision = scope.revision,
                    )
                },
                offerTunReply = { packet, length ->
                    gate() && writer.offer(packet, length)
                },
                classifyQos = {
                    if (gate()) verifier.classifyTcp(
                        it, transportReady = true,
                        expectedRevision = scope.revision)
                    else FlowQosClass.Denied
                },
                limiter = rateLimiter,
                mtu = transportMtu,
            )
            val udpInstance = ProtectedUdpRelay(
                protectSocket = socketBinder::protectUdp,
                transportReady = gate,
                permitFlow = {
                    verifier.permitUdp(
                        key = it,
                        transportReady = gate(),
                        expectedRevision = scope.revision,
                    )
                },
                offerTunReply = { packet, length ->
                    gate() && writer.offer(packet, length)
                },
                classifyQos = {
                    if (gate()) verifier.classifyUdp(
                        it, transportReady = true,
                        expectedRevision = scope.revision)
                    else FlowQosClass.Denied
                },
                limiter = rateLimiter,
                dnsGateway = dnsGateway,
                mtu = transportMtu,
            )
            tcp = tcpInstance
            udp = udpInstance
            active.set(true)
            if (!tcpInstance.start() || !udpInstance.start() || !gate()) {
                close()
                return false
            }
            return true
        } catch (_: IOException) {
            close()
            return false
        } catch (_: RuntimeException) {
            close()
            return false
        }
    }

    /**
     * TUN reader calls this only when the full controller is RUNNING.
     * The actual TCP/UDP packet codec validates IP lengths and checksums.
     * Other IP protocols are intentionally denied, not guessed or leaked.
     */
    fun offerTunPacket(packet: ByteBuffer, length: Int): Boolean {
        if (!active.get() || closed.get() ||
            length !in 20..mtu || packet.limit() < length ||
            !authorizedTransport()) return false
        if (!underlayStillVerified() ||
            !verifier.isScopeStillCurrent(scope.revision)) {
            // A changed network must not reuse a connection bound to
            // the old path. The future service owner closes the proxy.
            active.set(false)
            verifier.revokeIfRevision(scope.revision)
            dnsGateway.clear()
            return false
        }
        val effective = underlayMtu.snapshot().effectiveTunMtu ?: return false
        // Reject source addresses not actually assigned to this exact TUN
        // BEFORE generating ICMP or resolving the purported flow owner.
        if (!sourceGuard.accepts(packet, length)) {
            rejectedSpoofedSource.incrementAndGet()
            return false
        }
        val inspection = VpnIngressPreflight.inspect(packet, length, effective)
        if (inspection == VpnIngressPreflight.Result.TOO_BIG) {
            synchronized(icmpBuffer) {
                val written = IcmpTooBigCodec.encode(
                    packet, length, effective, icmpBuffer)
                if (written > 0 &&
                    underlayStillVerified() &&
                    replies?.offer(icmpBuffer, written) == true) {
                    icmpMtuResponses.incrementAndGet()
                    return true
                }
            }
            oversizedRejected.incrementAndGet()
            return false
        }
        // A single Android TUN captures BLOCK + ALLOW + THROTTLE.
        // An exact, OS-confirmed BLOCK is refused LOCALLY; unknown or
        // stale owners always drop and can never be forwarded by a relay.
        if (scope.blockedPackages.isNotEmpty()) {
            val handled = inspectMixedPolicy(packet, length, inspection, effective)
            if (handled != null) return handled
        }
        return when (inspection) {
            VpnIngressPreflight.Result.TCP ->
                tcp?.offerTunPacket(packet, length) == true
            VpnIngressPreflight.Result.UDP ->
                udp?.offerTunPacket(packet, length) == true
            VpnIngressPreflight.Result.FRAGMENT -> {
                rejectedFragments.incrementAndGet()
                false
            }
            VpnIngressPreflight.Result.IPV6_EXTENSION -> {
                rejectedIpv6Extensions.incrementAndGet()
                false
            }
            VpnIngressPreflight.Result.UNSUPPORTED_PROTOCOL -> {
                rejectedProtocols.incrementAndGet()
                false
            }
            VpnIngressPreflight.Result.MALFORMED -> {
                rejectedMalformed.incrementAndGet()
                false
            }
            VpnIngressPreflight.Result.TOO_BIG -> false
        }
    }

    /**
     * Return true when an explicitly BLOCKed packet is consumed, false
     * when ownership/policy cannot be verified, or null when permitted
     * ALLOW/THROTTLE traffic may continue to the TCP/UDP relays.
     *
     * This is the only point that can create an immediate RST/ICMP refusal
     * inside a mixed VPN. Refusal is never attempted for unknown UIDs:
     * that might misrepresent one application's policy as another's.
     */
    private fun inspectMixedPolicy(
        packet: ByteBuffer,
        length: Int,
        inspection: VpnIngressPreflight.Result,
        effectiveMtu: Int,
    ): Boolean? = synchronized(mixedPolicyLock) {
        val classification = when (inspection) {
            VpnIngressPreflight.Result.TCP -> {
                if (!mixedTcpView.parse(packet, length)) {
                    rejectedMalformed.incrementAndGet()
                    return@synchronized false
                }
                verifier.classifyTcp(
                    TcpPacketCodec.keyOf(mixedTcpView),
                    transportReady = active.get() && underlayStillVerified(),
                    expectedRevision = scope.revision,
                )
            }
            VpnIngressPreflight.Result.UDP -> {
                if (!mixedUdpView.parse(packet, length)) {
                    rejectedMalformed.incrementAndGet()
                    return@synchronized false
                }
                verifier.classifyUdp(
                    mixedUdpKey.from(mixedUdpView),
                    transportReady = active.get() && underlayStillVerified(),
                    expectedRevision = scope.revision,
                )
            }
            else -> return@synchronized null
        }
        when (classification) {
            FlowQosClass.Blocked -> {
                blockedIngress.incrementAndGet()
                blockedReply.clear()
                val size = runCatching {
                    PacketRefuser.refusal(packet, length, blockedReply)
                }.getOrDefault(0)
                if (size > 0 && size <= effectiveMtu &&
                    replies?.offer(blockedReply, size) == true) {
                    blockedReplies.incrementAndGet()
                }
                // The packet was consumed locally, regardless of whether
                // a valid RST/ICMP response could be generated.
                true
            }
            FlowQosClass.Denied -> false
            FlowQosClass.Unmetered,
            is FlowQosClass.Limited -> null
        }
    }

    /**
     * A connectivity callback must dispatch this on a service-owned
     * coroutine/thread, NOT block ConnectivityManager's callback thread.
     */
    fun onNetworkInvalidated() {
        active.set(false)
        close()
    }

    private fun underlayStillVerified(): Boolean {
        val startEpoch = verifiedNetworkEpoch ?: return false
        val current = underlayMtu.snapshot()
        return current.validated && current.generation == startEpoch &&
            current.effectiveTunMtu in 1280..mtu
    }

    /** Invalidate positive DNS entries when the user modifies policies. */
    fun updateDnsRules(newRules: DnsDomainRules) {
        dnsGateway.updateRules(newRules)
    }

    fun counters(): Counters {
        val tcpState = tcp?.snapshot()
        val udpState = udp?.snapshot()
        val dnsState = dnsGateway.snapshot()
        val qos = rateLimiter.snapshot()
        return Counters(
            running = active.get() && !closed.get() &&
                tcpState?.active == true && udpState?.running == true &&
                replies?.isOperational() == true,
            tcpConnections = tcpState?.connections ?: 0,
            udpFlows = udpState?.activeFlows ?: 0,
            repliesWritten = replies?.packetsWritten() ?: 0L,
            repliesDropped = replies?.packetsDropped() ?: 0L,
            unknownProtocolsRejected = rejectedProtocols.get(),
            dnsCacheHits = dnsState.cacheHits,
            dnsBlockedDomains = dnsState.deniedDomains,
            dnsInvalidResponses = dnsState.invalidResponses,
            icmpMtuResponses = icmpMtuResponses.get(),
            oversizedRejected = oversizedRejected.get(),
            qosUploadBytes = qos.uploadBytes,
            qosDownloadBytes = qos.downloadBytes,
            qosDeniedReservations = qos.deniedReservations,
            qosLimitedUids = qos.configuredUids,
            malformedPacketsRejected = rejectedMalformed.get(),
            fragmentsRejected = rejectedFragments.get(),
            ipv6ExtensionsRejected = rejectedIpv6Extensions.get(),
            spoofedSourceRejected = rejectedSpoofedSource.get(),
            explicitlyBlockedPackets = blockedIngress.get(),
            explicitlyRefusedReplies = blockedReplies.get(),
        )
    }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        active.set(false)
        verifiedNetworkEpoch = null
        // Revocation must happen before closing sockets, so no selector
        // iteration can authorize another packet after this point.
        verifier.revokeIfRevision(scope.revision)
        dnsGateway.clear()
        rateLimiter.clear()
        val (currentTcp, currentUdp, currentWriter) = synchronized(this) {
            val owned = Triple(tcp, udp, replies)
            tcp = null
            udp = null
            replies = null
            owned
        }
        runCatching { currentTcp?.close() }
        runCatching { currentUdp?.close() }
        runCatching { currentWriter?.close() }
        // TUN descriptor remains owned by the VpnService; never close it.
    }
}
