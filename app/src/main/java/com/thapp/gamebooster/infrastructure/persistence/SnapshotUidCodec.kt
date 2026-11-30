package com.thapp.gamebooster.infrastructure.persistence

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream

object SnapshotUidCodec {
    fun encode(uids: Set<Int>): ByteArray {
        require(uids.size <= 100_000)
        val output = ByteArrayOutputStream()
        DataOutputStream(output).use { stream ->
            stream.writeInt(uids.size)
            uids.sorted().forEach(stream::writeInt)
        }
        return output.toByteArray()
    }

    fun decode(bytes: ByteArray): Set<Int> =
        DataInputStream(ByteArrayInputStream(bytes)).use { stream ->
            val size = stream.readInt()
            require(size in 0..100_000)
            val result = LinkedHashSet<Int>(size)
            repeat(size) {
                require(result.add(stream.readInt()))
            }
            require(stream.available() == 0)
            result
        }
}
