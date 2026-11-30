package com.thapp.gamebooster.core.shell

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AdbShellHandoffProtocolTest {
    @Test
    fun acceptsBase64UrlTokensAtBothLengthLimits() {
        assertTrue(AdbShellHandoffProtocol.acceptsToken("a".repeat(32)))
        assertTrue(AdbShellHandoffProtocol.acceptsToken("A0_-".repeat(24)))
    }

    @Test
    fun rejectsMalformedTokens() {
        val invalidTokens = listOf(
            "",
            "a".repeat(31),
            "a".repeat(97),
            "a".repeat(31) + "/",
            "a".repeat(31) + "=",
            "a".repeat(31) + " ",
            "a".repeat(31) + "\n",
        )
        invalidTokens.forEach {
            assertFalse("Accepted invalid token", AdbShellHandoffProtocol.acceptsToken(it))
        }
    }
}
