package com.thapp.gamebooster.engines.session

import com.thapp.gamebooster.R

import android.content.Context
import android.util.AtomicFile
import com.thapp.gamebooster.core.command.TuningSpec
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class TuningJournalStore @Inject constructor(@ApplicationContext private val context: Context) : TuningJournal {
    internal val transactionMutex = kotlinx.coroutines.sync.Mutex()
    private val file = AtomicFile(File(context.noBackupFilesDir, "tuning-recovery.v1"))

    @Volatile private var corruption: String? = null

    override fun corruptionReport(): String? = corruption

    @Synchronized override fun load(): List<TuningEntry> {
        if (!file.baseFile.exists() && !File(file.baseFile.path + ".bak").exists()) return emptyList()
        return try {
            DataInputStream(file.openRead()).use { input ->
                require(input.readInt() == 1) { context.getString(R.string.policy_message_unknown_recovery_version_8) }
                val count = input.readInt()
                require(count in 0..128)
                val entries = List(count) {
                    TuningEntry(input.readUTF(), input.readUTF(), input.readUTF(), input.readInt())
                }
                require(entries.map { it.key }.distinct().size == entries.size) { context.getString(R.string
                    .policy_message_duplicate_keys_9) }
                require(entries.all { TuningSpec.validValue(it.key, it.before) && TuningSpec.validValue(it.key,
                    it.requested) }) {
                    context.getString(R.string.policy_message_invalid_recovery_state_10)
                }
                require(input.read() == -1) { context.getString(R.string.policy_message_unexpected_journal_data_11) }
                corruption = null
                entries
            }
        } catch (error: Exception) {
            // Requisito: "Conservar registros corruptos para diagnóstico."
            android.util.Log.e("TuningJournalStore", "Error loading journal, keeping corrupted backup", error)
            corruption = "${error.javaClass.simpleName}: ${error.message}"
            // Keep the original in place so corruption remains detectable after process restart.
            emptyList()
        }
    }

    @Synchronized override fun save(entries: List<TuningEntry>) {
        // A reconstructed store has no in-memory corruption flag yet. Inspect
        // durable state before opening a writer, including AtomicFile backups.
        load()
        check(corruption == null) { context.getString(R.string
            .policy_message_a_corrupt_journal_cannot_be_overwritten_15) }
        require(entries.size <= 128 && entries.map { it.key }.distinct().size == entries.size)
        val stream = file.startWrite()
        try {
            val output = DataOutputStream(stream)
            output.writeInt(1)
            output.writeInt(entries.size)
            entries.forEach {
                require(TuningSpec.validValue(it.key, it.before) && TuningSpec.validValue(it.key, it.requested))
                output.writeUTF(it.key)
                output.writeUTF(it.before)
                output.writeUTF(it.requested)
                output.writeInt(it.boot)
            }
            output.flush()
            stream.fd.sync()
            file.finishWrite(stream)
            check(load() == entries) { context.getString(R.string
                .policy_message_recovery_journal_write_could_not_be_verified_16) }
        } catch (error: Exception) {
            file.failWrite(stream)
            throw error
        }
    }
}
