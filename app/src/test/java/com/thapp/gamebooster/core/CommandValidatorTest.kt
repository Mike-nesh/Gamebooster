package com.thapp.gamebooster.core

import com.thapp.gamebooster.privileged.command.CommandValidator
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CommandValidatorTest {

    @Test
    fun `validates resolution format properly`() {
        assertTrue(CommandValidator.validateResolution("1080x2400"))
        assertTrue(CommandValidator.validateResolution("720x1600"))
        assertFalse(CommandValidator.validateResolution("1080"))
        assertFalse(CommandValidator.validateResolution("1080x2400; rm -rf /"))
    }

    @Test
    fun `validates density within safe bounds`() {
        assertTrue(CommandValidator.validateDensity("360"))
        assertTrue(CommandValidator.validateDensity("440"))
        assertFalse(CommandValidator.validateDensity("50"))
        assertFalse(CommandValidator.validateDensity("1500"))
    }

    @Test
    fun `validates package name and prevents own package targeting`() {
        val own = "com.thapp.gamebooster"
        val game = "com.tencent.ig"
        assertTrue(CommandValidator.validatePackage(game))
        assertTrue(CommandValidator.validatePackageNotOwn(game, own))
        assertFalse(CommandValidator.validatePackageNotOwn(own, own))
        assertFalse(CommandValidator.validatePackage("invalid_package"))
    }

    @Test
    fun `validates touch timeout range 100ms to 4000ms`() {
        assertTrue(CommandValidator.validateTouchTimeoutMillis(100))
        assertTrue(CommandValidator.validateTouchTimeoutMillis(200))
        assertTrue(CommandValidator.validateTouchTimeoutMillis(4000))
        assertFalse(CommandValidator.validateTouchTimeoutMillis(99))
        assertFalse(CommandValidator.validateTouchTimeoutMillis(4001))
    }

    @Test
    fun `detects shell command injection tokens`() {
        assertTrue(CommandValidator.rejectInjection("wm size 1080x2400; id"))
        assertTrue(CommandValidator.rejectInjection("dns.google && reboot"))
        assertTrue(CommandValidator.rejectInjection("one.one.one.one\nreboot"))
        assertFalse(CommandValidator.rejectInjection("one.one.one.one"))
    }
}
