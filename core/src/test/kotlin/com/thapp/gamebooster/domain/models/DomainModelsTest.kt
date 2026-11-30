package com.thapp.gamebooster.domain.models

import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class DomainModelsTest {
    @Test
    fun doesNotGrantVipWithoutVerifiedTime() {
        val entitlement = VipEntitlement(20_000L, 10_000L, "receipt-a")
        assertFalse(entitlement.isActiveAt(9_999L))
        assertTrue(entitlement.isActiveAt(10_000L))
        assertFalse(entitlement.isActiveAt(20_000L))
    }

    @Test
    fun rejectsInvalidAdbPortsAndRootRequests() {
        assertThrows(IllegalArgumentException::class.java) {
            AdbEndpoint("127.0.0.1", 0, "_adb-tls-connect._tcp")
        }
        assertThrows(IllegalArgumentException::class.java) {
            RootMutation("relative/path", "before", "after")
        }
    }
}
