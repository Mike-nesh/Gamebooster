package com.thapp.gamebooster.engines.session
import com.thapp.gamebooster.R

import com.thapp.gamebooster.compat.model.AuthorizationMode
import com.thapp.gamebooster.core.result.OperationReport
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout

@android.annotation.SuppressLint("ApplySharedPref", "UseKtx")
internal suspend fun SessionTuningEngine.restoreRecorded(timeoutMillis: Long = 20_000L): OperationReport =
    withContext(Dispatchers.IO + NonCancellable) {
    adaptiveActive = false
    require(timeoutMillis > 0)
    invalidateMeasurements()
    try {
        withTimeout(timeoutMillis) {
            mutex.withLock {
                val outcome = RecoveryPlan.run(
                    strings = com.thapp.gamebooster.presentation.AndroidAppStrings(context),
                    privileged = {
                        withTimeout((timeoutMillis - 1000L).coerceAtLeast(1L)) {
                            val entries = store.load()
                            if (entries.isNotEmpty()) {
                                channel = if (entries.all { com.thapp.gamebooster.core.command.TuningSpec.isRoot(it.key) })
                                    AuthorizationMode.ROOT_DIRECT else recoveryMode()
                            }
                            transaction.restore(boot())
                        }
                    },
                    normal = { dnd.restore() },
                )
                // Do this after both rollback channels: an I/O exception here must
                // never prevent restoring privileged settings or normal-mode DND.
                check(prefs.edit().remove("adaptive_pkg").remove("adaptive_mode")
                    .remove("adaptive_cap").commit())
                if (outcome.verified) {
                    inhibitedPackage = null
                    check(prefs.edit().remove("package").commit())
                }
                report(context.getString(R.string.session_message_restore_settings_31), outcome, false).also {
                    publish(it) }
            }
        }
    } catch (error: Exception) {
        report(
            context.getString(R.string.session_message_restore_settings_32),
            TuningOutcome(
                false,
                true,
                context.getString(R.string
                    .session_message_recovery_pending_could_not_acquire_or_complete_the_rest_33, error.message),
            ),
            false,
        ).also { publish(it) }
    } finally {
        invalidateMeasurements()
    }
}

internal suspend fun SessionTuningEngine.recoveryMode(): AuthorizationMode {
    val raw = prefs.getString("channel", "NORMAL")
    val recorded = raw?.let {
        try {
            AuthorizationMode.valueOf(it)
        } catch (_: Exception) {
            null
        }
    } ?: AuthorizationMode.NORMAL
    // Recovery uses the channel that created the journal. Never escalate or switch silently.
    return recorded
}
