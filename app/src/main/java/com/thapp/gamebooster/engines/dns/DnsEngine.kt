package com.thapp.gamebooster.engines.dns
import com.thapp.gamebooster.R

import android.content.Context
import android.provider.Settings
import com.thapp.gamebooster.core.shell.ShellRunner
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class DnsEngine @Inject constructor(
    @ApplicationContext private val context: Context,
) {

    fun readState(): PrivateDnsState {
        val resolver = context.contentResolver

        val readings = try {
            Settings.Global.getString(resolver, KEY_PRIVATE_DNS_MODE) to
                Settings.Global.getString(resolver, KEY_PRIVATE_DNS_SPECIFIER)
        } catch (_: Exception) {
            return PrivateDnsState(PrivateDnsMode.UNKNOWN, null, null, null, null,
                false, context.getString(R.string
                    .actions_message_could_not_read_the_complete_private_dns_state_settings_33))
        }
        val (rawMode, rawSpecifier) = readings

        if (rawMode == null && rawSpecifier == null) {
            return PrivateDnsState(
                mode = PrivateDnsMode.UNKNOWN,
                specifier = null,
                isValidated = null,
                rawModeValue = null,
                rawSpecifierValue = null,
                readable = false,
                reason = context.getString(R.string.actions_message_could_not_read_settings_global_1_s_34,
                    KEY_PRIVATE_DNS_MODE),
            )
        }

        val mode = PrivateDnsMode.fromRaw(rawMode)

        return PrivateDnsState(
            mode = mode,
            specifier = rawSpecifier?.takeIf { value -> value.isNotBlank() },
            isValidated = null,
            rawModeValue = rawMode,
            rawSpecifierValue = rawSpecifier,
            readable = true,
            reason = context.getString(R.string.actions_message_read_from_settings_global_35),
        )
    }

    fun plan(
        targetMode: PrivateDnsMode,
        targetSpecifier: String?,
    ): PrivateDnsApplyResult {
        val previous = readState()

        if (!previous.readable || previous.mode == PrivateDnsMode.UNKNOWN) {
            return PrivateDnsApplyResult.ShellUnavailable(previous.reason)
        }

        if (targetMode == PrivateDnsMode.UNKNOWN) {
            return PrivateDnsApplyResult.Rejected(context.getString(R.string
                .actions_message_the_unknown_mode_is_not_a_valid_target_36))
        }

        val trimmedSpecifier = PrivateDnsTarget.specifier(targetMode, targetSpecifier)

        if (targetMode == PrivateDnsMode.HOSTNAME) {
            if (trimmedSpecifier.isNullOrBlank() || !PrivateDnsTarget.isValidHostname(trimmedSpecifier)) {
                return PrivateDnsApplyResult.Rejected(
                    context.getString(R.string
                        .actions_message_enter_a_fully_qualified_domain_name_for_private_dns_suc_37),
                )
            }
        }

        val applyCommands = buildList {
            when (targetMode) {
                PrivateDnsMode.HOSTNAME -> {
                    add("settings put global $KEY_PRIVATE_DNS_SPECIFIER $trimmedSpecifier")
                }

                PrivateDnsMode.OFF,
                PrivateDnsMode.OPPORTUNISTIC -> {
                    add("settings delete global $KEY_PRIVATE_DNS_SPECIFIER")
                }
            }
            add("settings put global $KEY_PRIVATE_DNS_MODE ${targetMode.rawValue}")
        }

        val restoreCommands = buildList {
            val specifier = previous.rawSpecifierValue
            if (specifier.isNullOrBlank()) {
                add("settings delete global $KEY_PRIVATE_DNS_SPECIFIER")
            } else {
                require(PrivateDnsTarget.isValidHostname(specifier)) { context.getString(R.string
                    .actions_message_the_previous_hostname_cannot_be_safely_restored_42) }
                add("settings put global $KEY_PRIVATE_DNS_SPECIFIER $specifier")
            }
            add("settings put global $KEY_PRIVATE_DNS_MODE ${previous.mode.rawValue}")
        }

        return PrivateDnsApplyResult.Applied(
            plan = PrivateDnsPlan(
                previous = previous,
                targetMode = targetMode,
                targetSpecifier = trimmedSpecifier,
                applyCommands = applyCommands,
                restoreCommands = restoreCommands,
            ),
            verified = previous,
        )
    }

    suspend fun apply(
        runner: ShellRunner?,
        plan: PrivateDnsPlan,
    ): PrivateDnsApplyResult {
        if (runner == null) {
            return PrivateDnsApplyResult.ShellUnavailable(
                context.getString(R.string.actions_message_root_is_required_to_modify_settings_global_45),
            )
        }

        for (command in plan.applyCommands) {
            val output = runner.run(command, COMMAND_TIMEOUT_MILLIS)
            if (!output.isSuccess) {
                return PrivateDnsApplyResult.CommandFailed(plan, output)
            }
        }

        val observed = readState()
        val matches = PrivateDnsTarget.matches(observed, plan.targetMode, plan.targetSpecifier)

        return if (matches) {
            PrivateDnsApplyResult.Applied(plan, observed)
        } else {
            PrivateDnsApplyResult.VerificationFailed(plan, observed)
        }
    }

    suspend fun restore(
        runner: ShellRunner?,
        plan: PrivateDnsPlan,
    ): PrivateDnsApplyResult {
        if (runner == null) {
            return PrivateDnsApplyResult.ShellUnavailable(
                context.getString(R.string.actions_message_root_is_required_to_restore_settings_global_46),
            )
        }

        for (command in plan.restoreCommands) {
            val output = runner.run(command, COMMAND_TIMEOUT_MILLIS)
            if (!output.isSuccess) {
                return PrivateDnsApplyResult.CommandFailed(plan, output)
            }
        }

        val observed = readState()
        val restored = observed.readable &&
                observed.mode == plan.previous.mode &&
                (
                        observed.specifier?.takeIf { it.isNotBlank() } ==
                                plan.previous.rawSpecifierValue?.takeIf { it.isNotBlank() }
                        )

        return if (restored) {
            PrivateDnsApplyResult.Applied(plan, observed)
        } else {
            PrivateDnsApplyResult.VerificationFailed(plan, observed)
        }
    }

    suspend fun restoreState(runner: ShellRunner?, mode: PrivateDnsMode, specifier: String?): Boolean {
        if (runner == null || mode == PrivateDnsMode.UNKNOWN) return false
        val host = specifier?.takeIf { it.isNotBlank() }
        if (host != null && !PrivateDnsTarget.isValidHostname(host)) return false
        if (mode == PrivateDnsMode.HOSTNAME && host == null) return false
        val commands = listOf(
            if (host == null) "settings delete global $KEY_PRIVATE_DNS_SPECIFIER"
            else "settings put global $KEY_PRIVATE_DNS_SPECIFIER $host",
            "settings put global $KEY_PRIVATE_DNS_MODE ${mode.rawValue}",
        )
        for (command in commands) if (!runner.run(command, COMMAND_TIMEOUT_MILLIS).isSuccess) return false
        val observed = readState()
        return observed.readable && observed.mode == mode && observed.specifier?.takeIf { it.isNotBlank() } == host
    }

    private companion object {
        const val KEY_PRIVATE_DNS_MODE = "private_dns_mode"
        const val KEY_PRIVATE_DNS_SPECIFIER = "private_dns_specifier"
        const val COMMAND_TIMEOUT_MILLIS = 3000L

    }
}
