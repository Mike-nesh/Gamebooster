package com.thapp.gamebooster.ui.boost

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.thapp.gamebooster.R
import com.thapp.gamebooster.compat.model.AuthorizationMode
import com.thapp.gamebooster.compat.report.CompatibilityFormatter
import com.thapp.gamebooster.ui.design.ActionButton
import com.thapp.gamebooster.ui.design.AdaptivePair
import com.thapp.gamebooster.ui.design.BoosterPanel
import com.thapp.gamebooster.ui.design.ChoiceFlow
import com.thapp.gamebooster.ui.design.Notice
import com.thapp.gamebooster.ui.design.StatusPill
import com.thapp.gamebooster.ui.profiles.DEFAULT_PROFILE_PACKAGE_NAME
import com.thapp.gamebooster.ui.theme.BoosterAmber
import com.thapp.gamebooster.ui.theme.BoosterCyan
import com.thapp.gamebooster.ui.theme.BoosterGold
import com.thapp.gamebooster.ui.theme.BoosterGreen
import com.thapp.gamebooster.ui.theme.CyberCardBorder
import com.thapp.gamebooster.ui.theme.TextSecondary
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue

@Composable
@Suppress("FunctionNaming")
internal fun SessionControls(
    state: BoostContract.State,
    onIntent: (BoostContract.Intent) -> Unit,
    onGames: () -> Unit,
    onProfiles: () -> Unit,
    onPermissions: () -> Unit,
    onVip: () -> Unit,
    onOpenAdbWireless: () -> Unit,
) {
    val formatter = CompatibilityFormatter(LocalContext.current)
    val hasGame = state.packageName != DEFAULT_PROFILE_PACKAGE_NAME
    var showAdvanced by rememberSaveable { mutableStateOf(false) }

    BoosterPanel(accent = if (hasGame) BoosterGreen else BoosterCyan) {
        LaunchDeckHeader(
            title = if (hasGame) state.gameLabel else stringResource(R.string.deck_title),
            subtitle = stringResource(if (hasGame) R.string.deck_ready else R.string.deck_pick),
        )
        ActionButton(
            label = stringResource(if (hasGame) R.string.ui_action_change_game_51381b else R.string.ui_choose_game),
            onClick = onGames,
            enabled = !state.isWorking,
            secondary = hasGame,
        )
        // Session enhancements (only visible when a game is selected)
        if (hasGame) {
            HorizontalDivider(color = CyberCardBorder)

            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(stringResource(R.string.gb3_focus_title), style = MaterialTheme.typography.titleSmall)
                    Text(
                        stringResource(R.string.gb3_focus_subtitle),
                        style = MaterialTheme.typography.bodySmall,
                        color = TextSecondary,
                    )
                }
                Switch(
                    checked = state.focusEnabled,
                    onCheckedChange = { onIntent(BoostContract.Intent.SetFocus(it)) },
                    enabled = !state.isWorking,
                )
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(stringResource(R.string.gb3_shield_title), style = MaterialTheme.typography.titleSmall)
                    Text(
                        stringResource(R.string.gb3_shield_subtitle),
                        style = MaterialTheme.typography.bodySmall,
                        color = TextSecondary,
                    )
                }
                Switch(
                    checked = state.autoShieldEnabled,
                    onCheckedChange = { onIntent(BoostContract.Intent.SetAutoShield(it)) },
                    enabled = !state.isWorking,
                )
            }
            Text(
                stringResource(R.string.gb3_session_auto_note),
                style = MaterialTheme.typography.bodySmall,
                color = TextSecondary,
            )

            ActionButton(
                label = stringResource(R.string.ui_apply_and_play),
                onClick = { onIntent(BoostContract.Intent.OptimizeGameNow) },
                enabled = !state.isWorking,
            )
        }

        // Access mode (advanced, collapsed by default)
        HorizontalDivider(color = CyberCardBorder)
        TextButton(onClick = { showAdvanced = !showAdvanced }) {
            val advRes = if (showAdvanced) R.string.gb2_hide_advanced else R.string.gb2_show_advanced
            Text(stringResource(advRes))
        }
        if (showAdvanced) {
            val vipLabel = stringResource(
                if (state.vipUnlocked) R.string.screen_watch_ad_hour
                else R.string.controls_unlock_vip_ad,
            )
            ActionButton(
                label = vipLabel,
                onClick = onVip,
                enabled = !state.isWorking,
                secondary = true,
            )
            Text(stringResource(R.string.gb2_mode_explanation), color = TextSecondary, style = MaterialTheme
                .typography.bodySmall)
            ChoiceFlow {
                val shellMode = if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.R) {
                    AuthorizationMode.SHELL_LEGACY
                } else {
                    AuthorizationMode.SHELL_TLS
                }
                listOf(AuthorizationMode.NORMAL, shellMode, AuthorizationMode.ROOT_DIRECT)
                    .forEach { mode ->
                    val selected = state.activeAuthorizationMode == mode
                    FilterChip(
                        selected = selected,
                        onClick = { onIntent(BoostContract.Intent.SelectAuthorizationMode(mode)) },
                        enabled = !state.isWorking,
                        modifier = Modifier.heightIn(min = 44.dp),
                        label = { Text(formatter.authorizationMode(mode)) },
                    )
                }
            }
            ActionButton("ABRIR CONEXIÓN ADB INALÁMBRICO", onOpenAdbWireless, secondary = true)
            AdaptivePair(
                first = { ActionButton(stringResource(R.string.ui_game_profile), onProfiles, secondary = true) },
                second = { ActionButton(stringResource(R.string.gb2_permissions), onPermissions, secondary = true) },
            )
        }

        if (state.isWorking) LinearProgressIndicator(Modifier.fillMaxWidth(), color = BoosterCyan)
        if (state.statusMessage.isNotBlank()) Notice(state.statusMessage, BoosterCyan)
    }
}

@Composable
@Suppress("FunctionNaming")
internal fun RestoreAllDialog(onDismiss: () -> Unit, onConfirm: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.phase3_restore_all_button)) },
        text = { Text(stringResource(R.string.workspace_restore_scope)) },
        confirmButton = { TextButton(onClick = onConfirm) { Text(stringResource(R.string
            .phase3_restore_all_button)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.screen_cancel)) } },
    )
}
