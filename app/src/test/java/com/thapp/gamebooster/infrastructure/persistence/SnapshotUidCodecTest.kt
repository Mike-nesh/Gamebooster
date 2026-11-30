package com.thapp.gamebooster.infrastructure.persistence

import org.junit.Assert.assertEquals
import org.junit.Test

class SnapshotUidCodecTest {
    @Test
    fun roundTripsUnorderedUids() {
        val original = setOf(20001, 10001, 30001)
        assertEquals(original, SnapshotUidCodec.decode(SnapshotUidCodec.encode(original)))
    }
}
