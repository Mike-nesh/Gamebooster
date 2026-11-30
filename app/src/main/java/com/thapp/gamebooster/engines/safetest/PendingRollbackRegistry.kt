package com.thapp.gamebooster.engines.safetest

import com.thapp.gamebooster.presentation.AppStrings
import com.thapp.gamebooster.R

class PendingRollbackRegistry<T>(private val strings: AppStrings) {
    private val entries = linkedMapOf<String, T>()

    @Synchronized fun register(ticketId: String, value: T) {
        require(ticketId.isNotBlank()) { strings.get(R.string.lowlevel_message_empty_ticket_30) }
        check(ticketId !in entries) { strings.get(R.string.lowlevel_message_ticket_already_exists_31) }
        entries[ticketId] = value
    }
    @Synchronized fun take(ticketId: String): T? = entries.remove(ticketId)
    @Synchronized fun snapshot(): Map<String, T> = entries.toMap()
    @Synchronized fun contains(ticketId: String): Boolean = ticketId in entries
}
