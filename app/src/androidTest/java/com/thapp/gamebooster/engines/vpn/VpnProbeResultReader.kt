package com.thapp.gamebooster.engines.vpn

import android.net.Uri
import androidx.test.platform.app.InstrumentationRegistry

/**
 * Retrieves only whitelisted disposable-lab results via a signature-guarded
 * ContentProvider. No shell run-as (blocked by Xiaomi SELinux), no private
 * filesystem access, and no other app data.
 */
internal object VpnProbeResultReader {
    private const val ORIGINAL = "com.thapp.gamebooster.vpnprobe"
    private val TEST_PACKAGES = setOf(
        ORIGINAL, "$ORIGINAL.laballow", "$ORIGINAL.labblock",
    )
    private val TEST_KEYS = setOf(
        "result", "advanced", "http3", "stress",
        "stress2", "stress4", "stress8small", "udp_echo",
    )

    private data class Entry(val result: String?, val completedAt: Long?)

    private fun snapshot(packageName: String, key: String): Entry {
        require(packageName in TEST_PACKAGES) { "Not a disposable test package" }
        require(key in TEST_KEYS) { "Unknown test result key" }
        val uri = Uri.Builder()
            .scheme("content")
            .authority("$packageName.results")
            .appendPath(key)
            .build()
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val cursor = context.contentResolver.query(uri, null, null, null, null)
            ?: error("Trusted VPN probe provider unavailable: $packageName")
        cursor.use {
            if (!it.moveToFirst()) return Entry(null, null)
            val value = if (it.isNull(0)) null else it.getString(0)
            val completed = if (it.isNull(1)) null else it.getLong(1)
            return Entry(value, completed)
        }
    }

    fun result(key: String): String? = result(ORIGINAL, key)
    fun result(packageName: String, key: String): String? =
        snapshot(packageName, key).result

    fun completedAt(key: String): Long? = completedAt(ORIGINAL, key)
    fun completedAt(packageName: String, key: String): Long? =
        snapshot(packageName, key).completedAt
}
