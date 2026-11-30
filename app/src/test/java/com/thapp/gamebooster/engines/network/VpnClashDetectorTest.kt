package com.thapp.gamebooster.engines.network

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class VpnClashDetectorTest {
    @Test
    fun nonVpnNetworkDoesNotQueryOwner() {
        assertNull(visibleVpnOwnerUid(vpnActive = false) {
            error("A non-VPN network must not be attributed to a VPN owner")
        })
    }

    @Test
    fun unavailableOwnerDoesNotProduceAnIdentity() {
        assertNull(visibleVpnOwnerUid(vpnActive = true) { -1 })
    }

    @Test
    fun restrictedOwnerIsNotInvented() {
        assertNull(visibleVpnOwnerUid(vpnActive = true) {
            throw SecurityException("Owner UID is not visible")
        })
    }

    @Test
    fun visibleOwnerIsReturnedUnchanged() {
        assertEquals(OWNER_UID, visibleVpnOwnerUid(vpnActive = true) { OWNER_UID })
    }

    private companion object {
        const val OWNER_UID = 12_345
    }
}
