package com.thapp.gamebooster.privileged.adb

import com.thapp.gamebooster.R
import com.thapp.gamebooster.infrastructure.adb_wireless.AdbPairingState
import com.thapp.gamebooster.infrastructure.adb_wireless.RemoteInputPairingService

import android.content.Context
import android.provider.Settings
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

data class AdbAvailability(
    val adbEnabled: Boolean,
    val wirelessDebuggingEnabled: Boolean,
    val adbPort: Int?,
    val reason: String,
    val directTlsVerified: Boolean = false,
    val directConnectPort: Int? = null,
)

@Singleton
class AdbEngine @Inject constructor(
    @ApplicationContext private val context: Context,
    private val directPairing: RemoteInputPairingService,
) {

    fun detect(): AdbAvailability {
        val resolver = context.contentResolver

        val adbEnabled = runCatching {
            Settings.Global.getInt(resolver, KEY_ADB_ENABLED, 0) == 1
        }.getOrDefault(false)

        val wirelessDebugging = runCatching {
            Settings.Global.getInt(resolver, KEY_ADB_WIFI_ENABLED, 0) == 1
        }.getOrDefault(false)

        val port = runCatching {
            Settings.Global.getInt(resolver, KEY_ADB_PORT, -1)
                .takeIf { value -> value in 1..65535 }
        }.getOrNull()

        val direct = directPairing.pairingState.value as? AdbPairingState.Connected
        return AdbAvailability(
            adbEnabled = adbEnabled,
            wirelessDebuggingEnabled = wirelessDebugging,
            adbPort = port,
            reason = buildReason(adbEnabled, wirelessDebugging, port),
            directTlsVerified = direct != null,
            directConnectPort = direct?.port,
        )
    }

    private fun buildReason(
        adbEnabled: Boolean,
        wireless: Boolean,
        port: Int?,
    ): String = buildString {
        if (adbEnabled) append(context.getString(R.string.device_message_adb_debugging_enabled_0)) else {
            append(context.getString(R.string.device_message_adb_debugging_disabled_1))
        }
        if (wireless) {
            append(context.getString(R.string.device_message_wireless_debugging_active_2))
            if (port != null) append(context.getString(R.string.device_message_port_1_s_3, (port).toString()))
            append(context.getString(R.string.device_message__4))
        } else {
            append(context.getString(R.string.device_message_wireless_debugging_not_detected_5))
        }
        append("Gamebooster puede emparejar ADB directamente con TLS desde Ajustes avanzados. ")
    }

    private companion object {
        const val KEY_ADB_ENABLED = "adb_enabled"
        const val KEY_ADB_WIFI_ENABLED = "adb_wifi_enabled"
        const val KEY_ADB_PORT = "service_adb_tcp_port"
    }
}
