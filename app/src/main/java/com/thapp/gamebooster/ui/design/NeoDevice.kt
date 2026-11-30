package com.thapp.gamebooster.ui.design

import android.app.ActivityManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import com.thapp.gamebooster.ui.theme.BoosterCyan
import java.util.Locale
import androidx.core.net.toUri

/** Cuánto "show" visual puede permitirse el equipo sin perder fluidez. */
// Hardware capability limits are measured in MiB (not marketing GB).
private const val MEBIBYTES_PER_GIBIBYTE = 1_024.0
private const val BYTES_PER_MEBIBYTE = 1_024L * 1_024L
private const val DEFAULT_DEVICE_RAM_MB = 4_096L
private const val DEFAULT_DEVICE_CORES = 8
private const val LITE_RAM_THRESHOLD_MB = 3_000L
private const val LITE_MAX_CORES = 4
private const val ULTRA_RAM_THRESHOLD_MB = 5_000L
private const val ULTRA_MIN_CORES = 8

enum class PerformanceTier { LITE, BALANCED, ULTRA }

/** Familias de fabricante. [accent] solo se usa como toque de color, nunca para el texto. */
// OEM accent colors are visual tokens, not numeric policy values.
private const val OEM_SAMSUNG_ARGBCOLOR = 0xFF5B8DEFUL
private const val OEM_XIAOMI_ARGBCOLOR = 0xFFFF7A29UL
private const val OEM_OPPO_ARGBCOLOR = 0xFF2FD07FUL
private const val OEM_REDMAGIC_ARGBCOLOR = 0xFFFF2D4DUL
private const val OEM_ALCATEL_ARGBCOLOR = 0xFFFF4D6DUL
private const val OEM_HUAWEI_ARGBCOLOR = 0xFFFF5A5AUL
private const val OEM_VIVO_ARGBCOLOR = 0xFF4DA3FFUL
private const val OEM_MOTOROLA_ARGBCOLOR = 0xFF5C92FAUL
private const val OEM_GOOGLE_ARGBCOLOR = 0xFF82B1FFUL

enum class OemBrand(val label: String, val accent: Color, val needsBackgroundGuide: Boolean) {
    SAMSUNG("Samsung", Color(OEM_SAMSUNG_ARGBCOLOR.toInt()), true),
    XIAOMI("Xiaomi / Redmi / POCO", Color(OEM_XIAOMI_ARGBCOLOR.toInt()), true),
    OPPO("OPPO / Realme / OnePlus", Color(OEM_OPPO_ARGBCOLOR.toInt()), true),
    REDMAGIC("RedMagic", Color(OEM_REDMAGIC_ARGBCOLOR.toInt()), true),
    ALCATEL("Alcatel / TCL", Color(OEM_ALCATEL_ARGBCOLOR.toInt()), false),
    HUAWEI("Huawei / Honor", Color(OEM_HUAWEI_ARGBCOLOR.toInt()), true),
    VIVO("vivo / iQOO", Color(OEM_VIVO_ARGBCOLOR.toInt()), true),
    MOTOROLA("Motorola", Color(OEM_MOTOROLA_ARGBCOLOR.toInt()), false),
    GOOGLE("Google Pixel", Color(OEM_GOOGLE_ARGBCOLOR.toInt()), false),
    OTHER("Android", BoosterCyan, false),
}

@Immutable
data class DeviceProfile(
    val sdk: Int,
    val brand: OemBrand,
    val ramMb: Long,
    val cores: Int,
    val lowRamFlag: Boolean,
    val reduceMotion: Boolean,
    val tier: PerformanceTier,
) {
    val ramGbLabel: String get() = "%.1f".format(Locale.US, ramMb / MEBIBYTES_PER_GIBIBYTE)

    companion object {
        val Default = DeviceProfile(
            sdk = Build.VERSION.SDK_INT, brand = OemBrand.OTHER, ramMb = DEFAULT_DEVICE_RAM_MB, cores =
                DEFAULT_DEVICE_CORES,
            lowRamFlag = false, reduceMotion = false, tier = PerformanceTier.BALANCED,
        )

        fun detect(context: Context): DeviceProfile {
            val am = context.getSystemService(ActivityManager::class.java)
            val info = ActivityManager.MemoryInfo()
            runCatching { am?.getMemoryInfo(info) }
            val ramMb = (info.totalMem / BYTES_PER_MEBIBYTE).coerceAtLeast(0L)
            val cores = Runtime.getRuntime().availableProcessors().coerceAtLeast(1)
            val lowRam = runCatching { am?.isLowRamDevice == true }.getOrDefault(false)
            // Si el usuario desactivó las animaciones del sistema, respetarlo (accesibilidad y ahorro).
            val reduce = runCatching {
                Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
            }.getOrDefault(false)
            val sdk = Build.VERSION.SDK_INT
            // totalMem reporta menos que la RAM comercial (un equipo de 6 GB suele marcar ~5.4 GB).
            val tier = when {
                reduce || lowRam || ramMb < LITE_RAM_THRESHOLD_MB || cores <= LITE_MAX_CORES ||
                    sdk < Build.VERSION_CODES.O -> PerformanceTier.LITE
                ramMb >= ULTRA_RAM_THRESHOLD_MB && cores >= ULTRA_MIN_CORES &&
                    sdk >= Build.VERSION_CODES.Q -> PerformanceTier.ULTRA
                else -> PerformanceTier.BALANCED
            }
            return DeviceProfile(sdk, detectBrand(), ramMb, cores, lowRam, reduce, tier)
        }

        internal fun detectBrand(): OemBrand {
            val key = "${Build.MANUFACTURER} ${Build.BRAND}".lowercase(Locale.ROOT)
            return when {
                "redmagic" in key || "red magic" in key || "nubia" in key -> OemBrand.REDMAGIC
                "samsung" in key -> OemBrand.SAMSUNG
                "xiaomi" in key || "redmi" in key || "poco" in key -> OemBrand.XIAOMI
                "oppo" in key || "realme" in key || "oneplus" in key -> OemBrand.OPPO
                "alcatel" in key || "tcl" in key -> OemBrand.ALCATEL
                "huawei" in key || "honor" in key -> OemBrand.HUAWEI
                "vivo" in key || "iqoo" in key -> OemBrand.VIVO
                "motorola" in key || "lenovo" in key -> OemBrand.MOTOROLA
                "google" in key -> OemBrand.GOOGLE
                else -> OemBrand.OTHER
            }
        }
    }
}

val LocalDeviceProfile = staticCompositionLocalOf { DeviceProfile.Default }

@Composable
fun rememberDeviceProfile(): DeviceProfile {
    val context = LocalContext.current
    return remember(context) { DeviceProfile.detect(context) }
}

/**
 * Abre la pantalla del fabricante donde se permite que la app siga en segundo plano
 * (Xiaomi, OPPO, Samsung, Huawei y vivo cierran servicios como la VPN). Cada intento está protegido:
 * los nombres de pantalla cambian entre versiones de ROM, y si ninguno existe se cae a los ajustes
 * estándar de Android.
 */
object OemBackgroundGuide {
    private fun candidates(brand: OemBrand): List<Pair<String, String>> = when (brand) {
        OemBrand.XIAOMI -> listOf(
            "com.miui.securitycenter" to "com.miui.permcenter.autostart.AutoStartManagementActivity",
        )
        OemBrand.OPPO -> listOf(
            "com.coloros.safecenter" to "com.coloros.safecenter.permission.startup.StartupAppListActivity",
            "com.oppo.safe" to "com.oppo.safe.permission.startup.StartupAppListActivity",
        )
        OemBrand.SAMSUNG -> listOf(
            "com.samsung.android.lool" to "com.samsung.android.sm.ui.battery.BatteryActivity",
        )
        OemBrand.HUAWEI -> listOf(
            "com.huawei.systemmanager" to "com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity",
        )
        OemBrand.VIVO -> listOf(
            "com.vivo.permissionmanager" to "com.vivo.permissionmanager.activity.BgStartUpManagerActivity",
        )
        else -> emptyList()
    }

    fun open(context: Context, brand: OemBrand): Boolean {
        for ((pkg, cls) in candidates(brand)) {
            if (tryStart(context, Intent().setComponent(ComponentName(pkg, cls)))) return true
        }
        if (tryStart(context, Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))) return true
        return tryStart(
            context,
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, "package:${context.packageName}".toUri()),
        )
    }

    private fun tryStart(context: Context, intent: Intent): Boolean = try {
        context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        true
    } catch (_: Exception) {
        false
    }
}
