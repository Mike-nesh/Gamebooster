package com.thapp.gamebooster.core.shell

fun interface ShellRunner {
    suspend fun run(command: String, timeoutMillis: Long): ShellOutput
    suspend fun restore(command: String, timeoutMillis: Long): ShellOutput = run(command, timeoutMillis)
}
