package com.thapp.gamebooster.di

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.thapp.gamebooster.core.session.GameSessionGate
import com.thapp.gamebooster.core.resource.BackgroundWorkGate
import com.thapp.gamebooster.core.shell.ShellRunner
import com.thapp.gamebooster.compat.model.AuthorizationStatusReader
import com.thapp.gamebooster.engines.resource.ResourceEfficiencyEngine
import com.thapp.gamebooster.privileged.AuthorizationStateProvider
import com.thapp.gamebooster.privileged.PrivilegedExecutor
import com.thapp.gamebooster.session.GameSessionManager
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ArchitectureBindingsTest {
    @Test fun applicationGraphResolvesPortsAndSharesExistingSingletons() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext
        val graph = EntryPointAccessors.fromApplication(context, ArchitectureBindingsEntryPoint::class.java)
        assertSame(graph.sessions(), graph.sessionGate())
        assertSame(graph.resources(), graph.workGate())
        assertSame(graph.executor(), graph.shell())
        assertTrue(graph.authorization() is AuthorizationStateProvider)
        assertEquals(graph.sessions().isSessionIdle(), graph.sessionGate().isSessionIdle())
        assertEquals(graph.resources().isBackgroundWorkAllowed(), graph.workGate().isBackgroundWorkAllowed())
    }
}
