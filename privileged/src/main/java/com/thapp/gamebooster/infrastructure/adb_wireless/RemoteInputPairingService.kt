package com.thapp.gamebooster.infrastructure.adb_wireless

import com.thapp.gamebooster.privileged.adb.hasChangedAdbServerIdentity
import android.os.Build
import android.util.Log
import java.io.EOFException
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import javax.inject.Inject
import javax.inject.Singleton
import javax.net.ssl.SSLHandshakeException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

sealed interface AdbPairingState {
    data object Unpaired : AdbPairingState
    data object Pairing : AdbPairingState
    data object Connecting : AdbPairingState
    data object PairedAwaitingConnection : AdbPairingState
    data class Connected(
        val port: Int,
        val transport: AdbConnectionTransport = AdbConnectionTransport.TLS,
    ) : AdbPairingState
    data class Failure(val reason: String) : AdbPairingState
    data class AuthorizationRevoked(val reason: String) : AdbPairingState
    data class Unsupported(val reason: String) : AdbPairingState
}

enum class AdbConnectionTransport {
    LEGACY_RSA,
    TLS,
}

/** A saved credential is not evidence of a live, authenticated socket. */
internal fun stateAfterProcessRestart(savedIdentity: Boolean): AdbPairingState =
    if (savedIdentity) AdbPairingState.PairedAwaitingConnection
    else AdbPairingState.Unpaired

@Singleton
class RemoteInputPairingService @Inject constructor(
    private val handshake: AdbTls13Handshake,
    private val vault: AdbKeyStoreVault,
) {
    // A remembered pairing is NOT a verified live connection. Every process
    // restart must re-authenticate the TLS server and prove shell uid=2000.
    private val state = MutableStateFlow<AdbPairingState>(
        stateAfterProcessRestart(!vault.pairedGuid().isNullOrBlank()),
    )
    val pairingState = state.asStateFlow()

    fun hasSavedPairing(): Boolean = !vault.pairedGuid().isNullOrBlank()
    fun canAutomaticallyReconnect(): Boolean = hasSavedPairing() &&
        vault.pinnedServerFingerprint() != null
    fun lastVerifiedPort(): Int? = vault.lastVerifiedConnectionPort()

    /** Wireless debugging switched off: drop only live status, never the paired key. */
    fun markWirelessUnavailable() {
        val current = state.value
        if (current is AdbPairingState.Connected || current == AdbPairingState.Connecting) {
            state.value = stateAfterProcessRestart(hasSavedPairing())
        }
    }

    suspend fun pairExplicitly(pairingPort: Int, oneTimeCode: CharArray): Boolean {
        check(!isOperationInProgress()) { "An ADB operation is already in progress" }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            oneTimeCode.fill('\u0000')
            state.value = AdbPairingState.Unsupported(
                "ADB TLS pairing requires Android 11 or newer.",
            )
            return false
        }
        state.value = AdbPairingState.Pairing
        return try {
            if (handshake.pairWithCode(pairingPort, oneTimeCode)) {
                state.value = AdbPairingState.PairedAwaitingConnection
                true
            } else {
                state.value = AdbPairingState.Failure("Android rejected pairing")
                false
            }
        } catch (cancelled: CancellationException) {
            state.value = AdbPairingState.Unpaired
            throw cancelled
        } catch (error: Exception) {
            // Report the actual stage; a TLS/provider failure is NOT proof
            // that the user's six-digit pairing code is incorrect or expired.
            val explanation = when (error) {
                is ConnectException ->
                    "Puerto de vinculación cerrado. Abre un código nuevo y verifica el puerto."
                is SocketTimeoutException ->
                    "Android no respondió a tiempo. Mantén abierta la ventana del código."
                is SSLHandshakeException ->
                    "Falló la conexión TLS de ADB, no necesariamente el código. Genera un código nuevo."
                is EOFException ->
                    "Android cerró la vinculación. Genera un nuevo código y puerto."
                is IOException -> if (error.message?.contains("SPAKE2") == true ||
                    error.message?.contains("decrypt", ignoreCase = true) == true
                ) "No coincidió el código de vinculación o caducó."
                    else "Falló el intercambio seguro ADB (${error.javaClass.simpleName})."
                is IllegalStateException -> if (
                    error.message?.contains("rate-limited") == true
                ) "Espera dos segundos antes de volver a emparejar."
                    else "No se pudo preparar la identidad TLS segura."
                else -> "No se completó la vinculación segura de ADB " +
                    "(${error.javaClass.simpleName})."
            }
            // Never log the one-time code or TLS credentials.
            Log.w("GameBoosterAdbPairing", "Native pairing failed: " + error.javaClass.simpleName)
            state.value = AdbPairingState.Failure(explanation)
            false
        } finally {
            oneTimeCode.fill('\u0000')
        }
    }

    suspend fun connectExplicitly(connectPort: Int): Boolean {
        if (isOperationInProgress()) return false
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            state.value = AdbPairingState.Unsupported(
                "ADB TLS requires Android 11 or newer.",
            )
            return false
        }
        handshake.connectionBlocker()?.let { reason ->
            state.value = AdbPairingState.Failure(reason)
            return false
        }
        if (isOperationInProgress()) return false
        state.value = AdbPairingState.Connecting
        return try {
            val verified = handshake.verifiedShellConnection(connectPort)
            if (verified) {
                // Persist a hint only after the ADB server pin and uid=2000 proof.
                vault.rememberVerifiedConnectionPort(connectPort)
            }
            state.value = if (verified) AdbPairingState.Connected(
                connectPort, AdbConnectionTransport.TLS,
            )
                else AdbPairingState.Failure(
                    "El canal ADB respondió, pero no se confirmó el UID shell 2000.",
                )
            verified
        } catch (cancelled: CancellationException) {
            state.value = AdbPairingState.Unpaired
            throw cancelled
        } catch (error: Exception) {
            val explanation = when (error) {
                is ConnectException ->
                    "El puerto de conexión está cerrado o cambió. " +
                        "Consulta «Dirección IP y puerto» en Depuración inalámbrica."
                is SocketTimeoutException ->
                    "El servidor ADB no respondió a tiempo. Comprueba la depuración inalámbrica."
                is SSLHandshakeException -> if (error.hasChangedAdbServerIdentity()) {
                    "El certificado ADB del teléfono cambió. Por seguridad, vuelve a emparejar " +
                        "Gamebooster mediante un código nuevo en Depuración inalámbrica."
                } else {
                    "Android rechazó el enlace TLS. Comprueba que este dispositivo siga emparejado."
                }
                is SecurityException ->
                    "El certificado del servidor ADB no está autorizado o ha cambiado. " +
                        "Vuelve a emparejar antes de confiar en él."
                else ->
                    "No se pudo conectar al ADB seguro. " +
                        "Confirma el puerto y el estado de la depuración inalámbrica."
            }
            state.value = if (error is SecurityException ||
                (error is SSLHandshakeException && error.hasChangedAdbServerIdentity())
            ) {
                AdbPairingState.AuthorizationRevoked(explanation)
            } else {
                AdbPairingState.Failure(explanation)
            }
            false
        }
    }

    suspend fun connectLegacyExplicitly(connectPort: Int): Boolean {
        if (isOperationInProgress()) return false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            state.value = AdbPairingState.Unsupported(
                "ADB RSA clásico solo está disponible en Android 7–10.",
            )
            return false
        }
        require(connectPort in 1024..65535)
        state.value = AdbPairingState.Connecting
        return try {
            val verified = handshake.verifiedLegacyShellConnection(connectPort)
            state.value = if (verified) {
                AdbPairingState.Connected(connectPort, AdbConnectionTransport.LEGACY_RSA)
            } else {
                AdbPairingState.Failure(
                    "ADB clásico respondió, pero no se confirmó el UID shell 2000.",
                )
            }
            verified
        } catch (cancelled: CancellationException) {
            state.value = AdbPairingState.Unpaired
            throw cancelled
        } catch (error: Exception) {
            val reason = when (error) {
                is ConnectException -> "El puerto TCP/IP 5555 no está disponible."
                is SocketTimeoutException -> "ADB clásico no respondió a tiempo."
                is SecurityException -> "Android no autorizó la identidad RSA de Gamebooster."
                else -> "No se pudo validar la conexión ADB clásica: ${error.javaClass.simpleName}"
            }
            state.value = if (error is SecurityException) {
                AdbPairingState.AuthorizationRevoked(reason)
            } else {
                AdbPairingState.Failure(reason)
            }
            false
        }
    }

    /**
     * A transport failure invalidates only the session that failed. It does
     * not revoke Android's paired key or silently start a new pairing flow.
     */
    fun invalidateVerifiedConnection(
        expectedPort: Int,
        reason: String,
        authorizationRevoked: Boolean = false,
    ) {
        val current = state.value as? AdbPairingState.Connected ?: return
        if (current.port != expectedPort) return
        state.compareAndSet(
            current,
            if (authorizationRevoked) {
                AdbPairingState.AuthorizationRevoked(reason.take(180))
            } else {
                AdbPairingState.Failure(reason.take(180))
            },
        )
    }

    /**
     * Revalidate a previously verified socket before telling the UI it remains
     * live. A network failure removes only the live status, not Android's key.
     */
    suspend fun recheckExistingConnection(): Boolean {
        val current = state.value as? AdbPairingState.Connected ?: return false
        return try {
            val verified = if (current.transport == AdbConnectionTransport.TLS) {
                handshake.verifiedShellConnection(current.port)
            } else {
                handshake.verifiedLegacyShellConnection(current.port)
            }
            if (!verified) invalidateVerifiedConnection(
                current.port,
                "El servidor ADB dejó de confirmar UID shell 2000.",
                authorizationRevoked = true,
            )
            verified
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            val revoked = error is SecurityException ||
                (error is SSLHandshakeException && error.hasChangedAdbServerIdentity())
            invalidateVerifiedConnection(
                current.port,
                if (revoked) "La identidad ADB cambió. Vuelve a emparejar."
                else "Se perdió el canal ADB. Reintentando conexión verificada.",
                authorizationRevoked = revoked,
            )
            false
        }
    }

    fun disconnect() {
        state.value = AdbPairingState.Unpaired
    }

    private fun isOperationInProgress(): Boolean =
        state.value is AdbPairingState.Pairing || state.value is AdbPairingState.Connecting
}
