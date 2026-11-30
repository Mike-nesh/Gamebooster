package com.thapp.gamebooster.engines.session

import com.thapp.gamebooster.R
import com.thapp.gamebooster.compat.model.AuthorizationMode
import com.thapp.gamebooster.core.command.TuningSpec
import com.thapp.gamebooster.infrastructure.adb_wireless.AdbPairingState
import com.thapp.gamebooster.privileged.command.CommandParser
import com.thapp.gamebooster.privileged.command.CommandResult
import com.thapp.gamebooster.privileged.command.ExecutionChannel
import com.thapp.gamebooster.privileged.command.RecoveryCommands
import com.thapp.gamebooster.privileged.command.SettingKey
import com.thapp.gamebooster.privileged.command.SettingValue
import com.thapp.gamebooster.privileged.command.SystemCommand

internal suspend fun SessionTuningEngine.command(text: String, rootOnly: Boolean): CommandResult =
    executeTyped(
        requireNotNull(CommandParser.parse(text)) {
            context.getString(R.string.remaining_message_unsupported_or_retired_command_1_s_48, text)
        },
        rootOnly,
    )

internal suspend fun SessionTuningEngine.executeTyped(
    command: SystemCommand, rootOnly: Boolean,
): CommandResult {
    if (command is SystemCommand.ApplyValue) compatibility.beforeWrite(command, channel)
    check(channel != AuthorizationMode.NORMAL) {
        context.getString(R.string.remaining_message_no_privileged_channel_is_selected_or_registered_49)
    }
    check(!rootOnly || channel == AuthorizationMode.ROOT_DIRECT) {
        context.getString(R.string.remaining_message_the_original_root_channel_is_required_50)
    }
    return when (channel) {
        AuthorizationMode.ROOT_DIRECT -> root.execute(command, 2500L)
        AuthorizationMode.SHELL_LEGACY, AuthorizationMode.SHELL_TLS -> {
            check(!command.isMutation && !command.requiresRoot) {
                "ADB Shell permite consultas tipadas; las modificaciones requieren un adaptador reversible verificado."
            }
            val connected = adbPairing.pairingState.value as? AdbPairingState.Connected
                ?: error("ADB Shell no está verificado.")
            val read = adb.executeReadOnly(connected.port, command, 2500L)
            CommandResult(
                command, command.description, read.exitCode, read.output, "",
                false, 0L,
                if (connected.transport == com.thapp.gamebooster.infrastructure.adb_wireless
                        .AdbConnectionTransport.LEGACY_RSA) {
                    ExecutionChannel.SHELL_LEGACY
                } else {
                    ExecutionChannel.SHELL_TLS
                },
                null,
            )
        }
        AuthorizationMode.NORMAL -> error("El canal de ejecución normal no ejecuta comandos privilegiados.")
        AuthorizationMode.UNAVAILABLE -> error("El canal de ejecución no está disponible.")
    }
}

internal fun SessionTuningEngine.createTransport(): TuningTransport = object : TuningTransport {
    override suspend fun read(key: String): String? {
        val result = executeTyped(SystemCommand.ReadValue(SettingKey.of(key)), TuningSpec.isRoot(key))
        TuningCommandFailure.check(
            context, result,
            context.getString(R.string.remaining_message_could_not_read_1_s_51, key),
        )
        if (TuningSpec.processScoreKey.matches(key) && result.stdout.trim() == TuningSpec.PROCESS_ENDED) {
            throw com.thapp.gamebooster.core.command.RecordedProcessEnded()
        }
        return TuningSpec.value(key, result.stdout)
    }

    override suspend fun write(key: String, value: String): Boolean =
        writeTyped(SystemCommand.ApplyValue(SettingValue.of(SettingKey.of(key), value)), key, value)

    override suspend fun restore(entry: TuningEntry): Boolean {
        check(store.load().contains(entry)) {
            context.getString(R.string.remaining_message_snapshot_has_not_been_recorded_52)
        }
        return writeTyped(RecoveryCommands.entry(entry), entry.key, entry.before)
    }

    private suspend fun writeTyped(command: SystemCommand, key: String, value: String): Boolean {
        val result = executeTyped(command, TuningSpec.isRoot(key))
        TuningCommandFailure.check(
            context, result,
            context.getString(R.string.remaining_message_could_not_write_1_s_53, key),
        )
        if (key.startsWith("radio:")) {
            kotlinx.coroutines.delay(1500)
            repeat(12) {
                if (read(key) == value) {
                    kotlinx.coroutines.delay(250)
                    if (read(key) == value) return true
                }
                kotlinx.coroutines.delay(250)
            }
            return false
        }
        return true
    }
}
