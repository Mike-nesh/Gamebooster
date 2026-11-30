package com.thapp.gamebooster.ui.vpn

import android.app.Activity
import android.net.VpnService
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.thapp.gamebooster.R
import com.thapp.gamebooster.ui.design.ActionButton
import com.thapp.gamebooster.ui.design.AdaptivePair
import com.thapp.gamebooster.ui.design.BoosterFeed
import com.thapp.gamebooster.ui.design.BoosterGlyph
import com.thapp.gamebooster.ui.design.GlyphIcon
import com.thapp.gamebooster.ui.design.LocalDeviceProfile
import com.thapp.gamebooster.ui.design.NeoAvatar
import com.thapp.gamebooster.ui.design.NeoBackground
import com.thapp.gamebooster.ui.design.NeoCard
import com.thapp.gamebooster.ui.design.NeoCounter
import com.thapp.gamebooster.ui.design.NeoStat
import com.thapp.gamebooster.ui.design.Notice
import com.thapp.gamebooster.ui.design.OemBackgroundGuide
import com.thapp.gamebooster.ui.design.PerformanceTier
import com.thapp.gamebooster.ui.design.PowerSwitch
import com.thapp.gamebooster.ui.design.ScreenHeading
import com.thapp.gamebooster.ui.design.ShieldHero
import com.thapp.gamebooster.ui.design.StatusPill
import com.thapp.gamebooster.ui.design.fullItem
import com.thapp.gamebooster.ui.design.rememberDeviceProfile
import com.thapp.gamebooster.ui.theme.BoosterAmber
import com.thapp.gamebooster.ui.theme.BoosterCyan
import com.thapp.gamebooster.ui.theme.BoosterGreen
import com.thapp.gamebooster.ui.theme.ModeRootRed
import com.thapp.gamebooster.ui.theme.TextSecondary
import java.text.NumberFormat
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue

@Composable
@Suppress("FunctionNaming")
fun VpnRoute(viewModel: VpnViewModel = hiltViewModel()) {
    val context = LocalContext.current
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val vpnLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
        if (res.resultCode == Activity.RESULT_OK) {
            viewModel.onIntent(VpnContract.Intent.OnVpnPermissionGranted)
        } else {
            viewModel.onIntent(VpnContract.Intent.OnVpnPermissionDenied)
        }
    }

    LaunchedEffect(viewModel) {
        viewModel.uiEffect.collect { effect ->
            when (effect) {
                VpnContract.Effect.RequestVpnPermission -> {
                    val prepare = VpnService.prepare(context)
                    if (prepare != null) vpnLauncher.launch(prepare)
                    else viewModel.onIntent(VpnContract.Intent.OnVpnPermissionGranted)
                }
            }
        }
    }

    VpnScreen(state = state, onIntent = viewModel::onIntent)
}

@Composable
@Suppress("FunctionNaming")
fun VpnScreen(state: VpnContract.State, onIntent: (VpnContract.Intent) -> Unit) {
    val context = LocalContext.current
    val profile = rememberDeviceProfile()
    val heroColor = if (state.vpnActive) BoosterGreen else profile.brand.accent
    val shownBlockedCount = if (state.vpnActive) state.liveBlockedCount
        else state.blockedPackages.size
    val tierLabel = stringResource(
        when (profile.tier) {
            PerformanceTier.LITE -> R.string.neo_vpn_tier_lite
            PerformanceTier.BALANCED -> R.string.neo_vpn_tier_balanced
            PerformanceTier.ULTRA -> R.string.neo_vpn_tier_ultra
        },
    )

    var showClearBlocksConfirmation by remember { mutableStateOf(false) }
    if (showClearBlocksConfirmation) {
        AlertDialog(
            onDismissRequest = { showClearBlocksConfirmation = false },
            title = { Text(stringResource(R.string.vpn_clear_all_confirm_title)) },
            text = { Text(stringResource(R.string.vpn_clear_all_confirm_body)) },
            confirmButton = {
                TextButton(onClick = {
                    showClearBlocksConfirmation = false
                    onIntent(VpnContract.Intent.ClearAllBlocks)
                }) {
                    Text(stringResource(R.string.vpn_clear_all_confirm_action))
                }
            },
            dismissButton = {
                TextButton(onClick = { showClearBlocksConfirmation = false }) {
                    Text(stringResource(R.string.vpn_clear_all_cancel))
                }
            },
        )
    }

    CompositionLocalProvider(LocalDeviceProfile provides profile) {
        NeoBackground(accent = heroColor) {
            BoosterFeed(singleColumn = true) {
                fullItem("heading") {
                    ScreenHeading(
                        eyebrow = stringResource(R.string.vpn_eyebrow),
                        title = stringResource(R.string.vpn_title),
                        subtitle = stringResource(R.string.vpn_subtitle),
                    )
                }
                fullItem("hero") {
                    NeoCard(accent = heroColor) {
                        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                            ShieldHero(active = state.vpnActive, accent = heroColor)
                        }
                        NeoCounter(
                            value = state.refusedConnections,
                            label = stringResource(R.string.neo_vpn_refused_label),
                            color = heroColor,
                        )
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            NeoStat(stringResource(R.string.neo_vpn_stat_apps), shownBlockedCount.toString(),
                                Modifier.weight(1f), heroColor)
                            NeoStat(stringResource(R.string.neo_vpn_stat_dropped), NumberFormat
                                .getIntegerInstance().format(state.droppedPackets), Modifier.weight(1f), heroColor)
                            NeoStat(stringResource(R.string.neo_vpn_stat_mode), tierLabel, Modifier.weight(
                                1f), heroColor)
                        }
                        Row(
                            Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                StatusPill(
                                    label = stringResource(if (state.vpnActive) R.string.vpn_active_badge else R
                                        .string.vpn_inactive_badge),
                                    color = if (state.vpnActive) BoosterGreen else BoosterAmber,
                                )
                                Text(
                                    text = stringResource(R.string.vpn_notification_body, shownBlockedCount),
                                    style = MaterialTheme.typography.titleMedium,
                                )
                            }
                            PowerSwitch(
                                checked = state.vpnActive,
                                onCheckedChange = { onIntent(VpnContract.Intent.ToggleMasterVpn(it)) },
                            )
                        }
                        state.statusMessage?.let { Notice(it, if (state.vpnActive) BoosterGreen else BoosterCyan) }
                        Text(
                            text = stringResource(
                                R.string.neo_vpn_device_line,
                                profile.brand.label, profile.sdk, profile.ramGbLabel, profile.cores,
                            ),
                            style = MaterialTheme.typography.labelSmall,
                            color = TextSecondary,
                        )
                    }
                }
                fullItem("vip_state") {
                    NeoCard(accent = BoosterCyan) {
                        VpnVipSummary(state, onIntent)
                    }
                }
                fullItem("policy_explanation") {
                    NeoCard(accent = BoosterAmber) {
                        VpnPolicyOverview(state)
                    }
                }
                fullItem("hybrid_activation") {
                    NeoCard(accent = BoosterCyan) {
                        VpnHybridActivation(state, onIntent)
                    }
                }
                if (com.thapp.gamebooster.BuildConfig.DEBUG) {
                    fullItem("debug_vpn_test") {
                        NeoCard(accent = BoosterAmber) {
                            VpnDebugTestPanel(state, onIntent)
                        }
                    }
                }
                fullItem("dns_preferences") {
                    NeoCard(accent = BoosterCyan) {
                        VpnDnsSettings(state, onIntent)
                    }
                }
                if (profile.brand.needsBackgroundGuide) {
                    fullItem("oem_guide") {
                        NeoCard(accent = BoosterAmber) {
                            Text(
                                stringResource(R.string.neo_vpn_oem_title, profile.brand.label),
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                            )
                            Text(stringResource(R.string.neo_vpn_oem_body), style = MaterialTheme.typography
                                .bodySmall, color = TextSecondary)
                            ActionButton(
                                label = stringResource(R.string.neo_vpn_oem_action),
                                onClick = { OemBackgroundGuide.open(context, profile.brand) },
                                secondary = true,
                            )
                        }
                    }
                }
                fullItem("tabs_and_search") {
                    NeoCard {
                        OutlinedTextField(
                            value = state.searchQuery,
                            onValueChange = { onIntent(VpnContract.Intent.UpdateSearch(it)) },
                            label = { Text(stringResource(R.string.vpn_search_apps)) },
                            singleLine = true,
                            leadingIcon = { GlyphIcon(BoosterGlyph.SEARCH) },
                            modifier = Modifier.fillMaxWidth(),
                        )
                        AdaptivePair(
                            first = {
                                ActionButton(
                                    label = stringResource(R.string.vpn_user_apps_tab, state.allApps.count { !it
                                        .isSystem }),
                                    onClick = { onIntent(VpnContract.Intent.SelectTab(VpnAppTab.USER)) },
                                    secondary = state.selectedTab != VpnAppTab.USER,
                                )
                            },
                            second = {
                                ActionButton(
                                    label = stringResource(R.string.vpn_system_apps_tab, state.allApps.count {
                                        it.isSystem }),
                                    onClick = { onIntent(VpnContract.Intent.SelectTab(VpnAppTab.SYSTEM)) },
                                    secondary = state.selectedTab != VpnAppTab.SYSTEM,
                                )
                            },
                        )
                        if (state.blockedPackages.isNotEmpty()) {
                            ActionButton(
                                label = stringResource(R.string.vpn_clear_all_blocks),
                                onClick = { showClearBlocksConfirmation = true },
                                secondary = true,
                                enabled = !state.savingRules && !state.vipGraceActive &&
                                    !state.forwardingAvailable,
                            )
                        }
                        AdaptivePair(
                            first = {
                                ActionButton(
                                    label = stringResource(R.string.vpn_block_all_visible),
                                    onClick = { onIntent(VpnContract.Intent.BlockAllDisplayed) },
                                    secondary = true,
                                    enabled = !state.savingRules && !state.vipGraceActive &&
                                        state.displayedApps.isNotEmpty() &&
                                        state.displayedApps.all { it.blockEligible } &&
                                        !state.forwardingAvailable,
                                )
                            },
                            second = {
                                ActionButton(
                                    label = stringResource(R.string.vpn_allow_all_visible),
                                    onClick = { onIntent(VpnContract.Intent.AllowAllDisplayed) },
                                    secondary = true,
                                    enabled = !state.savingRules && !state.vipGraceActive &&
                                        !state.forwardingAvailable,
                                )
                            },
                        )
                    }
                }
                if (state.isLoading) {
                    fullItem("loading") { LinearProgressIndicator(Modifier.fillMaxWidth()) }
                }
                items(state.displayedApps, key = { it.packageName }) { app ->
                    NeoCard {
                        Row(
                            Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            NeoAvatar(label = app.label, seed = app.packageName)
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(app.label, style = MaterialTheme.typography.titleMedium)
                                Text(app.packageName, style = MaterialTheme.typography.bodySmall, color = TextSecondary)
                                StatusPill(
                                    label = stringResource(
                                        when (app.policy) {
                                            com.thapp.gamebooster.core.net.AppNetPolicy.BLOCK ->
                                                R.string.vpn_stage8_mode_block
                                            com.thapp.gamebooster.core.net.AppNetPolicy.THROTTLE ->
                                                R.string.vpn_stage8_mode_throttle
                                            com.thapp.gamebooster.core.net.AppNetPolicy.BYPASS ->
                                                R.string.vpn_stage8_mode_bypass
                                            com.thapp.gamebooster.core.net.AppNetPolicy.ALLOW ->
                                                R.string.vpn_stage8_mode_allow
                                        }
                                    ),
                                    color = when (app.policy) {
                                        com.thapp.gamebooster.core.net.AppNetPolicy.BLOCK -> ModeRootRed
                                        com.thapp.gamebooster.core.net.AppNetPolicy.THROTTLE -> BoosterAmber
                                        com.thapp.gamebooster.core.net.AppNetPolicy.BYPASS -> BoosterCyan
                                        com.thapp.gamebooster.core.net.AppNetPolicy.ALLOW -> BoosterGreen
                                    },
                                )
                            }
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                Text(
                                    stringResource(R.string.vpn_stage8_block_switch),
                                    style = MaterialTheme.typography.labelSmall,
                                )
                                PowerSwitch(
                                    checked = app.isBlocked,
                                    onCheckedChange = {
                                        onIntent(VpnContract.Intent.ToggleAppBlock(app.packageName, it))
                                    },
                                    activeColor = ModeRootRed,
                                    enabled = !state.savingRules && !state.vipGraceActive &&
                                        !state.forwardingAvailable && app.blockEligible,
                                )
                            }
                        }
                        VpnAppPolicyControls(app, state, onIntent)
                    }
                }
            }
        }
    }
}
