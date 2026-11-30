package com.thapp.gamebooster.engines.display

import com.thapp.gamebooster.R

import kotlin.math.abs
import kotlin.math.roundToInt

// Named resolution tiers keep the wire percentages explicit.
private const val RESOLUTION_NATIVE_PERCENT = 100
private const val RESOLUTION_HIGH_PERCENT = 90
private const val RESOLUTION_BALANCED_PERCENT = 85
private const val RESOLUTION_PERFORMANCE_PERCENT = 75
private const val RESOLUTION_EXTREME_PERCENT = 60
private const val MIN_SCALE_PERCENT = 50
private const val SCALE_TO_PERCENT = 100.0


typealias ShellOutput = com.thapp.gamebooster.core.shell.ShellOutput
typealias ShellRunner = com.thapp.gamebooster.core.shell.ShellRunner

data class Resolution(val width: Int, val height: Int) {
    override fun toString(): String = "${width}x$height"

    companion object {
        fun parse(raw: String): Resolution? {
            val match = Regex("""^\s*(\d{3,5})\s*x\s*(\d{3,5})\s*$""").find(raw) ?: return null
            val width = match.groupValues[1].toIntOrNull() ?: return null
            val height = match.groupValues[2].toIntOrNull() ?: return null
            return Resolution(width, height)
        }
    }
}

data class WmSizeState(
    val physical: Resolution,
    val override: Resolution?,
) {
    val effective: Resolution
        get() = override ?: physical

    val isOverridden: Boolean
        get() = override != null
}

data class ResolutionPlan(
    val previous: WmSizeState,
    val target: Resolution,
    val scalePercent: Int,
    val applyCommand: String,
    val restoreCommand: String,
)

sealed interface ResolutionPlanResult {
    data class Ready(val plan: ResolutionPlan) : ResolutionPlanResult
    data class Rejected(val reason: String) : ResolutionPlanResult
}

sealed interface ResolutionApplyResult {
    data class Applied(val plan: ResolutionPlan, val verifiedState: WmSizeState) : ResolutionApplyResult
    data class VerificationFailed(val plan: ResolutionPlan, val observedState: WmSizeState?) : ResolutionApplyResult
    data class CommandFailed(val plan: ResolutionPlan, val output: ShellOutput) : ResolutionApplyResult
    data class Restored(val state: WmSizeState) : ResolutionApplyResult
    data class RestoreFailed(val plan: ResolutionPlan, val reason: String) : ResolutionApplyResult
    data class StateUnreadable(val reason: String) : ResolutionApplyResult
}

enum class ResolutionScalePreset(
    val scalePercent: Int,
    @androidx.annotation.StringRes val displayNameRes: Int,
    @androidx.annotation.StringRes val descriptionRes: Int,
) {
    NATIVE_100(RESOLUTION_NATIVE_PERCENT, R.string.models_message_100_native_42, R.string
        .models_message_original_physical_resolution_without_scaling_43),
    HIGH_90(RESOLUTION_HIGH_PERCENT, R.string.models_message_90_high_quality_44, R.string
        .models_message_slightly_reduces_gpu_load_while_maintaining_sharpness_45),
    BALANCED_85(RESOLUTION_BALANCED_PERCENT, R.string.models_message_85_balanced_46, R.string
        .models_message_balances_sharpness_and_frame_rate_stability_47),
    PERFORMANCE_75(RESOLUTION_PERFORMANCE_PERCENT, R.string.models_message_75_performance_48, R.string
        .models_message_reduces_pixel_count_to_prioritize_a_stable_frame_rate_49),
    EXTREME_60(RESOLUTION_EXTREME_PERCENT, R.string.models_message_60_thermal_saving_50, R.string
        .models_message_aggressive_scaling_to_help_mitigate_severe_overheating_51);

    companion object {
        fun fromPercent(percent: Int): ResolutionScalePreset {
            return entries.minByOrNull { preset -> abs(preset.scalePercent - percent) } ?: NATIVE_100
        }
    }
}

data class DisplayResolutionSummary(
    val physicalLabel: String,
    val activeLabel: String,
    val isOverridden: Boolean,
    val activeScalePercent: Int,
    val matchedPreset: ResolutionScalePreset,
)

fun WmSizeState.toResolutionSummary(): DisplayResolutionSummary {
    val ratio = if (physical.width > 0) {
        ((effective.width.toDouble() / physical.width.toDouble()) * SCALE_TO_PERCENT).roundToInt().coerceIn(
            MIN_SCALE_PERCENT, RESOLUTION_NATIVE_PERCENT)
    } else {
        RESOLUTION_NATIVE_PERCENT
    }
    return DisplayResolutionSummary(
        physicalLabel = physical.toString(),
        activeLabel = effective.toString(),
        isOverridden = isOverridden,
        activeScalePercent = ratio,
        matchedPreset = ResolutionScalePreset.fromPercent(ratio),
    )
}
