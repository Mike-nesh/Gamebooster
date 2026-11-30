package com.thapp.gamebooster.privileged.shell

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class ShellHandoffContractTest {
    private val validToken = "a".repeat(32)

    @Test
    fun acceptsValidShellLaunchArguments() {
        val result = ShellServerLaunchArguments.parse(
            arrayOf("12345", "7", validToken),
        )

        assertEquals(12345, result?.appUid)
        assertEquals(7L, result?.generation)
        assertEquals(validToken, result?.token)
    }

    @Test
    fun rejectsInvalidUidGenerationAndToken() {
        val invalidArguments = listOf(
            emptyArray(),
            arrayOf("12345", "7"),
            arrayOf("9999", "7", validToken),
            arrayOf("200000", "7", validToken),
            arrayOf("abc", "7", validToken),
            arrayOf("12345", "0", validToken),
            arrayOf("12345", "-1", validToken),
            arrayOf("12345", "9223372036854775808", validToken),
            arrayOf("12345", "7", "short"),
            arrayOf("12345", "7", "a".repeat(97)),
            arrayOf("12345", "7", "a".repeat(31) + "/"),
            arrayOf("12345", "7", validToken, "extra"),
        )
        invalidArguments.forEach { args ->
            assertNull("Accepted invalid shell launch arguments: ${args.toList()}",
                ShellServerLaunchArguments.parse(args))
        }
    }

    @Test
    fun releasesProviderAfterSuccessfulRegistration() {
        var releaseCount = 0

        val result = withProviderLease(
            resource = "provider",
            release = { releaseCount++ },
        ) { resource -> "$resource-accepted" }

        assertEquals("provider-accepted", result)
        assertEquals(1, releaseCount)
    }

    @Test
    fun releasesProviderWhenRegistrationThrows() {
        var releaseCount = 0

        try {
            withProviderLease(
                resource = "provider",
                release = { releaseCount++ },
            ) { _: String -> error("registration rejected") }
            fail("Expected registration failure")
        } catch (expected: IllegalStateException) {
            assertTrue(expected.message.orEmpty().contains("registration rejected"))
        }

        assertEquals(1, releaseCount)
    }
}
