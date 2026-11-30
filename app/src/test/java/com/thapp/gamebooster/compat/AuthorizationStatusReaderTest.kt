package com.thapp.gamebooster.compat

import com.thapp.gamebooster.compat.model.AuthorizationMode
import com.thapp.gamebooster.compat.model.AuthorizationState
import com.thapp.gamebooster.compat.model.AuthorizationStatusReader
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class AuthorizationStatusReaderTest {
    private class Reader : AuthorizationStatusReader {
        var probeRoot: Boolean? = null
        val state = AuthorizationState(
            mode = AuthorizationMode.NORMAL,
            isRootAvailable = false,
            details = "test",
        )
        override fun currentState() = state
        override suspend fun refresh(probeRoot: Boolean): AuthorizationState {
            this.probeRoot = probeRoot
            return state
        }
    }
    @Test fun refreshDefaultsAndRootProbeOptionArePreserved() = runTest {
        val implementation = Reader()
        val reader: AuthorizationStatusReader = implementation
        assertSame(reader.currentState(), reader.refresh())
        assertEquals(true, implementation.probeRoot)
        reader.refresh(probeRoot = false)
        assertEquals(false, implementation.probeRoot)
    }
}
