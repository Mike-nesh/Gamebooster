package com.thapp.gamebooster.engines.vpn.relay

import java.io.IOException
import java.nio.ByteBuffer
import java.nio.channels.WritableByteChannel
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class TunReplyQueueWriteTest {
    @Test
    fun partialChannelWritesCompleteOnePacket() {
        val channel = PartialWriteChannel(maxWrite = 137)
        val original = ByteArray(8192) { (it and 0xff).toByte() }
        val packet = ByteBuffer.wrap(original)

        assertEquals(original.size, writeTunPacketFully(channel, packet))

        assertEquals(original.size, packet.position())
        assertEquals(original.size, channel.output.size)
        assertArrayEquals(original, channel.output.toByteArray())
    }

    @Test
    fun noProgressWriteFailsClosed() {
        val packet = ByteBuffer.wrap(byteArrayOf(1, 2, 3))

        try {
            writeTunPacketFully(NoProgressChannel(), packet)
            throw AssertionError("No-progress write should fail")
        } catch (error: IOException) {
            assertEquals("TUN IP datagram write made no progress.", error.message)
        }
    }

    private class PartialWriteChannel(private val maxWrite: Int) :
        WritableByteChannel {
        val output = ByteArrayOutput()
        private var open = true

        override fun isOpen(): Boolean = open

        override fun close() {
            open = false
        }

        override fun write(source: ByteBuffer): Int {
            val written = minOf(source.remaining(), maxWrite)
            repeat(written) { output.write(source.get().toInt() and 0xff) }
            return written
        }
    }

    private class NoProgressChannel : WritableByteChannel {
        private var open = true
        override fun isOpen(): Boolean = open
        override fun close() { open = false }
        override fun write(source: ByteBuffer): Int = 0
    }

    private class ByteArrayOutput {
        private val bytes = mutableListOf<Byte>()
        val size: Int get() = bytes.size
        fun write(value: Int) { bytes.add(value.toByte()) }
        fun toByteArray(): ByteArray = bytes.toByteArray()
    }
}
