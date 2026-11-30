package com.thapp.gamebooster.privileged.shell

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ShellSystemContextProviderTest {
    @Test
    fun requiresTheShellPackageAndItsMatchingAttribution() {
        assertTrue(ShellSystemContextProvider.hasShellIdentity(
            packageName = "com.android.shell",
            attributionPackage = "com.android.shell",
        ))
    }

    @Test
    fun rejectsMismatchedOrSystemAttribution() {
        assertFalse(ShellSystemContextProvider.hasShellIdentity(
            packageName = "com.android.shell",
            attributionPackage = "android",
        ))
        assertFalse(ShellSystemContextProvider.hasShellIdentity(
            packageName = "android",
            attributionPackage = "com.android.shell",
        ))
        assertFalse(ShellSystemContextProvider.hasShellIdentity(
            packageName = "com.thapp.gamebooster",
            attributionPackage = "com.thapp.gamebooster",
        ))
    }
}
