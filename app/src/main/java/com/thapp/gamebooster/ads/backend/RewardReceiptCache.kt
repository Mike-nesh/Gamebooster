package com.thapp.gamebooster.ads.backend

import android.content.Context
import android.provider.Settings
import android.util.AtomicFile
import com.thapp.gamebooster.infrastructure.monetization.AesReceiptVault
import com.thapp.gamebooster.infrastructure.monetization.ReceiptFileReader
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton
import org.json.JSONObject

@Singleton
class RewardReceiptCache @Inject constructor(
    @ApplicationContext private val context: Context,
    private val vault: AesReceiptVault,
) {
    data class Cached(
        val envelope: JSONObject,
        val nonce: String,
        val started: Long,
    )

    private val file by lazy { AtomicFile(File(context.noBackupFilesDir, FILE_NAME)) }

    private fun boot(): Int =
        Settings.Global.getInt(context.contentResolver, Settings.Global.BOOT_COUNT, -1)

    @Synchronized
    fun save(envelope: JSONObject, nonce: String, started: Long) {
        val boot = boot()
        if (boot < 0) return
        val plaintext = JSONObject()
            .put("v", 1)
            .put("boot", boot)
            .put("started", started)
            .put("nonce", nonce)
            .put("envelope", envelope)
            .toString()
            .toByteArray(Charsets.UTF_8)
        val bytes = vault.seal(plaintext)
        val output = file.startWrite()
        try {
            output.write(bytes)
            file.finishWrite(output)
        } catch (error: Exception) {
            file.failWrite(output)
            throw error
        }
    }

    @Synchronized
    fun load(): Cached? {
        if (!file.baseFile.exists() && !File(file.baseFile.path + ".bak").exists()) return null
        val outer = file.openRead().use { input ->
            ReceiptFileReader.readBounded(input, AesReceiptVault.MAX_ENVELOPE_BYTES)
        }
        val value = JSONObject(String(vault.open(outer), Charsets.UTF_8))
        val boot = boot()
        if (boot < 0 || value.getInt("v") != 1 || value.getInt("boot") != boot) return null
        return Cached(
            value.getJSONObject("envelope"),
            value.getString("nonce"),
            value.getLong("started"),
        )
    }

    companion object {
        const val FILE_NAME = "reward_receipt_v2.bin"
    }
}
