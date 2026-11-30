package com.thapp.gamebooster.session

import com.thapp.gamebooster.compat.model.AuthorizationMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SessionRuntimeEvidenceTest {
    @Test fun staleTelemetryCannotReplaceCurrentSession() {
        val state = SessionRuntimeEvidence()
        assertFalse(state.began(0L))
        assertTrue(state.began(1L))
        assertTrue(state.observed(
            generation = 1L,
            channel = AuthorizationMode.SHELL_TLS,
            link = NativeDiagnosticsLink.GBMD_V2,
            telemetryStatus = 0,
            cycles = 13L,
            errors = 0L,
            capturedAtMillis = 500L,
            pendingRecovery = false,
        ))
        assertTrue(state.began(2L))
        assertFalse(state.observed(
            generation = 1L,
            channel = AuthorizationMode.ROOT_DIRECT,
            link = NativeDiagnosticsLink.GBMD_V2,
            telemetryStatus = 0,
            cycles = 9000L,
            errors = 0L,
            capturedAtMillis = 800L,
            pendingRecovery = false,
        ))
        assertEquals(2L, state.record.value.generation)
        assertEquals(AuthorizationMode.NORMAL, state.record.value.selectedChannel)
        assertEquals(NativeDiagnosticsLink.NOT_REQUESTED, state.record.value.nativeLink)
        assertFalse(state.record.value.inspected)
        assertNull(state.record.value.telemetryCycles)
    }

    @Test fun failedRestoreIsKeptVisibleAndCannotBeMarkedClean() {
        val state = SessionRuntimeEvidence()
        state.began(12L)
        assertTrue(state.restoring(12L))
        assertFalse(state.observed(
            generation = 12L,
            channel = AuthorizationMode.NORMAL,
            link = NativeDiagnosticsLink.NOT_REQUESTED,
            telemetryStatus = null,
            cycles = null,
            errors = null,
            capturedAtMillis = null,
            pendingRecovery = false,
        ))
        assertTrue(state.completed(12L, recoveryPending = true))
        assertEquals(SessionRuntimePhase.RECOVERY_PENDING, state.record.value.phase)
        assertTrue(state.record.value.recoveryPending == true)
        assertFalse(state.began(12L))
        assertFalse(state.completed(11L, recoveryPending = false))
        assertTrue(state.completed(12L, recoveryPending = false))
        assertEquals(SessionRuntimePhase.CLOSED, state.record.value.phase)
        assertTrue(state.record.value.recoveryPending == false)
        assertFalse(state.restoring(12L))
    }

    @Test fun successfulRestoreClosesOnlyOwnedGeneration() {
        val state = SessionRuntimeEvidence()
        assertTrue(state.began(5L))
        assertFalse(state.restoring(4L))
        assertTrue(state.restoring(5L))
        assertTrue(state.completed(5L, recoveryPending = false))
        assertEquals(SessionRuntimePhase.CLOSED, state.record.value.phase)
        assertFalse(state.completed(5L, recoveryPending = true))
        assertTrue(state.began(6L))
        assertFalse(state.completed(5L, recoveryPending = false))
        assertEquals(SessionRuntimePhase.ACTIVE, state.record.value.phase)
    }
}
