package com.thapp.gamebooster.ui.boost

import com.thapp.gamebooster.core.root.RootCatalogOperations
import com.thapp.gamebooster.core.root.RootNineStepExecutor
import com.thapp.gamebooster.core.root.RootNodeDriver
import com.thapp.gamebooster.core.root.RootSnapshotStore
import com.thapp.gamebooster.engines.session.TuningEntry
import com.thapp.gamebooster.ui.boost.catalog.ActionLevelFilter
import com.thapp.gamebooster.ui.boost.catalog.BoostActionCatalog
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class Phase6AcceptanceTest {
    private class FakeRootEnv(
        val nodes: MutableMap<String, String> = mutableMapOf(),
        val directories: Map<String, List<String>> = emptyMap(),
        val ignoredWrites: MutableSet<String> = mutableSetOf(),
        var codeName: String = "garnet",
        var model: String = "23122PCD1G",
        var charging: Boolean = true,
        var pid: Int? = 4242,
    ) : RootNodeDriver, RootSnapshotStore {
        private var journal = emptyList<TuningEntry>()
        override fun load(): List<TuningEntry> = journal
        override fun save(entries: List<TuningEntry>) { journal = entries.toList() }
        private fun nodePath(path: String): String? {
            val match = com.thapp.gamebooster.core.command.TuningSpec.processScoreKey.matchEntire(path) ?: return path
            val (pid, start) = match.destructured
            val stat = nodes["/proc/$pid/stat"] ?: return null
            return "/proc/$pid/oom_score_adj".takeIf { stat.substringAfterLast(") ").split(' ').getOrNull(19) == start }
        }
        override suspend fun exists(path: String): Boolean = nodePath(path)?.let(nodes::containsKey) == true
        override suspend fun read(path: String): String? = nodePath(path)?.let(nodes::get)
        override suspend fun write(path: String, value: String): Boolean {
            val node = nodePath(path) ?: return false
            if (node !in nodes) return false
            if (node !in ignoredWrites) nodes[node] = value
            return true
        }
        override suspend fun listDirectories(parentPath: String, prefix: String): List<String> =
            directories[parentPath].orEmpty()
        override suspend fun pidOf(packageName: String): Int? = pid
        override fun deviceCodeName(): String = codeName
        override fun deviceModel(): String = model
        override fun isCharging(): Boolean = charging
        override fun bootId(): Int = 10
    }

    private fun buildSingleAndMultiClusterEnv(multiCluster: Boolean): FakeRootEnv {
        val clusters = if (multiCluster) {
            listOf("/sys/devices/system/cpu/cpufreq/policy0", "/sys/devices/system/cpu/cpufreq/policy4",
                "/sys/devices/system/cpu/cpufreq/policy7")
        } else {
            listOf("/sys/devices/system/cpu/cpufreq/policy0")
        }
        val nodes = mutableMapOf(
            "/dev/cpuctl/top-app/cpu.uclamp.min" to "0.00",
            "/dev/cpuctl/top-app/cpu.uclamp.max" to "100.00",
            "/sys/class/kgsl/kgsl-3d0/devfreq/governor" to "msm-adreno-tz",
            "/sys/class/kgsl/kgsl-3d0/devfreq/available_governors" to "msm-adreno-tz performance simple_ondemand",
            "/sys/class/kgsl/kgsl-3d0/devfreq/min_freq" to "200000000",
            "/sys/class/kgsl/kgsl-3d0/devfreq/max_freq" to "900000000",
            "/sys/class/kgsl/kgsl-3d0/devfreq/available_frequencies" to "200000000 450000000 700000000 900000000",
            "/sys/class/kgsl/kgsl-3d0/force_rail_on" to "0",
            "/sys/class/kgsl/kgsl-3d0/force_no_nap" to "0",
            "/sys/class/kgsl/kgsl-3d0/bus_split" to "0",
            "/proc/4242/stat" to "4242 (game) R 1 1 1 0 -1 4194304 0 0 0 0 10 5 0 0 20 0 1 0 987654321 0",
            "/proc/4242/oom_score_adj" to "0",
            "/sys/class/power_supply/battery/constant_charge_current" to "3000000",
            "/sys/class/power_supply/battery/battery_charging_enabled" to "1",
        )
        for (c in clusters) {
            nodes["$c/scaling_governor"] = "schedutil"
            nodes["$c/scaling_available_governors"] = "schedutil performance powersave"
            nodes["$c/scaling_min_freq"] = "800000"
            nodes["$c/scaling_max_freq"] = "2400000"
            nodes["$c/scaling_available_frequencies"] = "800000 1200000 1800000 2000000 2400000"
        }
        return FakeRootEnv(
            nodes = nodes,
            directories = mapOf("/sys/devices/system/cpu/cpufreq" to clusters),
        )
    }

    @Test fun allRootFunctionsStartOffByDefaultAndRequireWarning() {
        val all = BoostActionCatalog.allActions { it.name }
        val rootItems = all.filter { it.level == ActionLevelFilter.ROOT }
        assertTrue(rootItems.all { it.manualWarning != null })
        val state = BoostContract.State()
        assertTrue("Ninguna función Root debe estar ON por defecto", state.actionReportsByNumber.isEmpty())
    }

    @Test fun r1AndR2ApplyAndRollbackAcrossSingleAndMultipleClusters() = runTest {
        for (multi in listOf(false, true)) {
            val env = buildSingleAndMultiClusterEnv(multi)
            val exec = RootNineStepExecutor(env, env)
            val ops = RootCatalogOperations(env, exec)

            val r1 = ops.r1CpuGovernor("performance")
            assertTrue(r1.verified)
            val r2 = ops.r2CpuFrequencyLimits("equilibrado")
            assertTrue(r2.verified)

            assertTrue(exec.restoreAll())
            assertEquals("schedutil", env.nodes["/sys/devices/system/cpu/cpufreq/policy0/scaling_governor"])
            assertEquals("2400000", env.nodes["/sys/devices/system/cpu/cpufreq/policy0/scaling_max_freq"])
            if (multi) {
                assertEquals("schedutil", env.nodes["/sys/devices/system/cpu/cpufreq/policy7/scaling_governor"])
                assertEquals("2400000", env.nodes["/sys/devices/system/cpu/cpufreq/policy7/scaling_max_freq"])
            }
        }
    }

    @Test fun r1ToR9AutoRollbackWhenFakeNodeIgnoresWriteAndRestoreCleanly() = runTest {
        val env = buildSingleAndMultiClusterEnv(multiCluster = true)
        val exec = RootNineStepExecutor(env, env)
        val ops = RootCatalogOperations(env, exec)

        env.ignoredWrites += "/sys/devices/system/cpu/cpufreq/policy7/scaling_governor"
        val failedR1 = ops.r1CpuGovernor("performance")
        assertFalse(failedR1.verified)
        assertTrue("Debe revertir los clústeres previos si policy7 ignora la escritura", failedR1.rolledBack)
        assertEquals("schedutil", env.nodes["/sys/devices/system/cpu/cpufreq/policy0/scaling_governor"])
        assertEquals("schedutil", env.nodes["/sys/devices/system/cpu/cpufreq/policy4/scaling_governor"])
        env.ignoredWrites.clear()

        assertTrue(ops.r3GamePriority("60.00").verified)
        assertTrue(ops.r4GpuGovernor("performance").verified)
        assertTrue(ops.r5GpuMinFrequency("medium").verified)
        assertTrue(ops.r6AdrenoAdvanced().verified)
        assertTrue(ops.r7ProtectGameFromOom("com.example.game", "-300").verified)
        assertTrue(ops.r8ChargingCurrentLimit("1500000").verified)
        assertTrue(ops.r9BypassCharging().verified)

        assertTrue(exec.restoreAll())
        assertEquals("0.00", env.nodes["/dev/cpuctl/top-app/cpu.uclamp.min"])
        assertEquals("msm-adreno-tz", env.nodes["/sys/class/kgsl/kgsl-3d0/devfreq/governor"])
        assertEquals("200000000", env.nodes["/sys/class/kgsl/kgsl-3d0/devfreq/min_freq"])
        assertEquals("0", env.nodes["/sys/class/kgsl/kgsl-3d0/force_rail_on"])
        assertEquals("0", env.nodes["/sys/class/kgsl/kgsl-3d0/force_no_nap"])
        assertEquals("0", env.nodes["/sys/class/kgsl/kgsl-3d0/bus_split"])
        assertEquals("0", env.nodes["/proc/4242/oom_score_adj"])
        assertEquals("3000000", env.nodes["/sys/class/power_supply/battery/constant_charge_current"])
        assertEquals("1", env.nodes["/sys/class/power_supply/battery/battery_charging_enabled"])
    }
}
