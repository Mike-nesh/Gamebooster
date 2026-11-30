package com.thapp.gamebooster.compat

import com.thapp.gamebooster.compat.model.AuthorizationMode
import com.thapp.gamebooster.privileged.AuthorizationChannelPolicy as Policy
import org.junit.Assert.assertEquals
import org.junit.Test

class AuthorizationIdentityTest {
    @Test fun legacyShizukuPreferenceNeverEnablesAnExecutionChannel() {
        assertEquals(Policy.PreferredChannel.AUTO, Policy.fromStoredValue("SHIZUKU"))
        assertEquals(Policy.PreferredChannel.AUTO, Policy.fromStoredValue("SHIZUKU_ADB"))
        assertEquals(Policy.PreferredChannel.AUTO, Policy.fromStoredValue("SHIZUKU_ROOT"))
    }

    @Test fun legacyAdbPreferenceMigratesToTlsWithoutGrantingIt() {
        assertEquals(Policy.PreferredChannel.SHELL_TLS, Policy.fromStoredValue("ADB_WIRELESS"))
        assertEquals(AuthorizationMode.NORMAL, Policy.resolve(
            Policy.fromStoredValue("ADB_WIRELESS"),
            Policy.Channels(rootAvailable = false),
        ))
    }

    @Test fun invalidPreferenceFallsBackToAuto() {
        assertEquals(Policy.PreferredChannel.AUTO, Policy.fromStoredValue("unrecognized"))
        assertEquals(AuthorizationMode.NORMAL, Policy.resolve(
            Policy.PreferredChannel.ROOT,
            Policy.Channels(rootAvailable = false, shellLegacyVerified = true, shellTlsVerified = true),
        ))
    }
}
