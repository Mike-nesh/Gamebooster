package com.thapp.gamebooster.compat

import com.thapp.gamebooster.compat.detector.NetworkProbeParser
import com.thapp.gamebooster.compat.model.ProbeState
import com.thapp.gamebooster.privileged.command.CapabilityQuery
import com.thapp.gamebooster.privileged.command.CommandArguments
import com.thapp.gamebooster.privileged.command.CommandParser
import com.thapp.gamebooster.privileged.command.CommandWire
import com.thapp.gamebooster.privileged.command.SystemCommand
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NetworkBackendProbeTest {
    @Test fun capabilityQueriesRoundTripWithoutAllowingFirewallMutations() {
        for (query in CapabilityQuery.entries) {
            val command = SystemCommand.InspectCapability(query)
            assertFalse(command.isMutation)
            val decoded = CommandWire.decode(CommandWire.encode(command))
            assertEquals(command, decoded)
            assertEquals(query.arguments, CommandArguments.of(decoded))
        }
        assertNull(CommandParser.parse("iptables -F"))
        assertNull(CommandParser.parse("cmd netpolicy set restrict-background true"))
        assertNull(CommandParser.parse("settings put secure always_on_vpn_lockdown 1"))
    }

    @Test fun deniedOrMissingHelpDoesNotClaimFirewallSupport() {
        assertEquals(ProbeState.UNVERIFIED, NetworkProbeParser.help(false, "Permission denied").state)
        assertEquals(ProbeState.UNVERIFIED, NetworkProbeParser.help(true,
            "SecurityException: requires permission").state)
        val noFirewall = NetworkProbeParser.help(true, "Usage: cmd connectivity help\nairplane-mode [enable|disable]")
        assertEquals(ProbeState.OBSERVED, noFirewall.state)
        assertTrue(noFirewall.advertisedFirewallOptions.isEmpty())
        val firewall = NetworkProbeParser.help(true,
            "Usage: netpolicy\n set uid-policy UID POLICY\n set restrict-background BOOLEAN")
        assertEquals(listOf("set uid-policy UID POLICY"), firewall.advertisedFirewallOptions)
    }

    @Test fun executableVersionDoesNotAcceptErrorsOrWrongTool() {
        assertEquals(ProbeState.OBSERVED, NetworkProbeParser.binary(true, "iptables v1.8.7 (legacy)", "iptables").state)
        assertEquals(ProbeState.OBSERVED, NetworkProbeParser.binary(true, "nftables v1.0.9 (Old Doc Yak)",
            "nftables").state)
        assertEquals(ProbeState.UNVERIFIED, NetworkProbeParser.binary(false, "iptables v1.8.7", "iptables").state)
        assertEquals(ProbeState.UNVERIFIED, NetworkProbeParser.binary(true, "ip6tables v1.8.7", "iptables").state)
    }

    @Test fun filteredTruncatedAndDeniedPackageListsRemainUnverified() {
        assertNull(NetworkProbeParser.packages(true, "package:com.example.game"))
        assertNull(NetworkProbeParser.packages(false, "package:android"))
        assertNull(NetworkProbeParser.packages(true, "package:android\nError: output truncated"))
        assertEquals(setOf("android", "com.android.phone"), NetworkProbeParser.packages(true,
            "package:android\npackage:com.android.phone\n"))
    }

    @Test fun lockdownAndAlwaysOnDoNotTurnUnknownIntoDisabled() {
        assertNull(NetworkProbeParser.lockdown(true, "null"))
        assertNull(NetworkProbeParser.lockdown(false, "0"))
        assertEquals(true, NetworkProbeParser.lockdown(true, "1"))
        assertEquals(false, NetworkProbeParser.lockdown(true, "0"))
        assertEquals(true to null, NetworkProbeParser.alwaysOn(true, "null"))
        assertEquals(false to null, NetworkProbeParser.alwaysOn(false, "null"))
        assertEquals(false to null, NetworkProbeParser.alwaysOn(true, "Permission denied"))
        assertEquals(true to "com.example.vpn", NetworkProbeParser.alwaysOn(true, "com.example.vpn"))
    }
}
