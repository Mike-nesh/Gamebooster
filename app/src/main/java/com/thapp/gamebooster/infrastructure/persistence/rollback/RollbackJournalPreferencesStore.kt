package com.thapp.gamebooster.infrastructure.persistence.rollback

import android.content.Context
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.preferencesDataStore
import com.thapp.gamebooster.R
import com.thapp.gamebooster.infrastructure.persistence.PreferencesDataStore
import com.thapp.gamebooster.session.RollbackJournalEntry
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.first

private val Context.rollbackJournalPreferences by preferencesDataStore(
    name = PreferencesDataStore.EMERGENCY_BOOT_ROLLBACK,
)

@Singleton
class RollbackJournalPreferencesStore @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    suspend fun record(actionLabel: String, restoreCommand: String, snapshotId: String?) {
        require(restoreCommand.isNotBlank())
        context.rollbackJournalPreferences.edit { prefs ->
            val entries = decode(prefs)
            val entry = RollbackJournalEntry(
                UUID.randomUUID().toString(),
                actionLabel,
                restoreCommand,
                System.currentTimeMillis(),
                snapshotId,
            )
            prefs[RollbackPreferencesKeys.JOURNAL] = RollbackJournalStringCodec.encode(entries + entry)
            removeLegacy(prefs)
        }
    }

    suspend fun readAll(): List<RollbackJournalEntry> =
        decode(context.rollbackJournalPreferences.data.first())

    suspend fun acknowledgeVerified(id: String) {
        context.rollbackJournalPreferences.edit { prefs ->
            val remaining = decode(prefs).filterNot { it.id == id }
            prefs[RollbackPreferencesKeys.JOURNAL] = RollbackJournalStringCodec.encode(remaining)
            removeLegacy(prefs)
        }
    }

    suspend fun acknowledgeSnapshot(snapshotId: String, verifiedCommands: List<String>) {
        context.rollbackJournalPreferences.edit { prefs ->
            val remaining = decode(prefs).filterNot { entry ->
                entry.snapshotId == snapshotId && entry.command in verifiedCommands
            }
            prefs[RollbackPreferencesKeys.JOURNAL] = RollbackJournalStringCodec.encode(remaining)
            removeLegacy(prefs)
        }
    }

    private fun decode(prefs: Preferences): List<RollbackJournalEntry> {
        prefs[RollbackPreferencesKeys.JOURNAL]?.let { return RollbackJournalStringCodec.decode(it) }
        return LegacyRollbackRecordDecoder.decode(
            pending = prefs[RollbackPreferencesKeys.PENDING] == true,
            label = prefs[RollbackPreferencesKeys.LABEL],
            restoreCommand = prefs[RollbackPreferencesKeys.RESTORE_COMMAND],
            recordedAt = prefs[RollbackPreferencesKeys.RECORDED_AT],
            fallbackLabel = { context.getString(R.string.emergency_legacy_change) },
            missingCommandMessage = { context.getString(R.string.emergency_missing_command) },
        )
    }

    private fun removeLegacy(prefs: MutablePreferences) {
        prefs.remove(RollbackPreferencesKeys.PENDING)
        prefs.remove(RollbackPreferencesKeys.LABEL)
        prefs.remove(RollbackPreferencesKeys.RESTORE_COMMAND)
        prefs.remove(RollbackPreferencesKeys.RECORDED_AT)
    }
}
