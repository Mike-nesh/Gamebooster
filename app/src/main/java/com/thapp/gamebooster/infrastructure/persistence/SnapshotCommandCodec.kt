package com.thapp.gamebooster.infrastructure.persistence

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream

object SnapshotCommandCodec {
    fun encode(commands: List<String>): ByteArray {
        require(commands.size <= 100_000)
        val output = ByteArrayOutputStream()
        DataOutputStream(output).use { stream ->
            stream.writeInt(commands.size)
            commands.forEach { command ->
                val bytes = command.toByteArray(Charsets.UTF_8)
                require(bytes.size <= 1_048_576)
                stream.writeInt(bytes.size)
                stream.write(bytes)
            }
        }
        return output.toByteArray()
    }

    fun decode(bytes: ByteArray): List<String> =
        DataInputStream(ByteArrayInputStream(bytes)).use { stream ->
            val size = stream.readInt()
            require(size in 0..100_000)
            val commands = ArrayList<String>(size)
            repeat(size) {
                val length = stream.readInt()
                require(length in 0..1_048_576 && length <= stream.available())
                val value = ByteArray(length)
                stream.readFully(value)
                commands.add(String(value, Charsets.UTF_8))
            }
            require(stream.available() == 0)
            commands
        }
}
