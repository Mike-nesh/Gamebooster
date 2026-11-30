package com.thapp.gamebooster.infrastructure.adb_wireless

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.RemoteInput
import androidx.core.content.ContextCompat
import com.thapp.gamebooster.MainActivity
import com.thapp.gamebooster.infrastructure.adb_wireless.AdbPairingNotificationService.Companion.ACTION_PAIR
import com.thapp.gamebooster.infrastructure.adb_wireless.AdbPairingNotificationService.Companion.ACTION_START
import com.thapp.gamebooster.infrastructure.adb_wireless.AdbPairingNotificationService.Companion.ACTION_STOP
import com.thapp.gamebooster.infrastructure.adb_wireless.AdbPairingNotificationService.Companion.EXTRA_PORT
import com.thapp.gamebooster.infrastructure.adb_wireless.AdbPairingNotificationService.Companion.EXTRA_PORT_HINT
import com.thapp.gamebooster.infrastructure.adb_wireless.AdbPairingNotificationService.Companion.REMOTE_INPUT_CODE
import com.thapp.gamebooster.infrastructure.adb_wireless.AdbPairingNotificationService.Companion.NOTIFICATION_ID
import com.thapp.gamebooster.infrastructure.adb_wireless.AdbPairingNotificationService.Companion.CHANNEL_ID
import com.thapp.gamebooster.infrastructure.adb_wireless.AdbDiscoveredService
import com.thapp.gamebooster.infrastructure.adb_wireless.AdbMdnsDiscoveryManager
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch

sealed interface AdbNotificationPairingState {
    data object Inactive : AdbNotificationPairingState
    data object Searching : AdbNotificationPairingState
    data class Ready(val port: Int) : AdbNotificationPairingState
    data object Pairing : AdbNotificationPairingState
    data object Successful : AdbNotificationPairingState
    data class Failed(val message: String) : AdbNotificationPairingState
}

@Singleton
class AdbPairingNotificationController @Inject constructor(
    @ApplicationContext private val context: Context,
    private val discovery: AdbMdnsDiscoveryManager,
) {
    private val notifications = context.getSystemService(NotificationManager::class.java)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val mutableState = MutableStateFlow<AdbNotificationPairingState>(
        AdbNotificationPairingState.Inactive,
    )
    val pairingState = mutableState.asStateFlow()
    private var discoveryJob: Job? = null
    private var hintedPort: Int? = null

    fun notificationsAllowed(): Boolean {
        val granted = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
                PackageManager.PERMISSION_GRANTED
        return granted && NotificationManagerCompat.from(context).areNotificationsEnabled()
    }

    fun requestNotificationPairing(portHint: Int?): Boolean {
        if (portHint != null && portHint !in 1024..65535) return false
        if (!notificationsAllowed()) return false
        return runCatching {
            val intent = Intent(context, AdbPairingNotificationService::class.java)
                .setAction(ACTION_START)
                .putExtra(EXTRA_PORT_HINT, portHint ?: -1)
            ContextCompat.startForegroundService(context, intent)
            true
        }.getOrDefault(false)
    }

    fun stopNotificationPairing() {
        val intent = Intent(context, AdbPairingNotificationService::class.java)
            .setAction(ACTION_STOP)
        if (runCatching { context.startService(intent) }.isFailure) stop()
    }

    fun beginForeground(portHint: Int?) {
        ensureChannel()
        discoveryJob?.cancel()
        hintedPort = portHint?.takeIf { it in 1024..65535 }
        mutableState.value = hintedPort?.let { AdbNotificationPairingState.Ready(it) }
            ?: AdbNotificationPairingState.Searching
        val started = discovery.start()
        if (!started && hintedPort == null) {
            mutableState.value = AdbNotificationPairingState.Failed(
                "No se detectó el servicio ADB. Mantén abierto en Android el diálogo de vinculación " +
                    "con código y reinicia el emparejamiento desde Gamebooster.",
            )
        }
        discoveryJob = scope.launch {
            discovery.services.collect { services ->
                val current = mutableState.value
                val canRefresh = current is AdbNotificationPairingState.Searching ||
                    (hintedPort == null && current is AdbNotificationPairingState.Ready)
                if (canRefresh) {
                    val port = services.firstOrNull(AdbDiscoveredService::pairing)?.port
                    if (port != null && port in 1024..65535 &&
                        (current !is AdbNotificationPairingState.Ready ||
                            current.port != port)
                    ) {
                        // The OS can issue a NEW ephemeral pairing port every
                        // time its pairing-code dialog is reopened.
                        mutableState.value = AdbNotificationPairingState.Ready(port)
                        publish()
                    }
                }
            }
        }
        publish()
    }

    fun currentPort(): Int? =
        (mutableState.value as? AdbNotificationPairingState.Ready)?.port

    fun beginPairing() {
        mutableState.value = AdbNotificationPairingState.Pairing
        publish()
    }

    fun completePairing(success: Boolean, failureMessage: String? = null) {
        discoveryJob?.cancel()
        discoveryJob = null
        discovery.stop()
        mutableState.value = if (success) AdbNotificationPairingState.Successful
            else AdbNotificationPairingState.Failed(
                failureMessage ?: "No se completó el emparejamiento. Comprueba el código y el puerto.",
            )
        publish()
    }

    fun stop() {
        discoveryJob?.cancel()
        discoveryJob = null
        discovery.stop()
        hintedPort = null
        mutableState.value = AdbNotificationPairingState.Inactive
        notifications?.cancel(NOTIFICATION_ID)
    }

    fun foregroundNotification(): Notification {
        ensureChannel()
        return makeNotification()
    }

    private fun publish() {
        if (!notificationsAllowed()) return
        runCatching { notifications?.notify(NOTIFICATION_ID, makeNotification()) }
    }

    private fun ensureChannel() {
        // Android 7 (our minSdk 24) has no NotificationChannel API.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val channel = NotificationChannel(
            CHANNEL_ID,
            "Emparejamiento ADB inalámbrico",
            NotificationManager.IMPORTANCE_HIGH,
        )
        channel.description = "Permite introducir el código de Android sin salir de Ajustes."
        notifications?.createNotificationChannel(channel)
    }

    private fun makeNotification(): Notification {
        val state = mutableState.value
        val intent = Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        val contentIntent = PendingIntent.getActivity(
            context, 0, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val builder = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_lock_lock)
            .setContentTitle(
                when (state) {
                    AdbNotificationPairingState.Searching -> "Gamebooster · Buscando código ADB"
                    is AdbNotificationPairingState.Ready -> "Gamebooster · Introduce el código ADB"
                    AdbNotificationPairingState.Pairing -> "Gamebooster · Emparejando"
                    AdbNotificationPairingState.Successful -> "Gamebooster · Emparejamiento correcto"
                    is AdbNotificationPairingState.Failed -> "Gamebooster · Emparejamiento pendiente"
                    AdbNotificationPairingState.Inactive -> "Gamebooster · ADB inalámbrico"
                },
            )
            .setContentText(
                when (state) {
                    AdbNotificationPairingState.Searching ->
                        "En Ajustes, abre Vincular dispositivo con código. Detectaremos el puerto."
                    is AdbNotificationPairingState.Ready ->
                        "Puerto ${state.port}. Desliza y responde con los seis dígitos que muestra Android."
                    AdbNotificationPairingState.Pairing -> "Verificando el código de un solo uso..."
                    AdbNotificationPairingState.Successful -> "Ya puedes volver a Gamebooster."
                    is AdbNotificationPairingState.Failed -> state.message
                    AdbNotificationPairingState.Inactive -> "Abre Gamebooster para iniciar."
                },
            )
            .setContentIntent(contentIntent)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setVisibility(NotificationCompat.VISIBILITY_SECRET)
            .setOnlyAlertOnce(true)
            .setAutoCancel(false)
            .setOngoing(state is AdbNotificationPairingState.Searching ||
                state is AdbNotificationPairingState.Ready ||
                state is AdbNotificationPairingState.Pairing)

        if (state is AdbNotificationPairingState.Ready) {
            val replyIntent = Intent(context, AdbPairingNotificationService::class.java)
                .setAction(ACTION_PAIR)
                .putExtra(EXTRA_PORT, state.port)
            val replyFlags = PendingIntent.FLAG_UPDATE_CURRENT or
                (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S)
                    PendingIntent.FLAG_MUTABLE else 0)
            val replyPendingIntent =
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
                    PendingIntent.getForegroundService(
                        context, state.port, replyIntent, replyFlags,
                    )
                else PendingIntent.getService(
                    context, state.port, replyIntent, replyFlags,
                )
            val remoteInput = RemoteInput.Builder(REMOTE_INPUT_CODE)
                .setLabel("Código ADB de 6 dígitos")
                .build()
            builder.addAction(
                NotificationCompat.Action.Builder(
                    android.R.drawable.ic_menu_edit,
                    "INTRODUCIR CÓDIGO",
                    replyPendingIntent,
                ).addRemoteInput(remoteInput).build(),
            )
        }

        if (state is AdbNotificationPairingState.Searching ||
            state is AdbNotificationPairingState.Ready
        ) {
            val cancelIntent = Intent(context, AdbPairingNotificationService::class.java)
                .setAction(ACTION_STOP)
            val cancel = PendingIntent.getService(
                context, 0, cancelIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            builder.addAction(
                NotificationCompat.Action.Builder(
                    android.R.drawable.ic_menu_close_clear_cancel,
                    "CANCELAR",
                    cancel,
                ).build(),
            )
        }
        return builder.build()
    }
}
