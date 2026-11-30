package com.thapp.gamebooster.engines.dns

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PrivateDnsTargetTest {
    private fun state(mode: PrivateDnsMode, host: String?, readable: Boolean = true) =
        PrivateDnsState(mode, host, null, mode.rawValue, host, readable, "test")

    @Test fun nonHostnameModesMatchTheDeleteCommand() {
        for (mode in listOf(PrivateDnsMode.OFF, PrivateDnsMode.OPPORTUNISTIC)) {
            assertNull(PrivateDnsTarget.specifier(mode, "dns.example.com"))
            assertTrue(PrivateDnsTarget.matches(state(mode, null), mode, null))
            assertFalse(PrivateDnsTarget.matches(state(mode, "dns.example.com"), mode, null))
            assertFalse(PrivateDnsTarget.matches(state(mode, ""), mode, null))
            assertFalse(PrivateDnsTarget.matches(state(mode, "dns.example.com"), mode, "dns.example.com"))
        }
    }

    @Test fun hostnameRequiresExactReadableReadback() {
        val target = PrivateDnsTarget.specifier(PrivateDnsMode.HOSTNAME, "  dns.example.com  ")
        assertEquals("dns.example.com", target)
        assertTrue(PrivateDnsTarget.matches(state(PrivateDnsMode.HOSTNAME, target), PrivateDnsMode.HOSTNAME, target))
        assertFalse(PrivateDnsTarget.matches(state(PrivateDnsMode.HOSTNAME, "other.example.com"), PrivateDnsMode
            .HOSTNAME, target))
        assertFalse(PrivateDnsTarget.matches(state(PrivateDnsMode.HOSTNAME, target, false), PrivateDnsMode
            .HOSTNAME, target))
        assertFalse(PrivateDnsTarget.matches(state(PrivateDnsMode.UNKNOWN, null), PrivateDnsMode.UNKNOWN, null))
    }

    @Test fun invalidOrUnrestorableHostnamesAreRejected() {
        for (host in listOf("", "localhost", "-bad.example", "bad-.example", "dns.example;id",
            "dns.example.com ", "a".repeat(64) + ".example", List(5) { "a".repeat(63) }.joinToString("."))) {
            assertFalse(host, PrivateDnsTarget.isValidHostname(host))
        }
        assertTrue(PrivateDnsTarget.isValidHostname("dns.example.com"))
        assertTrue(PrivateDnsTarget.isValidHostname(List(3) { "a".repeat(63) }.plus("a".repeat(61)).joinToString(".")))
    }
}
