package com.thapp.gamebooster.session

import com.thapp.gamebooster.presentation.AppStrings
import com.thapp.gamebooster.R

import com.thapp.gamebooster.ads.network.TemporaryDnsForAds
import com.thapp.gamebooster.ads.network.TemporaryDnsResult
import com.thapp.gamebooster.privileged.PrivilegedExecutor
import com.thapp.gamebooster.session.snapshot.SnapshotManager
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException

@Singleton
class SessionRecovery @Inject constructor(private val strings: AppStrings, private val dns: TemporaryDnsForAds,
    private val snapshots: SnapshotManager, private val executor: PrivilegedExecutor,
    private val emergency: LegacyEmergencyRecovery) {
    suspend fun pending(): Boolean = try { dns.hasPendingRecovery() || snapshots.getActiveSnapshot() != null ||
        emergency.pending()
    } catch (cancelled: CancellationException) { throw cancelled
    } catch (_: Exception) { true }
    suspend fun restore(allowLegacyDns: Boolean = false, allowLegacyDnd: Boolean = false): String {
        val notes = mutableListOf<String>()
        try {
            notes += when (val result = dns.restoreOriginalDns()) {
                is TemporaryDnsResult.Failed -> result.reason
                is TemporaryDnsResult.RestoredSuccessfully -> result.message
            }
        } catch (cancelled: CancellationException) { throw cancelled
        } catch (error: Exception) { notes += strings.get(R.string
            .lowlevel_message_temporary_dns_recovery_pending_1_s_0, error.message) }
        try { notes += snapshots.restoreActiveSnapshot(executor, allowLegacyDns, allowLegacyDnd).summary
        } catch (cancelled: CancellationException) { throw cancelled
        } catch (error: Exception) { notes += strings.get(R.string.lowlevel_message_snapshot_pending_1_s_1,
            error.message) }
        try {
            notes += emergency.restore(allowLegacyDns, snapshots.getActiveSnapshot()?.snapshotId)
        } catch (cancelled: CancellationException) { throw cancelled
        } catch (error: Exception) { notes += strings.get(R.string
            .lowlevel_message_emergency_journal_pending_1_s_2, error.message) }
        return notes.filter { it.isNotBlank() }.joinToString(" ")
    }
}
