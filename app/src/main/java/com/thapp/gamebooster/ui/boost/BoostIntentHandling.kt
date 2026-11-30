package com.thapp.gamebooster.ui.boost

import android.content.Intent
import androidx.lifecycle.viewModelScope
import com.thapp.gamebooster.R
import com.thapp.gamebooster.compat.model.AuthorizationMode
import com.thapp.gamebooster.core.operation.OperationId
import com.thapp.gamebooster.core.operation.OperationRegistry
import com.thapp.gamebooster.core.result.OperationReport
import com.thapp.gamebooster.core.result.VerificationStatus
import com.thapp.gamebooster.infrastructure.adb_wireless.AdbTunnelState
import com.thapp.gamebooster.presentation.catalog.catalogText
import com.thapp.gamebooster.ui.profiles.DEFAULT_PROFILE_PACKAGE_NAME
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal fun BoostViewModel.handleBoostIntent(intent: BoostContract.Intent) {
if (currentState.isWorking) return
setState { copy(isWorking = true, workingActionNumber =
    (intent as? BoostContract.Intent.ExecuteCatalogAction)?.actionNumber) }
val pkg = currentState.packageName
val label = currentState.gameLabel
val generation = coordinator.generation.value
viewModelScope.launch(Dispatchers.IO) {
try {
when (intent) {
is BoostContract.Intent.SelectAuthorizationMode -> {
// Never abandon a ROOT/SHELL snapshot: failed rollback blocks a mode change.
if (coordinator.hasPendingRecovery()) {
    val restored = coordinator.finish(generation)
    check(restored && !coordinator.hasPendingRecovery()) {
        "No se cambió el modo: hay ajustes anteriores pendientes de restaurar."
    }
}
val requested = intent.mode
if (requested != tuning.selectedMode &&
    adbTunnel.state.value !is AdbTunnelState.Inactive) {
    check(adbTunnel.disconnect()) {
        "No se cambió el modo: el túnel ADB no confirmó su rollback y cierre."
    }
}
if (requested == AuthorizationMode.NORMAL) {
tuning.selectMode(requested)
authorization.selectMode(requested)
} else {
val auth = authorization.authorizeMode(requested)
val ready = when (requested) {
   AuthorizationMode.NORMAL -> true
   AuthorizationMode.SHELL_LEGACY -> auth.isShellLegacyAvailable
   AuthorizationMode.SHELL_TLS -> auth.isShellTlsAvailable
   AuthorizationMode.ROOT_DIRECT -> auth.isRootAvailable
   AuthorizationMode.UNAVAILABLE -> false
}
tuning.selectMode(if (ready) requested else AuthorizationMode.NORMAL)
setState {
copy(
rootReady = auth.isRootAvailable,
shellReady = auth.isShellAvailable,
)
}
check(ready) { context.getString(R.string.message_authorize_the_requested_mode_and_select_it_again_1) }
}
setState {
copy(
activeAuthorizationMode = tuning.selectedMode,
statusMessage = context.getString(
R.string.message_selected_mode_1_s_2,
com.thapp.gamebooster.compat.report.CompatibilityFormatter(context).authorizationMode(tuning.selectedMode),
),
)
}
}
BoostContract.Intent.CaptureBaselineSample -> {
val sample = abEngine.captureSample(pkg)
val msg = if (sample.hasFrameTimePrivilege) {
context.getString(R.string.phase5_status_baseline_ok)
} else {
context.getString(R.string.phase5_no_verified_shell_frametime_notice)
}
setState { copy(baselineSample = sample, statusMessage = msg) }
}
is BoostContract.Intent.EvaluateAbForAction -> {
val id = OperationId.fromLegacyNumber(intent.actionNumber)
val title = id?.let { context.catalogText(OperationRegistry.get(it).displayTitle) }
?: context.getString(R.string.message_unknown_action_15)
val report = abEngine.evaluateAction(intent.actionNumber, title, pkg, currentState.baselineSample)
val msg = when {
!report.hasComparableMeasurements -> context.getString(R.string.phase5_status_insufficient_samples, title)
report.noMeasuredBenefit -> context.getString(R.string.phase5_recommend_turn_off_msg, title)
else -> context.getString(R.string.phase5_status_benefit_confirmed, title)
}
setState { copy(abReportsByNumber = abReportsByNumber + (intent.actionNumber to report), statusMessage = msg) }
}
is BoostContract.Intent.TurnOffAction -> restoreWorkspace(generation)
is BoostContract.Intent.ExecuteCatalogAction -> {
// Never run a per-game operation on an arbitrary installed application.
// Check VIP again here so direct intents cannot bypass the UI paywall.
val operation = OperationId.fromLegacyNumber(intent.actionNumber)
if (intent.actionNumber != 157 && operation != null) {
    val descriptor = OperationRegistry.get(operation)
    check(!descriptor.requiresVip || vip.isVipEffectiveForCurrentSession) {
        context.getString(R.string.screen_requires_vip)
    }
    check(!descriptor.requiresGame || (
        pkg != DEFAULT_PROFILE_PACKAGE_NAME &&
            context.packageManager.getLaunchIntentForPackage(pkg) != null
    )) {
        context.getString(R.string.message_select_an_installed_game_4)
    }
}
if (intent.actionNumber == 157) {
actions.restoreNormalControls()
val hadPending = coordinator.hasPendingRecovery()
val finished = coordinator.finish(generation)
val pending = coordinator.hasPendingRecovery()
publishAction(
intent.actionNumber, pkg,
SnapshotRestoreReportFactory.create(
hadPending, finished && !pending, coordinator.recoveryMessage.value, context::getString,
).copy(
method = context.getString(R.string.message_sessioncoordinator_finish_session_journals_and_snapshot_3),
operationId = OperationId.GLOBAL_RESTORE.name,
verification = if (pending || !finished) VerificationStatus.ROLLBACK_PENDING
else if (hadPending) VerificationStatus.APPLIED_VERIFIED
else VerificationStatus.NOT_APPLICABLE,
),
)
} else if (intent.actionNumber == 76) {
frames.requireAvailable()
requireUsage()
val launch = context.packageManager.getLaunchIntentForPackage(pkg)
?: error(context.getString(R.string.message_select_an_installed_game_4))
coordinator.runSession(pkg, label) {
frames.start(pkg)
withContext(Dispatchers.Main) { context.startActivity(launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
}
publishAction(
intent.actionNumber, pkg,
OperationReport.notExecuted(
context.getString(R.string.message_surfaceflinger_metrics_5),
context.getString(R.string.message_capture_timestamps_for_20_seconds_6),
context.getString(R.string.message_measurement_started_see_samples_in_the_smoothness_secti_7),
verificationStatus = VerificationStatus.NOT_VERIFIED,
),
)
} else {
val report = actions.dispatch(intent.actionNumber, pkg, intent.value, intent.manualConfirmed)
publishAction(intent.actionNumber, pkg, report)
}
}
BoostContract.Intent.MeasureFrames -> {
frames.requireAvailable()
val launch = context.packageManager.getLaunchIntentForPackage(pkg)
?: error(context.getString(R.string.message_select_an_installed_game_9))
requireUsage()
coordinator.runSession(pkg, label) {
frames.start(pkg)
withContext(Dispatchers.Main) { context.startActivity(launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
}
}
BoostContract.Intent.OptimizeGameNow -> {
val launch = context.packageManager.getLaunchIntentForPackage(pkg)
if (launch == null) {
setState { copy(statusMessage = context.getString(
    R.string.message_select_an_installed_game_in_the_games_tab_first_10)) }
return@launch
}
coordinator.runSession(pkg, label) {
    val reports = tuning.beginProfile(pkg, force = true)
    val extraNotes = gameExtras.prepareForGame(pkg)
    setState {
        copy(statusMessage = (
            if (reports.isEmpty()) context.getString(R.string.message_game_opened_without_applying_profile_settings_12)
            else context.getString(R.string.message_profile_processed_see_confirmed_settings_in_the_catalog_13)
        ) + if (extraNotes.isNotEmpty()) "\n" + extraNotes.joinToString("\n") else "")
    }
    withContext(Dispatchers.Main) { context.startActivity(launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
}
}
is BoostContract.Intent.SetFocus, is BoostContract.Intent.SetAutoShield -> Unit
BoostContract.Intent.RestoreSnapshotNow -> restoreWorkspace(generation)
}
} catch (cancelled: CancellationException) {
throw cancelled
} catch (error: Exception) {
setState { copy(statusMessage = error.message ?: context.getString(
    R.string.message_could_not_complete_the_operation_14)) }
} finally {
setState { copy(isWorking = false, workingActionNumber = null) }
}
}
}
