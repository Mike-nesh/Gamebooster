package com.thapp.gamebooster.engines.session

import com.thapp.gamebooster.core.command.TuningSpec
import com.thapp.gamebooster.privileged.command.CommandExecutionPolicy
import com.thapp.gamebooster.privileged.command.CommandParser
import com.thapp.gamebooster.privileged.command.SettingKey
import com.thapp.gamebooster.privileged.command.SettingValue
import com.thapp.gamebooster.privileged.command.SystemCommand
import com.thapp.gamebooster.core.command.SessionMutationPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TuningSpecTest {
    @Test fun noArbitraryVmNetworkOrDnsShellPayloads() {
        for (key in listOf("/proc/sys/vm/drop_caches", "/proc/sys/vm/compact_memory",
            "/proc/sys/net/ipv4/ip_forward")) {
            assertFalse(TuningSpec.validKey(key))
        }
        for (host in listOf("dns.google;reboot", "dns.google`id`", "dns.google$(id)", "dns.google\nreboot",
            "dns.google'")) {
            assertFalse(TuningSpec.validValue("private_dns_specifier", host))
        }
        assertTrue(TuningSpec.validValue("private_dns_specifier", "dns.google"))
    }
    @Test fun onlyTypedWritesReachThePrivilegedBoundary() {
        for ((key, value) in listOf("peak_refresh_rate" to "90.0",
            "overlay:com.example.game" to "mode=2,downscaleFactor=0.85,fps=60", "game:com.example.game" to "2",
            "/sys/devices/system/cpu/cpufreq/policy4/scaling_governor" to "schedutil")) {
            val root = TuningSpec.isRoot(key)
            assertEquals(root, SystemCommand.ApplyValue(SettingValue.of(SettingKey.of(key), value)).requiresRoot)
            assertNull(CommandParser.parse(TuningSpec.write(key, value)))
        }
    }
    @Test fun maliciousAndUnrelatedKernelWritesAreRejected() {
        // En la V4, input_suspend sí está permitido para el Bypass Charging, probamos con usb/current_max que no lo
        // está
        for (key in listOf("/sys/class/thermal/thermal_zone0/trip_point_0_temp",
            "/sys/devices/system/cpu/cpufreq/policy0/../../online",
            "/sys/class/power_supply/usb/current_max")) assertFalse(TuningSpec.validKey(key))
        for (value in listOf("90; reboot", "$(id)", "'", "a\nb", "NaN", "Infinity")) assertFalse(TuningSpec
            .validValue("peak_refresh_rate", value))
        assertFalse(TuningSpec.allowsWrite("settings put system peak_refresh_rate '90' && reboot", false))
        assertFalse(TuningSpec.allowsWrite("settings delete global peak_refresh_rate", false))
    }

    @Test fun overlayPreservesOtherModesAndUnknownSafeFields() {
        val previous = "mode=2,downscaleFactor=0.9,useAngle=true:mode=3,fps=30"
        assertEquals("mode=2,downscaleFactor=0.85,useAngle=true,fps=60:mode=3,fps=30", TuningSpec.mergeOverlay(
            previous, 2, "0.85", 60))
    }
    @Test fun cpuCapUsesActualFrequencyStepsAndRespectsMinimum() {
        assertEquals(1600000L, TuningSpec.cappedFrequency("400000 800000 1600000 2000000", 800000, 2000000))
        assertNull(TuningSpec.cappedFrequency("1000000 2000000", 1800000, 2000000))
    }
    @Test fun unsupportedGameModeReadFailsClosed() {
        assertEquals("2", TuningSpec.value("game:com.example.game",
            "com.example.game current mode: 2, available game modes: [1,2,3]"))
        assertNull(TuningSpec.value("game:com.example.game", "Error: permission denied"))
        assertNull(TuningSpec.value("game:com.example.game", "com.example.game current mode: 0"))
    }
    @Test fun namedAospModesAndNumericOemModesNormalize() {
        for ((name, mode) in listOf("standard" to 1, "performance" to 2, "battery" to 3, "custom" to 4)) {
            assertEquals(mode.toString(), TuningSpec.value("game:com.example.game",
                "com.example.game current mode: $name, available game modes: [standard, performance, battery, custom]"))
        }
        assertEquals(setOf(1, 2, 3, 4), TuningSpec.availableGameModes(
            "available game modes: [standard, performance, battery, custom]"))
        assertEquals(setOf(1, 2, 3), TuningSpec.availableGameModes("available game modes: [1,2,3]"))
        assertEquals(setOf(1, 3), TuningSpec.availableGameModes("available game modes: [standard, 3, unknown, 0]"))
        assertNull(TuningSpec.value("game:com.example.game", "current mode: performance_fake"))
        assertNull(TuningSpec.value("game:com.example.game", "current mode: 12"))
        assertTrue(TuningSpec.availableGameModes("Permission denied").isEmpty())
    }
}
