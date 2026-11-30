package com.thapp.gamebooster.engines.session

import android.content.Context
import android.content.Intent
import android.os.PowerManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.thapp.gamebooster.di.SessionLifecycleValidationGraph
import com.thapp.gamebooster.engines.resource.GamingResourceMode
import com.thapp.gamebooster.infrastructure.ipc.NativeProtocolSupport
import com.thapp.gamebooster.session.GameSessionService
import com.thapp.gamebooster.session.SessionRuntimePhase
import dagger.hilt.android.EntryPointAccessors
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * REAL Android foreground service and Hilt graph; NO fake daemon or shell.
 *
 * All hardware/device activity is opt-in through instrumentation arguments.
 * These tests must NOT run until the user says "pruébalo" and connects a
 * device. Never request Root, enable wireless debugging, or tune hardware.
 */
@RunWith(AndroidJUnit4::class)
class GameSessionLifecycleInstrumentedTest {

    @Test
    fun safeAppFixtureSessionStartsObservesAndRestores() = runBlocking {
        val arguments = InstrumentationRegistry.getArguments()
        assumeTrue(
            "Explicit opt-in required for starting a foreground game service",
            arguments.getString("gbValidateSessionLifecycle") == "true",
        )
        val context = appContext()
        assumeInteractive(context)
        val graph = graph(context)
        val coordinator = graph.coordinator()
        val sessions = graph.sessions()
        assumeTrue("Another session is active", sessions.isSessionIdle())
        assumeTrue(
            "Existing recovery journal must be processed manually before testing",
            !coordinator.hasPendingRecovery(),
        )
        assumeTrue(
            "The signed app fixture must have a launcher entry",
            context.packageManager.getLaunchIntentForPackage(context.packageName) != null,
        )
        assumeTrue(
            "This passive test cannot run while an auto profile is enabled",
            !graph.tuning().autoEnabled(context.packageName),
        )

        val initialGeneration = coordinator.generation.value
        var generation = -1L
        var finished = false
        try {
            // Self-package is the installed, known-safe session fixture.
            // Do not launch or alter another app as part of this test.
            coordinator.runSession(
                context.packageName, "Gamebooster session validation") { }
            generation = coordinator.generation.value
            assertTrue(generation > initialGeneration)
            assertFalse(sessions.isSessionIdle())

            val observed = withTimeout(15_000L) {
                graph.runtime().state.first {
                    it.generation == generation && it.inspected
                }
            }
            assertEquals(generation, observed.generation)
            assertEquals(SessionRuntimePhase.ACTIVE, observed.phase)
            assertFalse(
                "A read-only session must not create a rollback journal",
                coordinator.hasPendingRecovery(),
            )
            // The snapshot may be unavailable on OEM ROMs; do not invent
            // FPS or thermal data or require a particular chipset.

            // Exercise the SERVICE STOP ACTION rather than skipping the
            // real foreground service's cleanup path.
            GameSessionService.stop(context)
            val result = withTimeout(20_000L) {
                graph.runtime().state.first {
                    it.generation == generation &&
                        (it.phase == SessionRuntimePhase.CLOSED ||
                         it.phase == SessionRuntimePhase.RECOVERY_PENDING)
                }
            }
            assertEquals(
                "An incomplete restore must remain visible as pending",
                SessionRuntimePhase.CLOSED, result.phase,
            )
            assertTrue(sessions.isSessionIdle())
            assertFalse(
                "No pending snapshot, DND/DNS, root or tuning journal should remain",
                coordinator.hasPendingRecovery(),
            )
            assertEquals(GamingResourceMode.IDLE, graph.resources().state.value.mode)
            finished = true
        } finally {
            // On assertion failure the real coordinator, not a raw shell,
            // is still responsible for restoring any owned settings.
            withContext(NonCancellable) {
                if (!finished && generation > 0L &&
                    coordinator.generation.value == generation) {
                    coordinator.finish(generation)
                    context.stopService(Intent(context, GameSessionService::class.java))
                }
            }
        }
    }

    @Test
    fun optionalRealGameLaunchThenRestore() = runBlocking {
        val args = InstrumentationRegistry.getArguments()
        assumeTrue(
            "Explicit opt-in required to open an external game",
            args.getString("gbValidateRealGameLaunch") == "true",
        )
        val context = appContext()
        assumeInteractive(context)
        val pkg = args.getString("gbTestGamePackage")?.trim().orEmpty()
        assumeTrue(
            "A concrete, non-Gamebooster installed game must be supplied",
            pkg.isNotBlank() && pkg != context.packageName &&
                pkg.matches(Regex("[A-Za-z_][A-Za-z0-9_.]{1,199}")),
        )
        val launch = context.packageManager.getLaunchIntentForPackage(pkg)
        assumeTrue("Specified game not installed/visible", launch != null)
        val graph = graph(context)
        val sessions = graph.sessions()
        val coordinator = graph.coordinator()
        assumeTrue("Another session is active", sessions.isSessionIdle())
        assumeTrue("Recovery was already pending", !coordinator.hasPendingRecovery())
        assumeTrue(
            "Disable per-game auto tuning before the passive launch test",
            !graph.tuning().autoEnabled(pkg),
        )

        var generation = -1L
        var finished = false
        try {
            coordinator.runSession(pkg, pkg) {
                // This launch runs ONLY when the user explicitly opted into
                // this instrumented scenario and named an installed game.
                context.startActivity(
                    requireNotNull(launch).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
            generation = coordinator.generation.value
            val observed = withTimeout(15_000L) {
                graph.runtime().state.first {
                    it.generation == generation && it.inspected
                }
            }
            assertEquals(generation, observed.generation)
            GameSessionService.stop(context)
            val outcome = withTimeout(20_000L) {
                graph.runtime().state.first {
                    it.generation == generation &&
                        (it.phase == SessionRuntimePhase.CLOSED ||
                         it.phase == SessionRuntimePhase.RECOVERY_PENDING)
                }
            }
            assertEquals(SessionRuntimePhase.CLOSED, outcome.phase)
            assertFalse(coordinator.hasPendingRecovery())
            assertTrue(sessions.isSessionIdle())
            finished = true
        } finally {
            withContext(NonCancellable) {
                if (!finished && generation > 0L &&
                    coordinator.generation.value == generation) {
                    coordinator.finish(generation)
                    context.stopService(Intent(context, GameSessionService::class.java))
                }
            }
        }
    }

    @Test
    fun gbmdTelemetryIsReadOnlyWhenDaemonWasAlreadyAuthorized() = runBlocking {
        val args = InstrumentationRegistry.getArguments()
        assumeTrue(
            "Read-only GBMD test requires explicit instrumentation opt-in",
            args.getString("gbValidateNativeTelemetry") == "true",
        )
        val context = appContext()
        val graph = graph(context)
        // Never deploy the daemon, request su, or activate ADB in a test.
        val live = runCatching { graph.socket().ping().successful }.getOrDefault(false)
        assumeTrue("No previously authorized daemon is running", live)
        when (val result = graph.socket().probeProtocol()) {
            is NativeProtocolSupport.GbmdV2 -> {
                assertEquals(11, result.telemetry.subsystemId)
                assertTrue(result.telemetry.status in 0..6)
                if (result.telemetry.successful) {
                    assertTrue(result.telemetry.supported == true)
                    assertTrue((result.telemetry.cycles ?: -1L) >= 0L)
                }
            }
            NativeProtocolSupport.LegacyV1Only -> {
                // A previously installed daemon still using GB/v1 is safe:
                // the capability query reports compatibility, not success.
                assertTrue(graph.socket().status().successful)
            }
            NativeProtocolSupport.Unavailable ->
                throw AssertionError("Previously responsive daemon lost IPC access")
        }
    }

    private fun appContext(): Context =
        InstrumentationRegistry.getInstrumentation().targetContext.applicationContext

    private fun graph(context: Context): SessionLifecycleValidationGraph =
        EntryPointAccessors.fromApplication(
            context, SessionLifecycleValidationGraph::class.java)

    private fun assumeInteractive(context: Context) {
        val power = context.getSystemService(PowerManager::class.java)
        assumeTrue(
            "Unlock the device: session visibility depends on interactive display",
            power?.isInteractive == true,
        )
    }
}
