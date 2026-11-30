package com.thapp.gamebooster.privileged.root

import java.io.File
import kotlin.system.measureTimeMillis
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

class BoundedProcessTest {
    // Exercise the same real-process cases on Linux and Windows (Git for Windows sh).
    private fun testShell(): String? = listOf(
        "/bin/sh",
        "C:/Program Files/Git/usr/bin/sh.exe",
    ).firstOrNull { File(it).canExecute() }

    private fun shellCommand(script: String): List<String> =
        listOf(requireNotNull(testShell()), "-c", "PATH=/usr/bin:/bin; $script")

    private class RemoteLikeProcess : Process() {
        var polls = 0
        var errorStreamReads = 0
        var destroyed = false
        override fun getOutputStream() = java.io.ByteArrayOutputStream()
        override fun getInputStream() = java.io.ByteArrayInputStream("output".toByteArray())
        override fun getErrorStream(): java.io.InputStream {
            errorStreamReads++
            return java.io.ByteArrayInputStream("error".toByteArray())
        }
        override fun waitFor() = error("Blocking wait must not be used")
        override fun isAlive() = error("Remote process uses its own liveness method")
        override fun exitValue(): Int {
            check(polls >= 3) { "process hasn't exited" }
            return 7
        }
        override fun destroy() { destroyed = true }
    }
    @Test fun remoteLivenessIsCheckedBeforeExitValueAndStreamsAreOpenedOnce() = runBlocking {
        val process = RemoteLikeProcess()
        val result = BoundedProcess.collect(1000, hasExited = { ++process.polls >= 3 }, terminate = { it.destroy() }) { process }
        assertEquals(7, result?.exitCode)
        assertEquals("output", result?.stdout)
        assertEquals("error", result?.stderr)
        assertEquals(1, process.errorStreamReads)
        assertTrue(process.destroyed)
    }
    @Test fun remoteTimeoutStillDestroysProcessWithoutCallingBrokenIsAlive() = runBlocking {
        val process = RemoteLikeProcess()
        assertNull(BoundedProcess.collect(100, hasExited = { false }, terminate = { it.destroy() }) { process })
        assertTrue(process.destroyed)
    }
    @Test fun hungProcessReturnsAtDeadlineWithoutWaitingForPipeEof() = runBlocking {
        assumeTrue(testShell() != null)
        val elapsed = measureTimeMillis {
            assertNull(BoundedProcess.run(shellCommand("sleep 4"), 150))
        }
        assertTrue("Elapsed: $elapsed ms", elapsed < 3000)
    }
    @Test fun parentCancellationAlsoKillsBlockingProcess() = runBlocking {
        assumeTrue(testShell() != null)
        val elapsed = measureTimeMillis {
            assertNull(withTimeoutOrNull(150) { BoundedProcess.run(shellCommand("sleep 4"), 10000) })
        }
        assertTrue("Elapsed: $elapsed ms", elapsed < 3000)
    }
    @Test fun capturesBothStreamsAndRealExitStatus() = runBlocking {
        assumeTrue(testShell() != null)
        val result = BoundedProcess.run(shellCommand("printf stdout; printf stderr >&2; exit 7"), 2000)
        assertEquals(7, result?.exitCode); assertEquals("stdout", result?.stdout); assertEquals("stderr", result?.stderr)
    }
    @Test fun excessiveOutputFailsWithoutUnboundedAllocation() = runBlocking {
        assumeTrue(testShell() != null)
        try {
            BoundedProcess.run(shellCommand("printf 1234567890"), 2000, 5)
            fail("Oversized output accepted")
        } catch (_: IllegalStateException) { }
    }
    @Test fun actualRootIdentityProbeRejectsResponseAfterThreeSecondDeadline() = runBlocking {
        assumeTrue(testShell() != null)
        val fake = File.createTempFile("fake_su", ".sh")
        try {
            fake.writeText("#!/bin/sh\nPATH=/usr/bin:/bin; exec sleep 4.2\n")
            check(fake.setExecutable(true))
            val argv = if (File.separatorChar == '\\') {
                listOf(requireNotNull(testShell()), fake.absolutePath, "-c", "id")
            } else {
                listOf(fake.absolutePath, "-c", "id")
            }
            val elapsed = measureTimeMillis { assertNull(BoundedProcess.run(argv, 3000L, 4096)) }
            assertTrue("Elapsed: $elapsed ms", elapsed < 4200)
        } finally { fake.delete() }
    }
    @Test fun completeLargeOutputIsDrainedAfterProcessExits() = runBlocking {
        assumeTrue(testShell() != null)
        val output = "a".repeat(20000)
        // Avoid passing a 20 KiB command argument: MSYS sh truncates long -c input.
        val block = "a".repeat(100)
        val script = "i=0; while [ \$i -lt 200 ]; do printf '%s' '$block'; i=\$((i+1)); done"
        val result = BoundedProcess.run(shellCommand(script), 3000)
        assertEquals(output, result?.stdout)
    }
}
