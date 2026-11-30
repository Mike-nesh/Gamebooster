package com.thapp.gamebooster.infrastructure.normal.actions

import com.thapp.gamebooster.engines.normal.actions.GameNotificationListenerService
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.PowerManager
import android.provider.Settings
import com.thapp.gamebooster.R
import com.thapp.gamebooster.core.result.OperationReport
import com.thapp.gamebooster.core.result.VerificationStatus
import com.thapp.gamebooster.engines.normal.storage.NormalPreferencesStore
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.roundToInt

@Singleton
class NormalDeviceControllers @Inject constructor(
    @ApplicationContext private val context: Context,
    private val store: NormalPreferencesStore,
) {
    fun applyNotificationFilter(enabled: Boolean): OperationReport {
        val granted = GameNotificationListenerService.isPermissionGranted(context)
        if (!granted) {
            return OperationReport.notExecuted(
                action = context.getString(R.string.phase3_n2_title),
                method = "NotificationListenerService",
                reason = context.getString(R.string.phase3_reason_notification_listener),
                verificationStatus = VerificationStatus.AUTHORIZATION_DENIED,
            )
        }
        val before = store.getBoolean(GameNotificationListenerService.KEY_HIDE_NOTIFICATIONS, false)
        val verified = store.putBooleanAndVerify(GameNotificationListenerService.KEY_HIDE_NOTIFICATIONS, enabled)
        // Reading a preference does not prove that Android delivered/cancelled a
        // notification. Cancellation cannot be undone; do not report APPLIED_VERIFIED.
        return OperationReport(
            action = context.getString(R.string.phase3_n2_title),
            method = "NotificationListenerService + NeverOptimizeList",
            authorizationRequirement = OperationReport.AuthorizationRequirement.NORMAL,
            compatibility = OperationReport.CompatibilityAssessment.SUPPORTED,
            execution = if (verified) OperationReport.ExecutionOutcome.PARTIAL
                else OperationReport.ExecutionOutcome.FAILED,
            verification = if (verified) VerificationStatus.NOT_VERIFIED else VerificationStatus.FAILED,
            previousState = before.toString(),
            newState = enabled.toString(),
            reversible = false,
            restoration = null,
            error = null,
        )
    }

    fun applyBrightnessLimit(percent: Int): OperationReport {
        if (!Settings.System.canWrite(context)) {
            return OperationReport.notExecuted(
                action = context.getString(R.string.phase3_n5_title),
                method = "Settings.System.SCREEN_BRIGHTNESS",
                reason = context.getString(R.string.phase3_reason_write_settings),
                verificationStatus = VerificationStatus.AUTHORIZATION_DENIED,
            )
        }
        val safePercent = percent.coerceIn(50, 100)
        val resolver = context.contentResolver
        val prevMode = Settings.System.getInt(resolver, Settings.System.SCREEN_BRIGHTNESS_MODE, Settings.System
            .SCREEN_BRIGHTNESS_MODE_AUTOMATIC)
        val prevValue = Settings.System.getInt(resolver, Settings.System.SCREEN_BRIGHTNESS, 128)
        check(store.savePendingSettings(KEY_BRIGHTNESS_ACTIVE,
            mapOf(KEY_PREV_BRIGHTNESS_MODE to prevMode, KEY_PREV_BRIGHTNESS_VAL to prevValue))) { recoveryFailure() }
        val target = ((safePercent / 100.0) * 255.0).roundToInt().coerceIn(1, 255)
        val appliedVal = minOf(prevValue, target)
        Settings.System.putInt(resolver, Settings.System.SCREEN_BRIGHTNESS_MODE, Settings.System
            .SCREEN_BRIGHTNESS_MODE_MANUAL)
        Settings.System.putInt(resolver, Settings.System.SCREEN_BRIGHTNESS, appliedVal)
        val readMode = Settings.System.getInt(resolver, Settings.System.SCREEN_BRIGHTNESS_MODE, -1)
        val readVal = Settings.System.getInt(resolver, Settings.System.SCREEN_BRIGHTNESS, -1)
        val ok = readMode == Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL && readVal == appliedVal
        return report(
            title = context.getString(R.string.phase3_n5_title),
            method = "Settings.System.SCREEN_BRIGHTNESS",
            before = "$prevValue (mode=$prevMode)",
            after = "$readVal ($safePercent%)",
            verified = ok,
        )
    }

    fun verifyKeepAliveService(): OperationReport {
        val pm = context.getSystemService(PowerManager::class.java)
        val ignoring = pm?.isIgnoringBatteryOptimizations(context.packageName) == true
        if (!ignoring) {
            runCatching {
                context.startActivity(
                    Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                )
            }
            return OperationReport.notExecuted(
                action = context.getString(R.string.phase3_n6_title),
                method = "PowerManager.isIgnoringBatteryOptimizations",
                reason = context.getString(R.string.phase3_reason_battery_opt),
                verificationStatus = VerificationStatus.AUTHORIZATION_DENIED,
            )
        }
        val verified = store.putBooleanAndVerify(KEY_KEEP_ALIVE, true)
        return report(
            title = context.getString(R.string.phase3_n6_title),
            method = "GameSessionService + BatteryOptimizationExemption",
            before = "exempt=$ignoring",
            after = "exempt=true, active=true",
            verified = verified && ignoring,
        )
    }

    fun applyTouchHapticsAndSoundsOff(): OperationReport {
        if (!Settings.System.canWrite(context)) {
            return OperationReport.notExecuted(
                action = context.getString(R.string.phase3_n7_title),
                method = "Settings.System",
                reason = context.getString(R.string.phase3_reason_write_settings),
                verificationStatus = VerificationStatus.AUTHORIZATION_DENIED,
            )
        }
        val resolver = context.contentResolver
        val prevHaptic = Settings.System.getInt(resolver, Settings.System.HAPTIC_FEEDBACK_ENABLED, 1)
        val prevSound = Settings.System.getInt(resolver, Settings.System.SOUND_EFFECTS_ENABLED, 1)
        check(store.savePendingSettings(KEY_HAPTIC_ACTIVE,
            mapOf(KEY_PREV_HAPTIC to prevHaptic, KEY_PREV_SOUND to prevSound))) { recoveryFailure() }
        Settings.System.putInt(resolver, Settings.System.HAPTIC_FEEDBACK_ENABLED, 0)
        Settings.System.putInt(resolver, Settings.System.SOUND_EFFECTS_ENABLED, 0)
        val afterHaptic = Settings.System.getInt(resolver, Settings.System.HAPTIC_FEEDBACK_ENABLED, -1)
        val afterSound = Settings.System.getInt(resolver, Settings.System.SOUND_EFFECTS_ENABLED, -1)
        val ok = afterHaptic == 0 && afterSound == 0
        return report(
            title = context.getString(R.string.phase3_n7_title),
            method = "Settings.System.HAPTIC_FEEDBACK_ENABLED + SOUND_EFFECTS_ENABLED",
            before = "haptic=$prevHaptic, sound=$prevSound",
            after = "haptic=$afterHaptic, sound=$afterSound",
            verified = ok,
        )
    }

    fun restoreAllNormalSettings() {
        store.putBooleanAndVerify(GameNotificationListenerService.KEY_HIDE_NOTIFICATIONS, false)
        store.putBooleanAndVerify(KEY_KEEP_ALIVE, false)
        if (!store.getBoolean(KEY_BRIGHTNESS_ACTIVE, false) && !store.getBoolean(KEY_HAPTIC_ACTIVE, false)) return
        check(Settings.System.canWrite(context)) { context.getString(R.string.phase3_reason_write_settings) }
        val resolver = context.contentResolver
        if (store.getBoolean(KEY_BRIGHTNESS_ACTIVE, false)) {
            Settings.System.putInt(resolver, Settings.System.SCREEN_BRIGHTNESS, store.getInt(
                KEY_PREV_BRIGHTNESS_VAL, 128))
            Settings.System.putInt(resolver, Settings.System.SCREEN_BRIGHTNESS_MODE, store.getInt(
                KEY_PREV_BRIGHTNESS_MODE, 1))
            check(Settings.System.getInt(resolver, Settings.System.SCREEN_BRIGHTNESS, -1) == store.getInt(
                KEY_PREV_BRIGHTNESS_VAL, 128) &&
                Settings.System.getInt(resolver, Settings.System.SCREEN_BRIGHTNESS_MODE, -1) == store.getInt(
                    KEY_PREV_BRIGHTNESS_MODE, 1)) { recoveryFailure() }
            check(store.clearPendingSettings(KEY_BRIGHTNESS_ACTIVE)) { recoveryFailure() }
        }
        if (store.getBoolean(KEY_HAPTIC_ACTIVE, false)) {
            Settings.System.putInt(resolver, Settings.System.HAPTIC_FEEDBACK_ENABLED, store.getInt(KEY_PREV_HAPTIC, 1))
            Settings.System.putInt(resolver, Settings.System.SOUND_EFFECTS_ENABLED, store.getInt(KEY_PREV_SOUND, 1))
            check(Settings.System.getInt(resolver, Settings.System.HAPTIC_FEEDBACK_ENABLED, -1) == store.getInt(
                KEY_PREV_HAPTIC, 1) &&
                Settings.System.getInt(resolver, Settings.System.SOUND_EFFECTS_ENABLED, -1) == store.getInt(
                    KEY_PREV_SOUND, 1)) { recoveryFailure() }
            check(store.clearPendingSettings(KEY_HAPTIC_ACTIVE)) { recoveryFailure() }
        }
    }

    fun hasPendingSettings(): Boolean = store.getBoolean(KEY_BRIGHTNESS_ACTIVE, false) ||
        store.getBoolean(KEY_HAPTIC_ACTIVE, false) || store.getBoolean(KEY_KEEP_ALIVE, false) ||
        store.getBoolean(GameNotificationListenerService.KEY_HIDE_NOTIFICATIONS, false)

    private fun recoveryFailure() = context.getString(R.string
        .profiles_message_recovery_incomplete_some_settings_are_still_pending_12)

    private fun report(title: String, method: String, before: String, after: String, verified: Boolean) =
        OperationReport(
        action = title,
        method = method,
        authorizationRequirement = OperationReport.AuthorizationRequirement.NORMAL,
        compatibility = OperationReport.CompatibilityAssessment.SUPPORTED,
        execution = if (verified) OperationReport.ExecutionOutcome.APPLIED else OperationReport.ExecutionOutcome.FAILED,
        verification = if (verified) VerificationStatus.APPLIED_VERIFIED else VerificationStatus.FAILED,
        previousState = before,
        newState = after,
        reversible = true,
        restoration = null,
        error = null,
    )

    companion object {
        private const val KEY_BRIGHTNESS_ACTIVE = "normal_n5_active"
        private const val KEY_PREV_BRIGHTNESS_MODE = "normal_n5_prev_mode"
        private const val KEY_PREV_BRIGHTNESS_VAL = "normal_n5_prev_val"
        private const val KEY_KEEP_ALIVE = "normal_n6_keep_alive"
        private const val KEY_HAPTIC_ACTIVE = "normal_n7_active"
        private const val KEY_PREV_HAPTIC = "normal_n7_prev_haptic"
        private const val KEY_PREV_SOUND = "normal_n7_prev_sound"
    }
}
