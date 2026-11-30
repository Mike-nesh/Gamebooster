package com.thapp.gamebooster.domain.policies.topology

import com.thapp.gamebooster.domain.models.compat.ProbeState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NetworkProbeParserTest {
    @Test
    fun rejectsAmbiguousOrDeniedCommandSupport() {
        assertEquals(ProbeState.UNVERIFIED,
            NetworkProbeParser.help(false, "Usage: set firewall").state)
        assertEquals(ProbeState.UNVERIFIED,
            NetworkProbeParser.help(true, "permission denied").state)
        assertEquals(ProbeState.UNVERIFIED,
            NetworkProbeParser.binary(true, "something unrelated", "iptables").state)
    }

    @Test
    fun requiresCompletePackageListAndPreservesAlwaysOnState() {
        assertNull(NetworkProbeParser.packages(true, "package:com.example.game"))
        assertEquals(setOf("android", "com.example.game"),
            NetworkProbeParser.packages(true, "package:android\npackage:com.example.game"))
        assertFalse(NetworkProbeParser.alwaysOn(false, "null").first)
        assertTrue(NetworkProbeParser.alwaysOn(true, "null").first)
        assertEquals(null, NetworkProbeParser.lockdown(true, "unknown"))
    }
}
