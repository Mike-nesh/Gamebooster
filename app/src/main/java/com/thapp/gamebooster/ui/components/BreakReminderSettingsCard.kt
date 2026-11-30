package com.thapp.gamebooster.ui.components

import androidx.compose.ui.res.stringResource
import com.thapp.gamebooster.R

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import com.thapp.gamebooster.ui.design.ActionButton
import com.thapp.gamebooster.ui.design.BoosterPanel
import com.thapp.gamebooster.ui.design.Notice
import com.thapp.gamebooster.ui.theme.TextSecondary

@Composable
@Suppress("FunctionNaming")
fun BreakReminderSettingsCard(
    intervalInput: String, configuredMinutes: Int, notificationsEnabled: Boolean, saving: Boolean,
    deliveryStatus: String, validInput: Boolean, onInputChange: (String) -> Unit, onApply: () -> Unit,
    onDisable: () -> Unit, onOpenNotifications: () -> Unit,
) {
    BoosterPanel {
        Text(stringResource(R.string.ui_take_break), style = MaterialTheme.typography.titleLarge)
        Text(if (configuredMinutes in 1..240) androidx.compose.ui.res.pluralStringResource(R.plurals
            .ui_reminder_interval, configuredMinutes, configuredMinutes) else stringResource(R.string
            .ui_reminders_off), color = TextSecondary)
        OutlinedTextField(intervalInput, onInputChange, label = { Text(stringResource(R.string.ui_break_minutes)) },
            supportingText = { Text(stringResource(R.string.ui_break_range)) },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), singleLine = true,
            enabled = !saving, isError = !validInput, modifier = Modifier.fillMaxWidth())
        ActionButton(if (saving) stringResource(R.string.ui_saving_reminder) else stringResource(R.string
            .ui_save_reminder), onApply, enabled = !saving && validInput)
        ActionButton(stringResource(R.string.ui_action_disable_reminder_37280d), onDisable, enabled = !saving,
            secondary = true)
        Text(deliveryStatus, style = MaterialTheme.typography.bodySmall, color = TextSecondary)
        if (!notificationsEnabled) Notice(stringResource(R.string
            .ui_action_enable_notifications_to_receive_reminders_57badf))
        Text(stringResource(R.string.ui_break_policy), style = MaterialTheme.typography.bodySmall, color =
            TextSecondary)
        ActionButton(stringResource(R.string.ui_action_notification_settings_2d1eda), onOpenNotifications,
            enabled = !saving, secondary = true)
    }
}
