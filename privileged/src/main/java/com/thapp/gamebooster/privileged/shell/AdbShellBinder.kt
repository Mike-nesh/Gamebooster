package com.thapp.gamebooster.privileged.shell

import android.os.Binder
import android.os.Process
import android.system.Os
import com.thapp.gamebooster.privileged.adb.IAdbPrivilegedService
import java.io.File
import java.io.FileOutputStream
import java.util.Properties
import java.util.concurrent.atomic.AtomicLong

/**
 * Minimal trusted Binder running in an external shell(2000) process.
 * All mutating methods either journal + verify + rollback or reject.
 */
internal class AdbShellBinder(
    private val allowedAppUid: Int,
    private val generation: Long,
) : IAdbPrivilegedService.Stub() {
    private val directory = File("/data/local/tmp/gamebooster_adb_" + allowedAppUid)
    private val journal = File(directory, "shell_rollback_v1.properties")
    private val nextId = AtomicLong(System.currentTimeMillis().coerceAtLeast(1))
    private var activeSession: Long = -1
    private var activeGame: String? = null
    private var lastError: String = "none"

    init {
        require(Process.myUid() == 2000 && allowedAppUid in 10000..199999)
        check(directory.isDirectory || directory.mkdirs())
        Os.chmod(directory.absolutePath, 448) // shell-only directory, 0700
        if (journal.exists() && !restoreJournal()) {
            System.err.println("GB_SHELL_SERVER: pending journal cannot be restored")
        }
    }

    private fun authorize() {
        val caller = Binder.getCallingUid()
        if (caller != allowedAppUid && caller != 2000)
            throw SecurityException("Gamebooster Binder UID denied")
    }

    override fun getProtocolVersion(): Int { authorize(); return 1 }
    override fun getServerUid(): Int { authorize(); return Process.myUid() }
    override fun getSessionGeneration(): Long { authorize(); return generation }
    override fun ping(expectedGeneration: Long): Boolean {
        authorize()
        return expectedGeneration == generation && Process.myUid() == 2000
    }

    override fun getCapabilities(): Array<String> {
        authorize()
        val list = mutableListOf("shell-binder-v1", "read-cpu", "read-gpu",
            "read-battery", "read-thermal", "read-display", "read-process")
        if (ShellSystemAccess.scales() != null) list += "animation-scales-rollback"
        if (ShellSystemAccess.game() != null) list += "read-game-mode"
        if (ShellSystemAccess.gameMode("com.android.settings") != null)
            list += "game-mode-rollback"
        return list.toTypedArray()
    }

    override fun isSupported(capability: String?): Boolean {
        authorize()
        return capability != null && capability in getCapabilities()
    }

    override fun readHardwareSnapshot(): Array<String> {
        authorize(); return ShellSystemAccess.hardware()
    }
    override fun readCpuPolicy(policyPath: String?): Array<String> {
        authorize(); return ShellSystemAccess.cpu(policyPath)
    }
    override fun readGpuFrequencies(): Array<String> {
        authorize(); return ShellSystemAccess.gpu()
    }
    override fun readThermalSnapshot(): Array<String> {
        authorize(); return ShellSystemAccess.thermal()
    }
    override fun readBatterySnapshot(): Array<String> {
        authorize(); return ShellSystemAccess.battery()
    }
    override fun readDisplayModes(displayId: Int): Array<String> {
        authorize()
        return runCatching { ShellSystemAccess.display(displayId) }
            .getOrDefault(arrayOf("error=display-unavailable"))
    }
    override fun readProcessState(packageName: String?): Array<String> {
        authorize()
        return runCatching { ShellSystemAccess.process(packageName) }
            .getOrDefault(arrayOf("error=process-unavailable"))
    }

    /** No stable, reversible per-OEM Android Shell API: refuse rather than fake. */
    override fun setGameFpsOverride(packageName: String?, fps: Float): Boolean {
        authorize(); return false
    }
    override fun setFixedPerformanceMode(enabled: Boolean): Boolean {
        authorize(); return false
    }
    override fun setPreferredDisplayMode(displayId: Int, modeId: Int): Boolean {
        authorize(); return false
    }
    override fun trimBackgroundProcesses(pressureLevel: Int): Boolean {
        authorize(); return false
    }

    @Synchronized
    override fun beginOptimizationSession(
        packageName: String?, expectedGeneration: Long,
    ): Long {
        authorize()
        if (expectedGeneration != generation || !ShellSystemAccess.validPackage(packageName) ||
            activeSession > 0 || journal.exists() || packageName == null) return -1
        val scales = ShellSystemAccess.scales() ?: return -1
        val sessionId = nextId.incrementAndGet()
        val properties = Properties().apply {
            setProperty("version", "1")
            setProperty("generation", generation.toString())
            setProperty("session", sessionId.toString())
            setProperty("game", packageName)
            for (i in 0..2) setProperty("animation" + i, scales[i].toString())
        }
        if (!persist(properties)) return -1
        activeSession = sessionId
        activeGame = packageName
        return sessionId
    }

    @Synchronized
    override fun setAnimationScales(window: Float, transition: Float, animator: Float): Boolean {
        authorize()
        if (activeSession <= 0 || !journal.exists()) return false
        val requested = floatArrayOf(window, transition, animator)
        if (requested.any { !it.isFinite() || it !in 0f..1f }) return false
        if (ShellSystemAccess.setScales(requested)) return true
        lastError = "animation-write-or-readback-failed"
        restoreJournal()
        return false
    }

    @Synchronized
    override fun setGamePerformanceMode(packageName: String?, mode: Int): Boolean {
        authorize()
        if (activeSession <= 0 || packageName != activeGame || packageName == null ||
            mode !in 1..4 || android.os.Build.VERSION.SDK_INT < 31) return false
        val current = ShellSystemAccess.gameMode(packageName) ?: return false
        val props = load() ?: return false
        if (!props.containsKey("gameModeBefore")) {
            props.setProperty("gameModeBefore", current.toString())
            if (!persist(props)) return false
        }
        if (ShellSystemAccess.setGameMode(packageName, mode)) return true
        lastError = "game-mode-write-or-readback-failed"
        restoreJournal()
        return false
    }

    @Synchronized
    override fun rollbackSession(sessionId: Long): Boolean {
        authorize()
        return sessionId > 0 && sessionId == activeSession && restoreJournal()
    }

    @Synchronized
    override fun rollbackAll(): Boolean { authorize(); return restoreJournal() }

    @Synchronized
    override fun getRollbackStatus(): Array<String> {
        authorize()
        return arrayOf("pending=" + journal.exists(), "session=" + activeSession,
            "generation=" + generation, "lastError=" + lastError)
    }

    @Synchronized
    override fun closeSession(sessionId: Long) {
        authorize()
        if (sessionId == activeSession) restoreJournal()
    }

    @Synchronized
    override fun shutdownServer(expectedGeneration: Long): Boolean {
        authorize()
        if (expectedGeneration != generation || !restoreJournal()) return false
        // Reply successfully before releasing the external shell process.
        Thread({
            try { Thread.sleep(120) } catch (_: InterruptedException) { }
            kotlin.system.exitProcess(0)
        }, "gb-shell-clean-shutdown").start()
        return true
    }

    private fun load(): Properties? = try {
        if (!journal.isFile) null
        else Properties().apply { journal.inputStream().use { load(it) } }
    } catch (_: Exception) { null }

    private fun persist(p: Properties): Boolean = try {
        val staging = File(directory, "shell_rollback_v1.pending")
        FileOutputStream(staging).use {
            p.store(it, "Gamebooster reversible shell settings")
            it.fd.sync()
        }
        Os.chmod(staging.absolutePath, 384) // 0600
        Os.rename(staging.absolutePath, journal.absolutePath)
        true
    } catch (error: Exception) {
        lastError = "journal-write-" + error.javaClass.simpleName
        false
    }

    @Synchronized
    private fun restoreJournal(): Boolean {
        if (!journal.exists()) {
            activeSession = -1
            activeGame = null
            return true
        }
        val props = load() ?: return false
        if (props.getProperty("version") != "1") return false
        return try {
            val values = FloatArray(3) { index ->
                props.getProperty("animation" + index).toFloat().also {
                    require(it.isFinite() && it in 0f..10f)
                }
            }
            if (!ShellSystemAccess.setScales(values)) return false
            val oldMode = props.getProperty("gameModeBefore")?.toIntOrNull()
            if (oldMode != null) {
                val game = props.getProperty("game") ?: return false
                if (!ShellSystemAccess.setGameMode(game, oldMode)) return false
            }
            if (!journal.delete()) return false
            activeSession = -1
            activeGame = null
            lastError = "none"
            true
        } catch (error: Exception) {
            lastError = "rollback-" + error.javaClass.simpleName
            false
        }
    }
}
