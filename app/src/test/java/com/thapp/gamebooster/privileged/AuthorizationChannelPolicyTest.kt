package com.thapp.gamebooster.privileged

import com.thapp.gamebooster.compat.model.AuthorizationMode
import org.junit.Assert.assertEquals
import org.junit.Test

class AuthorizationChannelPolicyTest {
    private val both = AuthorizationChannelPolicy.Channels(
        rootAvailable = true,
        shellLegacyVerified = true,
        shellTlsVerified = true,
    )

    private val tlsOnly = AuthorizationChannelPolicy.Channels(
        rootAvailable = false,
        shellTlsVerified = true,
    )

    private val legacyOnly = AuthorizationChannelPolicy.Channels(
        rootAvailable = false,
        shellLegacyVerified = true,
    )

    @Test fun autoPrefersRootWhenExplicitlyProbedAndAvailable() {
        assertEquals(
            AuthorizationMode.ROOT_DIRECT,
            AuthorizationChannelPolicy.resolve(AuthorizationChannelPolicy.PreferredChannel.AUTO, both),
        )
    }

    @Test fun autoPrefersTlsThenLegacyWhenRootUnavailable() {
        assertEquals(
            AuthorizationMode.SHELL_TLS,
            AuthorizationChannelPolicy.resolve(AuthorizationChannelPolicy.PreferredChannel.AUTO, tlsOnly),
        )
        assertEquals(
            AuthorizationMode.SHELL_LEGACY,
            AuthorizationChannelPolicy.resolve(AuthorizationChannelPolicy.PreferredChannel.AUTO, legacyOnly),
        )
    }

    @Test fun tlsPreferenceDoesNotSelectRoot() {
        assertEquals(
            AuthorizationMode.SHELL_TLS,
            AuthorizationChannelPolicy.resolve(AuthorizationChannelPolicy.PreferredChannel.SHELL_TLS, both),
        )
    }

    @Test fun tlsPreferenceRequiresVerifiedTls() {
        assertEquals(
            AuthorizationMode.NORMAL,
            AuthorizationChannelPolicy.resolve(
                AuthorizationChannelPolicy.PreferredChannel.SHELL_TLS,
                legacyOnly,
            ),
        )
    }

    @Test fun storedShizukuPreferenceMigratesToAutoWithoutGrantingPrivileges() {
        assertEquals(
            AuthorizationChannelPolicy.PreferredChannel.AUTO,
            AuthorizationChannelPolicy.fromStoredValue("SHIZUKU"),
        )
        assertEquals(
            AuthorizationChannelPolicy.PreferredChannel.SHELL_TLS,
            AuthorizationChannelPolicy.fromStoredValue("ADB_WIRELESS"),
        )
        assertEquals(
            AuthorizationChannelPolicy.PreferredChannel.SHELL_LEGACY,
            AuthorizationChannelPolicy.fromStoredValue("ADB_WIRELESS", legacyShellSupported = true),
        )
        assertEquals(
            AuthorizationChannelPolicy.PreferredChannel.AUTO,
            AuthorizationChannelPolicy.fromStoredValue("SHIZUKU_ROOT"),
        )
    }

    @Test fun storedShellModesMigrateToCurrentTransportWithoutRootElevation() {
        for (oldMode in listOf("ADB_WIRELESS", "SHIZUKU", "SHIZUKU_ADB", "SHIZUKU_ROOT")) {
            assertEquals(
                AuthorizationMode.SHELL_LEGACY,
                AuthorizationChannelPolicy.migrateStoredMode(oldMode, legacyShellSupported = true),
            )
            assertEquals(
                AuthorizationMode.SHELL_TLS,
                AuthorizationChannelPolicy.migrateStoredMode(oldMode, legacyShellSupported = false),
            )
        }
    }

    @Test fun rootPreferenceNeverFallsBackToTls() {
        assertEquals(
            AuthorizationMode.NORMAL,
            AuthorizationChannelPolicy.resolve(
                AuthorizationChannelPolicy.PreferredChannel.ROOT,
                tlsOnly,
            ),
        )
    }

    @Test fun normalNeverElevates() {
        assertEquals(
            AuthorizationMode.NORMAL,
            AuthorizationChannelPolicy.resolve(
                AuthorizationChannelPolicy.PreferredChannel.NORMAL,
                both,
            ),
        )
    }

    @Test fun newModeHasExplicitStoredPreference() {
        assertEquals(
            AuthorizationChannelPolicy.PreferredChannel.SHELL_TLS,
            AuthorizationChannelPolicy.fromMode(AuthorizationMode.SHELL_TLS),
        )
        assertEquals(
            AuthorizationChannelPolicy.PreferredChannel.SHELL_LEGACY,
            AuthorizationChannelPolicy.fromMode(AuthorizationMode.SHELL_LEGACY),
        )
        assertEquals(
            AuthorizationChannelPolicy.PreferredChannel.ROOT,
            AuthorizationChannelPolicy.fromMode(AuthorizationMode.ROOT_DIRECT),
        )
    }
}
