package com.thapp.gamebooster.engines.session

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dagger.hilt.android.EntryPointAccessors
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Dependency graph smoke test after removing the legacy Shizuku bridge.
 * Never requests root, starts ADB pairing, or writes to device nodes.
 */
@RunWith(AndroidJUnit4::class)
class TypedServiceReadTest {
    @Test fun privilegeGraphResolvesWithoutStartingPrivilegedService() {
        val context = InstrumentationRegistry.getInstrumentation()
            .targetContext.applicationContext
        assertEquals("com.thapp.gamebooster", context.packageName)
        val graph = EntryPointAccessors.fromApplication(
            context, DeviceValidationGraph::class.java)
        assertNotNull(graph.root())
        assertNotNull(graph.tuning())
        assertNotNull(graph.vip())
    }
}
