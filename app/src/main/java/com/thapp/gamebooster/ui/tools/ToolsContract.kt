package com.thapp.gamebooster.ui.tools

import com.thapp.gamebooster.core.mvi.UiState
import com.thapp.gamebooster.core.mvi.UiIntent
import com.thapp.gamebooster.core.mvi.UiEffect
import com.thapp.gamebooster.core.result.OperationReport
import com.thapp.gamebooster.monitor.overlay.OverlayCorner

data class ToolsUiState(
    val isLoading: Boolean = false,
    val breakReminderIntervalInput: String = "45",
    val breakReminderConfiguredMinutes: Int = 0,
    val breakReminderNotificationsEnabled: Boolean = false,
    val breakReminderSaving: Boolean = false,
    val breakReminderLastDeliveryStatus: String = "",
    val lastOperationReport: OperationReport? = null,
    val hasOverlayPermission: Boolean = false,
    val overlayRunning: Boolean = false,
    val selectedCorner: OverlayCorner = OverlayCorner.TOP_START,
    val adsConsentGranted: Boolean = false,
    val activeTestAdUnitId: String = "",
    val hasPendingSnapshot: Boolean = false,
    val pendingSnapshotSummary: String = "",
    val protectedWhitelistCount: Int = 0,
    val protectedPackagesPreview: List<String> = emptyList(),
    val statusMessage: String? = null,
) : UiState {
    val breakRemindersEnabled get() = breakReminderConfiguredMinutes in 1..240
    val isBreakReminderInputValid get() = breakReminderIntervalInput.toIntOrNull()?.let { it in 1..240 } == true
}

internal fun initialToolsState(context: android.content.Context) = ToolsUiState(
    breakReminderLastDeliveryStatus = context.getString(com.thapp.gamebooster.R.string
        .reminder_message_no_reminder_requested_1),
    pendingSnapshotSummary = context.getString(com.thapp.gamebooster.R.string.tools_checking_recovery),
)

sealed interface ToolsIntent : UiIntent {
    data object Refresh : ToolsIntent
    data class UpdateBreakReminderInterval(val value: String) : ToolsIntent
    data object ApplyBreakReminder : ToolsIntent
    data object DisableBreakReminder : ToolsIntent
    data object OpenNotificationSettings : ToolsIntent
    data class ToggleOverlay(val enabled: Boolean) : ToolsIntent
    data class SelectOverlayCorner(val corner: OverlayCorner) : ToolsIntent
    data class ToggleAdsConsent(val granted: Boolean) : ToolsIntent
    data object RestoreSystemSnapshotNow : ToolsIntent
    data object DismissMessage : ToolsIntent
}
sealed interface ToolsEffect : UiEffect {
    data object OpenOverlayPermissionSettings : ToolsEffect
    data object OpenNotificationSettings : ToolsEffect
}

object SettingsReminderPolicy {
    const val DISABLED = 0
    const val MIN_MINUTES = 1
    const val MAX_MINUTES = 240
    const val DEFAULT_MINUTES = 45
    const val INTERVAL_KEY = "break_reminder_interval_min"
    const val ENABLED_KEY = "break_reminder_enabled_v1"
}
