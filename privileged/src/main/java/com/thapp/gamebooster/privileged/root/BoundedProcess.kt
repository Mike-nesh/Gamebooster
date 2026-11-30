package com.thapp.gamebooster.privileged.root

import com.thapp.gamebooster.privileged.R
import com.thapp.gamebooster.privileged.ipc.CommandDiagnostic
import android.os.Build
import java.io.ByteArrayOutputStream
import java.io.InputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

internal object BoundedProcess {
    data class Result(val exitCode: Int, val stdout: String, val stderr: String)

    suspend fun run(arguments: List<String>, timeoutMillis: Long, outputLimit: Int = 65_536): Result? =
        collect(timeoutMillis, outputLimit) { ProcessBuilder(arguments).start() }

    suspend fun collect(
        timeoutMillis: Long,
        outputLimit: Int = 65_536,
        hasExited: (Process) -> Boolean = { process ->
            try {
                process.exitValue()
                true
            } catch (_: IllegalThreadStateException) {
                false
            }
        },
        terminate: (Process) -> Unit = { process ->
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) process.destroyForcibly()
            else process.destroy()
        },
        inputBytes: ByteArray? = null,
        stdoutLinePattern: Regex? = null,
        start: () -> Process,
    ): Result? =
        withContext(Dispatchers.IO) {
            require(timeoutMillis > 0 && outputLimit > 0)
            var process: Process? = null
            var stdout: InputStream? = null
            var stderr: InputStream? = null
            try {
                withTimeoutOrNull(timeoutMillis) {
                    val started = start().also { process = it }
                    started.outputStream.use { stream -> inputBytes?.let { stream.write(it) } }
                    // Remote Process getters may create a new descriptor on every call.
                    val input = started.inputStream.also { stdout = it }
                    val errors = started.errorStream.also { stderr = it }
                    val out = ByteArrayOutputStream()
                    val filter = stdoutLinePattern?.let(::FirstMatchingLine)
                    val err = ByteArrayOutputStream()
                    while (true) {
                        drain(input, out, outputLimit, filter)
                        drain(errors, err, outputLimit)
                        if (hasExited(started)) {
                            val exit = started.exitValue()
                            while (input.available() > 0) drain(input, out, outputLimit, filter)
                            while (errors.available() > 0) drain(errors, err, outputLimit)
                            return@withTimeoutOrNull Result(exit, out.toString("UTF-8").trim(), err.toString("UTF-8").trim())
                        }
                        delay(10)
                    }
                    @Suppress("UNREACHABLE_CODE")
                    null
                }
            } finally {
                process?.let { started ->
                    runCatching { terminate(started) }
                    runCatching { stdout?.close() }
                    runCatching { stderr?.close() }
                    runCatching { started.outputStream.close() }
                }
            }
        }

    private fun drain(stream: InputStream, output: ByteArrayOutputStream, limit: Int, filter: FirstMatchingLine? = null) {
        val available = stream.available()
        if (available <= 0) return
        if (filter == null && output.size() + available > limit) throw CommandDiagnostic(R.string.ipc_diagnostic_10)
        val bytes = ByteArray(minOf(available, 8192))
        val count = stream.read(bytes)
        if (count > 0) {
            if (filter == null) output.write(bytes, 0, count) else filter.accept(bytes, count, output)
        }
    }
}
