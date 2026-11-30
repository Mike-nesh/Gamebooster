package com.thapp.gamebooster.core.net

import java.nio.ByteBuffer

/**
 * TUN ingress source anti-spoofing. A packet forwarded by this VPN must
 * originate from one of the exact IP addresses installed by its Builder.
 *
 * Android's per-app VPN routes do not make an arbitrary source IP a
 * trusted UID. A forged source could otherwise confuse OS owner lookup,
 * policy accounting, TCP flow identity, and reply routing.
 *
 * Byte arrays are copied at construction and never exposed. No allocation
 * in accepts(): the guard is used before an experimental relay sees data.
 */
class VpnTunSourceGuard(
    expectedV4: ByteArray,
    expectedV6: ByteArray,
) {
    private val ipv4 = expectedV4.copyOf()
    private val ipv6 = expectedV6.copyOf()

    init {
        require(ipv4.size == 4 && ipv6.size == 16)
        require(ipv4.any { it.toInt() != 0 })
        require(ipv6.any { it.toInt() != 0 })
    }

    fun accepts(packet: ByteBuffer, length: Int): Boolean {
        if (packet.position() != 0 || length < 20 ||
            length > packet.limit()) return false
        return when ((packet.get(0).toInt() ushr 4) and 15) {
            4 -> {
                if (length < 20) return false
                for (i in 0..3) {
                    if (packet.get(12 + i) != ipv4[i]) return false
                }
                true
            }
            6 -> {
                if (length < 40) return false
                for (i in 0..15) {
                    if (packet.get(8 + i) != ipv6[i]) return false
                }
                true
            }
            else -> false
        }
    }
}
