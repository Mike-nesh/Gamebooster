package com.thapp.gamebooster.infrastructure.persistence.rollback

import com.thapp.gamebooster.session.RollbackJournalCodec
import com.thapp.gamebooster.session.RollbackJournalEntry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class RollbackJournalStringCodecTest {
    @Test
    fun keepsExactVersionOneWireFormat() {
        val entry = RollbackJournalEntry("f", "foobar", "foo", 1L)
        val expected = "rollback-journal-v1\nZg==|1|Zm9vYmFy|Zm9v|"
        assertEquals(expected, RollbackJournalStringCodec.encode(listOf(entry)))
        assertEquals(expected, RollbackJournalCodec.encode(listOf(entry)))
        assertEquals(listOf(entry), RollbackJournalStringCodec.decode(expected))
    }

    @Test
    fun retainsOrderAndUnicodeInHistoricalReceipts() {
        val entries = listOf(
            RollbackJournalEntry("primero", "Resolución | prueba", "wm size reset", 21L, "snap-a"),
            RollbackJournalEntry("segundo", "DNS\nrestaurar", "settings put global x 1", 12L),
        )
        assertEquals(entries, RollbackJournalStringCodec.decode(RollbackJournalStringCodec.encode(entries)))
    }

    @Test
    fun rejectsMalformedVersionWithoutErasingEntries() {
        assertThrows(IllegalArgumentException::class.java) {
            RollbackJournalStringCodec.decode("rollback-journal-v3")
        }
        assertThrows(IllegalArgumentException::class.java) {
            RollbackJournalStringCodec.decode("rollback-journal-v1\n@@@=|1|Zm9v|Zm9v|")
        }
    }
}
