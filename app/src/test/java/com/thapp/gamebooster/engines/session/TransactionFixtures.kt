package com.thapp.gamebooster.engines.session

internal class TransactionJournal : TuningJournal {
    var entries = emptyList<TuningEntry>()
    var fail = false
    override fun load() = entries
    override fun save(entries: List<TuningEntry>) { if (fail) error("disk full"); this.entries = entries.toList() }
}
internal class TransactionTransport(val journal: TransactionJournal) : TuningTransport {
    val values = mutableMapOf("peak_refresh_rate" to "null", "min_refresh_rate" to "60.0")
    val writes = mutableListOf<Pair<String, String>>()
    var denied: String? = null
    var offline = false
    override suspend fun read(key: String) = if (offline) null else values[key]
    override suspend fun write(key: String, value: String): Boolean {
        check(journal.entries.any { it.key == key })
        if (key == denied || offline) return false
        writes += key to value
        values[key] = value
        return true
    }
}
