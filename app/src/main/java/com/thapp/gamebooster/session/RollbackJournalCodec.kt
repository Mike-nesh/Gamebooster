package com.thapp.gamebooster.session

import com.thapp.gamebooster.infrastructure.persistence.rollback.RollbackJournalStringCodec

object RollbackJournalCodec {
    fun encode(entries: List<RollbackJournalEntry>): String =
        RollbackJournalStringCodec.encode(entries)

    fun decode(raw: String): List<RollbackJournalEntry> =
        RollbackJournalStringCodec.decode(raw)
}
