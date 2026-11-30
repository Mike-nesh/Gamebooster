package com.thapp.gamebooster.infrastructure.monetization

import java.io.ByteArrayInputStream
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class ReceiptFileReaderTest {
    @Test
    fun readsOnlyWithinAuthenticatedCacheLimit() {
        val expected = ByteArray(8192) { it.toByte() }
        assertArrayEquals(expected, ReceiptFileReader.readBounded(ByteArrayInputStream(expected), 8192))
        assertThrows(IllegalStateException::class.java) {
            ReceiptFileReader.readBounded(ByteArrayInputStream(expected), 4096)
        }
    }
}
