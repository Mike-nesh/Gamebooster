package com.thapp.gamebooster.session

import com.thapp.gamebooster.engines.dns.PrivateDnsMode
import com.thapp.gamebooster.session.snapshot.SystemSnapshot
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SnapshotManagerTest {

    @Test
    fun `hasAnyPrivilegeChange is false when no override or rollback commands exist`() {
        val snapshot = SystemSnapshot(
            snapshotId = "snap-1",
            createdAtMillis = 1_000L,
            targetPackageName = "com.example.game",
            dndInterruptionFilter = 1,
            privateDnsMode = PrivateDnsMode.OPPORTUNISTIC,
            privateDnsSpecifier = null,
            physicalResolution = "1080x2400",
            overrideResolution = null,
            restrictedBackgroundUids = emptySet(),
            rollbackCommands = emptyList(),
        )

        assertFalse(snapshot.hasAnyPrivilegeChange)
    }

    @Test
    fun `hasAnyPrivilegeChange is true when rollback commands or resolution override exist`() {
        val snapshot = SystemSnapshot(
            snapshotId = "snap-2",
            createdAtMillis = 2_000L,
            targetPackageName = "com.example.game",
            dndInterruptionFilter = 1,
            privateDnsMode = PrivateDnsMode.HOSTNAME,
            privateDnsSpecifier = "one.one.one.one",
            physicalResolution = "1080x2400",
            overrideResolution = "810x1800",
            restrictedBackgroundUids = setOf(10234),
            rollbackCommands = listOf("wm size reset"),
        )

        assertTrue(snapshot.hasAnyPrivilegeChange)
    }
}
