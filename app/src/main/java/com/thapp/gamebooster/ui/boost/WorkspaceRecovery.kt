package com.thapp.gamebooster.ui.boost

import com.thapp.gamebooster.R
import com.thapp.gamebooster.core.result.VerificationStatus

/** All current off controls explicitly confirm this shared restoration scope. */
internal suspend fun BoostViewModel.restoreWorkspace(generation: Long) {
    val normalFailure = runCatching { actions.restoreNormalControls() }.exceptionOrNull()
    val finished = coordinator.finish(generation)
    val pending = normalFailure != null || !finished || coordinator.hasPendingRecovery()
    setState {
        copy(
            statusMessage = if (pending) normalFailure?.message
                ?: coordinator.recoveryMessage.value
            else context.getString(R.string.phase5_status_turned_off),
            actionReportsByNumber = if (!pending) emptyMap() else actionReportsByNumber.mapValues { (_, report) ->
                report.copy(verification = VerificationStatus.ROLLBACK_PENDING)
            },
            abReportsByNumber = emptyMap(),
            baselineSample = null,
            hasActiveSnapshot = pending,
        )
    }
}
