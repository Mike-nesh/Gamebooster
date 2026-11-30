package com.thapp.gamebooster.engines.session
import com.thapp.gamebooster.R
import androidx.core.content.edit

import com.thapp.gamebooster.compat.model.AuthorizationMode
import com.thapp.gamebooster.core.operation.CatalogExecutionPolicy
import com.thapp.gamebooster.core.operation.OperationDescriptor
import com.thapp.gamebooster.core.operation.OperationId
import com.thapp.gamebooster.core.operation.OperationRegistry
import com.thapp.gamebooster.core.result.OperationReport
import com.thapp.gamebooster.core.result.VerificationStatus
import com.thapp.gamebooster.infrastructure.adb_wireless.AdbPairingState
import com.thapp.gamebooster.privileged.command.CommandValidator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration.Companion.seconds
import com.thapp.gamebooster.engines.session.SessionTuningEngine.Companion.DEFAULT_PACKAGE
import com.thapp.gamebooster.engines.session.SessionTuningEngine.Companion.ROOT_NUMBERS
import com.thapp.gamebooster.engines.session.SessionTuningEngine.Companion.MANUAL_NUMBERS
import com.thapp.gamebooster.engines.session.SessionTuningEngine.Companion.READ_ONLY_NUMBERS

private val OPERATION_TIMEOUT = 30.seconds

@android.annotation.SuppressLint("UseKtx")
internal suspend fun SessionTuningEngine.applyRequestedOperation(
    number: Int,
    pkg: String,
    value: String? = null,
    manualConfirmed: Boolean = false,
): OperationReport = withContext(Dispatchers.IO + NonCancellable) {
    val requiresVip = OperationId.fromLegacyNumber(number)
        ?.let(OperationRegistry::get)?.requiresVip == true
    invalidateMeasurements()
    withTimeoutOrNull(OPERATION_TIMEOUT) {
        mutex.withLock {
            try {
                applyOperationLocked(number, pkg, value, manualConfirmed)
            } catch (error: Exception) {
                failureReport(number, error, requiresVip)
            }
        }
    } ?: timeoutReport(number, requiresVip)
}

@android.annotation.SuppressLint("UseKtx")
private suspend fun SessionTuningEngine.applyOperationLocked(
    number: Int,
    pkg: String,
    value: String?,
    manualConfirmed: Boolean,
): OperationReport {
    val denied = compatibility.deny(number, pkg, value, selectedMode)
    if (denied != null) return denied.also(::publish)
    val descriptor = validateOperationRequest(number, pkg, manualConfirmed)
    val existing = sessionPackage()
    validateSessionContinuity(pkg, existing)
    channel = resolveEffectiveChannel()
    return authorizationFailure(number, descriptor)?.also(::publish)
        ?: executeOperation(number, pkg, value, descriptor, existing)
}

/** Persists the session target and dispatches the validated, authorized operation. */
private suspend fun SessionTuningEngine.executeOperation(
    number: Int,
    pkg: String,
    value: String?,
    descriptor: OperationDescriptor,
    existing: String?,
): OperationReport {
    if (number in READ_ONLY_NUMBERS) return deviceDiagnostic(number, pkg).also(::publish)
    val persistedPkg = if (pkg == DEFAULT_PACKAGE && existing != null) existing else pkg
    prefs.edit {
        putString("package", persistedPkg)
        putString("channel", channel.name)
    }
    val outcome = dispatchOperation(number, pkg, value)
    return report(
        context.getString(R.string.session_message_setting_1_s_18, number.toString()),
        outcome,
        descriptor.requiresVip,
    ).also(::publish)
}

/** Validates catalog, package, manual confirmation and thermal/battery gates. */
private fun SessionTuningEngine.validateOperationRequest(
    number: Int,
    pkg: String,
    manualConfirmed: Boolean,
): OperationDescriptor {
    val operation = requireNotNull(OperationId.fromLegacyNumber(number))
    val descriptor = OperationRegistry.get(operation)
    require(CatalogExecutionPolicy.blockReason(descriptor) == null) {
        context.getString(
            R.string.session_message_no_reversible_method_is_enabled_for_this_operation_0,
        )
    }
    require(OperationRegistry.descriptors.any { it.id == operation }) {
        context.getString(
            R.string.session_message_no_reversible_method_is_enabled_for_this_operation_0,
        )
    }
    require(number !in MANUAL_NUMBERS || manualConfirmed) {
        context.getString(R.string.session_message_confirm_the_manual_setting_warning_1)
    }
    require(CommandValidator.validatePackage(pkg) && pkg != context.packageName) {
        context.getString(R.string.session_message_select_a_valid_package_2)
    }
    if (descriptor.requiresGame) {
        require(
            pkg != DEFAULT_PACKAGE &&
                context.packageManager.getLaunchIntentForPackage(pkg) != null,
        ) {
            context.getString(
                R.string.session_message_select_an_installed_game_to_apply_this_operation_3,
            )
        }
    }
    if (!thermalUnsafe() && !batteryLow()) inhibitedPackage = null
    return descriptor
}

/** Rejects switching games while a previous session is still pending restoration. */
private fun SessionTuningEngine.validateSessionContinuity(pkg: String, existing: String?) {
    require(
        existing == null || existing == pkg || pkg == DEFAULT_PACKAGE ||
            existing == DEFAULT_PACKAGE || !pending(),
    ) {
        context.getString(R.string.session_message_restore_the_previous_session_before_switching_games_4)
    }
    require(inhibitedPackage == null || inhibitedPackage != pkg) {
        context.getString(
            R.string.session_message_the_session_stopped_due_to_temperature_or_battery_level_5,
        )
    }
}

/** Returns the denial report for VIP, root or wireless-ADB requirements, or null when allowed. */
private suspend fun SessionTuningEngine.authorizationFailure(
    number: Int,
    descriptor: OperationDescriptor,
): OperationReport? = when {
    !descriptor.requiresVip -> null
    !vip.isVipEffectiveForCurrentSession -> denialReport(number, AuthorizationDenial.VIP)
    else -> {
        require(channel != AuthorizationMode.NORMAL) {
            context.getString(R.string.session_message_select_or_authorize_shell_or_root_normal_mode_9)
        }
        require(number in READ_ONLY_NUMBERS || (!thermalUnsafe() && !batteryLow())) {
            context.getString(
                R.string.session_message_privileged_settings_are_not_applied_with_high_temperatu_10,
            )
        }
        when {
            channel == AuthorizationMode.ROOT_DIRECT && !root.isAvailable() ->
                denialReport(number, AuthorizationDenial.ROOT)
            channel != AuthorizationMode.ROOT_DIRECT && !adbBridgeConnected() ->
                denialReport(number, AuthorizationDenial.ADB)
            number in ROOT_NUMBERS -> {
                require(channel == AuthorizationMode.ROOT_DIRECT) {
                    context.getString(
                        R.string.session_message_select_direct_root_to_adjust_the_kernel_17,
                    )
                }
                null
            }
            else -> null
        }
    }
}

private enum class AuthorizationDenial { VIP, ROOT, ADB }

@Suppress("SpellCheckingInspection")
private fun SessionTuningEngine.denialReport(
    number: Int,
    kind: AuthorizationDenial,
): OperationReport = when (kind) {
    AuthorizationDenial.VIP -> OperationReport.notExecuted(
        context.getString(R.string.session_message_setting_1_s_6, number.toString()),
        context.getString(R.string.session_message_vip_validation_7),
        context.getString(
            R.string.session_message_active_vip_is_required_to_apply_privileged_settings_8,
        ),
        verificationStatus = VerificationStatus.REQUIRES_VIP,
    )
    AuthorizationDenial.ROOT -> OperationReport.notExecuted(
        context.getString(R.string.session_message_setting_1_s_11, number.toString()),
        context.getString(R.string.session_message_root_channel_12),
        context.getString(R.string.session_message_root_unavailable_13),
        verificationStatus = VerificationStatus.REQUIRES_ROOT,
    )
    AuthorizationDenial.ADB -> OperationReport.notExecuted(
        context.getString(R.string.session_message_setting_1_s_14, number.toString()),
        "ADB inalámbrico TLS",
        "El puente TLS uid=2000 no está conectado o autorizado.",
        verificationStatus = VerificationStatus.AUTHORIZATION_DENIED,
    )
}

private fun SessionTuningEngine.adbBridgeConnected(): Boolean =
    channel in setOf(AuthorizationMode.SHELL_LEGACY, AuthorizationMode.SHELL_TLS) &&
        adbPairing.pairingState.value is AdbPairingState.Connected

/** Preserves the pending/recovery semantics of the original catch block. */
private fun SessionTuningEngine.failureReport(
    number: Int,
    error: Exception,
    requiresVip: Boolean,
): OperationReport {
    if (pending()) {
        return report(
            context.getString(R.string.session_message_setting_1_s_19, number.toString()),
            TuningOutcome(
                verified = false,
                pending = true,
                detail = context.getString(
                    R.string.session_message_application_or_recovery_incomplete_1_s_the_record_is_re_20,
                    error.message,
                ),
            ),
            requiresVip,
        ).also(::publish)
    }
    return OperationReport.notExecuted(
        context.getString(R.string.session_message_setting_1_s_21, number.toString()),
        context.getString(R.string.session_message_validation_or_application_22),
        error.message ?: context.getString(R.string.session_message_the_setting_was_not_completed_23),
        verificationStatus = if ((error as? TuningCommandFailure)?.denied == true) {
            VerificationStatus.AUTHORIZATION_DENIED
        } else {
            VerificationStatus.FAILED
        },
    ).also(::publish)
}

private fun SessionTuningEngine.timeoutReport(
    number: Int,
    requiresVip: Boolean,
): OperationReport = report(
    context.getString(R.string.session_message_setting_1_s_24, number.toString()),
    TuningOutcome(
        verified = false,
        pending = pending(),
        detail = context.getString(
            R.string.session_message_application_timed_out_check_pending_recovery_before_try_25,
        ),
    ),
    requiresVip,
).also(::publish)
