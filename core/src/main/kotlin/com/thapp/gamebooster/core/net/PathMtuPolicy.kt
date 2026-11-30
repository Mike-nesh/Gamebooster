package com.thapp.gamebooster.core.net

/**
 * Conservative per-underlay MTU policy. This is pure JVM code; Android's
 * ConnectivityManager supplies observed MTUs and network identity.
 *
 * 1280 is the RFC 8200 IPv6 minimum MTU, not an OEM/model assumption.
 * An unknown MTU never silently becomes 1500 for an active relay.
 */
object PathMtuPolicy {
    const val IPV6_MIN_MTU = 1280
    const val IPV4_MIN_RELAY_MTU = 576
    const val MAX_TUN_MTU = 1500
    const val MAX_REASONABLE_UNDERLAY_MTU = 9000

    fun safeTunMtu(observedUnderlayMtu: Int?, ipv6Required: Boolean): Int? {
        val link = observedUnderlayMtu ?: return null
        if (link !in IPV4_MIN_RELAY_MTU..MAX_REASONABLE_UNDERLAY_MTU)
            return null
        if (ipv6Required && link < IPV6_MIN_MTU) return null
        return minOf(link, MAX_TUN_MTU).takeIf {
            it >= (if (ipv6Required) IPV6_MIN_MTU else IPV4_MIN_RELAY_MTU)
        }
    }

    /**
     * A relay handles only these bounds. No IPv4 fragmentation or IPv6
     * extension-header reconstruction is implied by a valid number.
     */
    fun pathMtu(family: Int, tunMtu: Int, underlayMtu: Int?): Int? {
        if (family != 4 && family != 6) return null
        if (tunMtu !in IPV6_MIN_MTU..MAX_TUN_MTU) return null
        val raw = underlayMtu ?: return null
        if (raw !in IPV4_MIN_RELAY_MTU..MAX_REASONABLE_UNDERLAY_MTU)
            return null
        val effective = minOf(tunMtu, raw)
        return effective.takeIf {
            it >= (if (family == 6) IPV6_MIN_MTU else IPV4_MIN_RELAY_MTU)
        }
    }
}

/**
 * One verified network epoch at a time. All changes require the higher-level
 * controller to tear down existing flows and re-evaluate permissions.
 * Does not identify networks by OEM interface names (wlan0, rmnet, etc.).
 */
class UnderlayMtuEpoch(
    private val preferredTunMtu: Int,
) {
    init { require(preferredTunMtu in 1280..1500) }

    data class State(
        val generation: Long,
        val networkHandle: Long?,
        val underlayMtu: Int?,
        val validated: Boolean,
        val effectiveTunMtu: Int?,
    )

    @Volatile private var state = State(
        generation = 0L, networkHandle = null,
        underlayMtu = null, validated = false, effectiveTunMtu = null,
    )

    @Synchronized
    fun changed(
        networkHandle: Long?,
        physicalMtu: Int?,
        internetValidated: Boolean,
    ): State {
        // At revision exhaustion permanently fail closed, including
        // duplicate callbacks. Never keep forwarding on an exhausted
        // epoch that cannot advance after the next network change.
        if (state.generation == Long.MAX_VALUE) {
            state = State(Long.MAX_VALUE, null, null, false, null)
            return state
        }
        val candidate = if (internetValidated && networkHandle != null &&
            networkHandle != 0L)
            PathMtuPolicy.safeTunMtu(physicalMtu, ipv6Required = true)
        else null
        val allowedHandle = if (candidate != null) networkHandle else null
        val allowedMtu = if (candidate != null) physicalMtu else null
        val allowedEffective = candidate?.coerceAtMost(preferredTunMtu)
        // Android may send the same capabilities/link properties many times.
        // Those are NOT handovers: never tear down a healthy TCP flow for
        // a duplicate callback with unchanged network identity and MTU.
        if (state.networkHandle == allowedHandle &&
            state.underlayMtu == allowedMtu &&
            state.validated == (candidate != null) &&
            state.effectiveTunMtu == allowedEffective) return state
        val next = state.generation + 1L
        state = State(
            generation = next,
            networkHandle = allowedHandle,
            underlayMtu = allowedMtu,
            validated = candidate != null,
            effectiveTunMtu = allowedEffective,
        )
        return state
    }

    fun snapshot(): State = state

    fun accepts(generation: Long, maxPacketSize: Int): Boolean {
        val observed = state
        val mtu = observed.effectiveTunMtu
        return observed.validated && observed.generation == generation &&
            mtu != null && maxPacketSize in 1..mtu
    }
}
