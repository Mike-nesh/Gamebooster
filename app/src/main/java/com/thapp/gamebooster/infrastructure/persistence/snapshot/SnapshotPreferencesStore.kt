package com.thapp.gamebooster.infrastructure.persistence.snapshot

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.preferencesDataStore
import com.thapp.gamebooster.engines.dns.PrivateDnsMode
import com.thapp.gamebooster.infrastructure.persistence.PreferencesDataStore
import com.thapp.gamebooster.session.snapshot.SystemSnapshot
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.first

private val Context.snapshotPreferences by preferencesDataStore(name = PreferencesDataStore.SYSTEM_SNAPSHOT_STORE)

@Singleton
class SnapshotPreferencesStore @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    suspend fun save(snapshot: SystemSnapshot) {
        context.snapshotPreferences.edit { prefs ->
            prefs[SnapshotPreferencesKeys.HAS_SNAPSHOT] = true
            prefs[SnapshotPreferencesKeys.ID] = snapshot.snapshotId
            prefs[SnapshotPreferencesKeys.CREATED_AT] = snapshot.createdAtMillis

            if (snapshot.targetPackageName != null)
                prefs[SnapshotPreferencesKeys.TARGET_PKG] = snapshot.targetPackageName
            else prefs.remove(SnapshotPreferencesKeys.TARGET_PKG)

            if (snapshot.dndInterruptionFilter != null)
                prefs[SnapshotPreferencesKeys.DND_FILTER] = snapshot.dndInterruptionFilter
            else prefs.remove(SnapshotPreferencesKeys.DND_FILTER)

            prefs[SnapshotPreferencesKeys.DNS_MODE] = snapshot.privateDnsMode.rawValue

            if (snapshot.privateDnsSpecifier != null)
                prefs[SnapshotPreferencesKeys.DNS_SPECIFIER] = snapshot.privateDnsSpecifier
            else prefs.remove(SnapshotPreferencesKeys.DNS_SPECIFIER)

            if (snapshot.physicalResolution != null)
                prefs[SnapshotPreferencesKeys.PHYSICAL_RES] = snapshot.physicalResolution
            else prefs.remove(SnapshotPreferencesKeys.PHYSICAL_RES)

            if (snapshot.overrideResolution != null)
                prefs[SnapshotPreferencesKeys.OVERRIDE_RES] = snapshot.overrideResolution
            else prefs.remove(SnapshotPreferencesKeys.OVERRIDE_RES)

            prefs[SnapshotPreferencesKeys.RESTRICTED_UIDS] =
                snapshot.restrictedBackgroundUids.joinToString(",")
            prefs[SnapshotPreferencesKeys.ROLLBACK_COMMANDS] =
                snapshot.rollbackCommands.joinToString("\n")
        }
    }

    suspend fun load(): SystemSnapshot? {
        val prefs = context.snapshotPreferences.data.first()
        if (prefs[SnapshotPreferencesKeys.HAS_SNAPSHOT] != true) return null
        val id = prefs[SnapshotPreferencesKeys.ID] ?: return null
        val uids = prefs[SnapshotPreferencesKeys.RESTRICTED_UIDS].orEmpty()
            .split(",").mapNotNull { it.trim().toIntOrNull() }.toSet()
        val commands = prefs[SnapshotPreferencesKeys.ROLLBACK_COMMANDS].orEmpty()
            .lineSequence().map { it.trim() }.filter { it.isNotBlank() }.toList()
        return SystemSnapshot(
            snapshotId = id,
            createdAtMillis = prefs[SnapshotPreferencesKeys.CREATED_AT] ?: 0L,
            targetPackageName = prefs[SnapshotPreferencesKeys.TARGET_PKG],
            dndInterruptionFilter = prefs[SnapshotPreferencesKeys.DND_FILTER],
            privateDnsMode = PrivateDnsMode.fromRaw(prefs[SnapshotPreferencesKeys.DNS_MODE]),
            privateDnsSpecifier = prefs[SnapshotPreferencesKeys.DNS_SPECIFIER],
            physicalResolution = prefs[SnapshotPreferencesKeys.PHYSICAL_RES],
            overrideResolution = prefs[SnapshotPreferencesKeys.OVERRIDE_RES],
            restrictedBackgroundUids = uids,
            rollbackCommands = commands,
        )
    }

    suspend fun clear() {
        context.snapshotPreferences.edit { it.clear() }
    }
}
