package com.thapp.gamebooster.core.command

import java.util.Locale

/**
 * Validación y generación de comandos de ajuste. Vive en `core.command` (capa neutra) para que
 * tanto `privileged.command` como `engines.session` dependan de ella sin crear un ciclo.
 */
class RecordedProcessEnded : Exception("The recorded process has ended")

object TuningSpec {
    const val PROCESS_ENDED = "RECORDED_PROCESS_ENDED"
    private val pkg = Regex("[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)+")
    private val cpu = Regex("/sys/devices/system/cpu/(?:cpufreq/policy[0-9]+|cpu0/cpufreq)/(scaling_governor|scaling_max_freq|scaling_min_freq)")
    private val gpu = Regex("/sys/class/(?:devfreq/[A-Za-z0-9_.:,-]*(?:gpu|mali|kgsl)[A-Za-z0-9_.:,-]*|kgsl/kgsl-3d0/devfreq)/(governor|max_freq|min_freq)")
    // The start tick is part of the journal key. A bare PID cannot identify a process across recovery.
    val processScoreKey = Regex("/proc/([1-9][0-9]{0,8})/oom_score_adj:([0-9]{1,20})")
    private val zram = Regex("/sys/block/zram0/(comp_algorithm|disksize)")
    private val vm = Regex("/proc/sys/vm/(swappiness|vfs_cache_pressure|dirty_ratio|dirty_background_ratio)")
    private val net = Regex("/proc/sys/net/ipv4/(tcp_congestion_control|tcp_fastopen|tcp_timestamps|tcp_sack|tcp_dsack|tcp_notsent_lowat)")
    private val token = Regex("[A-Za-z0-9_.:+,=-]{1,2048}")

    // Old releases could journal this placebo. Permit recovery of that prior value only.
    val restoreOnlyKeys = setOf("/proc/sys/net/ipv4/tcp_low_latency")

    val refreshKeys = setOf("peak_refresh_rate", "min_refresh_rate")
    val systemKeys = refreshKeys + setOf(
        "screen_brightness_mode",
        "screen_off_timeout",
        "haptic_feedback_enabled",
        "sound_effects_enabled",
    )
    val secureKeys = setOf(
        "multi_press_timeout",
        "long_press_timeout",
    )
    val globalKeys = setOf(
        "angle_gl_driver_selection_pkgs",
        "angle_gl_driver_selection_values",
        "private_dns_mode",
        "heads_up_notifications_enabled",
        "private_dns_specifier",
        "window_animation_scale",
        "transition_animation_scale",
        "animator_duration_scale",
    )

    fun isRoot(key: String): Boolean = key.startsWith("/sys/") || key.startsWith("/proc/") || key == "/dev/cpuctl/top-app/cpu.uclamp.min"

    fun validKey(key: String): Boolean {
        if (key.contains("..")) return false
        if (SessionDeviceSpec.handles(key)) return true
        return key in restoreOnlyKeys || key in systemKeys ||
                key in secureKeys ||
                key in globalKeys ||
                key.startsWith("game:") && pkg.matches(key.removePrefix("game:")) ||
                key.startsWith("overlay:") && pkg.matches(key.removePrefix("overlay:")) ||
                processScoreKey.matches(key) || cpu.matches(key) ||
                gpu.matches(key) ||
                zram.matches(key) ||
                vm.matches(key) ||
                net.matches(key)
    }

    fun validValue(key: String, value: String): Boolean {
        if (SessionDeviceSpec.handles(key)) return SessionDeviceSpec.validValue(key, value)
        if (!validKey(key)) return false
        if (processScoreKey.matches(key)) return value.toIntOrNull() in -1000..1000
        if (value == "null") return !isRoot(key) && !key.startsWith("game:")
        if (key in refreshKeys) return value.toFloatOrNull()?.let { it.isFinite() && it in 0f..360f } == true
        if (key.startsWith("game:")) return value in setOf("1", "2", "3", "4")
        if (key.startsWith("overlay:")) return token.matches(value)
        if (key == "angle_gl_driver_selection_pkgs") return value.isEmpty() || value.split(',').all { pkg.matches(it) }
        if (key == "angle_gl_driver_selection_values") return value.isEmpty() || value.split(',').all { it in setOf("angle", "native", "default") }
        if (key == "private_dns_mode") return value in setOf("off", "opportunistic", "hostname")
        if (key == "private_dns_specifier") return value.isEmpty() || (value.length <= 253 && value.contains('.') && Regex("[A-Za-z0-9]+(?:[.-][A-Za-z0-9]+)*").matches(value))
        if (key in setOf("screen_brightness_mode", "haptic_feedback_enabled", "sound_effects_enabled", "heads_up_notifications_enabled")) return value in setOf("0", "1")
        if (key in setOf("window_animation_scale", "transition_animation_scale", "animator_duration_scale")) {
            return value.toFloatOrNull()?.let { it.isFinite() && it in 0f..5f } == true
        }
        if (key == "screen_off_timeout" || key in secureKeys) {
            return value.toLongOrNull()?.let { it in 100L..86_400_000L } == true
        }
        if (key == "/proc/sys/net/ipv4/tcp_congestion_control") {
            return value in setOf("bbr", "cubic", "westwood", "reno", "bic", "htcp")
        }
        if (key == "/sys/block/zram0/comp_algorithm") {
            return value in setOf("lz4", "zstd", "lzo", "lzo-rle", "deflate")
        }
        if (key.endsWith("governor")) return Regex("[a-zA-Z0-9_-]{1,64}").matches(value)
        if (key.endsWith("scaling_max_freq") || key.endsWith("max_freq") || key.endsWith("min_freq") || key.endsWith("disksize")) {
            return value.toLongOrNull()?.let { it > 0L && it <= 17_179_869_184L } == true
        }
        return value.toLongOrNull()?.let { it in 0L..10_000_000_000L } == true
    }

    internal fun settingsNamespace(key: String): String = when (key) {
        in systemKeys -> "system"
        in secureKeys -> "secure"
        else -> "global"
    }

    fun read(key: String): String {
        require(validKey(key))
        if (SessionDeviceSpec.handles(key)) return SessionDeviceSpec.read(key)
        return when {
            key.startsWith("game:") -> "cmd game list-modes ${key.removePrefix("game:")}"
            key.startsWith("overlay:") -> "device_config get game_overlay ${key.removePrefix("overlay:")}"
            isRoot(key) -> "cat $key"
            else -> "settings get ${settingsNamespace(key)} $key"
        }
    }

    fun write(key: String, value: String): String {
        require(validValue(key, value))
        if (SessionDeviceSpec.handles(key)) return SessionDeviceSpec.write(key, value)
        return when {
            key.startsWith("game:") -> "cmd game mode $value ${key.removePrefix("game:")}"
            key.startsWith("overlay:") -> if (value == "null") {
                "device_config delete game_overlay ${key.removePrefix("overlay:")}"
            } else {
                "device_config put game_overlay ${key.removePrefix("overlay:")} '$value'"
            }
            isRoot(key) -> "printf '%s' '$value' > $key"
            else -> {
                val namespace = settingsNamespace(key)
                if (value == "null") "settings delete $namespace $key" else "settings put $namespace $key '$value'"
            }
        }
    }

    fun value(key: String, stdout: String): String? {
        if (SessionDeviceSpec.handles(key)) return SessionDeviceSpec.value(key, stdout)
        val raw = when {
            key.startsWith("game:") -> {
                Regex("current mode:\\s*([A-Za-z]+|[1-4])(?=,|\\s|$)", RegexOption.IGNORE_CASE)
                    .find(stdout)?.groupValues?.get(1)?.let(::gameModeNumber)?.toString() ?: return null
            }
            key == "/sys/block/zram0/comp_algorithm" -> {
                Regex("\\[([A-Za-z0-9_-]+)]").find(stdout)?.groupValues?.get(1) ?: stdout.trim()
            }
            else -> stdout.trim()
        }
        return raw.takeIf { validValue(key, it) }
    }

    fun gameModeNumber(value: String): Int? = when (value.trim().lowercase(Locale.ROOT)) {
        "standard", "1" -> 1
        "performance", "2" -> 2
        "battery", "3" -> 3
        "custom", "4" -> 4
        else -> null
    }

    fun availableGameModes(stdout: String): Set<Int> =
        Regex("available game modes:\\s*\\[([^]]*)]", RegexOption.IGNORE_CASE)
            .find(stdout)?.groupValues?.get(1)?.split(',')?.mapNotNull(::gameModeNumber)?.toSet().orEmpty()

    fun same(key: String, first: String, second: String): Boolean =
        if (key in refreshKeys || key in setOf("window_animation_scale", "transition_animation_scale", "animator_duration_scale", "/dev/cpuctl/top-app/cpu.uclamp.min")) {
            first == second || first.toFloatOrNull()?.let { it == second.toFloatOrNull() } == true
        } else {
            first == second
        }

    fun mergeOverlay(previous: String, mode: Int, scale: String?, fps: Int?, clearFps: Boolean = false): String {
        require(mode in 2..3)
        require(scale == null || scale in setOf("0.75", "0.85", "1.0"))
        require(fps == null || fps in setOf(30, 40, 45, 60, 90, 120))
        val sections = if (previous == "null" || previous.isBlank()) mutableListOf() else previous.split(':').toMutableList()
        val index = sections.indexOfFirst { it.split(',').contains("mode=$mode") }
        val fields = if (index < 0) {
            linkedMapOf("mode" to "$mode")
        } else {
            sections[index].split(',').associate {
                val parts = it.split('=', limit = 2)
                require(parts.size == 2)
                parts[0] to parts[1]
            }.toMutableMap()
        }
        scale?.let { fields["downscaleFactor"] = it }
        if (clearFps && fps == null) fields["fps"] = "0"
        fps?.let { fields["fps"] = "$it" }
        val replacement = fields.entries.joinToString(",") { "${it.key}=${it.value}" }
        if (index < 0) sections.add(replacement) else sections[index] = replacement
        return sections.joinToString(":").also { require(token.matches(it)) }
    }

    fun cappedFrequency(available: String, minimum: Long, maximum: Long): Long? = available
        .split(Regex("\\s+")).mapNotNull(String::toLongOrNull)
        .filter { it >= minimum && it < maximum && it <= maximum * 0.85 }
        .maxOrNull()

    fun allowsWrite(command: String, root: Boolean) = LegacyTuningGrammar.allowsWrite(command, root)
    fun allowsRead(command: String, root: Boolean) = LegacyTuningGrammar.allowsRead(command, root)
}
