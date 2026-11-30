package com.thapp.gamebooster.privileged

import android.content.Context
import android.os.SystemClock
import com.thapp.gamebooster.R
import com.thapp.gamebooster.compat.model.AuthorizationMode
import com.thapp.gamebooster.core.dispatchers.DispatcherProvider
import com.thapp.gamebooster.core.shell.ShellOutput
import com.thapp.gamebooster.core.shell.ShellRunner
import com.thapp.gamebooster.infrastructure.adb_wireless.AdbLocalTransport
import com.thapp.gamebooster.infrastructure.adb_wireless.AdbPairingState
import com.thapp.gamebooster.infrastructure.adb_wireless.RemoteInputPairingService
import com.thapp.gamebooster.infrastructure.root.RootCatalogWhitelist
import com.thapp.gamebooster.privileged.security.GameIntegrityGuard
import com.thapp.gamebooster.privileged.security.GameIntegrityVerdict
import com.thapp.gamebooster.privileged.command.SystemCommand
import com.thapp.gamebooster.privileged.command.CommandParser
import com.thapp.gamebooster.privileged.command.RecoveryCommands
import com.thapp.gamebooster.privileged.command.CommandResult
import com.thapp.gamebooster.privileged.command.ExecutionChannel
import com.thapp.gamebooster.privileged.root.RootEngine
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withContext

@Singleton
class PrivilegedExecutor @Inject constructor(
    @ApplicationContext private val context: Context,
    private val authorizationStateProvider: AuthorizationStateProvider,
    private val gameIntegrityGuard: GameIntegrityGuard,
    private val adbTransport: AdbLocalTransport,
    private val adbPairing: RemoteInputPairingService,
    private val rootEngine: RootEngine,
    private val dispatcherProvider: DispatcherProvider,
    private val snapshotStore: com.thapp.gamebooster.session.snapshot.SnapshotStore,
    private val emergencyJournal: com.thapp.gamebooster.session.EmergencyBootRollback,
    private val compatibility: com.thapp.gamebooster.compat.engine.OperationCompatibilityGate,
) : ShellRunner {

    suspend fun execute(
        commandId: SystemCommand,
        timeoutMillis: Long = DEFAULT_TIMEOUT_MILLIS,
    ): CommandResult = withContext(dispatcherProvider.io) {
        val rendered = commandId.description
        val integrityDecision = gameIntegrityGuard.evaluate(rendered)
        if (integrityDecision.verdict == GameIntegrityVerdict.BLOCKED) {
            return@withContext noChannel(
                commandId, rendered, integrityDecision.reason(context),
            )
        }
        if (authorizationStateProvider.preferredChannel() ==
            AuthorizationChannelPolicy.PreferredChannel.ROOT &&
            rootEngine.cachedVerifiedAuthorization() == null
        ) {
            val rootEvidence = rootEngine.verifyAuthorization()
            authorizationStateProvider.recordExplicitRootVerification(
                rootEvidence.available && rootEvidence.uid == 0,
            )
        }
        val authState = authorizationStateProvider.refresh()
        if (commandId is SystemCommand.ApplyValue) {
            try {
                compatibility.beforeWrite(commandId, authState.mode)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                return@withContext noChannel(commandId, rendered, error.message.orEmpty())
            }
        }
        if (commandId.requiresRoot) {
            return@withContext if (authState.mode == AuthorizationMode.ROOT_DIRECT &&
                authState.isRootAvailable
            ) rootEngine.execute(commandId, timeoutMillis) else noChannel(
                commandId, rendered,
                context.getString(R.string.detection_message_select_direct_root_access_to_apply_this_setting_1),
            )
        }

        when {
            authState.mode == AuthorizationMode.ROOT_DIRECT && authState.isRootAvailable ->
                rootWithReadOnlyFallback(commandId, timeoutMillis)

            authState.mode in setOf(AuthorizationMode.SHELL_LEGACY, AuthorizationMode.SHELL_TLS) &&
                authState.isShellAvailable ->
                wirelessReadOnly(commandId, timeoutMillis)

            else -> noChannel(
                commandId, rendered,
                "El canal elegido no está disponible. Verifica ADB Shell o selecciona ROOT.",
            )
        }
    }

    /**
     * Fail down to ADB only after a transport-level ROOT failure, only for
     * typed read-only commands, and only when the user chose AUTO.
     * Never replay any mutation or root-only operation on another channel.
     */
    private suspend fun rootWithReadOnlyFallback(
        command: SystemCommand,
        timeoutMillis: Long,
    ): CommandResult {
        val rootResult = rootEngine.execute(command, timeoutMillis)
        if (rootResult.isSuccess ||
            (rootResult.failureReason == null && !rootResult.timedOut) ||
            command.isMutation ||
            command.requiresRoot ||
            !RootCatalogWhitelist.canRead(command) ||
            authorizationStateProvider.preferredChannel() !=
                AuthorizationChannelPolicy.PreferredChannel.AUTO ||
            adbPairing.pairingState.value !is AdbPairingState.Connected
        ) return rootResult

        val fallback = wirelessReadOnly(command, timeoutMillis)
        return if (fallback.isSuccess) fallback else rootResult
    }

    private suspend fun wirelessReadOnly(
        command: SystemCommand,
        timeoutMillis: Long,
    ): CommandResult {
        val start = SystemClock.elapsedRealtime()
        val connection = adbPairing.pairingState.value as? AdbPairingState.Connected
            ?: return noChannel(command, command.description, "ADB TLS no está conectado.")
        return try {
            val result = adbTransport.executeReadOnly(
                connection.port, command, timeoutMillis.coerceIn(250L, 10000L),
            )
            CommandResult(
                command, command.description, result.exitCode, result.output, "",
                false, SystemClock.elapsedRealtime() - start,
                if (connection.transport ==
                    com.thapp.gamebooster.infrastructure.adb_wireless.AdbConnectionTransport.LEGACY_RSA
                ) ExecutionChannel.SHELL_LEGACY else ExecutionChannel.SHELL_TLS,
                null,
            )
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            // A stale/closed connection must not remain advertised as ready.
            adbPairing.invalidateVerifiedConnection(
                connection.port,
                "Conexión ADB Shell interrumpida.",
                authorizationRevoked = error is SecurityException,
            )
            noChannel(
                command, command.description,
                "ADB inalámbrico no disponible: ${error.javaClass.simpleName}",
            )
        }
    }

    private fun noChannel(
        commandId: SystemCommand,
        renderedCommand: String,
        reason: String,
    ): CommandResult = CommandResult(
        commandId, renderedCommand, -1, "", "", false, 0L,
        ExecutionChannel.NONE, reason,
    )

    override suspend fun run(command: String, timeoutMillis: Long): ShellOutput {
        val typed = CommandParser.parse(command)
            ?: return ShellOutput(
                -1, "",
                context.getString(R.string.detection_message_this_command_is_outside_the_allowed_catalog_6),
                false,
            )
        return output(execute(typed, timeoutMillis))
    }

    override suspend fun restore(command: String, timeoutMillis: Long): ShellOutput {
        val recorded = snapshotStore.load()?.rollbackCommands.orEmpty().contains(command) ||
            emergencyJournal.readAllPending().any { it.restoreCommand == command }
        if (!recorded) return ShellOutput(
            -1, "",
            context.getString(R.string.detection_message_there_is_no_snapshot_for_this_recovery_8),
            false,
        )
        val typed = RecoveryCommands.legacy(command) ?: return ShellOutput(
            -1, "", context.getString(R.string.detection_message_invalid_recovery_command_10), false,
        )
        return output(execute(typed, timeoutMillis))
    }

    private fun output(result: CommandResult) = ShellOutput(
        result.exitCode, result.stdout,
        result.stderr.ifBlank { result.failureReason.orEmpty() }, result.timedOut,
    )

    private companion object {
        const val DEFAULT_TIMEOUT_MILLIS = 5000L
    }
}
