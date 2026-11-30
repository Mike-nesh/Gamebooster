package com.thapp.gamebooster.engines.authorization

import android.os.Build
import com.thapp.gamebooster.infrastructure.adb_wireless.AdbConnectionTransport
import com.thapp.gamebooster.infrastructure.adb_wireless.AdbPairingState
import com.thapp.gamebooster.infrastructure.adb_wireless.AdbLocalTransport
import com.thapp.gamebooster.infrastructure.adb_wireless.AdbTunnelOrchestrator
import com.thapp.gamebooster.infrastructure.adb_wireless.AdbTunnelState
import com.thapp.gamebooster.infrastructure.adb_wireless.RemoteInputPairingService
import com.thapp.gamebooster.privileged.command.SystemCommand
import javax.inject.Inject
import kotlinx.coroutines.CancellationException

sealed interface AdbShellConnectionResult {
    data class Verified(
        val port: Int,
        val transport: AdbConnectionTransport,
        val tunnelStarted: Boolean,
        val tunnelState: AdbTunnelState,
    ) : AdbShellConnectionResult

    data class Failed(val reason: String) : AdbShellConnectionResult
}

/** `id` must start with an exact shell UID; a substring such as uid=20000 is not proof. */
internal fun hasExactShellIdentity(output: String): Boolean =
    Regex("""^uid=2000(?:\([^\r\n)]*\))?(?:\s|$)""").containsMatchIn(output.trim())

class AdbShellConnectionUseCase @Inject constructor(
    private val pairing: RemoteInputPairingService,
    private val transport: AdbLocalTransport,
    private val tunnel: AdbTunnelOrchestrator,
) {
    suspend operator fun invoke(port: Int): AdbShellConnectionResult {
        require(port in 1024..65535)
        val legacy = Build.VERSION.SDK_INT < Build.VERSION_CODES.R
        val connected = if (legacy) pairing.connectLegacyExplicitly(port)
        else pairing.connectExplicitly(port)
        if (!connected) {
            val reason = when (val state = pairing.pairingState.value) {
                is AdbPairingState.Failure -> state.reason
                is AdbPairingState.AuthorizationRevoked -> state.reason
                is AdbPairingState.Unsupported -> state.reason
                else -> "Android no autorizó la conexión ADB."
            }
            return AdbShellConnectionResult.Failed(reason)
        }

        val active = pairing.pairingState.value as? AdbPairingState.Connected
            ?: return AdbShellConnectionResult.Failed(
                "La conexión ADB dejó de estar verificada.",
            )
        val identity = try {
            transport.executeReadOnly(port, SystemCommand.Identity)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (denied: SecurityException) {
            pairing.invalidateVerifiedConnection(
                port,
                "Android revocó el permiso ADB durante la verificación.",
                authorizationRevoked = true,
            )
            return AdbShellConnectionResult.Failed("Android denegó la identidad shell.")
        } catch (error: Exception) {
            pairing.invalidateVerifiedConnection(
                port,
                "Se interrumpió el canal ADB durante la verificación shell.",
                authorizationRevoked = false,
            )
            return AdbShellConnectionResult.Failed(
                "No se pudo verificar ADB: ${error.javaClass.simpleName}.",
            )
        }
        if (identity.exitCode != 0 || !hasExactShellIdentity(identity.output)) {
            pairing.invalidateVerifiedConnection(
                port,
                "El transporte ADB no confirmó UID shell 2000.",
                authorizationRevoked = true,
            )
            return AdbShellConnectionResult.Failed(
                "ADB respondió, pero no se confirmó el UID shell 2000.",
            )
        }

        val started = tunnel.connectAfterVerifiedPairing(port)
        return AdbShellConnectionResult.Verified(
            port = port,
            transport = active.transport,
            tunnelStarted = started,
            tunnelState = tunnel.state.value,
        )
    }
}
