package com.thapp.gamebooster.engines.session

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.thapp.gamebooster.privileged.command.NodePath
import com.thapp.gamebooster.privileged.command.SystemCommand
import com.thapp.gamebooster.privileged.root.RootIdentity
import com.thapp.gamebooster.privileged.root.RootValidator
import dagger.hilt.android.EntryPointAccessors
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Obligatory read-only ROOT acceptance test.
 * Never silently skips when a root provider or grant is absent.
 * Does not modify system files or privileged settings.
 */
@RunWith(AndroidJUnit4::class)
class RootRequiredInstrumentedTest {
    @Test fun rootMustBeGrantedAndActuallyExecute() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext
        val root = EntryPointAccessors.fromApplication(
            context, DeviceValidationGraph::class.java,
        ).root()
        val probe = root.probe(forceRefresh = true)
        assertTrue(
            "FAIL ROOT: no usable app-owned superuser authorization; " +
                "provider=${probe.implementation}, uid=${probe.uid}, " +
                "suPath=${RootIdentity.findSu()}, " +
                "reason=${probe.reason}",
            probe.available && probe.uid == 0,
        )
        val identity = root.execute(SystemCommand.Identity, 3000L)
        assertTrue("FAIL ROOT identity: ${identity.failureReason}", identity.isSuccess)
        assertTrue(
            "FAIL ROOT: identity did not yield uid=0: ${identity.stdout}",
            RootValidator.parseUid(identity.stdout) == 0,
        )
        val memory = root.execute(
            SystemCommand.ReadNode(NodePath.of("/proc/meminfo")), 3000L,
        )
        assertTrue("FAIL ROOT /proc/meminfo: ${memory.failureReason}", memory.isSuccess)
        assertTrue("FAIL ROOT: missing MemTotal in /proc/meminfo",
            memory.stdout.contains("MemTotal:"))
        val screen = root.execute(SystemCommand.WmSize, 3000L)
        assertTrue("FAIL ROOT wm size: ${screen.failureReason}", screen.isSuccess)
    }
}
