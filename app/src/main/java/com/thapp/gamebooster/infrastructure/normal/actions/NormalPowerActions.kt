package com.thapp.gamebooster.infrastructure.normal.actions

import com.thapp.gamebooster.R

import android.app.ActivityManager
import android.content.Context
import android.os.BatteryManager
import com.thapp.gamebooster.core.result.OperationReport
import com.thapp.gamebooster.core.result.VerificationStatus
import com.thapp.gamebooster.engines.normal.storage.NormalPreferencesStore
import com.thapp.gamebooster.infrastructure.system_apis.ThermalStatusAdapter
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class NormalPowerActions @Inject constructor(
    @ApplicationContext private val context: Context,
    private val store: NormalPreferencesStore,
    private val thermalStatus: ThermalStatusAdapter,
) {

    fun executeSingleGameKioskPinAdvisory(targetPackage: String): OperationReport {
        val am = context.getSystemService(ActivityManager::class.java)
        val lockTaskState = am?.lockTaskModeState ?: ActivityManager.LOCK_TASK_MODE_NONE
        val verified = store.putStringAndVerify("kiosk_pinned_game", targetPackage)
        return store.buildVerifiedPrefReport(
            actionTitle = context.getString(R.string
                .legacy_message_normal_20_single_game_mode_assisted_screen_pinning_57),
            method = context.getString(R.string
                .legacy_message_activitymanager_getlocktaskmodestate_and_distraction_bl_58),
            previousState = context.getString(R.string.legacy_message_locktaskstate_1_s_59, (lockTaskState).toString()),
            newState = context.getString(R.string
                .legacy_message_game_preference_saved_this_action_did_not_pin_the_scree_60),
            verified = verified,
        )
    }

    fun evaluateBatteryCrisis(batteryLevelPercent: Int? = null): OperationReport {
        val actionTitle = context.getString(R.string.legacy_message_normal_21_check_battery_level_61)
        val bm = context.getSystemService(BatteryManager::class.java)
        if (batteryLevelPercent != null && batteryLevelPercent !in 0..100) {
            return OperationReport.notExecuted(actionTitle, "BatteryManager", context.getString(R.string
                .legacy_message_invalid_battery_level_supplied_63))
        }
        val realLevel = batteryLevelPercent
            ?: bm?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)?.takeIf { it in 0..100 }
            ?: return OperationReport.notExecuted(
                actionTitle, "BatteryManager.BATTERY_PROPERTY_CAPACITY",
                context.getString(R.string.legacy_message_battery_level_unavailable_this_reading_cannot_confirm_o_65),
            )
        val isCrisis = realLevel <= CRITICAL_BATTERY_PERCENT

        return OperationReport(
            action = actionTitle,
            method = "BatteryManager.BATTERY_PROPERTY_CAPACITY ($realLevel%)",
            authorizationRequirement = OperationReport.AuthorizationRequirement.NORMAL,
            compatibility = OperationReport.CompatibilityAssessment.SUPPORTED,
            execution = OperationReport.ExecutionOutcome.NOT_EXECUTED,
            verification = VerificationStatus.NOT_APPLICABLE,
            previousState = context.getString(R.string.legacy_message_current_battery_1_s_67, (realLevel).toString()),
            newState = if (isCrisis) {
                context.getString(R.string
                    .legacy_message_critical_battery_1_s_this_check_alone_does_not_block_in_68, (realLevel).toString())
            } else {
                context.getString(R.string
                    .legacy_message_battery_1_s_this_reading_cannot_confirm_protection_or_a_69, (realLevel).toString())
            },
            reversible = false,
            restoration = null,
            error = null,
        )
    }

    fun evaluateChargingThermalAdaptation(): OperationReport {
        val actionTitle = context.getString(R.string.legacy_message_normal_22_check_charging_and_thermal_status_70)
        val bm = context.getSystemService(BatteryManager::class.java)
        val isCharging = bm?.isCharging
        val currentThermalStatus = thermalStatus.current()

        return OperationReport(
            action = actionTitle,
            method = "BatteryManager.isCharging + PowerManager.currentThermalStatus",
            authorizationRequirement = OperationReport.AuthorizationRequirement.NORMAL,
            compatibility = OperationReport.CompatibilityAssessment.SUPPORTED,
            execution = OperationReport.ExecutionOutcome.NOT_EXECUTED,
            verification = VerificationStatus.NOT_APPLICABLE,
            previousState = context.getString(R.string.legacy_message_charging_1_s_thermal_status_2_s_72,
                (isCharging).toString(), (currentThermalStatus).toString()),
            newState = context.getString(R.string
                .legacy_message_charging_1_s_thermal_status_2_s_this_reading_does_not_a_73, isCharging ?:
                "no disponible", currentThermalStatus ?: "no disponible"),
            reversible = false,
            restoration = null,
            error = null,
        )
    }

    private companion object {
        const val CRITICAL_BATTERY_PERCENT = 15
    }
}
