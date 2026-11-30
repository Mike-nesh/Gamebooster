package com.thapp.gamebooster.privileged.shell

import android.app.ActivityManager
import android.content.Context
import android.hardware.display.DisplayManager
import android.os.IBinder
import java.io.File

/** Conservative shell-UID read access; no arbitrary file paths or commands. */
internal object ShellSystemAccess {
    private val packageNamePattern = Regex("[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z0-9_]+)+")
    fun validPackage(name: String?): Boolean = name != null && packageNamePattern.matches(name)

    fun firstLine(path: String, max: Int = 128): String? = try {
        File(path).inputStream().use { input ->
            val data = ByteArray(max)
            val count = input.read(data)
            if (count <= 0) null else String(data, 0, count, Charsets.UTF_8)
                .lineSequence().firstOrNull()?.trim()?.take(max)
        }
    } catch (_: Exception) { null }

    fun hardware(): Array<String> = arrayOf(
        "api=" + android.os.Build.VERSION.SDK_INT,
        "abi=" + (android.os.Build.SUPPORTED_ABIS.firstOrNull() ?: "unknown"),
        "cpuCount=" + Runtime.getRuntime().availableProcessors(),
        "memTotal=" + (firstLine("/proc/meminfo") ?: "unavailable"),
    )

    fun cpu(policy: String?): Array<String> {
        if (policy == null ||
            !policy.matches(Regex("/sys/devices/system/cpu/cpufreq/policy[0-9]{1,4}")))
            return arrayOf("error=invalid-policy")
        return (listOf("scaling_governor", "scaling_cur_freq", "scaling_min_freq",
            "scaling_max_freq", "cpuinfo_min_freq", "cpuinfo_max_freq").map {
            it + "=" + (firstLine(policy + "/" + it) ?: "unavailable")
        }).toTypedArray()
    }

    fun gpu(): Array<String> {
        val roots = listOf(
            "/sys/class/kgsl/kgsl-3d0/gpuclk",
            "/sys/class/kgsl/kgsl-3d0/max_gpuclk",
            "/sys/class/kgsl/kgsl-3d0/devfreq/cur_freq",
            "/sys/class/kgsl/kgsl-3d0/devfreq/max_freq",
            "/sys/kernel/gpu/gpu_clock",
        )
        return roots.map { it + "=" + (firstLine(it) ?: "unavailable") }.toTypedArray()
    }

    fun thermal(): Array<String> {
        val all = File("/sys/class/thermal").listFiles()?.asSequence()
            ?.filter { it.name.matches(Regex("thermal_zone[0-9]{1,3}")) }
            ?.sortedBy { it.name }?.take(32)?.toList() ?: emptyList()
        return all.mapNotNull { zone ->
            val temp = firstLine(File(zone, "temp").path, 32)
            if (temp == null) null
            else zone.name + ":" + (firstLine(File(zone, "type").path, 64) ?: "unknown") +
                "=" + temp
        }.toTypedArray()
    }

    fun battery(): Array<String> {
        val root = "/sys/class/power_supply/battery/"
        return listOf("capacity", "temp", "voltage_now", "current_now", "status", "health")
            .map { it + "=" + (firstLine(root + it) ?: "unavailable") }.toTypedArray()
    }

    fun display(displayId: Int): Array<String> {
        if (displayId !in 0..16) return arrayOf("error=invalid-display")
        val manager = systemContext()?.getSystemService(Context.DISPLAY_SERVICE)
            as? DisplayManager ?: return arrayOf("error=no-display-service")
        val d = manager.getDisplay(displayId) ?: return arrayOf("error=no-display")
        return d.supportedModes.map {
            "mode=" + it.modeId + ";width=" + it.physicalWidth +
                ";height=" + it.physicalHeight + ";hz=" + it.refreshRate
        }.toTypedArray()
    }

    fun process(packageName: String?): Array<String> {
        if (!validPackage(packageName)) return arrayOf("error=invalid-package")
        val context = systemContext() ?: return arrayOf("error=no-context")
        val manager = context.getSystemService(Context.ACTIVITY_SERVICE)
            as? ActivityManager ?: return arrayOf("error=no-activity-manager")
        return manager.runningAppProcesses.orEmpty().asSequence()
            .filter { packageName in it.pkgList.orEmpty() }.take(16).map {
                "pid=" + it.pid + ";importance=" + it.importance + ";name=" + it.processName
            }.toList().toTypedArray()
    }

    fun window(): Any? = binderInterface("window", "android.view.IWindowManager\$Stub")

    fun game(): Any? = if (android.os.Build.VERSION.SDK_INT >= 31)
        binderInterface("game", "android.app.IGameManagerService\$Stub") else null

    private fun binderInterface(name: String, stubClass: String): Any? = try {
        val binder = Class.forName("android.os.ServiceManager")
            .getMethod("getService", String::class.java)
            .invoke(null, name) as? IBinder ?: return null
        Class.forName(stubClass)
            .getMethod("asInterface", IBinder::class.java).invoke(null, binder)
    } catch (_: Throwable) { null }

    fun scales(): FloatArray? = try {
        val interfaceWindow = window() ?: return null
        val method = interfaceWindow.javaClass.getMethod(
            "getAnimationScale", Int::class.javaPrimitiveType)
        FloatArray(3) { index -> method.invoke(interfaceWindow, index) as Float }
    } catch (_: Throwable) { null }

    fun setScales(values: FloatArray): Boolean = try {
        if (values.size != 3 || values.any { !it.isFinite() || it !in 0f..10f })
            return false
        val interfaceWindow = window() ?: return false
        val method = interfaceWindow.javaClass.getMethod("setAnimationScale",
            Int::class.javaPrimitiveType, Float::class.javaPrimitiveType)
        for (i in 0..2) method.invoke(interfaceWindow, i, values[i])
        val actual = scales() ?: return false
        actual.indices.all { kotlin.math.abs(actual[it] - values[it]) <= 0.002f }
    } catch (_: Throwable) { false }

    fun gameMode(packageName: String): Int? = try {
        val interfaceGame = game() ?: return null
        interfaceGame.javaClass.getMethod("getGameMode", String::class.java)
            .invoke(interfaceGame, packageName) as? Int
    } catch (_: Throwable) { null }

    fun setGameMode(packageName: String, mode: Int): Boolean = try {
        val interfaceGame = game() ?: return false
        interfaceGame.javaClass.getMethod("setGameMode",
            String::class.java, Int::class.javaPrimitiveType)
            .invoke(interfaceGame, packageName, mode)
        gameMode(packageName) == mode
    } catch (_: Throwable) { false }

    private fun systemContext(): Context? = ShellSystemContextProvider.get()
}
