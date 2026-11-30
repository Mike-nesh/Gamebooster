package com.thapp.gamebooster.session

import com.thapp.gamebooster.R

import com.thapp.gamebooster.privileged.PrivilegedExecutor
import com.thapp.gamebooster.session.snapshot.RestoreCommandSpec
import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException

/** Legacy records do not prove ownership of the currently applied value. */
@Singleton
class LegacyEmergencyRecovery @Inject constructor(
    @ApplicationContext private val context: Context,
    private val journal: EmergencyBootRollback,
    private val executor: PrivilegedExecutor,
) {
    suspend fun pending(): Boolean = journal.readAllPending().isNotEmpty()

    suspend fun restore(allowLegacySettings: Boolean, activeSnapshotId: String?): String {
        val pending = journal.readAllPending().asReversed()
        if (pending.isEmpty()) return ""
        if (!allowLegacySettings) return context.getString(R.string
            .storage_message_older_emergency_records_await_confirmation_in_settings_72)
        val notes = mutableListOf<String>()
        for (entry in pending) {
            // The active snapshot is the sole owner of its own rollback. Do not replay it twice.
            if (entry.snapshotId != null && entry.snapshotId == activeSnapshotId) {
                notes += context.getString(R.string
                    .storage_message_record_1_s_is_still_linked_to_the_pending_snapshot_73, entry.restoreId)
                continue
            }
            val plan = RestoreCommandSpec.parse(entry.restoreCommand)
            if (plan == null) {
                notes += context.getString(R.string
                    .storage_message_an_emergency_record_outside_the_supported_catalog_was_r_74)
                break
            }
            try {
                val before = executor.run(plan.readCommand, 1500L)
                if (!before.isSuccess || !plan.verifies(before.stdout)) {
                    val written = executor.restore(plan.writeCommand, 1500L)
                    if (!written.isSuccess) {
                        notes += context.getString(R.string
                            .storage_message_emergency_recovery_pending_authorized_restoration_could_75)
                        break
                    }
                    val observed = executor.run(plan.readCommand, 1500L)
                    if (!observed.isSuccess || !plan.verifies(observed.stdout)) {
                        notes += context.getString(R.string
                            .storage_message_emergency_recovery_pending_the_resulting_value_could_no_76)
                        break
                    }
                }
                journal.acknowledgeVerified(entry.restoreId)
                notes += context.getString(R.string.storage_message_emergency_record_restored_and_verified_77)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                notes += context.getString(R.string
                    .storage_message_emergency_recovery_pending_1_s_the_record_was_retained_78, error.message)
                break
            }
        }
        return notes.joinToString(" ")
    }
}
