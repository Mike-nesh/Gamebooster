package com.thapp.gamebooster.ui.adb

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Spacer
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.thapp.gamebooster.infrastructure.adb_wireless.AdbPairingState
import com.thapp.gamebooster.infrastructure.adb_wireless.AdbNotificationPairingState
import com.thapp.gamebooster.infrastructure.adb_wireless.AdbTunnelState
import com.thapp.gamebooster.ui.design.ActionButton
import com.thapp.gamebooster.ui.design.BoosterFeed
import com.thapp.gamebooster.ui.design.BoosterPanel
import com.thapp.gamebooster.ui.design.Notice
import com.thapp.gamebooster.ui.design.ScreenHeading
import com.thapp.gamebooster.ui.design.SectionHeading
import com.thapp.gamebooster.ui.design.StatusPill
import com.thapp.gamebooster.ui.design.fullItem
import com.thapp.gamebooster.ui.theme.BoosterAmber
import com.thapp.gamebooster.ui.theme.BoosterCyan
import com.thapp.gamebooster.ui.theme.BoosterGreen
import com.thapp.gamebooster.ui.theme.TextSecondary

@Composable
@Suppress("FunctionNaming")
fun AdbWirelessRoute(
    viewModel: AdbWirelessSetupViewModel = hiltViewModel(),
) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current
    var wirelessEnabled by remember { mutableStateOf(isWirelessDebuggingEnabled(context)) }
    DisposableEffect(lifecycle, context) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                wirelessEnabled = isWirelessDebuggingEnabled(context)
                viewModel.onScreenResumed()
            }
        }
        lifecycle.lifecycle.addObserver(observer)
        onDispose { lifecycle.lifecycle.removeObserver(observer) }
    }
    val pairingState by viewModel.pairingState.collectAsStateWithLifecycle()
    val centerStatus by viewModel.centerStatus.collectAsStateWithLifecycle()
    val tunnelState by viewModel.tunnelState.collectAsStateWithLifecycle()
    val message by viewModel.message.collectAsStateWithLifecycle()
    val connectionMessage by viewModel.connectionMessage.collectAsStateWithLifecycle()
    val connecting by viewModel.connecting.collectAsStateWithLifecycle()
    var pendingLocalNetworkAction by remember { mutableStateOf<(() -> Unit)?>(null) }
    var localNetworkDenied by rememberSaveable { mutableStateOf(false) }
    val localNetworkPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        val action = pendingLocalNetworkAction
        pendingLocalNetworkAction = null
        localNetworkDenied = !granted
        if (granted) action?.invoke()
    }
    val withLocalNetworkPermission: ((() -> Unit) -> Unit) = { action ->
        if (Build.VERSION.SDK_INT < 37 || ContextCompat.checkSelfPermission(
                context, Manifest.permission.ACCESS_LOCAL_NETWORK,
            ) == PackageManager.PERMISSION_GRANTED
        ) {
            action()
        } else {
            pendingLocalNetworkAction = action
            localNetworkPermissionLauncher.launch(Manifest.permission.ACCESS_LOCAL_NETWORK)
        }
    }
    val notificationState by viewModel.notificationPairingState.collectAsStateWithLifecycle()
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted) {
            if (viewModel.startNotificationPairing("")) openDeveloperSettings(context)
        } else viewModel.notificationPermissionDenied()
    }

    BoosterFeed(singleColumn = true) {
        fullItem("adb_header") {
            ScreenHeading(
                "CONEXIÓN SEGURA",
                "ADB inalámbrico",
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    "Empareja y conecta con ADB TLS en Android 11 o superior."
                } else {
                    "Conecta ADB clásico solo después de activarlo desde un equipo autorizado."
                },
            )
        }
        fullItem("adb_status") {
            BoosterPanel(accent = BoosterCyan) {
                SectionHeading("Estado de la conexión", "Comprobación del teléfono actual")
                StatusPill(
                    when (centerStatus) {
                        ConnectionCenterStatus.DISCONNECTED -> "DESCONECTADO"
                        ConnectionCenterStatus.NEEDS_ACTIVATION -> "NECESITA ACTIVACIÓN"
                        ConnectionCenterStatus.PAIRING -> "EMPAREJANDO"
                        ConnectionCenterStatus.CONNECTING -> "CONECTANDO"
                        ConnectionCenterStatus.PAIRED_NEEDS_CONNECTION -> "EMPAREJADO · SIN ENLACE"
                        ConnectionCenterStatus.CONNECTED_VERIFIED -> "TÚNEL SHELL VERIFICADO"
                        ConnectionCenterStatus.ADB_VERIFIED_TUNNEL_INACTIVE -> "ADB VALIDADO · TÚNEL INACTIVO"
                        ConnectionCenterStatus.PERMISSION_REVOKED -> "PERMISO REVOCADO"
                        ConnectionCenterStatus.ERROR -> "ERROR"
                        ConnectionCenterStatus.NOT_COMPATIBLE -> "NO COMPATIBLE"
                    },
                    when (centerStatus) {
                        ConnectionCenterStatus.CONNECTED_VERIFIED -> BoosterGreen
                        ConnectionCenterStatus.NEEDS_ACTIVATION,
                        ConnectionCenterStatus.PERMISSION_REVOKED,
                        ConnectionCenterStatus.ERROR,
                        ConnectionCenterStatus.NOT_COMPATIBLE
                        -> BoosterAmber
                        else -> BoosterCyan
                    },
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    StatusPill(
                        when {
                            Build.VERSION.SDK_INT < Build.VERSION_CODES.R ->
                                "Activación TCP/IP externa requerida"
                            wirelessEnabled -> "Depuración inalámbrica activada"
                            else -> "Depuración inalámbrica desactivada"
                        },
                        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) BoosterAmber
                        else if (wirelessEnabled) BoosterGreen else BoosterAmber,
                    )
                }
                val currentPairing = pairingState
                StatusPill(
                    when (currentPairing) {
                        is AdbPairingState.Connected -> when (currentPairing.transport) {
                            com.thapp.gamebooster.infrastructure.adb_wireless.AdbConnectionTransport.LEGACY_RSA ->
                                "ADB RSA validado · puerto ${currentPairing.port} (sesión cerrada)"
                            com.thapp.gamebooster.infrastructure.adb_wireless.AdbConnectionTransport.TLS ->
                                "ADB TLS validado · puerto ${currentPairing.port} (sesión cerrada)"
                        }
                        AdbPairingState.Pairing -> "Emparejando"
                        AdbPairingState.Connecting -> "Conectando y verificando shell"
                        AdbPairingState.PairedAwaitingConnection ->
                            "Identidad guardada · conexión por verificar"
                        is AdbPairingState.AuthorizationRevoked -> "Autorización revocada"
                        else -> "Sin conexión Shell verificada"
                    },
                    if (tunnelState is AdbTunnelState.Ready ||
                        tunnelState is AdbTunnelState.VipGrace) BoosterGreen else BoosterAmber,
                )
                StatusPill(
                    when (val tunnel = tunnelState) {
                        AdbTunnelState.Inactive -> "Servidor shell detenido"
                        AdbTunnelState.VipRequired -> "VIP necesario para el túnel"
                        AdbTunnelState.PairingRequired -> "Falta verificar el transporte ADB"
                        is AdbTunnelState.Starting -> "Iniciando Binder shell · puerto ${tunnel.port}"
                        is AdbTunnelState.Ready -> "Binder UID 2000 listo · ${tunnel.capabilities.size} capacidades"
                        is AdbTunnelState.VipGrace -> "VIP en gracia · partida activa"
                        is AdbTunnelState.Recovering -> "Recuperando el túnel · intento ${tunnel.attempt}"
                        is AdbTunnelState.RestorationPending -> "Restauración pendiente"
                        is AdbTunnelState.Failed -> "Error de túnel · ${tunnel.reason}"
                    },
                    if (tunnelState is AdbTunnelState.Ready ||
                        tunnelState is AdbTunnelState.VipGrace) BoosterGreen else BoosterAmber,
                )
                if (tunnelState is AdbTunnelState.Ready ||
                    tunnelState is AdbTunnelState.VipGrace ||
                    tunnelState is AdbTunnelState.RestorationPending) {
                    ActionButton(
                        "DETENER TÚNEL Y RESTAURAR",
                        viewModel::disconnectTunnel,
                        secondary = true,
                    )
                }
                Notice(message, if (tunnelState is AdbTunnelState.Ready ||
                    tunnelState is AdbTunnelState.VipGrace) BoosterGreen else BoosterCyan)
                if (localNetworkDenied) {
                    Notice("Autoriza el acceso a la red local para utilizar ADB en Android 17.", BoosterAmber)
                }
            }
        }
        fullItem("adb_enable") {
            BoosterPanel {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    SectionHeading(
                        "01  Activar en Android",
                        "En Opciones de desarrollador, activa Depuración inalámbrica y selecciona Vincular " +
                            "dispositivo con código.",
                    )
                    ActionButton("ABRIR OPCIONES DE DESARROLLADOR", {
                        openDeveloperSettings(context)
                    })
                } else {
                    SectionHeading(
                        "01  Activar desde un equipo autorizado (Android 7–10)",
                        "Conecta el teléfono por USB a un equipo con ADB autorizado, acepta la clave RSA en " +
                            "Android y ejecuta estos comandos desde ese equipo:",
                    )
                    Text(
                        "adb devices\nadb tcpip 5555",
                        color = TextSecondary,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Text(
                        "La app no activa ADB TCP/IP. Tras confirmar que adb devices muestra este teléfono " +
                            "como autorizado, desconecta el USB y pulsa Conectar. El puerto predeterminado es 5555.",
                        color = TextSecondary,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                Text(
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                        "Android debe mostrar un puerto de emparejamiento y un código de seis dígitos. " +
                            "Gamebooster no puede generar ese código ni activar este ajuste sin intervención del sistema."
                    } else {
                        "Usa solo un equipo y una red de confianza. ADB clásico no cifra el transporte como TLS."
                    },
                    color = TextSecondary,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) fullItem("adb_notification") {
            BoosterPanel(accent = BoosterCyan) {
                SectionHeading(
                    "02  Emparejar desde notificación",
                    "Deja abierta la pantalla con el código de Android, baja las " +
                        "notificaciones y responde con los seis dígitos.",
                )
                ActionButton(
                    label = "EMPAREJAR DESDE NOTIFICACIÓN",
                    onClick = {
                        withLocalNetworkPermission {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                            ContextCompat.checkSelfPermission(
                                context, Manifest.permission.POST_NOTIFICATIONS,
                            ) != PackageManager.PERMISSION_GRANTED
                        ) {
                            permissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                        } else if (viewModel.startNotificationPairing("")) {
                            openDeveloperSettings(context)
                        }
                        }
                    },
                )
                StatusPill(
                    when (val state = notificationState) {
                        AdbNotificationPairingState.Inactive -> "Notificación inactiva"
                        AdbNotificationPairingState.Searching -> "Buscando el puerto de emparejamiento"
                        is AdbNotificationPairingState.Ready -> "Notificación lista · puerto ${state.port}"
                        AdbNotificationPairingState.Pairing -> "Emparejando desde la notificación"
                        AdbNotificationPairingState.Successful -> "Código aceptado por Android"
                        is AdbNotificationPairingState.Failed -> state.message
                    },
                    if (notificationState is AdbNotificationPairingState.Successful) BoosterGreen else BoosterCyan,
                )
                if (notificationState is AdbNotificationPairingState.Searching ||
                    notificationState is AdbNotificationPairingState.Ready ||
                    notificationState is AdbNotificationPairingState.Pairing
                ) {
                    ActionButton(
                        "CANCELAR NOTIFICACIÓN", viewModel::stopNotificationPairing, secondary = true,
                    )
                }
                ActionButton(
                    "AUTORIZAR NOTIFICACIONES EN ANDROID",
                    onClick = {
                        runCatching {
                            context.startActivity(
                                Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                                    .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName),
                            )
                        }
                    },
                    secondary = true,
                )
                Text(
                    "Único método de vinculación: mantén abierto en Android el diálogo " +
                        "«Vincular dispositivo con código» y responde desde la notificación. " +
                        "Si no aparece «INTRODUCIR CÓDIGO», genera un código nuevo y vuelve a intentarlo.",
                    color = TextSecondary,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) fullItem("adb_auto_connect") {
            BoosterPanel {
                SectionHeading(
                    "03  Conexión automática",
                    "Después de vincular desde la notificación, Gamebooster detecta el puerto " +
                        "de conexión de este teléfono, valida TLS y comprueba el usuario shell.",
                )
                ActionButton(
                    label = if (connecting) "VERIFICANDO CONEXIÓN…" else "REINTENTAR CONEXIÓN",
                    onClick = { withLocalNetworkPermission { viewModel.connect("") } },
                    enabled = !connecting,
                    secondary = true,
                )
                Notice(
                    connectionMessage,
                    if (pairingState is AdbPairingState.Connected) BoosterGreen else BoosterCyan,
                )
                Text(
                    "Este botón no vuelve a emparejar: solo recupera una identidad ADB " +
                        "que Android ya autorizó. Si la vinculación falló, genera otro código " +
                        "desde los ajustes y usa la notificación.",
                    color = TextSecondary,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
        fullItem("daemon_native") { MasterDaemonPanel() }
        fullItem("adb_root") {
            BoosterPanel(accent = BoosterGreen) {
                SectionHeading(
                    "¿Usas Magisk ROOT?",
                    "Para funciones ROOT no necesitas emparejar ADB inalámbrico. En Inicio abre Opciones " +
                        "avanzadas y selecciona ROOT.",
                )
                Text(
                    "ADB inalámbrico solo puede conectarse cuando Android lo permite. El USB conectado a tu " +
                        "PC tampoco sustituye el emparejamiento local en el teléfono.",
                    color = TextSecondary,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
    }
}

private fun isWirelessDebuggingEnabled(context: Context): Boolean =
    runCatching { Settings.Global.getInt(context.contentResolver, "adb_wifi_enabled", 0) == 1 }
        .getOrDefault(false)

private fun openDeveloperSettings(context: Context) {
    val opened = runCatching {
        context.startActivity(Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS))
    }.isSuccess
    if (!opened) runCatching {
        context.startActivity(Intent(Settings.ACTION_SETTINGS))
    }
}
