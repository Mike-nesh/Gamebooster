package com.thapp.gamebooster.ui.adb

import com.thapp.gamebooster.infrastructure.adb_wireless.AdbDiscoveredService
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AdbConnectionPortSelectorTest {
    private val ownAddresses = setOf("192.168.1.180", "127.0.0.1", "::1")

    @Test
    fun findsOwnConnectionServiceButNeverPairingPortOrAnotherPhone() {
        val services = listOf(
            AdbDiscoveredService("other-phone", 39456, false, "192.168.1.190"),
            AdbDiscoveredService("my-phone-pairing", 37123, true, "192.168.1.180"),
            AdbDiscoveredService("my-phone-connect", 46853, false, "192.168.1.180"),
        )
        assertEquals(46853, selectOwnAdbConnectPort(services, ownAddresses))
    }

    @Test
    fun doesNotAutoConnectOtherPhonesOrAnUnresolvedHost() {
        val services = listOf(
            AdbDiscoveredService("other-phone", 46853, false, "192.168.1.181"),
            AdbDiscoveredService("no-address", 47000, false, null),
        )
        assertNull(selectOwnAdbConnectPort(services, ownAddresses))
    }

    @Test
    fun choosesNewestOwnConnectionPortAndNormalizesIpv6Scope() {
        val services = listOf(
            AdbDiscoveredService("old", 44555, false, "fe80::1234%wlan0"),
            AdbDiscoveredService("new", 46789, false, "fe80::1234%wlan0"),
        )
        assertEquals(46789, selectOwnAdbConnectPort(services, setOf("fe80::1234")))
    }

    @Test
    fun rejectsInvalidPortAndPairingOnly() {
        val services = listOf(
            AdbDiscoveredService("invalid", 80, false, "192.168.1.180"),
            AdbDiscoveredService("pair", 37123, true, "192.168.1.180"),
        )
        assertNull(selectOwnAdbConnectPort(services, ownAddresses))
    }
}
