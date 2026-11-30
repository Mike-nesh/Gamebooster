package com.thapp.gamebooster.privileged.sysfs

import com.thapp.gamebooster.core.shell.ShellRunner
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

data class ResolvedSysfsPaths(
    val cpuPolicyDirectories: List<String>,
    val gpuDevfreqDirectory: String?,
)

@Singleton
class SysfsPathResolver @Inject constructor() {

    fun resolveLocal(): ResolvedSysfsPaths {
        val cpuPolicies = discoverLocalCpuPolicies()
        val gpuDir = discoverLocalGpuDevfreq()
        return ResolvedSysfsPaths(
            cpuPolicyDirectories = cpuPolicies,
            gpuDevfreqDirectory = gpuDir,
        )
    }

    suspend fun resolveWithShell(runner: ShellRunner?): ResolvedSysfsPaths {
        if (runner == null) return resolveLocal()

        val output = runner.run(
            command = "ls -d /sys/devices/system/cpu/cpufreq/policy*",
            timeoutMillis = 3000L,
        )

        val cpuDirs = if (output.isSuccess && output.stdout.isNotBlank()) {
            output.stdout.lineSequence()
                .map { it.trim() }
                .filter { it.startsWith("/sys/devices/system/cpu/") }
                .distinct()
                .toList()
        } else {
            discoverLocalCpuPolicies()
        }

        val listed = runner.run("ls -d /sys/class/devfreq/*", 3000L)
        val gpuDir = listed.takeIf { it.isSuccess }?.stdout?.lineSequence()?.map(String::trim)?.firstOrNull {
            it.matches(Regex("/sys/class/devfreq/[A-Za-z0-9_.:+,-]*(gpu|mali|kgsl)[A-Za-z0-9_.:+,-]*")) && !it.contains("..")
        } ?: discoverLocalGpuDevfreq()

        return ResolvedSysfsPaths(
            cpuPolicyDirectories = cpuDirs,
            gpuDevfreqDirectory = gpuDir,
        )
    }

    private fun discoverLocalCpuPolicies(): List<String> {
        val policyParent = File("/sys/devices/system/cpu/cpufreq")
        val policyDirs = runCatching {
            policyParent.listFiles()
                ?.filter { file -> file.isDirectory && file.name.startsWith("policy") }
                ?.map { file -> file.absolutePath }
                ?.sorted()
                .orEmpty()
        }.getOrDefault(emptyList())

        if (policyDirs.isNotEmpty()) return policyDirs

        val cpu0Fallback = File("/sys/devices/system/cpu/cpu0/cpufreq")
        return if (runCatching { cpu0Fallback.exists() }.getOrDefault(false)) {
            listOf(cpu0Fallback.absolutePath)
        } else {
            emptyList()
        }
    }

    private fun discoverLocalGpuDevfreq(): String? {
        val candidates = listOf(
            "/sys/class/kgsl/kgsl-3d0/devfreq",
            "/sys/class/kgsl/kgsl-3d0",
            "/sys/kernel/gpu",
        )
        return candidates.firstOrNull { path ->
            runCatching { File(path).exists() }.getOrDefault(false)
        }
    }
}
