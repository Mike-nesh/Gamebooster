package com.thapp.gamebooster.infrastructure.root

import com.thapp.gamebooster.privileged.command.SystemCommand
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RootCatalogWhitelistTest {
    @Test
    fun normalDiagnosticsAreAllowedAsReadOnly() {
        assertTrue(RootCatalogWhitelist.canRead(SystemCommand.Identity))
        assertTrue(RootCatalogWhitelist.canRead(SystemCommand.SelinuxStatus))
    }

    @Test
    fun displayRestoreCannotBeDisguisedAsReadOnly() {
        assertFalse(RootCatalogWhitelist.canRead(
            SystemCommand.RestoreDisplay(false, "reset"),
        ))
    }
}
