package com.thapp.gamebooster.ui.tools
import com.thapp.gamebooster.R
import android.content.Context
import androidx.core.app.NotificationManagerCompat
import com.thapp.gamebooster.engines.normal.storage.NormalPreferencesStore
import com.thapp.gamebooster.session.reminders.BreakReminderEngine
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import androidx.lifecycle.viewModelScope
import com.thapp.gamebooster.ads.AdsManager
import com.thapp.gamebooster.ads.ConsentManager
import com.thapp.gamebooster.core.dispatchers.DispatcherProvider
import com.thapp.gamebooster.core.result.OperationReport
import com.thapp.gamebooster.core.result.VerificationStatus
import com.thapp.gamebooster.core.mvi.MviViewModel
import com.thapp.gamebooster.engines.whitelist.NeverOptimizeList
import com.thapp.gamebooster.monitor.overlay.OverlayCorner
import com.thapp.gamebooster.monitor.overlay.OverlayPermissionHelper
import com.thapp.gamebooster.monitor.overlay.OverlayService
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@HiltViewModel
class ToolsViewModel @Inject constructor(
    private val consentManager: ConsentManager,
    private val adsManager: AdsManager,
    private val neverOptimizeList: NeverOptimizeList,
    private val breakReminderEngine: BreakReminderEngine,
    private val normalPreferencesStore: NormalPreferencesStore,
    private val tuning: com.thapp.gamebooster.engines.session.SessionTuningEngine,
    private val coordinator: com.thapp.gamebooster.session.SessionCoordinator,
    private val dispatcherProvider: DispatcherProvider,
    @ApplicationContext private val context: Context,
) : MviViewModel<ToolsUiState, ToolsIntent, ToolsEffect>(initialToolsState(context)) {
    private val reminderConfigurationMutex = Mutex()
    init {
        setState { copy(selectedCorner = OverlayService.savedCorner(context)) }
        viewModelScope.launch {
            OverlayService.status.collectLatest { status ->
                setState { copy(overlayRunning = status.running,
                    selectedCorner = if (status.running) status.corner ?: selectedCorner else OverlayService
                        .savedCorner(context),
                    statusMessage = status.error ?: statusMessage) }
            }
        }
        refresh()
    }
    override fun onIntent(intent: ToolsIntent) {
        when (intent) {
            ToolsIntent.Refresh -> refresh()
            is ToolsIntent.UpdateBreakReminderInterval -> setState { copy(breakReminderIntervalInput = intent
                .value.filter { it in '0'..'9' }.take(3)) }
            ToolsIntent.ApplyBreakReminder -> {
                val minutes = currentState.breakReminderIntervalInput.toIntOrNull()
                if (minutes != null && minutes in 1..240) configureBreakReminder(minutes)
                else setState { copy(statusMessage = context.getString(R.string
                    .message_choose_between_1_and_240_minutes_21)) }
            }
            ToolsIntent.DisableBreakReminder -> configureBreakReminder(0)
            ToolsIntent.OpenNotificationSettings -> emitEffect(ToolsEffect.OpenNotificationSettings)
            is ToolsIntent.ToggleOverlay -> toggleOverlay(intent.enabled)
            is ToolsIntent.SelectOverlayCorner -> selectCorner(intent.corner)
            is ToolsIntent.ToggleAdsConsent -> toggleConsent(intent.granted)
            ToolsIntent.RestoreSystemSnapshotNow -> restoreSystemNow()
            ToolsIntent.DismissMessage -> setState { copy(statusMessage = null) }
        }
    }
    private fun refresh() {
        refreshReminderPreferences()
        viewModelScope.launch(dispatcherProvider.io) {
            try {
            val protected = (neverOptimizeList.getSystemExemptPackages() + neverOptimizeList
                .getUserWhitelistedPackages()).sorted()
            val pending = coordinator.hasPendingRecovery()
            setState { copy(hasOverlayPermission = OverlayPermissionHelper.hasPermission(context),
                adsConsentGranted = consentManager.canRequestAds, activeTestAdUnitId = adsManager.activeAdUnitId,
                protectedWhitelistCount = protected.size, protectedPackagesPreview = protected.take(8),
                hasPendingSnapshot = pending,
                pendingSnapshotSummary = if (pending) context.getString(R.string
                    .message_some_settings_are_awaiting_recovery_you_can_restore_the_22) else context.getString(
                    R.string.message_no_settings_are_awaiting_recovery_23)) }
            } catch (cancelled: CancellationException) { throw cancelled
            } catch (error: Exception) {
                setState { copy(hasPendingSnapshot = true, pendingSnapshotSummary = context.getString(R.string
                    .message_could_not_check_recovery_no_records_are_discarded_24), statusMessage = error.message) }
            }
        }
    }
    private fun appNotificationsEnabled(): Boolean = try {
        NotificationManagerCompat.from(context).areNotificationsEnabled()
    } catch (exception: Exception) { false }

    private fun configuredReminderMinutes(): Int {
        val enabled = normalPreferencesStore.getBoolean(SettingsReminderPolicy.ENABLED_KEY, false)
        val stored = normalPreferencesStore.getInt(SettingsReminderPolicy.INTERVAL_KEY, SettingsReminderPolicy.DISABLED)
        return if (enabled && stored in SettingsReminderPolicy.MIN_MINUTES..SettingsReminderPolicy
            .MAX_MINUTES) stored else SettingsReminderPolicy.DISABLED
    }

    private fun refreshReminderPreferences() {
        val saved = configuredReminderMinutes()
        setState {
            copy(
                breakReminderConfiguredMinutes = saved,
                breakReminderIntervalInput = if (saved > 0) saved.toString() else SettingsReminderPolicy
                    .DEFAULT_MINUTES.toString(),
                breakReminderNotificationsEnabled = appNotificationsEnabled(),
                breakReminderLastDeliveryStatus = breakReminderEngine.lastDeliveryStatus,
            )
        }
    }

    private fun configureBreakReminder(minutes: Int) {
        viewModelScope.launch(dispatcherProvider.io) {
            reminderConfigurationMutex.withLock {
                setState { copy(breakReminderSaving = true) }
                try {
                    val before = configuredReminderMinutes()
                    val result = breakReminderEngine.configure(minutes)
                    val saved = configuredReminderMinutes()
                    val report = OperationReport(
                        action = context.getString(R.string.message_configure_break_reminder_25),
                        method = context.getString(R.string
                            .message_breakreminderengine_configure_persistent_configuration_26),
                        authorizationRequirement = OperationReport.AuthorizationRequirement.NORMAL,
                        compatibility = OperationReport.CompatibilityAssessment.SUPPORTED,
                        execution = if (result.saved) OperationReport.ExecutionOutcome
                            .APPLIED else OperationReport.ExecutionOutcome.FAILED,
                        verification = if (result.saved) VerificationStatus
                            .APPLIED_NOT_VERIFIED else VerificationStatus.FAILED,
                        previousState = context.getString(R.string
                            .message_previously_enabled_interval_1_s_min_27, (before).toString()),
                        newState = result.details,
                        reversible = false, restoration = null, error = null,
                        operationId = "SESSION_BREAK_REMINDER_CONFIGURATION",
                    )
                    setState {
                        copy(
                            breakReminderConfiguredMinutes = saved,
                            breakReminderNotificationsEnabled = appNotificationsEnabled(),
                            breakReminderLastDeliveryStatus = breakReminderEngine.lastDeliveryStatus,
                            lastOperationReport = report,
                            statusMessage = result.details,
                        )
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (exception: Exception) {
                    setState { copy(statusMessage = context.getString(R.string
                        .message_could_not_finish_configuring_the_reminder_check_its_sta_28)) }
                } finally {
                    setState { copy(breakReminderSaving = false) }
                }
            }
        }
    }

    private fun toggleOverlay(enabled: Boolean) {
        if (enabled && !OverlayPermissionHelper.hasPermission(context)) {
            emitEffect(ToolsEffect.OpenOverlayPermissionSettings)
            return
        }
        if (enabled) OverlayService.start(context, com.thapp.gamebooster.monitor.overlay.OverlayConfigStore(
            context).load().copy(corner = currentState.selectedCorner))
        else OverlayService.stop(context)
    }

    private fun selectCorner(corner: OverlayCorner) {
        viewModelScope.launch(dispatcherProvider.io) {
            if (!OverlayService.saveCorner(context, corner)) {
                setState { copy(statusMessage = context.getString(R.string
                    .message_could_not_save_the_monitor_position_29)) }
                return@launch
            }
            setState { copy(selectedCorner = corner) }
            if (OverlayService.status.value.running) withContext(dispatcherProvider.main) {
                OverlayService.updateConfig(context, com.thapp.gamebooster.monitor.overlay.OverlayConfigStore(
                    context).load().copy(corner = corner))
            }
        }
    }

    private fun toggleConsent(granted: Boolean) {
        viewModelScope.launch {
            try {
                if (granted) consentManager.grantConsent() else consentManager.revokeConsent()
                setState { copy(adsConsentGranted = consentManager.canRequestAds,
                    statusMessage = if (granted) context.getString(R.string
                        .message_preference_saved_complete_the_privacy_form_when_request_30)
                    else context.getString(R.string.message_consent_withdrawn_and_saved_31)) }
            } catch (cancelled: CancellationException) { throw cancelled
            } catch (error: Exception) {
                setState { copy(adsConsentGranted = false, statusMessage = context.getString(R.string
                    .message_could_not_save_the_preference_1_s_ads_will_not_be_reque_32, error.message)) }
            }
        }
    }

    private fun restoreSystemNow() {
        if (currentState.isLoading) return
        setState { copy(isLoading = true) }
        viewModelScope.launch(dispatcherProvider.io) {
            try {
                coordinator.recoverNow(allowLegacyDns = true, allowLegacyDnd = true)
                setState { copy(statusMessage = tuning.reports.value.firstOrNull()?.newState.orEmpty() + " " +
                    coordinator.recoveryMessage.value) }
                refresh()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                setState { copy(statusMessage = context.getString(R.string.message_restoration_pending_1_s_34,
                    error.message ?: context.getString(R.string.message_recovery_incomplete)),
                    hasPendingSnapshot = true) }
            } finally { setState { copy(isLoading = false) } }
        }
    }
}
