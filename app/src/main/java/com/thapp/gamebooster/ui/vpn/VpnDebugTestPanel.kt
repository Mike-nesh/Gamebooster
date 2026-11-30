package com.thapp.gamebooster.ui.vpn

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.thapp.gamebooster.BuildConfig
import com.thapp.gamebooster.R

/**
 * Explicit single-app BLOCK smoke test. Never starts the full proxy,
 * grants VIP, routes system apps or changes durable policy preferences.
 *
 * It is unavailable in release APKs: both UI and service check DEBUG.
 */
@Composable
@Suppress("FunctionNaming")
internal fun VpnDebugTestPanel(
    state: VpnContract.State,
    onIntent: (VpnContract.Intent) -> Unit,
) {
    if (!BuildConfig.DEBUG) return

    val candidates = state.allApps.filter { it.blockEligible }
    val selected = candidates.firstOrNull {
        it.packageName == state.debugSelectedPackage
    }
    var expanded by remember { mutableStateOf(false) }
    val eligibleToStart = !state.vpnActive &&
        !state.isGameSessionActive &&
        !state.savingRules &&
        state.debugAcknowledged &&
        selected != null

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            stringResource(R.string.vpn_debug_header),
            style = MaterialTheme.typography.titleMedium,
        )
        Text(
            stringResource(R.string.vpn_debug_description),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (state.debugTestActive) {
            Text(
                stringResource(R.string.vpn_debug_running),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.error,
            )
            Button(
                onClick = { onIntent(VpnContract.Intent.StopDebugVpn) },
            ) {
                Text(stringResource(R.string.vpn_debug_stop))
            }
        } else {
            Box {
                OutlinedButton(
                    enabled = !state.vpnActive && !state.isGameSessionActive,
                    onClick = { expanded = true },
                ) {
                    Text(
                        selected?.label ?: stringResource(R.string.vpn_debug_select_app),
                    )
                }
                DropdownMenu(
                    expanded = expanded,
                    onDismissRequest = { expanded = false },
                ) {
                    for (app in candidates) {
                        DropdownMenuItem(
                            text = { Text(app.label + " · " + app.packageName) },
                            onClick = {
                                expanded = false
                                onIntent(VpnContract.Intent.SelectDebugApp(app.packageName))
                            },
                        )
                    }
                }
            }
            if (selected == null) {
                Text(
                    stringResource(R.string.vpn_debug_no_app),
                    style = MaterialTheme.typography.labelSmall,
                )
            } else {
                Text(
                    selected.packageName,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Checkbox(
                    checked = state.debugAcknowledged,
                    enabled = !state.vpnActive,
                    onCheckedChange = {
                        onIntent(VpnContract.Intent.SetDebugAcknowledged(it))
                    },
                )
                Text(
                    stringResource(R.string.vpn_debug_ack),
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            Button(
                enabled = eligibleToStart,
                onClick = { onIntent(VpnContract.Intent.StartDebugVpn) },
            ) {
                Text(stringResource(R.string.vpn_debug_start))
            }
        }
        Text(
            stringResource(R.string.vpn_debug_disclaimer),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
