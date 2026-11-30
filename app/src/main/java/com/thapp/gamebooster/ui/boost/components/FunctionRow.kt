package com.thapp.gamebooster.ui.boost.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.thapp.gamebooster.R
import com.thapp.gamebooster.core.operation.OperationId
import com.thapp.gamebooster.compat.model.AuthorizationMode
import com.thapp.gamebooster.core.result.OperationReport
import com.thapp.gamebooster.ui.boost.catalog.ActionLevelFilter
import com.thapp.gamebooster.ui.boost.catalog.CatalogActionItem
import com.thapp.gamebooster.ui.boost.catalog.CatalogOption
import com.thapp.gamebooster.ui.components.ConfirmDialog
import com.thapp.gamebooster.ui.components.OperationReportCard
import com.thapp.gamebooster.ui.design.ActionButton
import com.thapp.gamebooster.ui.design.BoosterPanel
import com.thapp.gamebooster.ui.design.ChoiceFlow
import com.thapp.gamebooster.ui.design.Notice
import com.thapp.gamebooster.ui.design.PowerSwitch
import com.thapp.gamebooster.ui.design.StatusPill
import com.thapp.gamebooster.ui.theme.BoosterAmber
import com.thapp.gamebooster.ui.theme.BoosterBlue
import com.thapp.gamebooster.ui.theme.BoosterCyan
import com.thapp.gamebooster.ui.theme.BoosterGold
import com.thapp.gamebooster.ui.theme.BoosterGreen
import com.thapp.gamebooster.ui.theme.ModeRootRed
import com.thapp.gamebooster.ui.theme.TextSecondary
import androidx.compose.foundation.layout.heightIn
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue

@Composable
@Suppress("FunctionNaming")
fun FunctionRow(
    item: CatalogActionItem,
    report: OperationReport?,
    isWorking: Boolean,
    onExecute: (String?, Boolean) -> Unit,
    modifier: Modifier = Modifier,
    vipUnlocked: Boolean = true,
    onLockedClick: () -> Unit = {},
    enabled: Boolean = true,
    activeMode: AuthorizationMode = AuthorizationMode.NORMAL,
    rootReady: Boolean = false,
    shellReady: Boolean = false,
    supportedRefreshRates: List<Int> = emptyList(),
    onEvaluateAb: () -> Unit = {},
    onTurnOff: () -> Unit = {},
    working: Boolean = false,
    onResolveRequirement: () -> Unit = {},
) {
    var details by rememberSaveable(item.number) { mutableStateOf(false) }
    var editing by rememberSaveable(item.number) { mutableStateOf(false) }
    var confirm by rememberSaveable(item.number) { mutableStateOf(false) }
    var requestedValue by rememberSaveable(item.number) { mutableStateOf<String?>(null) }

    val options = if (item.operationId == OperationId.FORZAR_120HZ_PEAK_MIN_REFRESH_RATE &&
        supportedRefreshRates.isNotEmpty()) {
        supportedRefreshRates.filter { it > 0 }.distinct().sorted()
            .map { CatalogOption(it.toString(), "$it Hz") }
    } else {
        item.options
    }

    // FIX: VIP lock depends on `requiresVip`, not on `level`. Operations 60/61 are
    // shown as Normal but require VIP; the old formula let users tap them and fail.
    val locked = item.descriptor.requiresVip && !vipUnlocked
    val channelReady = when (item.level) {
        ActionLevelFilter.ROOT -> activeMode == AuthorizationMode.ROOT_DIRECT && rootReady
        ActionLevelFilter.SHELL -> (activeMode == AuthorizationMode.ROOT_DIRECT && rootReady) ||
            (activeMode in setOf(AuthorizationMode.SHELL_LEGACY, AuthorizationMode.SHELL_TLS) && shellReady)
        else -> true
    }
    val reason = when {
        item.blockReason != null -> item.blockReason
        !enabled -> stringResource(R.string.screen_requires_game)
        !channelReady -> stringResource(
            if (item.level == ActionLevelFilter.ROOT) R.string.screen_requires_root
            else R.string.screen_requires_verified_shell_or_root,
        )
        else -> null
    }

    val oneShot = item.operationId in setOf(
        OperationId.WHITELIST_DE_USUARIO_APPS_QUE_NUNCA_SE_TOCAN,
        OperationId.MODO_SOLO_ESTE_JUEGO_SCREEN_PINNING,
        OperationId.MODO_BATERIA_CRITICA_DESACTIVA_BOOSTS_SI_15,
        OperationId.MODO_CARGANDO_ADAPTA_BOOST_TERMICO,
        OperationId.LECTURA_COMPLETA_DE_SENSORES_TERMICOS,
        OperationId.METRICAS_EXACTAS_DE_FRAMETIME_JANK_P95_P99,
        OperationId.LECTURA_REAL_DE_PRIORIDADES_NICE_OOM_SCORE_ADJ,
        OperationId.SNAPSHOT_Y_ROLLBACK_AUTOMATICO_EN_BOOT_EMERGENCY,
        OperationId.AIRPLANE_SETTINGS,
        OperationId.CONNECTION_DIAGNOSTIC,
        OperationId.PERMISSION_DIAGNOSTIC,
        OperationId.GAME_DIAGNOSTIC,
        OperationId.THERMAL_DIAGNOSTIC,
    )
    val active = !oneShot && item.blockReason == null && report?.wasVerified == true &&
        report.restoration?.success != true
    val explicitNotice = if (item.operationId == OperationId.BLOQUEAR_NOTIFICACIONES_DE_APPS_NO_JUEGO) {
        stringResource(R.string.phase3_notification_irreversible_warning)
    } else item.manualWarning
    val levelColor = when (item.level) {
        ActionLevelFilter.NORMAL -> BoosterGreen
        ActionLevelFilter.ROOT -> ModeRootRed
        else -> BoosterBlue
    }

    val submit: (String?) -> Unit = { value ->
        requestedValue = value
        editing = false
        if (explicitNotice != null) confirm = true else onExecute(value, false)
    }

    val activate = {
        when {
            locked -> onLockedClick()
            !enabled || !channelReady -> onResolveRequirement()
            options.isNotEmpty() || item.descriptor.inputKind != null -> editing = true
            else -> submit(null)
        }
    }

    if (editing) FunctionValueDialog(item, options, { editing = false }, submit)
    if (confirm) {
        ConfirmDialog(
            title = item.title,
            message = explicitNotice.orEmpty(),
            confirmLabel = stringResource(R.string.controls_activate),
            dismissLabel = stringResource(R.string.screen_cancel),
            onConfirm = {
                confirm = false
                if (!locked && reason == null) onExecute(requestedValue, true)
            },
            onDismiss = { confirm = false },
        )
    }

    val statusText = stringResource(
        when {
            working -> R.string.controls_working
            active -> R.string.controls_on
            locked -> R.string.screen_requires_vip
            reason != null -> R.string.controls_requirement
            report != null && report.needsUserAttention -> R.string.controls_failed
            else -> R.string.controls_off
        },
    )

    BoosterPanel(modifier, accent = if (active) BoosterGreen else levelColor) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                ChoiceFlow {
                    StatusPill(stringResource(item.level.labelRes), levelColor)
                    StatusPill(statusText, if (active) BoosterGreen else if (locked) BoosterGold else TextSecondary)
                }
                Text(item.title, style = MaterialTheme.typography.titleMedium)
                Text(item.mechanism, style = MaterialTheme.typography.bodySmall, color = TextSecondary)
            }
            when {
                working -> CircularProgressIndicator(Modifier.size(32.dp), color = BoosterCyan)
                oneShot -> Button(
                    onClick = activate,
                    enabled = !isWorking && item.blockReason == null && !locked,
                ) {
                    Text(stringResource(R.string.workspace_run))
                }
                else -> PowerSwitch(
                    checked = active,
                    onCheckedChange = { wantOn ->
                        if (!wantOn && active) onTurnOff() else activate()
                    },
                    enabled = !isWorking && (active || (item.blockReason == null && !locked)),
                )
            }
        }

        if (reason != null) Notice(reason, BoosterAmber)
        if (locked) {
            Notice(
                text = stringResource(R.string.screen_requires_vip),
                color = BoosterGold,
            )
            ActionButton(
                label = stringResource(R.string.controls_unlock_vip_ad),
                onClick = onLockedClick,
                secondary = true,
            )
        }
        if (options.isNotEmpty() && item.blockReason == null && !locked) {
            ChoiceFlow {
                options.forEach { opt ->
                    val isSelected = report?.newState?.contains(opt.value) == true && active
                    FilterChip(
                        selected = isSelected,
                        onClick = { if (!isWorking) submit(opt.value) },
                        label = { Text(opt.label) },
                        modifier = Modifier.heightIn(min = 40.dp),
                    )
                }
            }
        }
        if (report != null) {
            Notice(
                text = report.newState,
                color = if (report.wasVerified) BoosterGreen else BoosterAmber,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton({ details = !details }) {
                    Text(stringResource(if (details) R.string.ui_hide_result else R.string.ui_show_result))
                }
                if (active) {
                    TextButton(onEvaluateAb, enabled = !isWorking) {
                        Text(stringResource(R.string.phase5_measure_ab_action))
                    }
                }
            }
            if (details) OperationReportCard(report)
        }
    }
}
