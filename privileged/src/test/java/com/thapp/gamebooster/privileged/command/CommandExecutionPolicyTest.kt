package com.thapp.gamebooster.privileged.command

import com.thapp.gamebooster.infrastructure.root.RootCatalogWhitelist
import org.junit.Assert.*
import org.junit.Test

class CommandExecutionPolicyTest {
    @Test fun rejectsShellOperatorsTraversalAndUnapprovedMutations() {
        for (text in listOf("wm size; id", "cat /sys/class/thermal/$(id)/temp", "wm size\nid",
            "wm size && id", "wm size || id", "wm size | id", "wm size`id`", "cat /proc/../data/secret",
            "cat relative/file", "su -c id", "wm size 1080x1920", "wm density reset",
            "settings put global angle_gl_driver_selection_pkgs com.example.game",
            "settings put system peak_refresh_rate '120'", "am force-stop com.example.game",
            "swapoff /dev/block/zram0", "cat /sys/class/thermal/thermal_zone0/temp 2>/dev/null")) {
            assertNull(text, CommandParser.parse(text))
        }
    }
    @Test fun approvedReadsBecomeTypedCommands() {
        for (text in listOf("wm size", "wm density", "cat /proc/meminfo", "am get-current-user",
            "cat /sys/class/thermal/thermal_zone0/temp", "cmd game list-modes com.example.game",
            "settings get global private_dns_mode", "dumpsys package com.example.game",
            "ls -d /sys/devices/system/cpu/cpufreq/policy*")) {
            val command = requireNotNull(CommandParser.parse(text))
            assertFalse(command.isMutation)
            assertEquals(command.javaClass, CommandWire.decode(CommandWire.encode(command)).javaClass)
        }
    }
    @Test fun packageAndValueInjectionRejectedBeforeSerialization() {
        for (text in listOf("com.example.game;id", "com.example.$(id)", "../com.example", "com.example\ngame"))
            assertTrue(runCatching { PackageName.of(text) }.isFailure)
        val key = SettingKey.of("private_dns_specifier")
        for (text in listOf("dns.google;id", "dns.google`id`", "dns.google$(id)", "dns.google\nid", "dns.google'"))
            assertTrue(runCatching { SettingValue.of(key, text) }.isFailure)
        val command = SystemCommand.ApplyValue(SettingValue.of(key, "dns.google"))
        assertEquals(listOf("settings", "put", "global", "private_dns_specifier", "dns.google"), CommandArguments.of(command))
    }
    @Test fun retiredWritesAreOnlyInRecoveryGrammar() {
        for ((key, value) in listOf("wm:density" to "300", "/proc/sys/vm/swappiness" to "100",
            "/proc/sys/net/ipv4/tcp_fastopen" to "3", "angle_gl_driver_selection_values" to "angle")) {
            val parameter = SettingValue.of(SettingKey.of(key), value)
            assertTrue(runCatching { SystemCommand.ApplyValue(parameter) }.isFailure)
            val restored = CommandWire.decode(CommandWire.encode(SystemCommand.RestoreValue(parameter)))
            assertTrue(restored is SystemCommand.RestoreValue)
        }
        assertNotNull(RecoveryCommands.legacy("wm size 1080x1920"))
        assertNull(RecoveryCommands.legacy("wm size reset && id"))
    }
    @Test fun realpathRejectsEscapesAndUnrelatedDevices() {
        val gpu = NodePath.of("/sys/class/devfreq/500000.gpu/governor")
        assertTrue(CanonicalNodePolicy.accepts(gpu, "/sys/devices/platform/500000.gpu/devfreq/500000.gpu/governor"))
        for (path in listOf("/data/local/tmp/governor", "/sys/devices/platform/memory/devfreq/memory/governor",
            "/sys/devices/../data/governor", "/proc/sys/vm/swappiness")) assertFalse(CanonicalNodePolicy.accepts(gpu, path))
        for (path in listOf("/sys/class/devfreq/../governor", "/sys/class/thermal/thermal_zone0/trip_point_0_temp", "relative"))
            assertTrue(runCatching { NodePath.of(path) }.isFailure)
    }
    @Test fun wireRejectsTrailingBytesAndUnknownVersions() {
        val bytes = CommandWire.encode(SystemCommand.Identity)
        assertTrue(runCatching { CommandWire.decode(bytes + byteArrayOf(1)) }.isFailure)
        val legacyBytes = bytes.clone().also { it[3] = 1 }
        assertEquals(SystemCommand.Identity, CommandWire.decode(legacyBytes))
        bytes[3] = 99
        assertTrue(runCatching { CommandWire.decode(bytes) }.isFailure)
    }
    @Test fun nativeDaemonStartUsesClosedRootOnlyCommand() {
        val command = SystemCommand.StartNativeDaemon("arm64-v8a", 10_000)
        assertEquals(command, CommandWire.decode(CommandWire.encode(command)))
        assertTrue(command.requiresRoot)
        assertTrue(command.isMutation)
        assertTrue(RootCatalogWhitelist.canMutate(command))
        assertFalse(RootCatalogWhitelist.canRead(command))
        assertTrue(runCatching { SystemCommand.StartNativeDaemon("../arm64", 10_000) }.isFailure)
        assertTrue(runCatching { SystemCommand.StartNativeDaemon("arm64-v8a", 9_999) }.isFailure)
        assertTrue(runCatching { CommandArguments.of(command) }.isFailure)
        val downgraded = CommandWire.encode(command).also { it[3] = 1 }
        assertTrue(runCatching { CommandWire.decode(downgraded) }.isFailure)
    }
}
