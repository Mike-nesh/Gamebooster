package com.thapp.gamebooster.engines.session

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.thapp.gamebooster.privileged.command.NodePath
import com.thapp.gamebooster.privileged.command.SystemCommand
import com.thapp.gamebooster.privileged.root.RootValidator
import dagger.hilt.android.EntryPointAccessors
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Opt-in: identity and /proc reads only. Never writes system settings or game data. */
@RunWith(AndroidJUnit4::class)
class RootReadOnlyInstrumentedTest {
    @Test
    fun rootIdentityAndMemoryAreReadable() = runBlocking {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        assumeTrue(
            "Explicit root read-only test only",
            InstrumentationRegistry.getArguments().getString("validateRoot") == "true",
        )
        val context = instrumentation.targetContext.applicationContext
        val engine = EntryPointAccessors.fromApplication(context, DeviceValidationGraph::class.java).root()
        val probe = engine.probe(forceRefresh = true)
        assumeTrue("App has not been granted root: ${probe.reason}", probe.available && probe.uid == 0)
        val identity = engine.execute(SystemCommand.Identity, 3000L)
        assertTrue(identity.shortSummary(context), identity.isSuccess)
        assertTrue("Root identity must parse as exact UID 0: ${identity.stdout}",
            RootValidator.parseUid(identity.stdout) == 0)
        val memory = engine.execute(SystemCommand.ReadNode(NodePath.of("/proc/meminfo")), 3000L)
        assertTrue(memory.shortSummary(context), memory.isSuccess)
        assertTrue(memory.stdout.contains("MemTotal:"))
        val display = engine.execute(SystemCommand.WmSize, 3000L)
        assertTrue(display.shortSummary(context), display.isSuccess)
    }
}
