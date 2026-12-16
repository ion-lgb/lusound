package app.lusound.data

import android.content.Context
import java.io.File
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Disk-backed cache for extracted local album artwork and downloaded cover images,
 * deduplicated by SHA-256 hash. Ported from upstream SonoraData `ArtworkCache`.
 */
class ArtworkCache(val directory: File) {
    constructor(context: Context) : this(File(context.applicationContext.filesDir, "artwork_cache"))

    init {
        if (!directory.exists()) {
            directory.mkdirs()
        }
    }

    /** Stores raw image bytes deduplicated by SHA-256 hash and returns the cached file path. */
    suspend fun store(bytes: ByteArray, preferredExtension: String? = null): String = withContext(Dispatchers.IO) {
        ensureDirectory()
        val hashHex = sha256Hex(bytes)
        val ext = preferredExtension ?: detectExtension(bytes)
        val destination = File(directory, "$hashHex.$ext")
        if (!destination.isFile) {
            writeAtomically(destination, bytes)
        }
        destination.absolutePath
    }

    /** Returns the deterministic cache path for a logical string key (e.g., remote cover URL). */
    fun cachedFileForKey(key: String, ext: String = "jpg"): File {
        val hashHex = sha256Hex(key.toByteArray(Charsets.UTF_8))
        return File(directory, "$hashHex.$ext")
    }

    suspend fun clearCache() = withContext(Dispatchers.IO) {
        directory.listFiles()?.forEach { file ->
            if (file.isFile) file.delete()
        }
    }

    private fun ensureDirectory() {
        if (!directory.exists()) {
            directory.mkdirs()
        }
    }

    private fun writeAtomically(destination: File, bytes: ByteArray) {
        val tmp = File(directory, "${destination.name}.tmp")
        try {
            tmp.writeBytes(bytes)
            try {
                Files.move(tmp.toPath(), destination.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(tmp.toPath(), destination.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
        } finally {
            if (tmp.exists()) tmp.delete()
        }
    }

    companion object {
        fun sha256Hex(bytes: ByteArray): String {
            val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
            return digest.joinToString("") { "%02x".format(it) }
        }

        fun detectExtension(bytes: ByteArray): String {
            if (bytes.size >= 4 &&
                bytes[0] == 0x89.toByte() &&
                bytes[1] == 0x50.toByte() &&
                bytes[2] == 0x4E.toByte() &&
                bytes[3] == 0x47.toByte()
            ) {
                return "png"
            }
            if (bytes.size >= 4 &&
                bytes[0] == 0x52.toByte() &&
                bytes[1] == 0x49.toByte() &&
                bytes[2] == 0x46.toByte() &&
                bytes[3] == 0x46.toByte()
            ) {
                return "webp"
            }
            return "jpg"
        }
    }
}
