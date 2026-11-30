package com.thapp.gamebooster.ads.network

import com.thapp.gamebooster.R

import android.content.Context
import android.util.AtomicFile
import com.thapp.gamebooster.engines.dns.DnsEngine
import com.thapp.gamebooster.engines.dns.PrivateDnsApplyResult
import com.thapp.gamebooster.engines.dns.PrivateDnsMode
import com.thapp.gamebooster.privileged.PrivilegedExecutor
import com.thapp.gamebooster.core.session.GameSessionGate
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject

sealed interface TemporaryDnsResult {
    data class RestoredSuccessfully(val message: String) : TemporaryDnsResult
    data class Failed(val reason: String) : TemporaryDnsResult
}

@Singleton
class TemporaryDnsForAds @Inject constructor(
    private val dnsEngine: DnsEngine,
    private val privilegedExecutor: PrivilegedExecutor,
    private val gameSessionManager: GameSessionGate,
    @ApplicationContext private val context: Context,
) {
    private val mutex = Mutex()
    private val journal by lazy { AtomicFile(File(context.noBackupFilesDir, "temporary_dns_recovery.json")) }

    fun hasPendingRecovery(): Boolean = journal.baseFile.exists() || File(journal.baseFile.path + ".bak").exists()

    // This API remains outside the automatic ad flow. Calling it requires an explicit user action.
    suspend fun pausePrivateDnsTemporarily(): Boolean = withContext(Dispatchers.IO + NonCancellable) {
        mutex.withLock {
            if (!gameSessionManager.isSessionIdle()) return@withLock false
            // Never overwrite a previous plan, including after a process restart.
            if (journal.baseFile.exists() || File(journal.baseFile.path + ".bak").exists()) return@withLock false
            val current = dnsEngine.readState()
            if (!current.readable || current.mode != PrivateDnsMode.HOSTNAME) return@withLock false
            val planned = dnsEngine.plan(PrivateDnsMode.OPPORTUNISTIC, null) as? PrivateDnsApplyResult
                .Applied ?: return@withLock false
            val previous = planned.plan.previous
            if (previous.mode != current.mode || previous.rawSpecifierValue != current
                .rawSpecifierValue) return@withLock false
            val record = JSONObject().put("v", 2).put("mode", previous.mode.name)
                .put("appliedMode", planned.plan.targetMode.name).put("appliedHost", planned.plan
                    .targetSpecifier ?: JSONObject.NULL)
                .put("host", previous.rawSpecifierValue ?: JSONObject.NULL)
            val output = journal.startWrite()
            try {
                output.write(record.toString().toByteArray(Charsets.UTF_8))
                journal.finishWrite(output)
            } catch (error: Exception) { journal.failWrite(output); throw error }
            val unchanged = dnsEngine.readState()
            if (!unchanged.readable || unchanged.mode != previous.mode || unchanged
                .rawSpecifierValue != previous.rawSpecifierValue) {
                journal.delete()
                return@withLock false
            }
            try {
                val result = dnsEngine.apply(privilegedExecutor, planned.plan)
                if (result is PrivateDnsApplyResult.Applied) return@withLock true
            } catch (_: Exception) { /* Recover the persisted original below. */ }
            if (dnsEngine.restoreState(privilegedExecutor, current.mode, current.rawSpecifierValue)) journal.delete()
            false
        }
    }

    suspend fun restoreOriginalDns(): TemporaryDnsResult = withContext(Dispatchers.IO) {
        mutex.withLock {
            try {
                val record = try {
                    journal.openRead().bufferedReader(Charsets.UTF_8).use { JSONObject(it.readText()) }
                } catch (missing: java.io.FileNotFoundException) {
                    return@withLock TemporaryDnsResult.RestoredSuccessfully(context.getString(R.string
                        .access_message_no_temporary_dns_changes_recorded_25))
                }
                check(record.getInt("v") in 1..2)
                val mode = PrivateDnsMode.valueOf(record.getString("mode"))
                val host = if (record.isNull("host")) null else record.getString("host")
                val current = dnsEngine.readState()
                if (!current.readable) return@withLock TemporaryDnsResult.Failed(context.getString(R.string
                    .access_message_dns_state_unreadable_recovery_record_retained_26))
                if (current.mode == mode && current.rawSpecifierValue == host) {
                    journal.delete()
                    return@withLock TemporaryDnsResult.RestoredSuccessfully(context.getString(R.string
                        .access_message_dns_already_matches_the_original_state_27))
                }
                if (record.getInt("v") == 2) {
                    val appliedMode = PrivateDnsMode.valueOf(record.getString("appliedMode"))
                    val appliedHost = if (record.isNull("appliedHost")) null else record.getString("appliedHost")
                    if (current.mode != appliedMode || current.rawSpecifierValue != appliedHost) {
                        return@withLock TemporaryDnsResult.Failed(context.getString(R.string
                            .access_message_dns_changed_outside_gamebooster_restore_the_original_dn_28))
                    }
                } else {
                    return@withLock TemporaryDnsResult.Failed(context.getString(R.string
                        .access_message_the_legacy_dns_record_cannot_establish_ownership_restor_29))
                }
                if (dnsEngine.restoreState(privilegedExecutor, mode, host)) {
                    journal.delete()
                    TemporaryDnsResult.RestoredSuccessfully(context.getString(R.string
                        .access_message_original_dns_restored_and_verified_30))
                } else TemporaryDnsResult.Failed(context.getString(R.string
                    .access_message_dns_restoration_pending_the_record_was_retained_for_a_r_31))
            } catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled
            } catch (error: Exception) {
                TemporaryDnsResult.Failed(context.getString(R.string
                    .access_message_could_not_recover_dns_1_s_the_record_was_retained_32, error.message))
            }
        }
    }
}
