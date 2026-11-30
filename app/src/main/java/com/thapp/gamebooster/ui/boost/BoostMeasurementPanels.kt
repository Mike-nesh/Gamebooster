package com.thapp.gamebooster.ui.boost

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.thapp.gamebooster.R
import com.thapp.gamebooster.ui.design.ActionButton
import com.thapp.gamebooster.ui.design.BoosterPanel
import com.thapp.gamebooster.ui.design.Notice
import com.thapp.gamebooster.ui.design.SectionHeading
import com.thapp.gamebooster.ui.design.StatusPill
import com.thapp.gamebooster.ui.design.fullItem
import com.thapp.gamebooster.ui.theme.BoosterAmber
import com.thapp.gamebooster.ui.theme.BoosterCyan
import com.thapp.gamebooster.ui.theme.BoosterGreen
import com.thapp.gamebooster.ui.theme.TextSecondary

internal fun androidx.compose.foundation.lazy.grid.LazyGridScope.boostMeasurementPanels(
    state: BoostContract.State,
    onIntent: (BoostContract.Intent) -> Unit,
    hasGame: Boolean,
    canMeasure: Boolean,
    onOpenDiagnostics: () -> Unit,
) {
    fullItem("measurement_heading") {
        SectionHeading(
            stringResource(R.string.ui_action_check_the_result_cf3832),
            stringResource(R.string.ui_action_applied_settings_do_not_guarantee_more_fps_b37175),
        )
    }
    item(key = "measure") {
        BoosterPanel {
            Text(stringResource(R.string.phase5_ab_panel_title), style = MaterialTheme.typography.titleLarge)
            if (!canMeasure) {
                Notice(stringResource(R.string.phase5_no_verified_shell_frametime_notice), BoosterAmber)
            }
            Text(
                state.frameTest.message.ifBlank { stringResource(R.string
                    .measurement_message_compare_two_runs_of_the_same_scene_at_the_same_brightne_0) },
                style = MaterialTheme.typography.bodyMedium,
                color = TextSecondary,
            )
            state.baselineSample?.let { base ->
                val ftText = base.frameTimeMillis?.let { "%.1f ms".format(it) } ?: stringResource(R.string
                    .metric_missing)
                val lowText = base.onePercentLowFps?.let { "%.1f FPS".format(it) } ?: stringResource(R.string
                    .metric_missing)
                val tempText = base.temperatureCelsius?.let { "%.1f °C".format(it) } ?: stringResource(R.string
                    .metric_missing)
                val batText = base.batteryLevelPercent?.let { "$it%" } ?: stringResource(R.string.metric_missing)
                Notice(stringResource(R.string.phase5_baseline_summary, ftText, lowText, tempText, batText))
            }
            if (state.frameTest.packageName == state.packageName) {
                state.frameTest.samples.forEachIndexed { index, sample ->
                    Notice(
                        stringResource(
                            R.string.ui_frame_sample_details,
                            index + 1,
                            sample.fps,
                            sample.p95Millis,
                            sample.p99Millis,
                            sample.frames,
                            sample.longestGapMillis,
                            sample.seconds,
                        ),
                    )
                }
            }
            ActionButton(
                stringResource(R.string.phase5_capture_baseline_btn),
                { onIntent(BoostContract.Intent.CaptureBaselineSample) },
                enabled = !state.isWorking,
                secondary = true,
            )
            ActionButton(
                if (state.frameTest.running) stringResource(R.string.screen_measuring) else stringResource(R
                    .string.screen_measure_twenty),
                { onIntent(BoostContract.Intent.MeasureFrames) },
                enabled = !state.isWorking && !state.frameTest.running && hasGame && canMeasure,
                secondary = true,
            )
            state.abReportsByNumber.values.forEach { ab ->
                val pillColor = if (!ab.hasComparableMeasurements || ab.noMeasuredBenefit) {
                    BoosterAmber
                } else BoosterGreen
                val pillLabel = when {
                    !ab.hasComparableMeasurements -> stringResource(R.string.phase5_insufficient_samples_badge)
                    ab.noMeasuredBenefit -> stringResource(R.string.phase5_no_benefit_badge)
                    else -> stringResource(R.string.phase5_benefit_confirmed_badge)
                }
                StatusPill(pillLabel, pillColor)
                val beforeFt = ab.before.frameTimeMillis?.let { "%.1f ms".format(it) } ?: stringResource(R
                    .string.metric_missing)
                val afterFt = ab.after.frameTimeMillis?.let { "%.1f ms".format(it) } ?: stringResource(R.string
                    .metric_missing)
                val beforeLow = ab.before.onePercentLowFps?.let { "%.1f FPS".format(it) } ?: stringResource(R
                    .string.metric_missing)
                val afterLow = ab.after.onePercentLowFps?.let { "%.1f FPS".format(it) } ?: stringResource(R
                    .string.metric_missing)
                val beforeTemp = ab.before.temperatureCelsius?.let { "%.1f °C".format(it) } ?: stringResource(R
                    .string.metric_missing)
                val afterTemp = ab.after.temperatureCelsius?.let { "%.1f °C".format(it) } ?: stringResource(R
                    .string.metric_missing)
                Text(
                    stringResource(R.string.phase5_ab_report_line, ab.actionTitle, beforeFt, afterFt, beforeLow,
                        afterLow, beforeTemp, afterTemp),
                    style = MaterialTheme.typography.bodySmall,
                    color = TextSecondary,
                )
                if (ab.recommendTurnOff) {
                    ActionButton(
                        stringResource(R.string.phase5_propose_turn_off),
                        { onIntent(BoostContract.Intent.TurnOffAction(ab.actionNumber)) },
                        enabled = !state.isWorking,
                        secondary = true,
                    )
                }
            }
        }
    }
    item(key = "device") {
        BoosterPanel {
            Text(stringResource(R.string.ui_your_display), style = MaterialTheme.typography.titleLarge)
            Text(
                if (state.supportedRefreshRates.isEmpty()) {
                    stringResource(R.string.screen_no_frequencies)
                } else {
                    stringResource(R.string.screen_available_refresh, state.supportedRefreshRates.joinToString(" · "))
                },
                style = MaterialTheme.typography.titleMedium,
                color = BoosterCyan,
            )
            Text(
                stringResource(R.string.ui_refresh_not_fps),
                color = TextSecondary,
                style = MaterialTheme.typography.bodyMedium,
            )
            ActionButton(stringResource(R.string.ui_action_view_device_diagnostics_4300ed), onOpenDiagnostics,
                secondary = true)
        }
    }
}
