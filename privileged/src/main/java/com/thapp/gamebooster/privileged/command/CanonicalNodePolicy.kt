package com.thapp.gamebooster.privileged.command

/** Match the realpath in the remote namespace; never accept a link into app data or another FS. */
object CanonicalNodePolicy {
    fun accepts(requested: NodePath, resolved: String): Boolean {
        if (resolved.contains("..") || !Regex("/[A-Za-z0-9_./:+,-]+").matches(resolved)) return false
        val path = requested.value
        if (path == resolved) return true
        if (!path.startsWith("/sys/")) return false
        if (!resolved.startsWith("/sys/devices/")) return false
        // Sysfs class aliases may resolve only to the same attribute and device identity.
        val tail = path.substringAfterLast('/')
        if (resolved.substringAfterLast('/') != tail) return false
        return when {
            path.startsWith("/sys/class/devfreq/") -> resolved.endsWith("/devfreq/" + path.removePrefix("/sys/class/devfreq/"))
            path.startsWith("/sys/class/kgsl/kgsl-3d0/") -> resolved.contains("/kgsl/kgsl-3d0/") || resolved.contains("/kgsl-3d0/")
            path.startsWith("/sys/class/thermal/") -> resolved.endsWith("/" + path.removePrefix("/sys/class/thermal/"))
            path.startsWith("/sys/class/power_supply/battery/") -> resolved.endsWith("/power_supply/battery/$tail")
            path.startsWith("/sys/block/") -> resolved.endsWith("/" + path.removePrefix("/sys/block/"))
            path.startsWith("/sys/devices/system/cpu/cpu") -> resolved.startsWith("/sys/devices/system/cpu/cpufreq/policy")
            else -> false
        }
    }
}
