package com.thapp.gamebooster.infrastructure.persistence.normal

import com.thapp.gamebooster.R

import android.content.Context
import android.content.SharedPreferences
import com.thapp.gamebooster.core.result.AppError
import com.thapp.gamebooster.core.result.OperationReport
import com.thapp.gamebooster.core.result.VerificationStatus
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import androidx.core.content.edit

@Singleton
@android.annotation.SuppressLint("UseKtx")
class NormalPreferencesStore @Inject constructor(
    @ApplicationContext private val context: Context,
) {

    private val prefs: SharedPreferences by lazy {
        context.getSharedPreferences(PREFS_FILE_NAME, Context.MODE_PRIVATE)
    }

    fun putLongAndVerify(key: String, value: Long): Boolean {
        prefs.edit { putLong(key, value) }
        return prefs.getLong(key, Long.MIN_VALUE) == value
    }

    fun getLong(key: String, default: Long = 0L): Long = prefs.getLong(key, default)

    fun putIntAndVerify(key: String, value: Int): Boolean {
        prefs.edit { putInt(key, value) }
        return prefs.getInt(key, Int.MIN_VALUE) == value
    }

    fun getInt(key: String, default: Int = 0): Int = prefs.getInt(key, default)

    
    fun savePendingSettings(activeKey: String, values: Map<String, Int>): Boolean {
        if (prefs.getBoolean(activeKey, false)) return true
        val editor = prefs.edit().putBoolean(activeKey, true)
        values.forEach { (key, value) -> editor.putInt(key, value) }
        return editor.commit()
    }

    fun clearPendingSettings(activeKey: String): Boolean = prefs.edit().putBoolean(activeKey, false).commit()

    fun putFloatAndVerify(key: String, value: Float): Boolean {
        prefs.edit { putFloat(key, value) }
        return prefs.getFloat(key, Float.NaN) == value
    }

    fun getFloat(key: String, default: Float = 1.0f): Float = prefs.getFloat(key, default)

    fun putBooleanAndVerify(key: String, value: Boolean): Boolean {
        prefs.edit { putBoolean(key, value) }
        return prefs.getBoolean(key, !value) == value
    }

    fun getBoolean(key: String, default: Boolean = false): Boolean = prefs.getBoolean(key, default)

    fun putStringAndVerify(key: String, value: String): Boolean {
        prefs.edit { putString(key, value) }
        return prefs.getString(key, null) == value
    }

    fun getString(key: String, default: String? = null): String? = prefs.getString(key, default)

    @Suppress("UNUSED_PARAMETER")
    fun buildVerifiedPrefReport(
        actionTitle: String,
        method: String,
        previousState: String,
        newState: String,
        verified: Boolean,
    ): OperationReport = OperationReport(
        action = actionTitle,
        method = context.getString(R.string.storage_message_sharedpreferences_local_read_and_write_the_advertised_e_61),
        authorizationRequirement = OperationReport.AuthorizationRequirement.NORMAL,
        compatibility = OperationReport.CompatibilityAssessment.UNVERIFIED,
        execution = if (verified) OperationReport.ExecutionOutcome.PARTIAL else OperationReport.ExecutionOutcome.FAILED,
        verification = if (verified) VerificationStatus.NOT_VERIFIED else VerificationStatus.FAILED,
        previousState = context.getString(R.string
            .storage_message_previous_effective_state_was_not_checked_by_this_operat_62),
        newState = if (verified) {
            context.getString(R.string.storage_message_preference_saved_locally_the_advertised_function_and_ga_63)
        } else {
            context.getString(R.string.storage_message_could_not_verify_the_local_preference_effective_change_64)
        },
        reversible = false,
        restoration = null,
        error = if (verified) null else AppError.VerificationFailed(
            message = context.getString(R.string.storage_message_could_not_confirm_the_local_preference_write_65),
            expected = context.getString(R.string.storage_message_the_saved_preference_matches_the_requested_value_66),
            observed = context.getString(R.string.storage_message_readback_mismatch_67),
        ),
    )

    fun buildDndReport(
        actionTitle: String,
        method: String,
        previousState: String,
        newState: String,
        success: Boolean,
    ): OperationReport {
        return OperationReport(
            action = actionTitle,
            method = method,
            authorizationRequirement = OperationReport.AuthorizationRequirement.NORMAL,
            compatibility = OperationReport.CompatibilityAssessment.SUPPORTED,
            execution = if (success) OperationReport.ExecutionOutcome.APPLIED else OperationReport
                .ExecutionOutcome.FAILED,
            verification = if (success) VerificationStatus.VERIFIED else VerificationStatus.FAILED,
            previousState = previousState,
            newState = newState,
            reversible = false,
            restoration = null,
            error = if (success) {
                null
            } else {
                AppError.PermissionMissing(
                    message = context.getString(R.string
                        .storage_message_grant_do_not_disturb_access_on_the_permissions_screen_68),
                    permission = "ACCESS_NOTIFICATION_POLICY",
                )
            },
        )
    }

    companion object {
        const val PREFS_FILE_NAME = "gb_normal_actions_state"
    }
}
