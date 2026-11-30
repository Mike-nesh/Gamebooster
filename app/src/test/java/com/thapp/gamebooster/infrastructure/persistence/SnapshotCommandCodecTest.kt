package com.thapp.gamebooster.infrastructure.persistence

import org.junit.Assert.assertEquals
import org.junit.Test

class SnapshotCommandCodecTest {
    @Test
    fun roundTripsWhitespaceUnicodeAndNewlines() {
        val original = listOf("  restore state  ", "línea uno\nlínea dos", "")
        assertEquals(original, SnapshotCommandCodec.decode(SnapshotCommandCodec.encode(original)))
    }
}
