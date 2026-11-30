package com.thapp.gamebooster.ui.vpn

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.thapp.gamebooster.R
import com.thapp.gamebooster.core.net.AppNetPolicy
import com.thapp.gamebooster.core.net.ThrottlePreset

/**
 * The production hybrid action is present, but it stays disabled until the
 * build has passed both explicit external validation gates. A successful
 * offline build is not device certification.
 */
@Composable
@Suppress("FunctionNaming")
internal fun VpnHybridActivation(
    state: VpnContract.State,
    onIntent: (VpnContract.Intent) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            stringResource(R.string.vpn_hybrid_launch_title),
            style = MaterialTheme.typography.titleMedium,
        )
        Text(
            stringResource(
                if (state.hybridCertified)
                    R.string.vpn_hybrid_launch_ready
                else R.string.vpn_hybrid_launch_pending,
            ),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (state.vpnActive && state.forwardingAvailable) {
            Text(
                stringResource(
                    R.string.vpn_hybrid_stats_flows,
                    state.activeTcpConnections,
                    state.activeUdpFlows,
                    state.limitedUidCount,
                ),
                style = MaterialTheme.typography.bodySmall,
            )
            Text(
                stringResource(
                    R.string.vpn_hybrid_stats_dns,
                    state.dnsCacheHits,
                    state.dnsBlockedDomains,
                ),
                style = MaterialTheme.typography.bodySmall,
            )
            Text(
                stringResource(
                    R.string.vpn_hybrid_stats_shaping,
                    state.shapedUploadBytes,
                    state.shapedDownloadBytes,
                ),
                style = MaterialTheme.typography.bodySmall,
            )
        }
        Button(
            enabled = state.hybridCertified &&
                android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q &&
                state.vip.isUnlocked &&
                !state.vpnActive && !state.isGameSessionActive &&
                !state.savingRules,
            onClick = { onIntent(VpnContract.Intent.StartHybridVpn) },
        ) {
            Text(stringResource(R.string.vpn_hybrid_launch_action))
        }
        if (com.thapp.gamebooster.BuildConfig.DEBUG) {
            VpnHybridDebugPanel(state, onIntent)
        }
    }
}

/**
 * Debug builds only. Explicit single-app consent, second confirmation,
 * and automatic service-side expiry. Does not mark transport as certified.
 */
@Composable
@Suppress("FunctionNaming")
private fun VpnHybridDebugPanel(
    state: VpnContract.State,
    onIntent: (VpnContract.Intent) -> Unit,
) {
    var filter by remember { mutableStateOf("") }
    var menuOpen by remember { mutableStateOf(false) }
    var showConfirmation by remember { mutableStateOf(false) }
    val selected = state.allApps.firstOrNull {
        it.packageName == state.hybridDebugSelectedPackage
    }
    val candidates = state.allApps.asSequence()
        .filter {
            it.blockEligible && (it.policy == AppNetPolicy.ALLOW ||
                it.policy == AppNetPolicy.THROTTLE)
        }
        .filter {
            filter.isBlank() ||
                it.label.contains(filter.trim(), ignoreCase = true) ||
                it.packageName.contains(filter.trim(), ignoreCase = true)
        }
        .take(50)
        .toList()
    Spacer(Modifier.height(8.dp))
    Text(
        stringResource(R.string.vpn_hybrid_debug_title),
        style = MaterialTheme.typography.titleSmall,
    )
    Text(
        stringResource(R.string.vpn_hybrid_debug_warning),
        color = MaterialTheme.colorScheme.error,
        style = MaterialTheme.typography.bodySmall,
    )
    if (state.hybridExperimentActive) {
        Button(onClick = { onIntent(VpnContract.Intent.ToggleMasterVpn(false)) }) {
            Text(stringResource(R.string.vpn_hybrid_debug_stop))
        }
        return
    }
    OutlinedTextField(
        modifier = Modifier.fillMaxWidth(),
        value = filter,
        onValueChange = { filter = it.take(80) },
        label = { Text(stringResource(R.string.vpn_hybrid_debug_filter)) },
        singleLine = true,
        enabled = !state.vpnActive,
    )
    Box {
        OutlinedButton(
            onClick = { menuOpen = true },
            enabled = !state.vpnActive && candidates.isNotEmpty(),
        ) {
            Text(
                selected?.let { "${it.label} (${it.packageName})" }
                    ?: stringResource(R.string.vpn_hybrid_debug_choose),
            )
        }
        DropdownMenu(
            expanded = menuOpen,
            onDismissRequest = { menuOpen = false },
        ) {
            for (app in candidates) {
                DropdownMenuItem(
                    text = { Text("${app.label} · ${app.policy}") },
                    onClick = {
                        menuOpen = false
                        onIntent(VpnContract.Intent.SelectHybridDebugApp(app.packageName))
                    },
                )
            }
        }
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Checkbox(
            checked = state.hybridDebugAcknowledged,
            onCheckedChange = {
                onIntent(VpnContract.Intent.AcknowledgeHybridDebug(it))
            },
            enabled = !state.vpnActive,
        )
        Text(
            stringResource(R.string.vpn_hybrid_debug_ack),
            style = MaterialTheme.typography.bodySmall,
        )
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Checkbox(
            checked = state.hybridDebugNativeRequested,
            onCheckedChange = {
                onIntent(VpnContract.Intent.SetHybridDebugNative(it))
            },
            enabled = !state.vpnActive &&
                (selected?.policy == AppNetPolicy.ALLOW ||
                    selected?.policy == AppNetPolicy.THROTTLE) &&
                android.os.Build.VERSION.SDK_INT >=
                    android.os.Build.VERSION_CODES.R,
        )
        Text(
            stringResource(R.string.vpn_native_debug_toggle),
            style = MaterialTheme.typography.bodySmall,
        )
    }
    if (state.hybridDebugNativeRequested) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Checkbox(
                checked = state.hybridDebugNativeMixedRequested,
                onCheckedChange = {
                    onIntent(VpnContract.Intent.SetHybridDebugNativeMixed(it))
                },
                enabled = !state.vpnActive,
            )
            Text(
                stringResource(R.string.vpn_native_mixed_debug_toggle),
                style = MaterialTheme.typography.bodySmall,
            )
        }
        Text(
            stringResource(
                if (state.hybridDebugNativeMixedRequested)
                    R.string.vpn_native_mixed_debug_warning
                else R.string.vpn_native_debug_warning
            ),
            color = MaterialTheme.colorScheme.error,
            style = MaterialTheme.typography.bodySmall,
        )
    }
    val canRun = state.hybridDebugAcknowledged &&
        selected != null && selected in candidates &&
        (!state.hybridDebugNativeRequested ||
            ((selected.policy == AppNetPolicy.ALLOW ||
                selected.policy == AppNetPolicy.THROTTLE) &&
                android.os.Build.VERSION.SDK_INT >=
                    android.os.Build.VERSION_CODES.R)) &&
        !state.vpnActive &&
        !state.isGameSessionActive && !state.savingRules &&
        android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q
    Button(
        enabled = canRun,
        onClick = { showConfirmation = true },
    ) {
        Text(stringResource(R.string.vpn_hybrid_debug_start))
    }
    if (showConfirmation) {
        AlertDialog(
            onDismissRequest = { showConfirmation = false },
            title = { Text(stringResource(R.string.vpn_hybrid_debug_confirm_title)) },
            text = {
                Text(stringResource(
                    if (state.hybridDebugNativeMixedRequested)
                        R.string.vpn_native_mixed_debug_confirm
                    else R.string.vpn_hybrid_debug_confirm_body
                ))
            },
            confirmButton = {
                TextButton(onClick = {
                    showConfirmation = false
                    onIntent(VpnContract.Intent.StartHybridDebug)
                }) {
                    Text(stringResource(R.string.vpn_hybrid_debug_start))
                }
            },
            dismissButton = {
                TextButton(onClick = { showConfirmation = false }) {
                    Text(stringResource(R.string.vpn_clear_all_cancel))
                }
            },
        )
    }
}

/**
 * Screen controls represent configured USER INTENT. They do not start
 * an experimental TCP/UDP proxy or claim that shaping is currently active.
 */
@Composable
@Suppress("FunctionNaming")
internal fun VpnPolicyOverview(state: VpnContract.State) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            stringResource(R.string.vpn_stage8_policy_header),
            style = MaterialTheme.typography.titleMedium,
        )
        Text(
            stringResource(
                if (state.hybridExperimentActive)
                    R.string.vpn_hybrid_debug_running_warning
                else if (state.vpnActive && state.forwardingAvailable &&
                    state.bandwidthShapingAvailable)
                    R.string.vpn_stage8_hybrid_active
                else R.string.vpn_stage8_policy_explanation,
            ),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (state.requestedThrottleCount > 0 && !state.bandwidthShapingAvailable) {
            Text(
                stringResource(
                    R.string.vpn_stage8_mode_throttle_detail,
                ),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.error,
            )
        }
    }
}

@Composable
@Suppress("FunctionNaming")
internal fun VpnVipSummary(
    state: VpnContract.State,
    onIntent: (VpnContract.Intent) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            stringResource(R.string.vpn_stage8_vip_header),
            style = MaterialTheme.typography.titleMedium,
        )
        Text(
            if (state.vip.isUnlocked) {
                stringResource(
                    R.string.vpn_stage8_vip_active,
                    state.vip.remainingFormatted,
                    state.vip.adsWatchedToday,
                    state.vip.maxAdsPerDay,
                )
            } else {
                stringResource(R.string.vpn_stage8_vip_inactive)
            },
            style = MaterialTheme.typography.bodyMedium,
        )
        if (state.vipGraceActive) {
            Text(
                stringResource(R.string.vpn_stage8_vip_grace),
                color = MaterialTheme.colorScheme.tertiary,
                style = MaterialTheme.typography.bodySmall,
            )
        } else if (state.isGameSessionActive) {
            Text(
                stringResource(R.string.vpn_stage8_game_active),
                style = MaterialTheme.typography.labelMedium,
            )
        }
        TextButton(
            onClick = { onIntent(VpnContract.Intent.RefreshVip) },
        ) {
            Text(stringResource(R.string.vpn_stage8_refresh_vip))
        }
    }
}

@Composable
@Suppress("FunctionNaming")
internal fun VpnAppPolicyControls(
    app: VpnAppItem,
    state: VpnContract.State,
    onIntent: (VpnContract.Intent) -> Unit,
) {
    val editable = !state.savingRules && !state.vipGraceActive &&
        !state.forwardingAvailable
    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            for (choice in AppNetPolicy.values()) {
                val title = when (choice) {
                    AppNetPolicy.BYPASS -> R.string.vpn_stage8_mode_bypass
                    AppNetPolicy.ALLOW -> R.string.vpn_stage8_mode_allow
                    AppNetPolicy.THROTTLE -> R.string.vpn_stage8_mode_throttle
                    AppNetPolicy.BLOCK -> R.string.vpn_stage8_mode_block
                }
                FilterChip(
                    selected = app.policy == choice,
                    enabled = editable && (choice != AppNetPolicy.BLOCK || app.blockEligible),
                    onClick = {
                        onIntent(VpnContract.Intent.SetAppPolicy(app.packageName, choice))
                    },
                    label = { Text(stringResource(title)) },
                )
            }
        }
        if (!app.blockEligible) {
            Text(
                stringResource(R.string.vpn_block_scope_not_supported),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
        }
        val description = when (app.policy) {
            AppNetPolicy.BYPASS -> R.string.vpn_stage8_mode_bypass_detail
            AppNetPolicy.ALLOW ->
                if (state.vpnActive && state.forwardingAvailable)
                    R.string.vpn_stage8_hybrid_allow
                else R.string.vpn_stage8_mode_allow_detail
            AppNetPolicy.THROTTLE ->
                if (state.vpnActive && state.bandwidthShapingAvailable)
                    R.string.vpn_stage8_hybrid_throttle
                else R.string.vpn_stage8_mode_throttle_detail
            AppNetPolicy.BLOCK -> R.string.vpn_stage8_mode_block_detail
        }
        Text(
            stringResource(description),
            style = MaterialTheme.typography.bodySmall,
            color = if (app.policy == AppNetPolicy.THROTTLE &&
                !state.bandwidthShapingAvailable)
                MaterialTheme.colorScheme.error
            else MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (app.policy == AppNetPolicy.THROTTLE) {
            Spacer(Modifier.height(2.dp))
            Text(
                stringResource(R.string.vpn_stage8_rate_label),
                style = MaterialTheme.typography.labelMedium,
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                for (preset in ThrottlePreset.values()) {
                    val title = if (preset == ThrottlePreset.CUSTOM)
                        stringResource(R.string.vpn_stage8_custom)
                    else stringResource(
                        R.string.vpn_stage8_bytes_rate,
                        (preset.bytesPerSecond ?: 0) / 1024,
                    )
                    FilterChip(
                        selected = app.preset == preset,
                        enabled = editable,
                        onClick = {
                            onIntent(
                                VpnContract.Intent.SetThrottlePreset(
                                    app.packageName, preset,
                                ),
                            )
                        },
                        label = { Text(title) },
                    )
                }
            }
            if (app.preset == ThrottlePreset.CUSTOM) {
                OutlinedTextField(
                    modifier = Modifier.fillMaxWidth(),
                    value = state.customRateDrafts[app.packageName]
                        ?: (app.customBytesPerSecond
                            ?: ThrottlePreset.KB64.bytesPerSecond
                            ?: 65536).toString(),
                    onValueChange = {
                        onIntent(
                            VpnContract.Intent.UpdateCustomRateDraft(
                                app.packageName, it,
                            ),
                        )
                    },
                    enabled = editable,
                    label = { Text(stringResource(R.string.vpn_stage8_custom_rate)) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true,
                )
                Button(
                    enabled = editable,
                    onClick = {
                        onIntent(VpnContract.Intent.SaveCustomRate(app.packageName))
                    },
                ) {
                    Text(stringResource(R.string.vpn_stage8_save_rate))
                }
            }
        }
    }
}

@Composable
@Suppress("FunctionNaming")
internal fun VpnDnsSettings(
    state: VpnContract.State,
    onIntent: (VpnContract.Intent) -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            stringResource(R.string.vpn_stage8_dns_header),
            style = MaterialTheme.typography.titleMedium,
        )
        val localDnsFilteringActive =
            state.vpnActive && state.forwardingAvailable &&
                state.dnsEnabled && !state.dnsDirty
        Text(
            stringResource(
                if (localDnsFilteringActive)
                    R.string.vpn_stage8_dns_active
                else R.string.vpn_stage8_dns_explanation,
            ),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                stringResource(R.string.vpn_stage8_dns_toggle),
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.weight(1f),
            )
            Switch(
                checked = state.dnsEnabled,
                enabled = !state.savingDns,
                onCheckedChange = {
                    onIntent(VpnContract.Intent.SetDnsEnabled(it))
                },
            )
        }
        OutlinedTextField(
            modifier = Modifier.fillMaxWidth(),
            value = state.dnsDomainsDraft,
            onValueChange = {
                onIntent(VpnContract.Intent.UpdateDnsDomainsDraft(it))
            },
            enabled = !state.savingDns,
            label = { Text(stringResource(R.string.vpn_stage8_dns_domains)) },
            maxLines = 6,
            minLines = 3,
        )
        Text(
            stringResource(
                if (localDnsFilteringActive)
                    R.string.vpn_stage8_dns_saved_count_active
                else R.string.vpn_stage8_dns_saved_count,
                state.dnsSavedCount,
            ),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Button(
            enabled = !state.savingDns,
            onClick = { onIntent(VpnContract.Intent.SaveDnsSettings) },
        ) {
            Text(
                stringResource(
                    if (state.savingDns)
                        R.string.vpn_stage8_saving
                    else R.string.vpn_stage8_dns_save,
                ),
            )
        }
        state.dnsStatusMessage?.let {
            Text(
                it,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
