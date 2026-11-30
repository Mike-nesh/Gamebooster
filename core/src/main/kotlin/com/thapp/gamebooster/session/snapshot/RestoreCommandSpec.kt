package com.thapp.gamebooster.session.snapshot

class RestoreCommandSpec private constructor(
    val writeCommand: String,
    val readCommand: String,
    private val kind: Kind,
    private val expected: String,
) {
    private enum class Kind { SIZE, DENSITY, SIZE_RESET, DENSITY_RESET, SETTING, ABSENT }

    fun verifies(output: String): Boolean {
        val lines = output.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.toList()
        return when (kind) {
            Kind.SETTING -> output.trim() == expected
            Kind.ABSENT -> output.trim() == "null"
            Kind.SIZE -> lines.singleOrNull { it.startsWith("Override size:") }
                ?.removePrefix("Override size:")?.trim() == expected
            Kind.DENSITY -> lines.singleOrNull { it.startsWith("Override density:") }
                ?.removePrefix("Override density:")?.trim() == expected
            Kind.SIZE_RESET -> lines.any { it.matches(Regex("""Physical size: \d+x\d+""")) } &&
                lines.none { it.startsWith("Override size:") }
            Kind.DENSITY_RESET -> lines.any { it.matches(Regex("""Physical density: \d+""")) } &&
                lines.none { it.startsWith("Override density:") }
        }
    }

    companion object {
        fun parse(command: String): RestoreCommandSpec? {
            if (command.any { it == '\n' || it == '\r' || it == '\u0000' }) return null
            val value = command.trim()
            if (value == "wm size reset") return RestoreCommandSpec(value, "wm size", Kind.SIZE_RESET, "")
            if (value == "wm density reset") return RestoreCommandSpec(value, "wm density", Kind.DENSITY_RESET, "")
            Regex("""wm size (\d{3,5}x\d{3,5})""").matchEntire(value)?.let {
                return RestoreCommandSpec(value, "wm size", Kind.SIZE, it.groupValues[1])
            }
            Regex("""wm density (\d{3,4})""").matchEntire(value)?.let {
                val density = it.groupValues[1].toIntOrNull() ?: return null
                if (density !in 120..1000) return null
                return RestoreCommandSpec(value, "wm density", Kind.DENSITY, density.toString())
            }
            Regex("""settings put global private_dns_mode (off|opportunistic|hostname)""").matchEntire(value)?.let {
                return RestoreCommandSpec(value, "settings get global private_dns_mode", Kind.SETTING, it.groupValues[1])
            }
            Regex("""settings put global private_dns_specifier ([A-Za-z0-9.-]+)""").matchEntire(value)?.let {
                val host = it.groupValues[1]
                val labels = host.split('.')
                if (host.length !in 4..253 || labels.size < 2 || labels.any { label ->
                    label.isEmpty() || label.length > 63 || label.startsWith('-') || label.endsWith('-')
                }) return null
                return RestoreCommandSpec(value, "settings get global private_dns_specifier", Kind.SETTING, host)
            }
            if (value == "settings delete global private_dns_specifier") {
                return RestoreCommandSpec(value, "settings get global private_dns_specifier", Kind.ABSENT, "")
            }
            return null
        }
    }
}
