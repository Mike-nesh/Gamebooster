package com.thapp.gamebooster.privileged.command

import com.thapp.gamebooster.core.command.TuningSpec

/** argv is consumed directly by ProcessBuilder, with no shell interpreter. */
object CommandArguments {
    fun of(command: SystemCommand): List<String> = when (command) {
        SystemCommand.HardwareInventory, SystemCommand.RootVersion -> error("Inspection requires validated runtime")
        is SystemCommand.InspectCapability -> command.query.arguments
        is SystemCommand.ReadValue -> read(command.key)
        is SystemCommand.ApplyValue -> write(command.value)
        is SystemCommand.RestoreValue -> write(command.value)
        is SystemCommand.RestoreDisplay -> listOf("wm", if (command.density) "density" else "size", command.value)
        is SystemCommand.GameConfigs -> listOf("cmd", "game", "list-configs", command.pkg.value)
        is SystemCommand.PackageDump -> listOf("dumpsys", "package", command.pkg.value)
        is SystemCommand.GraphicsInfo -> listOf("dumpsys", "gfxinfo", command.pkg.value)
        is SystemCommand.ProcessId -> listOf("pidof", command.pkg.value)
        is SystemCommand.SurfaceLatency -> listOf("dumpsys", "SurfaceFlinger", "--latency", command.layer)
        SystemCommand.SurfaceLayers -> listOf("dumpsys", "SurfaceFlinger", "--list")
        SystemCommand.CurrentUser -> listOf("am", "get-current-user")
        SystemCommand.Identity -> listOf("id")
        SystemCommand.SelinuxStatus -> listOf("getenforce")
        SystemCommand.WmSize -> listOf("wm", "size")
        SystemCommand.WmDensity -> listOf("wm", "density")
        SystemCommand.BackgroundNetworkRules -> listOf("cmd", "netpolicy", "list", "restrict-background-blacklist")
        SystemCommand.IdleWhitelist -> listOf("cmd", "deviceidle", "whitelist")
        is SystemCommand.ReadNode, is SystemCommand.ListNodes ->
            error("File operation requires canonical path validation")
        is SystemCommand.StartNativeDaemon ->
            error("Native daemon deployment requires privileged runtime")
    }

    private fun read(key: SettingKey): List<String> = when {
        key is SettingKey.Node -> error("Node must be canonicalized")
        key.raw == "radio:bluetooth" -> listOf("dumpsys", "bluetooth_manager")
        else -> TuningSpec.read(key.raw).split(' ').also { require(it.none { word -> word.contains('|') }) }
    }

    private fun write(value: SettingValue): List<String> {
        val key = value.key.raw
        require(!key.startsWith('/')) { "Node must be canonicalized" }
        val raw = value.raw
        val namespace = when (key) { in TuningSpec.systemKeys -> "system"; in TuningSpec.secureKeys -> "secure"; else -> "global" }
        return when {
            key.startsWith("game:") -> listOf("cmd", "game", "mode", raw, key.substringAfter(':'))
            key.startsWith("overlay:") -> if (raw == "null") listOf("device_config", "delete", "game_overlay", key.substringAfter(':'))
                else listOf("device_config", "put", "game_overlay", key.substringAfter(':'), raw)
            key.startsWith("standby:") -> key.split(':').let { listOf("am", "set-standby-bucket", "--user", it[1], it[2], raw) }
            key.startsWith("idle:") -> listOf("cmd", "deviceidle", "whitelist", (if (raw == "1") "+" else "-") + key.substringAfter(':'))
            key == "wm:density" -> listOf("wm", "density", raw)
            key == "radio:nfc" -> listOf("cmd", "nfc", if (raw == "1") "enable-nfc" else "disable-nfc")
            key == "radio:bluetooth" -> listOf("cmd", "bluetooth_manager", if (raw == "1") "enable" else "disable")
            raw == "null" -> listOf("settings", "delete", namespace, key)
            else -> listOf("settings", "put", namespace, key, raw)
        }
    }
}
