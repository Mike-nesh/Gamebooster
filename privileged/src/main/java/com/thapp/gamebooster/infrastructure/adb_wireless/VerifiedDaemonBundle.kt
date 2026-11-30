package com.thapp.gamebooster.infrastructure.adb_wireless

import android.content.Context
import android.os.Build
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.FileNotFoundException
import java.security.MessageDigest
import java.util.Properties
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Signed-APK asset verifier for deployment through the ADB TLS transport.
 * Never executes code from app-private storage (Android 10+ W^X).
 * The caller must deploy it through an authenticated privileged channel.
 */
data class VerifiedDaemonBinary(
    val file: File,
    val abi: String,
    val sha256: String,
    val bytes: Long,
)

@Singleton
class VerifiedDaemonBundle @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    private val lock = Any()

    fun extractForDevice(): VerifiedDaemonBinary = synchronized(lock) {
        val abi = Build.SUPPORTED_ABIS.firstOrNull { it in SUPPORTED_ABIS }
            ?: throw UnsupportedOperationException(
                "No existe binario del daemon para los ABI del dispositivo.",
            )
        val properties = Properties().apply {
            context.assets.open("$BUNDLE_ROOT/manifest.properties").use { load(it) }
        }
        if (properties.getProperty("format") != "GBD1" ||
            properties.getProperty("minSdk") != "24") {
            throw SecurityException("Manifiesto nativo no reconocido.")
        }
        val expectedHash = properties.getProperty("sha256.$abi")
            ?.lowercase() ?: throw FileNotFoundException("Sin firma para ABI $abi")
        if (!expectedHash.matches(Regex("[0-9a-f]{64}"))) {
            throw SecurityException("Digest inválido para $abi")
        }
        val expectedSize = properties.getProperty("size.$abi")?.toLongOrNull()
            ?.takeIf { it in 1..MAX_BINARY_BYTES }
            ?: throw SecurityException("Tamaño de binario inválido para $abi")

        val privateDirectory = File(context.noBackupFilesDir, "gb_verified_daemon")
        if (!privateDirectory.isDirectory && !privateDirectory.mkdirs()) {
            throw SecurityException("No fue posible crear el directorio privado.")
        }
        val destination = File(privateDirectory,
            "gb_masterd_${abi}_${expectedHash.take(16)}")
        if (destination.isFile &&
            destination.length() == expectedSize &&
            sha256(destination) == expectedHash &&
            validElf(destination, abi)) {
            return@synchronized VerifiedDaemonBinary(
                destination, abi, expectedHash, expectedSize)
        }

        val pending = File.createTempFile(".daemon-", ".pending", privateDirectory)
        try {
            var bytes = 0L
            val digest = MessageDigest.getInstance("SHA-256")
            context.assets.open("$BUNDLE_ROOT/$abi/gb_masterd").use { input ->
                FileOutputStream(pending).use { output ->
                    val buffer = ByteArray(8192)
                    while (true) {
                        val count = input.read(buffer)
                        if (count == -1) break
                        bytes += count
                        if (bytes > MAX_BINARY_BYTES)
                            throw SecurityException("El daemon supera el límite permitido.")
                        output.write(buffer, 0, count)
                        digest.update(buffer, 0, count)
                    }
                    output.fd.sync()
                }
            }
            val actualHash = digest.digest().joinToString("") {
                "%02x".format(it.toInt() and 0xff)
            }
            if (bytes != expectedSize || actualHash != expectedHash ||
                !validElf(pending, abi)) {
                throw SecurityException("El daemon no coincide con el APK firmado.")
            }
            if (destination.exists() && !destination.delete())
                throw SecurityException("No se pudo reemplazar una copia anterior.")
            if (!pending.renameTo(destination))
                throw SecurityException("El despliegue privado no fue atómico.")
            if (!destination.setReadable(false, false) ||
                !destination.setReadable(true, true) ||
                !destination.setWritable(true, true)) {
                destination.delete()
                throw SecurityException("No se pudieron restringir permisos del archivo.")
            }
            VerifiedDaemonBinary(destination, abi, expectedHash, expectedSize)
        } finally {
            pending.delete()
        }
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        FileInputStream(file).use { input ->
            val buffer = ByteArray(8192)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        return digest.digest().joinToString("") {
            "%02x".format(it.toInt() and 0xff)
        }
    }

    private fun validElf(file: File, abi: String): Boolean {
        if (!file.isFile || file.length() < 20) return false
        val header = ByteArray(20)
        FileInputStream(file).use { if (it.read(header) != 20) return false }
        val elfType = (header[16].toInt() and 255) or
            ((header[17].toInt() and 255) shl 8)
        val elfClass = if (abi == "arm64-v8a" || abi == "x86_64") 2 else 1
        val machine = (header[18].toInt() and 255) or
            ((header[19].toInt() and 255) shl 8)
        val expectedMachine = when (abi) {
            "arm64-v8a" -> 183
            "armeabi-v7a" -> 40
            "x86_64" -> 62
            "x86" -> 3
            else -> return false
        }
        return header[0] == 0x7f.toByte() &&
            header[1] == 'E'.code.toByte() &&
            header[2] == 'L'.code.toByte() &&
            header[3] == 'F'.code.toByte() &&
            header[4] == elfClass.toByte() &&
            header[5] == 1.toByte() && elfType == 3 &&
            machine == expectedMachine
    }

    private companion object {
        const val BUNDLE_ROOT = "gamebooster-daemon-v2"
        const val MAX_BINARY_BYTES = 32L * 1024L * 1024L
        val SUPPORTED_ABIS = setOf("arm64-v8a", "armeabi-v7a", "x86_64", "x86")
    }
}
