package com.thapp.gamebooster.core.net

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VpnBlockScopePolicyTest {
    private fun allowed(
        name: String = "org.example.demo",
        uid: Int = 10234,
        system: Boolean = false,
        internet: Boolean = true,
        owners: Set<String>? = setOf(name),
    ) = VpnBlockScopePolicy.isEligible(name, uid, system, internet, owners)

    @Test fun singleUserApplicationWithInternetCanBeBlocked() {
        assertTrue(allowed())
    }

    @Test fun sharedUidCannotCaptureAnotherApplication() {
        assertFalse(allowed(owners = setOf("org.example.demo", "org.example.other")))
    }

    @Test fun systemOrPrivilegedUidCannotBeCaptured() {
        assertFalse(allowed(uid = 1000))
        assertFalse(allowed(system = true))
    }

    @Test fun missingInternetOrUncertainUidIdentityFailsClosed() {
        assertFalse(allowed(internet = false))
        assertFalse(allowed(owners = null))
        assertFalse(allowed(owners = emptySet()))
        assertFalse(allowed(owners = setOf("org.example.other")))
    }

    @Test fun malformedPackageNameCannotBeCaptured() {
        assertFalse(allowed(name = "not a package", owners = setOf("not a package")))
    }
}
