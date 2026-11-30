// RUTA EXACTA: app/src/main/java/com/thapp/gamebooster/ui/diagnostics/DiagnosticsScreen.kt
package com.thapp.gamebooster.ui.diagnostics

import com.thapp.gamebooster.compat.report.CompatibilityFormatter

import androidx.compose.ui.res.stringResource
import com.thapp.gamebooster.R

import android.content.Context
import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.thapp.gamebooster.compat.model.FeatureSupport
import com.thapp.gamebooster.ui.components.FeatureSupportBadge
import com.thapp.gamebooster.ui.design.ActionButton
import com.thapp.gamebooster.ui.design.AdaptivePair
import com.thapp.gamebooster.ui.design.BoosterFeed
import com.thapp.gamebooster.ui.design.BoosterPanel
import com.thapp.gamebooster.ui.design.ChoiceFlow
import com.thapp.gamebooster.ui.design.MetricTile
import com.thapp.gamebooster.ui.design.Notice
import com.thapp.gamebooster.ui.design.ScreenHeading
import com.thapp.gamebooster.ui.design.SectionHeading
import com.thapp.gamebooster.ui.design.StatusPill
import com.thapp.gamebooster.ui.design.fullItem
import com.thapp.gamebooster.ui.theme.BoosterCyan
import com.thapp.gamebooster.ui.theme.TextSecondary
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue

private enum class MatrixFilter(@param:androidx.annotation.StringRes val labelRes: Int) {
    ALL(R.string.diagnostic_all),
    SUPPORTED(R.string.diagnostic_supported_filter),
    SHELL(R.string.diagnostic_shell),
    ROOT(R.string.diagnostic_root),
    SPECIAL_PERMISSION(R.string.diagnostic_pending),
}

@Composable
@Suppress("FunctionNaming")
fun DiagnosticsRoute(viewModel: DiagnosticsViewModel = hiltViewModel()) {
    ObserveDiagnostics(viewModel)
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    DiagnosticsScreen(state) { viewModel.onIntent(DiagnosticsIntent.Retry) }
}

@Composable
@Suppress("FunctionNaming")
fun DiagnosticsScreen(uiState: DiagnosticsUiState, onRetry: () -> Unit) {
    when (uiState) {
        DiagnosticsUiState.Loading -> BoosterFeed {
            fullItem("heading") {
                ScreenHeading(stringResource(R.string.ui_action_know_your_device_ec75c1), stringResource(R
                    .string.ui_action_diagnostics_040835), stringResource(R.string
                    .ui_action_reading_hardware_and_compatibility_ab0f58))
            }
            fullItem("loading") { LinearProgressIndicator(Modifier.fillMaxWidth()) }
        }
        is DiagnosticsUiState.Error -> BoosterFeed {
            fullItem("heading") {
                ScreenHeading(stringResource(R.string.ui_action_diagnostics_040835), stringResource(R.string
                    .ui_action_could_not_load_data_d894b5), uiState.message)
            }
            fullItem("retry") { ActionButton(stringResource(R.string.ui_action_retry_adec7b), onRetry) }
        }
        is DiagnosticsUiState.Success -> SuccessContent(uiState, onRetry)
    }
}

@Composable
@Suppress("FunctionNaming")
private fun SuccessContent(uiState: DiagnosticsUiState.Success, onRetry: () -> Unit) {
    val context = LocalContext.current
    val formatter = CompatibilityFormatter(context)
    val profile = uiState.deviceProfile
    val compatibility = uiState.oemCompatibility
    var selected by rememberSaveable { mutableStateOf(MatrixFilter.ALL) }
    val features = compatibility.supportedFeatures.values.toList()
    val filtered = features.filter {
        when (selected) {
            MatrixFilter.ALL -> true
            MatrixFilter.SUPPORTED -> it.support == FeatureSupport.SUPPORTED
            MatrixFilter.SHELL -> it.support == FeatureSupport.REQUIRES_SHELL
            MatrixFilter.ROOT -> it.support == FeatureSupport.REQUIRES_ROOT
            MatrixFilter.SPECIAL_PERMISSION -> it.support in listOf(
                FeatureSupport.OEM_ONLY,
                FeatureSupport.UNVERIFIED,
            )
        }
    }
    val metrics = listOf(
        stringResource(R.string.diagnostic_android) to formatter.androidVersion(profile),
        stringResource(R.string.diagnostic_processor) to formatter.socName(profile),
        stringResource(R.string.diagnostic_total_ram) to formatter.totalMemory(profile),
        stringResource(R.string.diagnostic_gpu) to formatter.gpuRenderer(profile),
        stringResource(R.string.diagnostic_rom) to formatter.romName(profile),
        stringResource(R.string.diagnostic_abis) to formatter.supportedAbis(profile),
        stringResource(R.string.diagnostic_kernel) to formatter.kernelVersion(profile),
    )
    BoosterFeed {
        fullItem("heading") {
            ScreenHeading(stringResource(R.string.ui_action_know_your_device_ec75c1), stringResource(R.string
                .ui_action_diagnostics_040835), formatter.deviceName(profile))
        }
        fullItem("actions") {
            AdaptivePair(
                first = { ActionButton(stringResource(R.string.ui_action_refresh_reading_e03939), onRetry,
                    secondary = true) },
                second = {
                    ActionButton(
                        stringResource(R.string.ui_action_share_diagnostics_224e40),
                        { shareDiagnosticSummary(context, uiState) },
                        secondary = true,
                    )
                },
            )
        }
        fullItem("access") {
            BoosterPanel {
                StatusPill(formatter.authorizationMode(uiState.authorizationState.mode))
                Text(uiState.authorizationState.details, style = MaterialTheme.typography.bodyMedium)
                Text(com.thapp.gamebooster.compat.report.NetworkBackendFormatter(context).authorization(uiState
                    .authorizationState))
            }
        }
        fullItem("hardware_heading") { SectionHeading(stringResource(R.string.ui_action_hardware_and_system_9b926f)) }
        items(metrics, key = { it.first }) { MetricTile(it.first, it.second, Modifier.fillMaxWidth()) }
        fullItem("topology") {
            BoosterPanel {
                SectionHeading(stringResource(R.string.topology_title))
                Text(com.thapp.gamebooster.compat.report.HardwareTopologyFormatter(context).format(profile))
            }
        }
        uiState.networkBackend?.let { network ->
            fullItem("network_probe") {
                BoosterPanel {
                    SectionHeading(stringResource(R.string.probe_title))
                    Text(com.thapp.gamebooster.compat.report.NetworkBackendFormatter(context).network(network))
                }
            }
        }
        fullItem("oem") {
            BoosterPanel {
                Text(compatibility.displayName, style = MaterialTheme.typography.titleLarge)
                Text(formatter.oemVerificationState(compatibility), color = BoosterCyan)
                compatibility.notes.forEach {
                    Text(it, color = TextSecondary, style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
        fullItem("filters") {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                SectionHeading(
                    stringResource(R.string.ui_action_compatibility_checks_87d270),
                    stringResource(R.string.ui_action_device_readings_are_indicative_each_settin_e96e8b),
                )
                ChoiceFlow {
                    MatrixFilter.entries.forEach { filter ->
                        FilterChip(
                            selected = selected == filter,
                            onClick = { selected = filter },
                            label = { Text(stringResource(filter.labelRes)) },
                            modifier = Modifier.heightIn(min = 48.dp),
                        )
                    }
                }
            }
        }
        if (filtered.isEmpty()) {
            fullItem("empty") { Notice(stringResource(R.string.ui_action_no_checks_in_this_category_68696b)) }
        }
        items(filtered, key = { it.featureId.name }) { item ->
            BoosterPanel {
                FeatureSupportBadge(item.support)
                Text(
                    formatter.featureName(item.featureId),
                    style = MaterialTheme.typography.titleMedium,
                )
                Text(item.reason, color = TextSecondary)
                Text(
                    stringResource(R.string.ui_action_verification_1_s_73258b, item.verificationMethod),
                    style = MaterialTheme.typography.bodySmall,
                    color = TextSecondary,
                )
            }
        }
    }
}
