package com.thapp.gamebooster.infrastructure.persistence

import com.thapp.gamebooster.engines.dns.PrivateDnsMode
import com.thapp.gamebooster.session.snapshot.SystemSnapshot
import org.junit.Assert.assertEquals
import org.junit.Test

class SessionSnapshotMapperTest {
    @Test
    fun retainsCommandsAndRestrictedUidsExactly() {
        val original = SystemSnapshot(
            snapshotId = "snapshot-a",
            createdAtMillis = 123456789L,
            targetPackageName = "com.example.game",
            dndInterruptionFilter = 2,
            privateDnsMode = PrivateDnsMode.UNKNOWN,
            privateDnsSpecifier = null,
            physicalResolution = "1920x1080",
            overrideResolution = null,
            restrictedBackgroundUids = setOf(10001, 10003),
            rollbackCommands = listOf("settings put global x 1", "línea uno\nlínea dos"),
        )
        assertEquals(original, SessionSnapshotMapper.toLegacy(SessionSnapshotMapper.toEntity(original)))
    }
}
