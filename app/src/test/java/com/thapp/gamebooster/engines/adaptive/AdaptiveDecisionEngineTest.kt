package com.thapp.gamebooster.engines.adaptive

import com.thapp.gamebooster.engines.session.TestAppStrings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AdaptiveDecisionEngineTest {

    @Test fun thermalSevereAlwaysReducesLoad() {
        val engine = AdaptiveDecisionEngine(TestAppStrings, minIntervalMillis = 60_000L)
        val decision = engine.decide(AdaptiveInputs(thermalSevere = true), 0L)
        assertEquals(AdaptiveAction.PROTECT_THERMAL, decision.action)
        assertTrue(decision.firedRules.contains("thermal_severe"))
    }

    @Test fun batteryLowAlwaysSavesBattery() {
        val engine = AdaptiveDecisionEngine(TestAppStrings)
        assertEquals(AdaptiveAction.SAVE_BATTERY,
            engine.decide(AdaptiveInputs(batteryLow = true), 0L).action)
    }

    @Test fun unavailableFpsProducesNoOp() {
        val engine = AdaptiveDecisionEngine(TestAppStrings)
        assertEquals(AdaptiveAction.NO_OP,
            engine.decide(AdaptiveInputs(sustainedFps = null), 0L).action)
        assertEquals(AdaptiveAction.NO_OP,
            engine.decide(AdaptiveInputs(sustainedFps = 0f), 0L).action)
        assertEquals(AdaptiveAction.NO_OP,
            engine.decide(AdaptiveInputs(sustainedFps = Float.NaN), 0L).action)
    }

    @Test fun fpsBelowDropThresholdReducesLoad() {
        val engine = AdaptiveDecisionEngine(TestAppStrings)
        assertEquals(AdaptiveAction.REDUCE_LOAD,
            engine.decide(AdaptiveInputs(sustainedFps = 30f, targetFps = 60), 0L).action)
    }

    @Test fun hysteresisBandHoldsCurrentAction() {
        val engine = AdaptiveDecisionEngine(TestAppStrings, minIntervalMillis = 1_000L)
        engine.decide(AdaptiveInputs(sustainedFps = 30f, targetFps = 60), 0L) // REDUCE
        // 90% del objetivo: dentro de la banda de histéresis (85%..95%).
        assertEquals(AdaptiveAction.NO_OP,
            engine.decide(AdaptiveInputs(sustainedFps = 54f, targetFps = 60), 2_000L).action)
    }

    @Test fun recoveryRespectsCooldownThenIncreasesLoad() {
        val engine = AdaptiveDecisionEngine(TestAppStrings, minIntervalMillis = 1_000L)
        engine.decide(AdaptiveInputs(sustainedFps = 30f, targetFps = 60), 0L) // REDUCE
        // Recuperación antes del intervalo mínimo: se mantiene REDUCE.
        assertEquals(AdaptiveAction.REDUCE_LOAD,
            engine.decide(AdaptiveInputs(sustainedFps = 58f, targetFps = 60), 500L).action)
        // Tras el intervalo mínimo: se restaura.
        assertEquals(AdaptiveAction.INCREASE_LOAD,
            engine.decide(AdaptiveInputs(sustainedFps = 58f, targetFps = 60), 1_000L).action)
    }

    @Test fun oscillationLocksToReducedLoad() {
        val engine = AdaptiveDecisionEngine(TestAppStrings, 
            minIntervalMillis = 0L, lockoutMillis = 10_000L, maxFlipsBeforeLockout = 3,
        )
        var action = AdaptiveAction.NO_OP
        var t = 0L
        // REDUCE -> INCREASE -> REDUCE (1) -> INCREASE -> REDUCE (2) -> INCREASE -> REDUCE (3 => lock).
        for (step in 0 until 7) {
            val fps = if (step % 2 == 0) 30f else 58f
            action = engine.decide(AdaptiveInputs(sustainedFps = fps, targetFps = 60), t).action
            t += 1
        }
        assertEquals(AdaptiveAction.REDUCE_LOAD, action)
        // Durante el bloqueo, la recuperación no restaura la carga.
        assertEquals(AdaptiveAction.REDUCE_LOAD,
            engine.decide(AdaptiveInputs(sustainedFps = 58f, targetFps = 60), t).action)
    }

    @Test fun noPrivilegePreventsLoadChanges() {
        val engine = AdaptiveDecisionEngine(TestAppStrings)
        val decision = engine.decide(
            AdaptiveInputs(sustainedFps = 30f, targetFps = 60, canApplyPrivileged = false), 0L,
        )
        assertEquals(AdaptiveAction.NO_OP, decision.action)
        assertTrue(decision.firedRules.contains("no_privilege"))
    }
}
