package com.thapp.gamebooster.engines.adaptive

import com.thapp.gamebooster.R
import com.thapp.gamebooster.presentation.AppStrings

/**
 * Motor de decisiones adaptativo basado en reglas y mediciones (no en "IA").
 *
 * Elige únicamente acciones soportadas a partir de temperatura, batería y rendimiento
 * medido, con histéresis, intervalo mínimo y detección de oscilaciones. Nunca desactiva
 * la protección térmica del fabricante; solo reduce la carga que GameBooster introduce.
 */
enum class AdaptiveGoal {
    COMPETITIVE_STABILITY,
    BALANCED_PERFORMANCE,
    ENERGY_SAVING,
    SUSTAINED_PERFORMANCE,
}

enum class AdaptiveAction {
    /** No cambiar nada. */
    NO_OP,

    /** Temperatura severa: reducir carga gráfica o limitar FPS. */
    PROTECT_THERMAL,

    /** Batería crítica: priorizar ahorro. */
    SAVE_BATTERY,

    /** Caída de rendimiento medida: bajar objetivo de FPS o resolución. */
    REDUCE_LOAD,

    /** Estabilidad sostenida: restaurar el objetivo anterior. */
    INCREASE_LOAD,
}

data class AdaptiveInputs(
    val thermalSevere: Boolean = false,
    val batteryLow: Boolean = false,
    val sustainedFps: Float? = null,
    val targetFps: Int = 60,
    val canApplyPrivileged: Boolean = true,
)

data class AdaptiveDecision(
    val action: AdaptiveAction,
    val reason: String,
    val firedRules: List<String>,
)

class AdaptiveDecisionEngine(
    private val strings: AppStrings,
    private val goal: AdaptiveGoal = AdaptiveGoal.BALANCED_PERFORMANCE,
    private val minIntervalMillis: Long = 15_000L,
    private val lockoutMillis: Long = 60_000L,
    private val maxFlipsBeforeLockout: Int = 3,
) {
    private val dropThreshold: Float = when (goal) {
        AdaptiveGoal.COMPETITIVE_STABILITY -> 0.90f
        AdaptiveGoal.SUSTAINED_PERFORMANCE -> 0.85f
        AdaptiveGoal.ENERGY_SAVING -> 0.92f
        AdaptiveGoal.BALANCED_PERFORMANCE -> 0.85f
    }

    private val recoverThreshold: Float = when (goal) {
        AdaptiveGoal.COMPETITIVE_STABILITY -> 0.97f
        AdaptiveGoal.SUSTAINED_PERFORMANCE,
        AdaptiveGoal.ENERGY_SAVING,
        AdaptiveGoal.BALANCED_PERFORMANCE -> 0.95f
    }

    private var lastChangedAtMillis = NO_PREVIOUS_CHANGE
    private var lastAction = AdaptiveAction.NO_OP
    private var lockedUntilMillis = 0L
    private val flips = ArrayDeque<Long>()

    fun decide(inputs: AdaptiveInputs, nowMillis: Long): AdaptiveDecision {
        // Las reglas de seguridad siempre ganan y pueden anular el periodo de enfriamiento.
        if (inputs.thermalSevere) {
            return commit(AdaptiveAction.PROTECT_THERMAL, nowMillis,
                strings.get(R.string.remaining_message_severe_heat_reducing_gamebooster_workload_0), "thermal_severe")
        }
        if (inputs.batteryLow) {
            return commit(AdaptiveAction.SAVE_BATTERY, nowMillis,
                strings.get(R.string.remaining_message_low_battery_prioritizing_power_saving_2), "battery_low")
        }

        val fps = inputs.sustainedFps
        if (fps == null || fps <= 0f || fps.isNaN() || fps.isInfinite()) {
            return commit(AdaptiveAction.NO_OP, nowMillis,
                strings.get(R.string.remaining_message_fps_unavailable_automatic_actions_are_paused_4),
                    "fps_unavailable")
        }

        val target = inputs.targetFps.coerceAtLeast(1).toFloat()
        val desired = when {
            fps < target * dropThreshold -> AdaptiveAction.REDUCE_LOAD
            fps >= target * recoverThreshold && lastAction == AdaptiveAction.REDUCE_LOAD -> AdaptiveAction.INCREASE_LOAD
            else -> AdaptiveAction.NO_OP
        }

        if (desired == lastAction) {
            return AdaptiveDecision(desired, reasonFor(desired, fps, target), emptyList())
        }

        // Bloqueo anti-oscilación: durante el bloqueo se mantiene la acción segura.
        if (nowMillis < lockedUntilMillis) {
            return AdaptiveDecision(lastAction, strings.get(R.string
                .remaining_message_oscillation_protection_is_active_6), listOf("anti_oscillation_lock"))
        }

        // Histéresis temporal: los cambios de acción requieren un intervalo mínimo.
        if (lastChangedAtMillis != NO_PREVIOUS_CHANGE && nowMillis - lastChangedAtMillis < minIntervalMillis) {
            return AdaptiveDecision(lastAction, strings.get(R.string
                .remaining_message_cooling_down_between_decisions_8), listOf("cooldown"))
        }

        // Contar vueltas REDUCE -> INCREASE -> REDUCE para detectar oscilación.
        if (desired == AdaptiveAction.REDUCE_LOAD && lastAction == AdaptiveAction.INCREASE_LOAD) {
            val cutoff = nowMillis - lockoutMillis
            while (flips.isNotEmpty() && flips.first() < cutoff) flips.removeFirst()
            flips.addLast(nowMillis)
            if (flips.size >= maxFlipsBeforeLockout) {
                lockedUntilMillis = nowMillis + lockoutMillis
                flips.clear()
                return commit(AdaptiveAction.REDUCE_LOAD, nowMillis,
                    strings.get(R.string
                        .remaining_message_oscillation_detected_keeping_workload_reduced_for_1_s_m_10,
                        lockoutMillis), "anti_oscillation")
            }
        }

        if (!inputs.canApplyPrivileged && desired != AdaptiveAction.NO_OP) {
            return commit(AdaptiveAction.NO_OP, nowMillis,
                strings.get(R.string.remaining_message_no_privileged_channel_for_1_s_12, desired), "no_privilege")
        }

        return commit(desired, nowMillis, reasonFor(desired, fps, target), "performance_rule")
    }

    private fun commit(
        action: AdaptiveAction,
        nowMillis: Long,
        reason: String,
        rule: String,
    ): AdaptiveDecision {
        if (action != lastAction) lastChangedAtMillis = nowMillis
        lastAction = action
        return AdaptiveDecision(action, reason, listOf(rule))
    }

    private fun reasonFor(action: AdaptiveAction, fps: Float, target: Float): String = when (action) {
        AdaptiveAction.REDUCE_LOAD ->
            strings.get(R.string.remaining_message_measured_fps_1_s_is_below_2_s_of_the_target_3_s_15, fps,
                (dropThreshold * 100).toInt(), target)
        AdaptiveAction.INCREASE_LOAD ->
            strings.get(R.string.remaining_message_measured_fps_1_s_recovered_to_2_s_of_the_target_3_s_16, fps,
                (recoverThreshold * 100).toInt(), target)
        else -> strings.get(R.string.remaining_message_performance_is_within_the_hysteresis_range_17)
    }

    private companion object {
        const val NO_PREVIOUS_CHANGE = Long.MIN_VALUE
    }
}
