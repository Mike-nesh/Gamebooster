package com.thapp.gamebooster.infrastructure.persistence.rollback

import com.thapp.gamebooster.session.RollbackJournalEntry
import java.io.ByteArrayOutputStream

object RollbackJournalStringCodec {

    private const val BASE64_BYTES_PER_GROUP = 3
    private const val BASE64_CHARS_PER_GROUP = 4
    private const val INVALID_REMAINDER = 1
    private const val SECOND_INDEX = 1
    private const val THIRD_INDEX = 2
    private const val FOURTH_INDEX = 3
    private const val TWO_BIT_SHIFT = 2
    private const val FOUR_BIT_SHIFT = 4
    private const val SIX_BIT_SHIFT = 6
    private const val TWO_BIT_MASK = 0x03
    private const val FOUR_BIT_MASK = 0x0F
    private const val SIX_BIT_MASK = 0x3F
    private const val UNSIGNED_BYTE_MASK = 0xFF
    private const val JOURNAL_COLUMN_COUNT = 5
    private const val JOURNAL_LABEL_INDEX = 2
    private const val JOURNAL_COMMAND_INDEX = 3
    private const val JOURNAL_SNAPSHOT_INDEX = 4

    private const val ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"

    private fun encodeText(text: String): String {
        val bytes = text.toByteArray(Charsets.UTF_8)
        val out = StringBuilder(
            ((bytes.size + BASE64_BYTES_PER_GROUP - 1) / BASE64_BYTES_PER_GROUP) * BASE64_CHARS_PER_GROUP)
        for (i in bytes.indices step BASE64_BYTES_PER_GROUP) {
            val a = bytes[i].toInt() and UNSIGNED_BYTE_MASK
            val b = if (i + SECOND_INDEX < bytes.size) bytes[i + SECOND_INDEX].toInt() and UNSIGNED_BYTE_MASK else 0
            val c = if (i + THIRD_INDEX < bytes.size) bytes[i + THIRD_INDEX].toInt() and UNSIGNED_BYTE_MASK else 0
            out.append(ALPHABET[a ushr TWO_BIT_SHIFT])
            out.append(ALPHABET[((a and TWO_BIT_MASK) shl FOUR_BIT_SHIFT) or (b ushr FOUR_BIT_SHIFT)])
            out.append(if (i + SECOND_INDEX < bytes.size) ALPHABET[((b and FOUR_BIT_MASK) shl 2) or (c ushr SIX_BIT_SHIFT)] else '=')
            out.append(if (i + THIRD_INDEX < bytes.size) ALPHABET[c and SIX_BIT_MASK] else '=')
        }
        return out.toString()
    }

    private fun decodeText(text: String): String {
        require(text.length % BASE64_CHARS_PER_GROUP != INVALID_REMAINDER) { "Invalid Base64 length" }
        val padding = (BASE64_CHARS_PER_GROUP - text.length % BASE64_CHARS_PER_GROUP) % BASE64_CHARS_PER_GROUP
        val encoded = text + "=".repeat(padding)
        val out = ByteArrayOutputStream((encoded.length / BASE64_CHARS_PER_GROUP) * BASE64_BYTES_PER_GROUP)
        for (i in encoded.indices step BASE64_CHARS_PER_GROUP) {
            val a = ALPHABET.indexOf(encoded[i])
            val b = ALPHABET.indexOf(encoded[i + SECOND_INDEX])
            val third = encoded[i + THIRD_INDEX]
            val fourth = encoded[i + FOURTH_INDEX]
            val c = if (third == '=') -1 else ALPHABET.indexOf(third)
            val d = if (fourth == '=') -1 else ALPHABET.indexOf(fourth)
            require(a >= 0 && b >= 0 && (third == '=' || c >= 0) &&
                (fourth == '=' || d >= 0) && (third != '=' || fourth == '=') &&
                (i + BASE64_CHARS_PER_GROUP == encoded.length || (third != '=' && fourth != '=')) &&
                (third != '=' || (b and FOUR_BIT_MASK) == 0) &&
                (fourth != '=' || third == '=' || (c and TWO_BIT_MASK) == 0)) { "Invalid Base64 data" }
            out.write((a shl TWO_BIT_SHIFT) or (b ushr FOUR_BIT_SHIFT))
            if (c >= 0) out.write(((b and FOUR_BIT_MASK) shl FOUR_BIT_SHIFT) or (c ushr TWO_BIT_SHIFT))
            if (d >= 0) out.write(((c and TWO_BIT_MASK) shl 6) or d)
        }
        return String(out.toByteArray(), Charsets.UTF_8)
    }

    fun encode(entries: List<RollbackJournalEntry>): String {
        require(entries.map { it.id }.toSet().size == entries.size)
        return (listOf("rollback-journal-v1") + entries.map { entry ->
            require(entry.id.isNotBlank() && entry.command.isNotBlank())
            listOf(
                encodeText(entry.id),
                entry.recordedAtMillis.toString(),
                encodeText(entry.label),
                encodeText(entry.command),
                encodeText(entry.snapshotId.orEmpty()),
            ).joinToString("|")
        }).joinToString("\n")
    }

    fun decode(raw: String): List<RollbackJournalEntry> {
        val rows = raw.split('\n')
        require(rows.firstOrNull() == "rollback-journal-v1") { "Version de registro desconocida" }
        val entries = rows.drop(1).map { row ->
            val fields = row.split('|')
            require(fields.size == JOURNAL_COLUMN_COUNT) { "Registro incompleto; conservar y revisar" }
            val entry = RollbackJournalEntry(
                decodeText(fields[0]),
                decodeText(fields[JOURNAL_LABEL_INDEX]),
                decodeText(fields[JOURNAL_COMMAND_INDEX]),
                fields[1].toLong(),
                decodeText(fields[JOURNAL_SNAPSHOT_INDEX]).ifEmpty { null },
            )
            require(entry.id.isNotBlank() && entry.command.isNotBlank())
            entry
        }
        require(entries.map { it.id }.toSet().size == entries.size) { "Tickets duplicados" }
        return entries
    }
}
