package com.thapp.gamebooster.privileged.command

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream

/** Closed, versioned IPC grammar. Decode revalidates all parameters in the privileged process. */
object CommandWire {
    fun encode(command: SystemCommand): ByteArray = ByteArrayOutputStream().also { bytes ->
        DataOutputStream(bytes).use { out ->
            out.writeInt(WIRE_VERSION)
            val parts = when (command) {
                SystemCommand.HardwareInventory -> listOf("inspection", "hardware")
                SystemCommand.RootVersion -> listOf("inspection", "root_version")
                is SystemCommand.InspectCapability -> listOf("capability", command.query.name)
                is SystemCommand.ReadValue -> listOf("read", command.key.raw)
                is SystemCommand.ApplyValue -> listOf("apply", command.value.key.raw, command.value.raw)
                is SystemCommand.RestoreValue -> listOf("restore", command.value.key.raw, command.value.raw)
                is SystemCommand.StartNativeDaemon ->
                    listOf("native_daemon", command.abi, command.clientUid.toString())
                is SystemCommand.ReadNode -> listOf("node", command.path.value)
                is SystemCommand.ListNodes -> listOf("list", command.directory.name)
                is SystemCommand.RestoreDisplay -> listOf("display", command.density.toString(), command.value)
                else -> listOf("query", when (command) {
                    is SystemCommand.SurfaceLatency -> "dumpsys SurfaceFlinger --latency '${command.layer}'"
                    else -> CommandArguments.of(command).joinToString(" ")
                })
            }
            out.writeInt(parts.size)
            parts.forEach(out::writeUTF)
        }
    }.toByteArray()

    fun decode(bytes: ByteArray): SystemCommand {
        require(bytes.size in 1..8192)
        return DataInputStream(ByteArrayInputStream(bytes)).use { input ->
            val version = input.readInt().also { require(it in MIN_WIRE_VERSION..WIRE_VERSION) }
            val size = input.readInt().also { require(it in 2..3) }
            val p = List(size) { input.readUTF() }
            require(input.available() == 0)
            when (p[0]) {
                "inspection" -> { require(size == 2); when (p[1]) {
                    "hardware" -> SystemCommand.HardwareInventory
                    "root_version" -> SystemCommand.RootVersion
                    else -> error("Unknown inspection")
                } }
                "capability" -> { require(size == 2); SystemCommand.InspectCapability(CapabilityQuery.valueOf(p[1])) }
                "read" -> { require(size == 2); SystemCommand.ReadValue(SettingKey.of(p[1])) }
                "apply", "restore" -> {
                    require(size == 3)
                    val value = SettingValue.of(SettingKey.of(p[1]), p[2])
                    if (p[0] == "apply") SystemCommand.ApplyValue(value) else SystemCommand.RestoreValue(value)
                }
                "node" -> { require(size == 2); SystemCommand.ReadNode(NodePath.of(p[1])) }
                "list" -> { require(size == 2); SystemCommand.ListNodes(SystemCommand.Directory.valueOf(p[1])) }
                "display" -> { require(size == 3 && p[1] in setOf("true", "false")); SystemCommand.RestoreDisplay(p[1].toBoolean(), p[2]) }
                "native_daemon" -> {
                    require(version >= NATIVE_DAEMON_WIRE_VERSION && size == 3)
                    SystemCommand.StartNativeDaemon(p[1], p[2].toInt())
                }
                "query" -> { require(size == 2); requireNotNull(CommandParser.parse(p[1])).also { require(!it.isMutation) } }
                else -> error("Unknown command kind")
            }
        }
    }

    private const val MIN_WIRE_VERSION = 1
    private const val WIRE_VERSION = 2
    private const val NATIVE_DAEMON_WIRE_VERSION = 2
}
