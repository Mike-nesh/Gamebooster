package com.thapp.gamebooster.privileged.adb

import android.os.Build
import com.thapp.gamebooster.core.shell.AdbShellHandoffProtocol
import com.thapp.gamebooster.infrastructure.adb_wireless.AdbTls13Handshake
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout

/**
 * Self-hosted ADB -> app_process bootstrap, no Kadb, su or external adb.
 * A persistent stream verifies shell UID before launching a single process.
 */
@Singleton
class AdbShellBootstrapper @Inject constructor(
    private val nativeAdb: AdbClientEngine,
    private val tls: AdbTls13Handshake,
) {
    suspend fun launch(
        port: Int,
        installedApkPath: String,
        appUid: Int,
        generation: Long,
        oneTimeToken: String,
    ): Boolean = withContext(Dispatchers.IO) {
        require(port in 1024..65535)
        require(installedApkPath.startsWith("/data/app/") &&
            installedApkPath.endsWith("/base.apk") &&
            installedApkPath.matches(Regex("[A-Za-z0-9_./=+~@-]+")))
        require(appUid in
            AdbShellHandoffProtocol.MIN_APP_UID..AdbShellHandoffProtocol.MAX_APP_UID &&
            generation > 0L)
        require(AdbShellHandoffProtocol.acceptsToken(oneTimeToken))
        withTimeout(12_000L) {
            val session = if (Build.VERSION.SDK_INT >= 30)
                tls.connectSession(port)
            else nativeAdb.connectLegacyLoopback(port, 5_000)
            session.use { adb ->
                val identity = AdbShellV2.execute(adb, "id -u", 5_000L)
                if (identity.exitCode != 0 || identity.stdout.trim() != "2000")
                    return@use false
                val command = "CLASSPATH='$installedApkPath' " +
                    "/system/bin/app_process /system/bin " +
                    "com.thapp.gamebooster.privileged.shell.AdbShellServer " +
                    "$appUid $generation $oneTimeToken " +
                    "</dev/null >/dev/null 2>&1 &"
                AdbShellV2.execute(adb, command, 7_000L).exitCode == 0
            }
        }
    }
}
