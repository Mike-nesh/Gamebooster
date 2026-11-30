package com.thapp.gamebooster.privileged.shell

import android.os.IBinder
import android.os.Looper
import android.os.Process

/**
 * External uid=2000 app_process, started only after an authorized ADB handshake.
 * Uses ActivityManager's external-content-provider acquisition, the same
 * transport available to Android shell commands. Unlike Context.contentResolver,
 * this does not assume our app_process is a registered ActivityThread client.
 */
object AdbShellServer {
    @JvmStatic
    fun main(args: Array<String>) {
        if (Process.myUid() != Process.SHELL_UID) {
            System.err.println("GB_SHELL_SERVER: uid rejected")
            return
        }
        val launch = ShellServerLaunchArguments.parse(args) ?: run {
            System.err.println("GB_SHELL_SERVER: arguments rejected")
            return
        }
        try {
            if (Looper.myLooper() == null) Looper.prepareMainLooper()
            // A standalone app_process has no ActivityThread by default.
            // Initialize it for optional context-backed read-only telemetry.
            runCatching {
                val clazz = Class.forName("android.app.ActivityThread")
                val current = clazz.getDeclaredMethod("currentActivityThread").invoke(null)
                if (current == null) {
                    clazz.getDeclaredMethod("systemMain").apply {
                        isAccessible = true
                    }.invoke(null)
                }
            }.onFailure {
                System.err.println("GB_SHELL_SERVER: system context unavailable:" +
                    it.javaClass.simpleName)
            }
            val service = AdbShellBinder(launch.appUid, launch.generation)
            System.err.println("GB_SHELL_STAGE=1_binder_created")
            val clientLease = ExternalShellBinderHandoff.register(
                launch.token,
                service.asBinder(),
                launch.generation,
            )
            if (clientLease == null) {
                System.err.println("GB_SHELL_SERVER: provider handoff rejected")
                return
            }
            val appProcessDied = IBinder.DeathRecipient {
                Thread({
                    repeat(5) {
                        if (runCatching { service.rollbackAll() }.getOrDefault(false)) {
                            System.err.println("GB_SHELL_SERVER: app died, journal restored")
                            kotlin.system.exitProcess(0)
                        }
                        try { Thread.sleep(1_000) } catch (_: InterruptedException) { }
                    }
                    System.err.println("GB_SHELL_SERVER: app died, journal retained")
                    kotlin.system.exitProcess(2)
                }, "gb-shell-app-death-rollback").start()
            }
            clientLease.linkToDeath(appProcessDied, 0)
            if (!clientLease.isBinderAlive) {
                appProcessDied.binderDied()
                return
            }
            System.err.println("GB_SHELL_SERVER: binder ready")
            Looper.loop()
        } catch (error: Throwable) {
            val details = generateSequence(error) { it.cause }.take(5)
                .joinToString(" -> ") {
                    it.javaClass.simpleName + ":" + (it.message ?: "unknown").take(180)
                }
            System.err.println("GB_SHELL_SERVER: " + details)
            System.err.println("GB_SHELL_TRACE=" + error.stackTrace.take(6)
                .joinToString("; ") { it.toString() })
        }
    }

}
