package com.thapp.gamebooster.engines.display

import com.thapp.gamebooster.R

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.abs
import kotlin.math.roundToInt

@Singleton
class ResolutionManager @Inject constructor(@ApplicationContext private val context: Context) {

    fun parseWmSize(output: String): WmSizeState? {
        val physicalMatch = PHYSICAL_REGEX.find(output) ?: return null
        val physical = Resolution(
            width = physicalMatch.groupValues[1].toIntOrNull() ?: return null,
            height = physicalMatch.groupValues[2].toIntOrNull() ?: return null,
        )
        val overrideMatch = OVERRIDE_REGEX.find(output)
        val override = overrideMatch?.let { match ->
            val width = match.groupValues[1].toIntOrNull()
            val height = match.groupValues[2].toIntOrNull()
            if (width != null && height != null) Resolution(width, height) else null
        }
        return WmSizeState(physical = physical, override = override)
    }

    fun planByScale(current: WmSizeState, scalePercent: Int): ResolutionPlanResult {
        if (scalePercent !in MIN_SCALE_PERCENT..MAX_SCALE_PERCENT) {
            return ResolutionPlanResult.Rejected(
                context.getString(R.string
                    .legacy_message_scale_must_be_between_1_s_and_2_s_of_the_physical_resol_0,
                    (MIN_SCALE_PERCENT).toString(), (MAX_SCALE_PERCENT).toString()),
            )
        }
        val target = Resolution(
            width = toEven(current.physical.width * scalePercent / 100.0),
            height = toEven(current.physical.height * scalePercent / 100.0),
        )
        return buildPlan(current, target, scalePercent)
    }

    fun planExplicit(current: WmSizeState, target: Resolution): ResolutionPlanResult {
        val widthPercent = target.width * 100.0 / current.physical.width
        val heightPercent = target.height * 100.0 / current.physical.height
        if (target.width % 2 != 0 || target.height % 2 != 0) {
            return ResolutionPlanResult.Rejected(context.getString(R.string
                .legacy_message_target_width_and_height_must_both_be_even_1))
        }
        if (widthPercent < MIN_SCALE_PERCENT || heightPercent < MIN_SCALE_PERCENT) {
            return ResolutionPlanResult.Rejected(context.getString(R.string
                .legacy_message_target_resolution_is_below_1_s_of_the_physical_resoluti_2, (MIN_SCALE_PERCENT)
                .toString()))
        }
        if (target.width > current.physical.width || target.height > current.physical.height) {
            return ResolutionPlanResult.Rejected(context.getString(R.string
                .legacy_message_target_resolution_cannot_exceed_the_physical_resolution_3))
        }
        val physicalRatio = current.physical.width.toDouble() / current.physical.height
        val targetRatio = target.width.toDouble() / target.height
        if (abs(physicalRatio - targetRatio) / physicalRatio > MAX_ASPECT_DEVIATION) {
            return ResolutionPlanResult.Rejected(context.getString(R.string
                .legacy_message_target_aspect_ratio_differs_from_the_physical_display_b_4))
        }
        return buildPlan(current, target, widthPercent.roundToInt())
    }

    suspend fun readState(runner: ShellRunner): WmSizeState? {
        val output = runner.run(COMMAND_READ, COMMAND_TIMEOUT_MILLIS)
        if (!output.isSuccess) return null
        return parseWmSize(output.stdout)
    }

    private fun buildPlan(current: WmSizeState, target: Resolution, scalePercent: Int): ResolutionPlanResult {
        if (target == current.effective) {
            return ResolutionPlanResult.Rejected(context.getString(R.string
                .legacy_message_the_target_resolution_is_already_active_5))
        }
        val restoreCommand = current.override?.let { previous -> "wm size $previous" } ?: COMMAND_RESET
        return ResolutionPlanResult.Ready(
            ResolutionPlan(
                previous = current,
                target = target,
                scalePercent = scalePercent,
                applyCommand = "wm size $target",
                restoreCommand = restoreCommand,
            ),
        )
    }

    private fun toEven(value: Double): Int {
        val rounded = value.roundToInt()
        return if (rounded % 2 == 0) rounded else rounded - 1
    }

    private companion object {
        const val COMMAND_READ = "wm size"
        const val COMMAND_RESET = "wm size reset"
        const val COMMAND_TIMEOUT_MILLIS = 3000L
        const val MIN_SCALE_PERCENT = 50
        const val MAX_SCALE_PERCENT = 100
        const val MAX_ASPECT_DEVIATION = 0.01

        val PHYSICAL_REGEX = Regex("""Physical size:\s*(\d+)x(\d+)""")
        val OVERRIDE_REGEX = Regex("""Override size:\s*(\d+)x(\d+)""")
    }
}
