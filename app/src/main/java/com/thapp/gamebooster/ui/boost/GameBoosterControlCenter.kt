package com.thapp.gamebooster.ui.boost

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.thapp.gamebooster.R
import com.thapp.gamebooster.engines.vpn.NetBlockerVpnService
import com.thapp.gamebooster.ui.design.ActionButton
import com.thapp.gamebooster.ui.design.AdaptivePair
import com.thapp.gamebooster.ui.design.BoosterPanel
import com.thapp.gamebooster.ui.design.StatusPill
import com.thapp.gamebooster.ui.theme.BoosterCyan
import com.thapp.gamebooster.ui.theme.BoosterGreen
import com.thapp.gamebooster.ui.theme.BoosterGold
import com.thapp.gamebooster.ui.theme.CyberCardBg
import com.thapp.gamebooster.ui.theme.TextSecondary

/**
 * Gamebooster control center (2026 UI).
 *
 * Uses actual state from the session and BLOCK-only VpnService.
 * Never presents an experimental TCP/UDP/DNS/THROTTLE transport as live.
 * Navigation delegates to the existing permission-aware routes.
 */
@Composable
@Suppress("FunctionNaming")
internal fun GameBoosterControlCenter(
    state: BoostContract.State,
    onOpenVpn: () -> Unit,
    onOpenGames: () -> Unit,
    onOpenVip: () -> Unit,
    onOpenAdbWireless: () -> Unit,
) {
    val vpn by NetBlockerVpnService.status.collectAsStateWithLifecycle()
    // A LazyGrid item must expose a single measurable root; without this
    // wrapper the hero may be measured behind the second card on Android.
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
    Surface(
        shape = RoundedCornerShape(24.dp),
        color = CyberCardBg,
        border = BorderStroke(1.5.dp, BoosterCyan.copy(alpha = 0.4f)),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                stringResource(R.string.gb_stage9_control_eyebrow),
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Bold,
                color = BoosterCyan,
            )
            Text(
                stringResource(R.string.gb_stage9_control_title),
                style = MaterialTheme.typography.headlineMedium,
                fontWeight = FontWeight.Bold,
            )
            Text(
                stringResource(R.string.gb_stage9_control_subtitle),
                style = MaterialTheme.typography.bodyMedium,
                color = TextSecondary,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                StatusPill(
                    stringResource(
                        if (vpn.running) R.string.gb_stage9_vpn_running
                        else R.string.gb_stage9_vpn_stopped,
                    ),
                    color = if (vpn.running) BoosterGreen else BoosterGold,
                )
                if (state.vipUnlocked) {
                    StatusPill(
                        stringResource(R.string.gb_stage9_vip_active),
                        color = BoosterCyan,
                    )
                }
            }
            if (vpn.vipGraceActive) {
                Text(
                    stringResource(R.string.gb_stage9_vip_grace),
                    style = MaterialTheme.typography.bodySmall,
                    color = BoosterGold,
                )
            }
            Text(
                stringResource(R.string.gb_stage9_vpn_modes_note),
                style = MaterialTheme.typography.labelMedium,
                color = TextSecondary,
            )
            AdaptivePair(
                first = {
                    ActionButton(
                        label = stringResource(R.string.gb_stage9_open_vpn),
                        onClick = onOpenVpn,
                    )
                },
                second = {
                    ActionButton(
                        label = stringResource(R.string.gb_stage9_open_games),
                        onClick = onOpenGames,
                        secondary = true,
                    )
                },
            )
        }
    }

    BoosterPanel(accent = BoosterCyan) {
        Text(
            stringResource(R.string.gb_stage9_capabilities_title),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
        )
        AdaptivePair(
            first = {
                StatusModule(
                    title = stringResource(R.string.gb_stage9_capability_vpn_title),
                    status = if (vpn.running)
                        stringResource(R.string.gb_stage9_vpn_running)
                    else stringResource(R.string.gb_stage9_vpn_stopped),
                    detail = stringResource(R.string.gb_stage9_capability_vpn_detail),
                )
            },
            second = {
                StatusModule(
                    title = stringResource(R.string.gb_stage9_capability_tools_title),
                    status = state.activeAuthorizationMode.name.replace('_', ' '),
                    detail = stringResource(R.string.gb_stage9_capability_tools_detail),
                )
            },
        )
        Text(
            stringResource(R.string.gb_stage9_vip_summary, state.vipRemainingFormatted),
            style = MaterialTheme.typography.bodySmall,
            color = TextSecondary,
        )
        AdaptivePair(
            first = {
                ActionButton(
                    label = stringResource(R.string.gb_stage9_open_vip),
                    onClick = onOpenVip,
                    secondary = true,
                )
            },
            second = {
                ActionButton(
                    label = stringResource(R.string.gb_stage9_open_adb),
                    onClick = onOpenAdbWireless,
                    secondary = true,
                )
            },
        )
    }
    }
}

@Composable
@Suppress("FunctionNaming")
private fun StatusModule(
    title: String,
    status: String,
    detail: String,
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
    ) {
        Column(
            Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                title,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Bold,
            )
            Text(
                status,
                style = MaterialTheme.typography.titleMedium,
                color = BoosterCyan,
            )
            Text(
                detail,
                style = MaterialTheme.typography.bodySmall,
                color = TextSecondary,
            )
        }
    }
}
