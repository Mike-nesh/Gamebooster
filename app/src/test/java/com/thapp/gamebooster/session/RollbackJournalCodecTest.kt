package com.thapp.gamebooster.session

import org.junit.Assert.assertEquals
import org.junit.Test

class RollbackJournalCodecTest {
    @Test fun preservesEveryEntryAndItsOrder() {
        val entries = listOf(
            RollbackJournalEntry("one", "Resolution", "wm size 900x1600", 20L, "snapshot-a"),
            RollbackJournalEntry("two", "DNS", "settings put global private_dns_mode off", 10L, "snapshot-a"),
        )
        assertEquals(entries, RollbackJournalCodec.decode(RollbackJournalCodec.encode(entries)))
    }
    @Test fun standardBase64RemainsCompatibleWithExistingJournals() {
        val entry = RollbackJournalEntry("f", "foobar", "foo", 1L)
        val expected = "rollback-journal-v1\nZg==|1|Zm9vYmFy|Zm9v|"
        assertEquals(expected, RollbackJournalCodec.encode(listOf(entry)))
        assertEquals(listOf(entry), RollbackJournalCodec.decode(expected))
    }
    @Test(expected = IllegalArgumentException::class)
    fun malformedBase64IsRejected() {
        RollbackJournalCodec.decode("rollback-journal-v1\n@@@=|1|Zm9v|Zm9v|")
    }
    @Test fun emptyJournalRoundTrips() {
        assertEquals(emptyList<RollbackJournalEntry>(), RollbackJournalCodec.decode(RollbackJournalCodec.encode(
            emptyList())))
    }
    @Test fun doesNotConfuseDelimitersOrUnicodeWithStructure() {
        val entry = RollbackJournalEntry("id", "Resolucion | prueba\nsegunda linea", "unknown; \ncomando", 1L)
        assertEquals(listOf(entry), RollbackJournalCodec.decode(RollbackJournalCodec.encode(listOf(entry))))
    }
    @Test(expected = IllegalArgumentException::class) fun corruptJournalIsNotSilentlyTreatedAsEmpty() {
        RollbackJournalCodec.decode("rollback-journal-v1\nbroken")
    }
    @Test(expected = IllegalArgumentException::class) fun unknownVersionIsRejected() {
        RollbackJournalCodec.decode("rollback-journal-v999")
    }
    @Test(expected = IllegalArgumentException::class) fun duplicateTicketsAreRejected() {
        val entry = RollbackJournalEntry("id", "label", "wm size reset", 1L)
        RollbackJournalCodec.encode(listOf(entry, entry))
    }
}
