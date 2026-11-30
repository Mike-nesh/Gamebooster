package com.thapp.gamebooster.infrastructure.adb_wireless

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class AdbRestoredPairingStateTest {
    @Test fun rememberedKeyDoesNotImplyAnActiveVerifiedConnection() {
        val restored = stateAfterProcessRestart(savedIdentity = true)
        assertEquals(AdbPairingState.PairedAwaitingConnection, restored)
        assertFalse(restored is AdbPairingState.Connected)
    }

    @Test fun missingKeyRestoresUnpairedState() {
        assertEquals(AdbPairingState.Unpaired, stateAfterProcessRestart(savedIdentity = false))
    }
}
