package com.thapp.gamebooster.privileged.root

import android.os.SystemClock
import android.os.Build
import com.thapp.gamebooster.privileged.command.CommandResult
import com.thapp.gamebooster.privileged.command.ExecutionChannel
import com.thapp.gamebooster.privileged.command.SystemCommand
import com.topjohnwu.superuser.Shell
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.runInterruptible

/** libsu Shell is restricted to short, fixed read-only identity diagnostics. */
@Singleton
class RootLibsuShell @Inject constructor() {
    fun supports(command: SystemCommand): Boolean =
        command == SystemCommand.Identity ||
            command == SystemCommand.SelinuxStatus ||
            command == SystemCommand.RootVersion

    suspend fun execute(command: SystemCommand, timeoutMillis: Long): CommandResult {
        require(timeoutMillis in 1..30_000)
        val argv = when (command) {
            SystemCommand.Identity -> listOf("id", "-u")
            SystemCommand.SelinuxStatus -> listOf("getenforce")
            SystemCommand.RootVersion -> {
                val path = RootIdentity.findSu()
                    ?: return failure(command, "No authorized su provider was found.")
                listOf(path, "-v")
            }
            else -> return failure(command, "This operation is not permitted through the libsu Shell adapter.")
        }
        val started = SystemClock.elapsedRealtime()
        if (RootIdentity.findSu() == "/debug_ramdisk/su") {
            return executePinnedSu(command, argv, timeoutMillis, started)
        }
        val future = try {
            Shell.cmd(argv.joinToString(" ") { quote(it) }).enqueue()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            return failure(command, error.message.orEmpty().ifBlank { error.javaClass.simpleName }.take(MAX_FAILURE_CHARS),
                SystemClock.elapsedRealtime() - started)
        }
        return try {
            val result = runInterruptible(Dispatchers.IO) {
                future.get(timeoutMillis, TimeUnit.MILLISECONDS)
            }
            val stdout = result.getOut().joinToString("\n").take(MAX_OUTPUT_CHARS)
            val stderr = result.getErr().joinToString("\n").take(MAX_OUTPUT_CHARS)
            CommandResult(
                command,
                command.description,
                result.getCode(),
                stdout,
                stderr,
                timedOut = false,
                durationMillis = SystemClock.elapsedRealtime() - started,
                executedWith = ExecutionChannel.ROOT,
                failureReason = if (result.isSuccess()) null else
                    stderr.ifBlank { "Root shell command failed." }.take(MAX_FAILURE_CHARS),
            )
        } catch (cancelled: CancellationException) {
            future.cancel(true)
            throw cancelled
        } catch (_: TimeoutException) {
            future.cancel(true)
            CommandResult(
                command, command.description, -1, "", "Root shell command timed out.",
                true, SystemClock.elapsedRealtime() - started, ExecutionChannel.ROOT,
                "Root shell command timed out.",
            )
        } catch (error: Exception) {
            future.cancel(true)
            failure(command, error.message.orEmpty().ifBlank {
                error.javaClass.simpleName
            }.take(MAX_FAILURE_CHARS), SystemClock.elapsedRealtime() - started)
        }
    }

    /**
     * Android 15 Magisk v30 keeps su outside PATH. Only the fixed read-only
     * diagnostics that this adapter already accepts may use this provider.
     * The child process is bounded and never inherits caller-supplied shell text.
     */
    private suspend fun executePinnedSu(
        command: SystemCommand,
        argv: List<String>,
        timeoutMillis: Long,
        started: Long,
    ): CommandResult = withContext(Dispatchers.IO) {
        val line = argv.joinToString(" ") { quote(it) }
        // The typed libsu RootService uses the global shell builder.
        // Bind it to the exact Magisk provider already authorized by Android.
        val rootShell = try {
            val cached = Shell.getCachedShell()
            cached?.takeIf { it.isRoot } ?: run {
                // This may only run before the initial main shell is created.
                // Reconfiguring a cached libsu shell throws an exception.
                if (cached == null) {
                    try {
                        Shell.setDefaultBuilder(
                            Shell.Builder.create().setCommands("/debug_ramdisk/su")
                        )
                    } catch (error: IllegalStateException) {
                        // A previously-created main shell already has its
                        // builder. Explicitly build the verified root shell
                        // below instead of resetting global libsu state.
                        if (!error.message.orEmpty().contains("already created", true)) {
                            throw error
                        }
                    }
                }
                Shell.Builder.create().build("/debug_ramdisk/su")
            }
        } catch (error: Exception) {
            return@withContext failure(command,
                error.message.orEmpty().ifBlank { "Magisk shell initialization failed." },
                SystemClock.elapsedRealtime() - started)
        }
        if (!rootShell.isRoot) {
            return@withContext failure(command,
                "The selected Magisk provider did not supply a root shell.",
                SystemClock.elapsedRealtime() - started)
        }
        val process = try {
            ProcessBuilder("/debug_ramdisk/su", "-c", line).start()
        } catch (error: Exception) {
            return@withContext failure(command, error.message.orEmpty().take(MAX_FAILURE_CHARS),
                SystemClock.elapsedRealtime() - started)
        }
        try {
            val finished = runInterruptible {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    process.waitFor(timeoutMillis, TimeUnit.MILLISECONDS)
                } else {
                    waitLegacy(process, timeoutMillis)
                }
            }
            if (!finished) {
                terminateLegacy(process)
                return@withContext CommandResult(
                    command, command.description, -1, "", "Root identity timed out.",
                    true, SystemClock.elapsedRealtime() - started, ExecutionChannel.ROOT,
                    "Root identity timed out.",
                )
            }
            val stdout = process.inputStream.bufferedReader().use {
                it.readText().take(MAX_OUTPUT_CHARS)
            }
            val stderr = process.errorStream.bufferedReader().use {
                it.readText().take(MAX_OUTPUT_CHARS)
            }
            val code = process.exitValue()
            CommandResult(
                command, command.description, code, stdout, stderr,
                timedOut = false, durationMillis = SystemClock.elapsedRealtime() - started,
                executedWith = ExecutionChannel.ROOT,
                failureReason = if (code == 0) null else
                    stderr.ifBlank { "Magisk su denied read-only command." }.take(MAX_FAILURE_CHARS),
            )
        } catch (cancelled: CancellationException) {
            terminateLegacy(process)
            throw cancelled
        } catch (error: Exception) {
            failure(command, error.message.orEmpty().take(MAX_FAILURE_CHARS),
                SystemClock.elapsedRealtime() - started)
        } finally {
            process.destroy()
        }
    }

    suspend fun release(timeoutMillis: Long = RELEASE_TIMEOUT_MILLIS) = withContext(Dispatchers.IO) {
        require(timeoutMillis in 1..30_000)
        val active = Shell.getCachedShell() ?: return@withContext
        val closed = runInterruptible {
            active.waitAndClose(timeoutMillis, TimeUnit.MILLISECONDS)
        }
        check(closed) { "Root shell did not close before the release deadline." }
    }

    private fun failure(
        command: SystemCommand,
        reason: String,
        durationMillis: Long = 0L,
    ) = CommandResult(
        command, command.description, -1, "", reason, false, durationMillis,
        ExecutionChannel.ROOT, reason,
    )

    private fun quote(argument: String): String =
        "'" + argument.replace("'", "'\"'\"'") + "'"

    private fun waitLegacy(process: Process, timeoutMillis: Long): Boolean {
        val deadline = SystemClock.elapsedRealtime() + timeoutMillis
        while (SystemClock.elapsedRealtime() < deadline) {
            try {
                process.exitValue()
                return true
            } catch (_: IllegalThreadStateException) {
                Thread.sleep(minOf(25L, (deadline - SystemClock.elapsedRealtime()).coerceAtLeast(1L)))
            }
        }
        return try {
            process.exitValue()
            true
        } catch (_: IllegalThreadStateException) {
            false
        }
    }

    private fun terminateLegacy(process: Process) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            process.destroyForcibly()
        } else {
            process.destroy()
        }
    }

    private companion object {
        const val MAX_OUTPUT_CHARS = 8_192
        const val MAX_FAILURE_CHARS = 512
        const val RELEASE_TIMEOUT_MILLIS = 5_000L
    }
}
