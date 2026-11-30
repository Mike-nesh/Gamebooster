package com.thapp.gamebooster.engines.vpn.dns

import com.thapp.gamebooster.core.net.DnsDomainRules
import com.thapp.gamebooster.core.net.DnsResponseCache
import com.thapp.gamebooster.core.net.DnsWireCodec
import com.thapp.gamebooster.core.net.UdpPacketCodec
import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicLong

/**
 * Optional DNS UDP/53 fast-path for the FUTURE full TUN transport only.
 *
 * DNS flows MUST first pass VpnForwardingPolicyVerifier. This class never
 * creates a socket, reroutes DNS to hardcoded resolvers or changes Android
 * Private DNS. Non-DNS/DoT/DoH is outside its scope.
 *
 * All calls happen on one UDP Selector owner thread, except updateRules.
 */
class DnsPacketGateway(
    initialRules: DnsDomainRules = DnsDomainRules(),
    private val cache: DnsResponseCache = DnsResponseCache(),
) {
    sealed interface QueryDecision {
        data class LocalReply(val byteCount: Int) : QueryDecision
        data class Forward(val question: DnsWireCodec.Question) : QueryDecision
        data object Reject : QueryDecision
    }

    data class Stats(
        val cacheHits: Long,
        val deniedDomains: Long,
        val forwardedQueries: Long,
        val invalidQueries: Long,
        val invalidResponses: Long,
    )

    @Volatile private var rules = initialRules
    private val cacheHits = AtomicLong()
    private val deniedDomains = AtomicLong()
    private val forwardedQueries = AtomicLong()
    private val invalidQueries = AtomicLong()
    private val invalidResponses = AtomicLong()

    fun updateRules(value: DnsDomainRules) {
        rules = value
        cache.clear() // Never reuse unfiltered data across policy changes.
    }

    fun query(
        resolverFlow: UdpPacketCodec.FlowKey,
        packet: ByteBuffer,
        payloadStart: Int,
        payloadBytes: Int,
        localReply: ByteBuffer,
    ): QueryDecision {
        if (resolverFlow.destinationPort != DNS_PORT) return QueryDecision.Reject
        val parsed = (
            DnsWireCodec.readQuery(packet, payloadStart, payloadBytes)
                ?: DnsWireCodec.readQueryOpaque(
                    packet, payloadStart, payloadBytes)
        ) ?: run {
                invalidQueries.incrementAndGet()
                return QueryDecision.Reject
            }
        if (rules.denies(parsed.name)) {
            deniedDomains.incrementAndGet()
            val size = DnsWireCodec.writeNxDomain(parsed, localReply)
            return if (size > 0) QueryDecision.LocalReply(size)
            else QueryDecision.Reject
        }
        val size = cache.lookup(resolver(resolverFlow), parsed, localReply)
        if (size > 0) {
            cacheHits.incrementAndGet()
            return QueryDecision.LocalReply(size)
        }
        forwardedQueries.incrementAndGet()
        return QueryDecision.Forward(parsed)
    }

    /**
     * Called only on an already-connected, protected UDP socket.
     * Invalid/unassociated DNS messages are dropped rather than delivered
     * to the application as trusted responses.
     */
    fun response(
        resolverFlow: UdpPacketCodec.FlowKey,
        outstanding: DnsWireCodec.Question?,
        packet: ByteBuffer,
        payloadBytes: Int,
    ): Boolean {
        if (resolverFlow.destinationPort != DNS_PORT ||
            outstanding == null ||
            rules.denies(outstanding.name) ||
            !DnsWireCodec.matchesReply(outstanding, packet, 0, payloadBytes)) {
            invalidResponses.incrementAndGet()
            return false
        }
        cache.put(resolver(resolverFlow), outstanding, packet, 0, payloadBytes)
        return true
    }

    fun snapshot(): Stats = Stats(
        cacheHits.get(), deniedDomains.get(),
        forwardedQueries.get(), invalidQueries.get(),
        invalidResponses.get(),
    )

    fun clear() = cache.clear()

    private fun resolver(flow: UdpPacketCodec.FlowKey) =
        DnsResponseCache.Resolver(
            version = flow.version,
            destinationHigh = flow.destinationHigh,
            destinationLow = flow.destinationLow,
            destinationPort = flow.destinationPort,
            sourceHigh = flow.sourceHigh,
            sourceLow = flow.sourceLow,
            sourcePort = flow.sourcePort,
        )

    private companion object { const val DNS_PORT = 53 }
}
