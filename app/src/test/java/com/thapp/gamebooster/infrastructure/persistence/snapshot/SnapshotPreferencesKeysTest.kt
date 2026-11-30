package com.thapp.gamebooster.infrastructure.persistence.snapshot

import com.thapp.gamebooster.infrastructure.persistence.PreferencesDataStore
import org.junit.Assert.assertEquals
import org.junit.Test

class SnapshotPreferencesKeysTest {
    @Test
    fun namesMatchExistingSnapshotDataStore() {
        assertEquals("system_snapshot_store", PreferencesDataStore.SYSTEM_SNAPSHOT_STORE)
        assertEquals(
            listOf(
                "has_snapshot",
                "snapshot_id",
                "created_at",
                "target_package",
                "dnd_filter",
                "dns_mode",
                "dns_specifier",
                "physical_res",
                "override_res",
                "restricted_uids",
                "rollback_commands",
            ),
            listOf(
                SnapshotPreferencesKeys.HAS_SNAPSHOT,
                SnapshotPreferencesKeys.ID,
                SnapshotPreferencesKeys.CREATED_AT,
                SnapshotPreferencesKeys.TARGET_PKG,
                SnapshotPreferencesKeys.DND_FILTER,
                SnapshotPreferencesKeys.DNS_MODE,
                SnapshotPreferencesKeys.DNS_SPECIFIER,
                SnapshotPreferencesKeys.PHYSICAL_RES,
                SnapshotPreferencesKeys.OVERRIDE_RES,
                SnapshotPreferencesKeys.RESTRICTED_UIDS,
                SnapshotPreferencesKeys.ROLLBACK_COMMANDS,
            ).map { it.name },
        )
    }
}
