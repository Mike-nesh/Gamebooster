package com.thapp.gamebooster.privileged.security

import org.junit.Assert.assertEquals
import org.junit.Test

class GameIntegrityGuardTest {
    private val guard = GameIntegrityGuard()

    @Test fun injectionAndGameArtifactsRemainBlocked() {
        for (command in listOf("frida-server", "/data/local/tmp/frida-server", "FRIDA-SERVER", "gdb --pid 123",
            "setenforce 0", "cat /data/app/game/base.apk")) {
            assertEquals(command, GameIntegrityVerdict.BLOCKED, guard.evaluate(command).verdict)
        }
    }

    // Characterization: the original substring policy also blocks 'friday'.
    // Keep this known false positive visible; changing the security policy is a separate decision.
    @Test fun fridayFalsePositiveIsDocumentedWithoutRelaxingPolicy() {
        assertEquals(GameIntegrityVerdict.BLOCKED, guard.evaluate("echo friday").verdict)
        assertEquals(GameIntegrityVerdict.SAFE, guard.evaluate("settings get system peak_refresh_rate").verdict)
    }

    @Test fun emptyAndOwnPackageRemainProtected() {
        assertEquals(GameIntegrityVerdict.UNKNOWN, guard.evaluate(" ").verdict)
        assertEquals(GameIntegrityVerdict.BLOCKED, guard.evaluatePackageTargeting("com.thapp.gamebooster",
            "com.thapp.gamebooster").verdict)
    }

    @Test fun repeatedWhitespaceCannotBypassRestrictedCommands() {
        for (command in listOf("pm   install sample.apk", "pm\tinstall sample.apk", "setenforce\t0")) {
            assertEquals(command, GameIntegrityVerdict.BLOCKED, guard.evaluate(command).verdict)
        }
    }
}
