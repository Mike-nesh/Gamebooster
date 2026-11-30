package com.thapp.gamebooster.engines.session

import com.thapp.gamebooster.core.command.SessionDeviceSpec
import com.thapp.gamebooster.core.command.TuningSpec
import com.thapp.gamebooster.privileged.command.CommandExecutionPolicy
import com.thapp.gamebooster.privileged.command.CommandWire
import com.thapp.gamebooster.privileged.command.RecoveryCommands
import com.thapp.gamebooster.privileged.command.SystemCommand
import com.thapp.gamebooster.core.command.SessionMutationPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SessionDeviceSpecTest {
    @Test fun typedAdaptersPassTheActualPrivilegeBoundaryForApplyAndRestore() {
        val pairs = listOf("wm:density" to "reset", "wm:density" to "408", "radio:nfc" to "1", "radio:bluetooth" to "0",
            "standby:10:com.example.game" to "20", "idle:com.example.game" to "0",
            "/sys/block/sda/queue/scheduler" to "bfq", "/sys/block/sda/queue/read_ahead_kb" to "512",
            "/sys/block/sda/queue/nr_requests" to "62", "/sys/block/sda/queue/iostats" to "1",
            "/sys/class/kgsl/kgsl-3d0/bus_split" to "1", "/proc/sys/kernel/printk" to "4 4 1 7",
            "/proc/sys/kernel/panic" to "-1", "/dev/cpuctl/top-app/cpu.uclamp.min" to "0.00",
            "/sys/class/power_supply/battery/constant_charge_current" to "6000000",
            "/sys/class/power_supply/battery/battery_charging_enabled" to "0",
            "/proc/1234/oom_score_adj:56789" to "-300")
        for ((key, value) in pairs) {
            assertTrue(key, TuningSpec.validValue(key, value))
            val root = TuningSpec.isRoot(key)
            val restored = (RecoveryCommands.entry(TuningEntry(key, value, value, 1)) as SystemCommand.RestoreValue)
            assertEquals(root, restored.requiresRoot)
            assertEquals(key, (CommandWire.decode(CommandWire.encode(restored)) as SystemCommand.RestoreValue)
                .value.key.raw)
            if (SessionMutationPolicy.canApply(key)) assertEquals(root, SystemCommand.ApplyValue(restored.value)
                .requiresRoot)
            else assertTrue(runCatching { SystemCommand.ApplyValue(restored.value) }.isFailure)
        }
    }
    @Test fun sessionMutationsAllowOnlyKnownRootNodes() {
        assertTrue(SessionMutationPolicy.canApply("/proc/1234/oom_score_adj:56789"))
        assertTrue(SessionMutationPolicy.canApply("/sys/class/power_supply/battery/battery_charging_enabled"))
        assertFalse(SessionMutationPolicy.canApply("/proc/1/mem"))
        assertFalse(SessionMutationPolicy.canApply("/sys/class/power_supply/battery/input_suspend"))
    }

    @Test fun realDeviceOutputNormalizesWithoutInventingMissingValues() {
        assertEquals("reset", TuningSpec.value("wm:density", "Physical density: 480\n"))
        assertEquals("408", TuningSpec.value("wm:density", "Physical density: 480\nOverride density: 408\n"))
        assertNull(TuningSpec.value("wm:density", "Permission denied"))
        assertEquals("bfq", TuningSpec.value("/sys/block/sda/queue/scheduler", "mq-deadline kyber [bfq] none"))
        assertEquals("0", TuningSpec.value("radio:bluetooth", "Bluetooth Status\n  enabled: false\n  state: OFF\n"))
        assertEquals("0", TuningSpec.value("radio:bluetooth", "Bluetooth Status:\n  State:         OFF\n"))
        assertEquals("1", TuningSpec.value("radio:bluetooth", "Bluetooth Status:\n  State:         ON\n"))
        assertEquals("1", TuningSpec.value("radio:bluetooth", "state: on"))
        assertNull(TuningSpec.value("radio:bluetooth", "state: TURNING_OFF"))
        assertEquals("0", TuningSpec.value("radio:nfc", "Nfc is disabled\n"))
        assertNull(TuningSpec.value("radio:nfc", "Nfc status not available"))
        assertEquals("1", TuningSpec.value("idle:com.example.game",
            "system,com.android.shell,2000\nuser,com.example.game,10100"))
        assertNull(TuningSpec.value("idle:com.example.game", "system,com.example.game,10100"))
        assertNull(TuningSpec.value("idle:com.example.game", "Unknown command"))
    }
    @Test fun pathsAndValuesCannotEscapeClosedGrammar() {
        for (key in listOf("standby:0:com.example;reboot", "/sys/block/sda/../../power",
            "/sys/block/sda1/queue/scheduler", "/dev/cpuctl/background/cpu.uclamp.min",
            "/sys/class/power_supply/battery/input_suspend")) assertFalse(key, TuningSpec.validKey(key))
        for (value in listOf("100; reboot", "NaN", "Infinity", "-1", "100.1")) assertFalse(TuningSpec
            .validValue("/dev/cpuctl/top-app/cpu.uclamp.min", value))
        assertFalse(SessionDeviceSpec.allowsWrite("cmd nfc disable-nfc; reboot", false))
        assertFalse(TuningSpec.validValue("/proc/sys/kernel/printk", "3 4\n1 7"))
    }
}
