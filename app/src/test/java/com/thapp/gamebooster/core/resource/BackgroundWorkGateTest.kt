package com.thapp.gamebooster.core.resource

import com.thapp.gamebooster.engines.session.TestAppStrings
import com.thapp.gamebooster.engines.resource.ResourceEfficiencyEngine
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BackgroundWorkGateTest {
    @Test fun liveGateTracksGamingEmergencyAndRecovery() {
        val engine = ResourceEfficiencyEngine(TestAppStrings)
        val gate: BackgroundWorkGate = engine
        assertTrue(gate.isBackgroundWorkAllowed())
        engine.onGameSessionStarted()
        assertFalse(gate.isBackgroundWorkAllowed())
        engine.onEmergency("critical", thermalCritical = true, memoryCritical = true)
        assertFalse(gate.isBackgroundWorkAllowed())
        engine.onGameSessionEnded()
        assertTrue(gate.isBackgroundWorkAllowed())
    }
}
