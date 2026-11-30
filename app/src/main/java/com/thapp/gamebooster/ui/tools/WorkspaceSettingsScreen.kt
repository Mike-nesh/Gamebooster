package com.thapp.gamebooster.ui.tools

import androidx.compose.ui.res.stringResource
import com.thapp.gamebooster.R
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.thapp.gamebooster.BuildConfig
import com.thapp.gamebooster.monitor.overlay.OverlayCorner
import com.thapp.gamebooster.ui.components.BreakReminderSettingsCard
import com.thapp.gamebooster.ui.design.BoosterFeed
import com.thapp.gamebooster.ui.design.BoosterPanel
import com.thapp.gamebooster.ui.design.ChoiceFlow
import com.thapp.gamebooster.ui.design.Notice
import com.thapp.gamebooster.ui.design.ScreenHeading
import com.thapp.gamebooster.ui.design.StatusPill
import com.thapp.gamebooster.ui.design.fullItem
import com.thapp.gamebooster.ui.theme.BoosterAmber
import com.thapp.gamebooster.ui.theme.BoosterGreen
import com.thapp.gamebooster.ui.theme.TextSecondary
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.layout.heightIn

@Composable
@Suppress("FunctionNaming")
fun WorkspaceSettingsScreen(
    uiState: ToolsUiState,
    onIntent: (ToolsIntent) -> Unit,
) {
    BoosterFeed(singleColumn = true) {
        fullItem("heading") {
            ScreenHeading(stringResource(R.string.workspace_monitoring), stringResource(R.string.workspace_preferences),
                stringResource(R.string.workspace_preferences_hint))
        }
        uiState.statusMessage?.let { fullItem("message") { Notice(it) } }
        item(key = "overlay") {
            BoosterPanel {
                SettingToggle(
                    stringResource(R.string.screen_floating_monitor),
                    stringResource(R.string.screen_readings_while_playing),
                    uiState.overlayRunning,
                ) {
                    onIntent(ToolsIntent.ToggleOverlay(it))
                }
                StatusPill(
                    if (uiState.hasOverlayPermission) stringResource(R.string
                        .screen_permission_granted) else stringResource(R.string.screen_overlay_permission_needed),
                    if (uiState.hasOverlayPermission) BoosterGreen else BoosterAmber,
                )
                Text(stringResource(R.string.ui_overlay_position), style = MaterialTheme.typography.titleSmall)
                ChoiceFlow {
                    listOf(
                        stringResource(R.string.screen_top_left),
                        stringResource(R.string.screen_top_right),
                        stringResource(R.string.screen_bottom_left),
                        stringResource(R.string.screen_bottom_right),
                    ).zip(OverlayCorner.entries).forEach { (label, corner) ->
                        FilterChip(
                            selected = uiState.selectedCorner == corner,
                            onClick = { onIntent(ToolsIntent.SelectOverlayCorner(corner)) },
                            label = { Text(label) },
                            modifier = Modifier.heightIn(min = 48.dp),
                        )
                    }
                }
            }
        }
        item(key = "breaks") {
            BreakReminderSettingsCard(
                intervalInput = uiState.breakReminderIntervalInput,
                configuredMinutes = uiState.breakReminderConfiguredMinutes,
                notificationsEnabled = uiState.breakReminderNotificationsEnabled,
                saving = uiState.breakReminderSaving,
                deliveryStatus = uiState.breakReminderLastDeliveryStatus,
                validInput = uiState.isBreakReminderInputValid,
                onInputChange = { onIntent(ToolsIntent.UpdateBreakReminderInterval(it)) },
                onApply = { onIntent(ToolsIntent.ApplyBreakReminder) },
                onDisable = { onIntent(ToolsIntent.DisableBreakReminder) },
                onOpenNotifications = { onIntent(ToolsIntent.OpenNotificationSettings) },
            )
        }
        item(key = "privacy") {
            BoosterPanel {
                SettingToggle(
                    stringResource(R.string.screen_ads_privacy),
                    if (BuildConfig.DEBUG) stringResource(R.string.screen_test_ads) else stringResource(R.string
                        .screen_ad_preferences),
                    uiState.adsConsentGranted,
                ) {
                    onIntent(ToolsIntent.ToggleAdsConsent(it))
                }
                Text(
                    stringResource(R.string.ui_consent_form_explanation),
                    color = TextSecondary,
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        }
    }
}
