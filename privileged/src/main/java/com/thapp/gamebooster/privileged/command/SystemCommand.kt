package com.thapp.gamebooster.privileged.command

import com.thapp.gamebooster.core.command.SessionMutationPolicy
import com.thapp.gamebooster.core.command.SurfaceFrameParser

/** Execution accepts only this closed model; there is deliberately no raw-shell variant. */
sealed class SystemCommand {
    data object HardwareInventory : SystemCommand()
    data object RootVersion : SystemCommand()
    data class InspectCapability(val query: CapabilityQuery) : SystemCommand()
    data class ReadValue(val key: SettingKey) : SystemCommand()
    data class ApplyValue(val value: SettingValue) : SystemCommand() {
        init { require(SessionMutationPolicy.canApply(value.key.raw)) { "Retired setting: ${value.key.raw}" } }
    }
    class RestoreValue internal constructor(val value: SettingValue) : SystemCommand()
    data class ReadNode(val path: NodePath) : SystemCommand()
    data class ListNodes(val directory: Directory) : SystemCommand()
    data class GameConfigs(val pkg: PackageName) : SystemCommand()
    data class PackageDump(val pkg: PackageName) : SystemCommand()
    data class GraphicsInfo(val pkg: PackageName) : SystemCommand()
    data class ProcessId(val pkg: PackageName) : SystemCommand()
    data object SurfaceLayers : SystemCommand()
    data class SurfaceLatency(val layer: String) : SystemCommand() { init { require(!layer.contains("..") && SurfaceFrameParser.validLayer(layer)) } }
    data object CurrentUser : SystemCommand()
    data object Identity : SystemCommand()
    data object SelinuxStatus : SystemCommand()
    data object WmSize : SystemCommand()
    data object WmDensity : SystemCommand()
    data object BackgroundNetworkRules : SystemCommand()
    data object IdleWhitelist : SystemCommand()
    data class StartNativeDaemon(val abi: String, val clientUid: Int) : SystemCommand() {
        init {
            require(abi in setOf("arm64-v8a", "armeabi-v7a", "x86_64", "x86"))
            require(clientUid >= 10_000)
        }
    }
    class RestoreDisplay internal constructor(val density: Boolean, val value: String) : SystemCommand() {
        init { require(value == "reset" || if (density) value.toIntOrNull() in 72..1000 else CommandValidator.validateResolution(value)) }
    }
    enum class Directory(val path: String, val pattern: String, val absolute: Boolean) {
        CPU("/sys/devices/system/cpu/cpufreq", "policy[0-9]+", true),
        GPU("/sys/class/devfreq", "[A-Za-z0-9_.:+,-]+", true),
        THERMAL("/sys/class/thermal", "thermal_zone[0-9]+", false)
    }
    val requiresRoot: Boolean get() = when (this) {
        RootVersion, is StartNativeDaemon -> true
        is ApplyValue -> com.thapp.gamebooster.core.command.TuningSpec.isRoot(value.key.raw)
        is RestoreValue -> com.thapp.gamebooster.core.command.TuningSpec.isRoot(value.key.raw)
        else -> false // Read permissions are probed on the selected channel, never by escalating.
    }
    val isMutation: Boolean get() =
        this is ApplyValue || this is RestoreValue || this is RestoreDisplay ||
            this is StartNativeDaemon
    val description: String get() = when (this) {
        is ReadValue -> "ReadValue ${key.raw}"
        is ApplyValue -> "ApplyValue ${value.key.raw}=${value.raw}"
        is RestoreValue -> "RestoreValue ${value.key.raw}=${value.raw}"
        is ReadNode -> "ReadNode ${path.value}"
        is ListNodes -> "ListNodes ${directory.path}"
        is StartNativeDaemon -> "StartNativeDaemon $abi uid=$clientUid"
        else -> javaClass.simpleName
    }
}
