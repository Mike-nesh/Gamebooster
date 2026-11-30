package com.thapp.gamebooster.engines.session

import android.content.Context
import android.provider.Settings
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.thapp.gamebooster.core.result.OperationReport
import com.thapp.gamebooster.core.result.VerificationStatus
import com.thapp.gamebooster.infrastructure.normal.NormalActionsEngine
import com.thapp.gamebooster.engines.normal.storage.NormalPreferencesStore
import com.thapp.gamebooster.engines.normal.actions.NormalPowerActions
import com.thapp.gamebooster.engines.normal.actions.NormalSessionActions
import com.thapp.gamebooster.engines.normal.actions.NormalDeviceControllers
import com.thapp.gamebooster.infrastructure.system_apis.ThermalStatusAdapter
import com.thapp.gamebooster.session.reminders.BreakReminderEngine
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Real NORMAL engine reads: battery/thermal and unsupported action.
 * Never grants settings permission, modifies brightness/DND/haptics,
 * starts a game, opens dialogs, requests root, or pairs wireless ADB.
 */
@RunWith(AndroidJUnit4::class)
class NormalReadOnlyModeDeviceTest {
    @Test fun batteryAndThermalReportsAreTruthfulAndDoNotAlterSettings() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation()
            .targetContext.applicationContext
        // Use the production NORMAL implementation with real Android services.
        // Test-only Hilt entry points are not generated into the installed app
        // component, so construct only the read-only dependencies explicitly.
        val store = NormalPreferencesStore(context)
        val normal = NormalActionsEngine(
            context,
            NormalPowerActions(context, store, ThermalStatusAdapter(context)),
            NormalSessionActions(context, BreakReminderEngine(context)),
            NormalDeviceControllers(context, store),
        )
        val resolver = context.contentResolver
        val brightnessBefore = Settings.System.getInt(
            resolver, Settings.System.SCREEN_BRIGHTNESS, -1)
        val modeBefore = Settings.System.getInt(
            resolver, Settings.System.SCREEN_BRIGHTNESS_MODE, -1)
        val hapticsBefore = Settings.System.getInt(
            resolver, Settings.System.HAPTIC_FEEDBACK_ENABLED, -1)
        val pendingBefore = normal.hasPendingControls()
        val battery = normal.executeActionByNumber(21, context.packageName)
        val thermal = normal.executeActionByNumber(22, context.packageName)
        val unknown = normal.executeActionByNumber(-1000, context.packageName)
        for (report in listOf(battery, thermal, unknown)) {
            assertNotNull(report)
            assertEquals("Read-only diagnostics must not claim applied changes",
                OperationReport.ExecutionOutcome.NOT_EXECUTED, report.execution)
            assertFalse(report.action.isBlank())
        }
        assertEquals(OperationReport.AuthorizationRequirement.NORMAL,
            battery.authorizationRequirement)
        assertEquals(OperationReport.AuthorizationRequirement.NORMAL,
            thermal.authorizationRequirement)
        assertEquals(VerificationStatus.NOT_APPLICABLE, battery.verification)
        assertEquals(VerificationStatus.NOT_APPLICABLE, thermal.verification)
        assertTrue("Battery status source must be explicit",
            battery.method.contains("BatteryManager"))
        assertTrue("Charging/thermal APIs must be named",
            thermal.method.contains("BatteryManager"))
        assertEquals(pendingBefore, normal.hasPendingControls())
        assertEquals(brightnessBefore, Settings.System.getInt(
            resolver, Settings.System.SCREEN_BRIGHTNESS, -1))
        assertEquals(modeBefore, Settings.System.getInt(
            resolver, Settings.System.SCREEN_BRIGHTNESS_MODE, -1))
        assertEquals(hapticsBefore, Settings.System.getInt(
            resolver, Settings.System.HAPTIC_FEEDBACK_ENABLED, -1))
    }
}
