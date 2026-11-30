package com.thapp.gamebooster.ui.components

import androidx.compose.ui.res.stringResource
import com.thapp.gamebooster.core.result.AppError
import com.thapp.gamebooster.R

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.thapp.gamebooster.core.result.OperationReport
import com.thapp.gamebooster.core.result.VerificationStatus
import com.thapp.gamebooster.ui.theme.BoosterGreen
import com.thapp.gamebooster.ui.theme.BoosterRed
import com.thapp.gamebooster.ui.theme.GameBoosterTheme
import com.thapp.gamebooster.ui.theme.TextDisabledDark

@Composable
@Suppress("FunctionNaming")
fun OperationReportCard(
    report: OperationReport,
    modifier: Modifier = Modifier,
) {
    Card(modifier = modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(16.dp),
        ) {
            Text(report.action, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            val label = if (report.execution == OperationReport.ExecutionOutcome.NOT_EXECUTED &&
                report.verification == VerificationStatus.VERIFIED
            ) R.string.screen_no_changes else report.verification.labelResource()
            Text(stringResource(label), style = MaterialTheme.typography
                .labelLarge, color = statusColor(report))

            Spacer(modifier = Modifier.height(8.dp))

            Text(
                text = stringResource(R.string.ui_action_method_1_s_7a0202, report.method),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            Text(
                text = stringResource(R.string.ui_action_execution_1_s_2a1e17, stringResource(when (report.execution) {
                    OperationReport.ExecutionOutcome.NOT_EXECUTED -> R.string.outcome_not_executed
                    OperationReport.ExecutionOutcome.APPLIED -> R.string.outcome_applied
                    OperationReport.ExecutionOutcome.PARTIAL -> R.string.outcome_partial
                    OperationReport.ExecutionOutcome.FAILED -> R.string.outcome_failed
                })),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            Spacer(modifier = Modifier.height(4.dp))

            Text(
                text = stringResource(R.string.ui_action_before_1_s_8ea569, report.previousState ?:
                    stringResource(R.string.screen_no_changes)),
                style = MaterialTheme.typography.bodySmall,
            )

            Text(
                text = stringResource(R.string.ui_action_after_1_s_5a11b3, report.newState),
                style = MaterialTheme.typography.bodySmall,
            )

            report.error?.let { error ->
                Spacer(modifier = Modifier.height(8.dp))

                Text(
                    text = if (error is AppError.InvalidInput) {
                        val label = when (error.field) {
                            AppError.RangeField.RESOLUTION_SCALE -> R.string.validation_resolution_scale
                            AppError.RangeField.DENSITY_DPI -> R.string.validation_density_dpi
                            AppError.RangeField.TARGET_FPS -> R.string.validation_target_fps
                            AppError.RangeField.ZRAM_MB -> R.string.validation_zram_mb
                        }
                        stringResource(label, error.value, error.minimum, error.maximum)
                    } else error.message,
                    style = MaterialTheme.typography.bodyMedium,
                    color = BoosterRed,
                )
            }
        }
    }
}

private fun statusColor(report: OperationReport): Color {
    return when {
        report.wasVerified -> BoosterGreen
        report.needsUserAttention -> BoosterRed
        else -> TextDisabledDark
    }
}

@Preview
@Composable
@Suppress("FunctionNaming", "UnusedPrivateMember")
private fun OperationReportCardPreview() {
    GameBoosterTheme {
        OperationReportCard(
            report = OperationReport.notExecuted(
                action = stringResource(R.string.screen_target_fps),
                method = stringResource(R.string.screen_no_verified_route),
                reason = stringResource(R.string.screen_unavailable_device),
            ),
        )
    }
}
