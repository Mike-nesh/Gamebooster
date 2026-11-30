package com.thapp.gamebooster.ui.adb

import android.os.Build
import android.content.Context
import android.Manifest
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat
import android.provider.Settings
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.thapp.gamebooster.infrastructure.adb_wireless.AdbPairingNotificationController
import com.thapp.gamebooster.infrastructure.adb_wireless.AdbPairingState
import com.thapp.gamebooster.infrastructure.adb_wireless.AdbTunnelOrchestrator
import com.thapp.gamebooster.infrastructure.adb_wireless.AdbTunnelState
import com.thapp.gamebooster.infrastructure.adb_wireless.MdnsAdbDiscovery
import com.thapp.gamebooster.infrastructure.adb_wireless.RemoteInputPairingService
import com.thapp.gamebooster.engines.authorization.AdbShellConnectionResult
import com.thapp.gamebooster.engines.authorization.AdbShellConnectionUseCase
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

private const val API_LOCAL_NETWORK_PERMISSION = 37
private const val ADB_RECONNECT_CHECK_MS = 18_000L
private const val ADB_DISCOVERY_WAIT_MS = 6_000L

private fun wirelessDebuggingEnabled(context: Context): Boolean =
    Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && runCatching {
        Settings.Global.getInt(context.contentResolver, "adb_wifi_enabled", 0) == 1
    }.getOrDefault(false)

private fun canAutoUseLocalNetwork(context: Context): Boolean =
    Build.VERSION.SDK_INT < API_LOCAL_NETWORK_PERMISSION || ContextCompat.checkSelfPermission(
        context, Manifest.permission.ACCESS_LOCAL_NETWORK,
    ) == PackageManager.PERMISSION_GRANTED

private fun shouldAutoReconnect(
    permissionGranted: Boolean,
    service: RemoteInputPairingService,
    connecting: Boolean,
    pairing: Boolean,
): Boolean {
    if (!permissionGranted || !service.canAutomaticallyReconnect()) return false
    if (connecting || pairing) return false
    val state = service.pairingState.value
    if (state is AdbPairingState.Connected) return false
    return state !is AdbPairingState.AuthorizationRevoked
}

/**
 * Only mDNS from THIS device's interfaces is eligible for automatic ADB.
 * A remembered port is merely a hint; a fresh TLS and uid=2000 proof is still required.
 */
private suspend fun discoverOwnConnectionPort(
    discovery: MdnsAdbDiscovery,
    pairing: RemoteInputPairingService,
): Int? {
    val addresses = localDeviceIpAddresses()
    val cached = selectOwnAdbConnectPort(discovery.services.value, addresses)
    if (cached != null) return cached
    val found = if (discovery.start()) withTimeoutOrNull(ADB_DISCOVERY_WAIT_MS) {
        discovery.services.first { services ->
            selectOwnAdbConnectPort(services, addresses) != null
        }
    } else null
    return found?.let { selectOwnAdbConnectPort(it, addresses) }
        ?: pairing.lastVerifiedPort()
}

enum class ConnectionCenterStatus {
    DISCONNECTED,
    NEEDS_ACTIVATION,
    PAIRING,
    CONNECTING,
    PAIRED_NEEDS_CONNECTION,
    CONNECTED_VERIFIED,
    ADB_VERIFIED_TUNNEL_INACTIVE,
    PERMISSION_REVOKED,
    ERROR,
    NOT_COMPATIBLE,
}

/** TLS/RSA shell probes close their socket after verification; only the live Binder is a tunnel. */
internal fun connectionCenterStatus(
    pairing: AdbPairingState,
    tunnel: AdbTunnelState,
    attempted: Boolean,
): ConnectionCenterStatus = when {
    pairing is AdbPairingState.Unsupported -> ConnectionCenterStatus.NOT_COMPATIBLE
    pairing is AdbPairingState.AuthorizationRevoked -> ConnectionCenterStatus.PERMISSION_REVOKED
    pairing == AdbPairingState.Pairing -> ConnectionCenterStatus.PAIRING
    pairing == AdbPairingState.Connecting -> ConnectionCenterStatus.CONNECTING
    pairing is AdbPairingState.Failure || tunnel is AdbTunnelState.Failed ||
        tunnel is AdbTunnelState.RestorationPending -> ConnectionCenterStatus.ERROR
    tunnel is AdbTunnelState.Ready || tunnel is AdbTunnelState.VipGrace ->
        ConnectionCenterStatus.CONNECTED_VERIFIED
    pairing is AdbPairingState.Connected -> ConnectionCenterStatus.ADB_VERIFIED_TUNNEL_INACTIVE
    pairing == AdbPairingState.PairedAwaitingConnection ->
        ConnectionCenterStatus.PAIRED_NEEDS_CONNECTION
    attempted -> ConnectionCenterStatus.DISCONNECTED
    else -> ConnectionCenterStatus.NEEDS_ACTIVATION
}

@HiltViewModel
class AdbWirelessSetupViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val pairing: RemoteInputPairingService,
    private val discovery: MdnsAdbDiscovery,
    private val connectionUseCase: AdbShellConnectionUseCase,
    private val notificationController: AdbPairingNotificationController,
    private val tunnel: AdbTunnelOrchestrator,
) : ViewModel() {
    private val status = MutableStateFlow(
        if (pairing.hasSavedPairing())
            "Emparejamiento guardado. Buscando una conexión ADB segura..."
        else "Usa la notificación de Gamebooster para introducir el código que muestra Android.",
    )
    val message = status.asStateFlow()
    private val connectionStatus = MutableStateFlow(
        "La conexión se buscará automáticamente tras vincular desde la notificación.",
    )
    val connectionMessage = connectionStatus.asStateFlow()
    private val connectingState = MutableStateFlow(false)
    val connecting = connectingState.asStateFlow()
    private val pairingInProgress = MutableStateFlow(false)
    private val connectionAttempted = MutableStateFlow(false)
    val centerStatus = combine(
        pairing.pairingState,
        tunnel.state,
        connectionAttempted,
    ) { pairingState, tunnelState, attempted ->
        connectionCenterStatus(pairingState, tunnelState, attempted)
    }.stateIn(
        viewModelScope,
        SharingStarted.Eagerly,
        ConnectionCenterStatus.NEEDS_ACTIVATION,
    )
    val endpoints = discovery.services
    val pairingState = pairing.pairingState
    val notificationPairingState = notificationController.pairingState
    val tunnelState = tunnel.state

    init {
        // A pairing key survives process recreation. Live status never does:
        // re-discover this phone and authenticate TLS + UID shell again.
        viewModelScope.launch {
            while (isActive) {
                if (!wirelessDebuggingEnabled(context)) {
                    pairing.markWirelessUnavailable()
                } else if (pairing.pairingState.value is AdbPairingState.Connected &&
                    !connectingState.value && !pairingInProgress.value
                ) {
                    pairing.recheckExistingConnection()
                } else if (shouldAutoReconnect(
                        canAutoUseLocalNetwork(context), pairing,
                        connectingState.value, pairingInProgress.value,
                    )
                ) {
                    connect("")
                }
                delay(ADB_RECONNECT_CHECK_MS)
            }
        }
        viewModelScope.launch {
            notificationController.pairingState.collect { result ->
                if (result is com.thapp.gamebooster.infrastructure.adb_wireless
                        .AdbNotificationPairingState.Successful && wirelessDebuggingEnabled(context) &&
                    !connectingState.value
                ) {
                    // Pairing via notification is complete; connect to the DIFFERENT
                    // ADB TLS service port without asking for the code again.
                    connect("")
                }
            }
        }
    }

    /** Called when the user returns from Android's Developer options. */
    fun onScreenResumed() {
        if (!wirelessDebuggingEnabled(context)) {
            pairing.markWirelessUnavailable()
            return
        }
        if (pairing.pairingState.value is AdbPairingState.Connected) {
            viewModelScope.launch {
                if (!pairing.recheckExistingConnection() && shouldAutoReconnect(
                        canAutoUseLocalNetwork(context), pairing,
                        connectingState.value, pairingInProgress.value,
                    )
                ) connect("")
            }
        } else if (shouldAutoReconnect(
                canAutoUseLocalNetwork(context), pairing,
                connectingState.value, pairingInProgress.value,
            )
        ) {
            connect("")
        }
    }

    fun startNotificationPairing(portText: String): Boolean {
        val cleaned = portText.trim()
        val hint = cleaned.toIntOrNull()
        if (cleaned.isNotEmpty() && (hint == null || hint !in 1024..65535)) {
            status.value = "El puerto debe estar entre 1024 y 65535, o vacío para buscarlo automáticamente."
            return false
        }
        val started = notificationController.requestNotificationPairing(hint)
        status.value = if (started) {
            "Notificación preparada. En Ajustes, selecciona Vincular dispositivo con código y " +
                "responde desde la notificación."
        } else {
            "Las notificaciones están bloqueadas. Autorízalas para Gamebooster en los ajustes de Android."
        }
        return started
    }

    fun stopNotificationPairing() {
        notificationController.stopNotificationPairing()
        status.value = "Notificación de emparejamiento cancelada."
    }

    fun notificationPermissionDenied() {
        status.value = "Gamebooster necesita el permiso de notificaciones para recibir el código " +
            "sin cerrar el diálogo de Android. Activa ese permiso en Ajustes."
    }


    fun discover() {
        status.value = if (discovery.start()) "Buscando servicios ADB inalámbricos..." else
            "mDNS no está disponible. Puedes introducir los puertos manualmente."
    }

    fun pair(portText: String, sixDigitCode: CharArray) {
        val port = portText.toIntOrNull()
        if (port == null || port !in 1024..65535 || sixDigitCode.size != 6 ||
            sixDigitCode.any { !it.isDigit() }
        ) {
            sixDigitCode.fill('\u0000')
            status.value = "Introduce un puerto válido y el código de seis dígitos mostrado en Android."
            return
        }
        if (pairingInProgress.value) {
            sixDigitCode.fill('\u0000')
            status.value = "Ya hay un emparejamiento en curso."
            return
        }
        viewModelScope.launch {
            pairingInProgress.value = true
            var completed = false
            try {
                completed = pairing.pairExplicitly(port, sixDigitCode)
                status.value = if (completed)
                    "Emparejado correctamente. Buscando el puerto de conexión ADB..."
                else (pairing.pairingState.value as? AdbPairingState.Failure)?.reason
                    ?: "No se completó el emparejamiento seguro."
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                status.value = "No se pudo emparejar. Revisa el puerto y el código."
            } finally {
                pairingInProgress.value = false
                sixDigitCode.fill('\u0000')
            }
            if (completed) connect("")
        }
    }

    private fun showConnectionStatus(text: String) {
        connectionStatus.value = text
        status.value = text
    }

    fun connect(portText: String) {
        val entered = portText.trim()
        val manualPort = if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R && entered.isEmpty()) {
            5555
        } else {
            entered.toIntOrNull()
        }
        if (entered.isNotEmpty() && (manualPort == null || manualPort !in 1024..65535)) {
            showConnectionStatus(
                "Puerto de conexión inválido. Introduce un número entre 1024 y 65535.",
            )
            return
        }
        if (connectingState.value) return
        // Lock the UI state synchronously: lifecycle and pairing-success callbacks
        // may request the same connection before either coroutine is dispatched.
        connectingState.value = true
        connectionAttempted.value = true
        viewModelScope.launch {
            try {
                var port = manualPort
                if (port == null) {
                    showConnectionStatus(
                        "Buscando el puerto de conexión de ESTE teléfono por mDNS…",
                    )
                    port = discoverOwnConnectionPort(discovery, pairing)
                    if (port == null) {
                        showConnectionStatus(
                            "No se detectó el puerto de conexión ADB de este teléfono. " +
                                "Comprueba que Depuración inalámbrica siga activa y pulsa Reintentar.",
                        )
                        return@launch
                    }
                }
                val legacy = Build.VERSION.SDK_INT < Build.VERSION_CODES.R
                showConnectionStatus(
                    if (legacy) "Puerto $port. Verificando ADB RSA y UID shell…"
                    else "Puerto $port encontrado. Verificando ADB TLS y UID shell…",
                )
                when (val result = connectionUseCase(port)) {
                    is AdbShellConnectionResult.Failed ->
                        showConnectionStatus(result.reason)
                    is AdbShellConnectionResult.Verified -> {
                        val transportName = if (
                            result.transport == com.thapp.gamebooster.infrastructure.adb_wireless
                                .AdbConnectionTransport.LEGACY_RSA
                        ) "ADB RSA" else "ADB TLS"
                        showConnectionStatus("UID shell 2000 verificado. Preparando servidor…")
                        showConnectionStatus(
                            when {
                                result.tunnelStarted ->
                                    "$transportName verificado y servidor Binder shell " +
                                        "(UID 2000) conectado."
                                result.tunnelState is AdbTunnelState.VipRequired ->
                                    "$transportName verificado. Activa VIP para iniciar el servidor privilegiado."
                                else ->
                                    "$transportName verificado; el servidor no inició. " +
                                        "Revisa el estado del túnel arriba."
                            },
                        )
                    }
                }
            } catch (cancelled: CancellationException) {
                showConnectionStatus("La verificación de ADB fue cancelada.")
                throw cancelled
            } catch (error: Exception) {
                showConnectionStatus(
                    "No se pudo verificar ADB: " + when (error) {
                        is java.net.ConnectException ->
                            "puerto de conexión cerrado. Revisa el puerto actual en Android."
                        is java.net.SocketTimeoutException ->
                            "el servidor no respondió. Revisa Depuración inalámbrica."
                        is javax.net.ssl.SSLHandshakeException ->
                            "falló la autenticación TLS. Comprueba el emparejamiento."
                        is SecurityException ->
                            "Android rechazó la identidad del servidor o la autorización."
                        else -> "se interrumpió el canal seguro. Comprueba el estado ADB."
                    },
                )
            } finally {
                connectingState.value = false
            }
        }
    }

    fun disconnectTunnel() {
        connectionAttempted.value = true
        viewModelScope.launch {
            val restored = tunnel.disconnect()
            status.value = if (restored)
                "Túnel detenido. Servidor shell cerrado y ajustes restaurados."
            else "Desconexión incompleta: se conservará el journal para restauración."
        }
    }

    override fun onCleared() {
        discovery.stop()
        notificationController.stop()
        pairingInProgress.value = false
    }
}
