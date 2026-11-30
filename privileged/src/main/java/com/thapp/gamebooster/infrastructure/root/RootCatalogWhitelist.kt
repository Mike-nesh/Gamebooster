package com.thapp.gamebooster.infrastructure.root

import com.thapp.gamebooster.privileged.command.SystemCommand

object RootCatalogWhitelist {
    fun canRead(command: SystemCommand): Boolean = when (command) {
        SystemCommand.Identity,
        SystemCommand.SelinuxStatus,
        SystemCommand.WmDensity,
        SystemCommand.WmSize,
        SystemCommand.HardwareInventory,
        SystemCommand.RootVersion,
        is SystemCommand.InspectCapability,
        is SystemCommand.ReadValue,
        is SystemCommand.ReadNode,
        is SystemCommand.ListNodes,
        is SystemCommand.GameConfigs,
        is SystemCommand.PackageDump,
        is SystemCommand.GraphicsInfo,
        is SystemCommand.ProcessId,
        SystemCommand.SurfaceLayers,
        is SystemCommand.SurfaceLatency,
        SystemCommand.CurrentUser,
        SystemCommand.BackgroundNetworkRules,
        SystemCommand.IdleWhitelist -> true
        else -> false
    }

    fun canMutate(command: SystemCommand): Boolean = when (command) {
        is SystemCommand.ApplyValue,
        is SystemCommand.RestoreValue,
        is SystemCommand.StartNativeDaemon -> true
        is SystemCommand.RestoreDisplay -> true
        else -> false
    }
}
