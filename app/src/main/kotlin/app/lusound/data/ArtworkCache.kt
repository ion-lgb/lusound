package app.lusound.data

import android.content.Context
import java.io.File
import java.io.IOException
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request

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

    /** Downloads and caches a remote cover image using platform-appropriate Referer headers. */
    suspend fun fetchAndCache(url: String, httpClient: OkHttpClient): String? = withContext(Dispatchers.IO) {
        val parsedUrl = url.toHttpUrlOrNull() ?: return@withContext null
        for (ext in listOf("jpg", "png", "webp")) {
            val existing = cachedFileForKey(url, ext)
            if (existing.isFile) return@withContext existing.absolutePath
        }

        val reqBuilder = Request.Builder()
            .url(parsedUrl)
            .header("User-Agent", DEFAULT_USER_AGENT)
        val host = parsedUrl.host.lowercase(Locale.US)
        when {
            "gtimg.cn" in host || "qq.com" in host -> reqBuilder.header("Referer", "https://y.qq.com/")
            "126.net" in host || "163.com" in host -> reqBuilder.header("Referer", "https://music.163.com/")
            "kuwo.cn" in host -> reqBuilder.header("Referer", "https://www.kuwo.cn/")
        }

        try {
            httpClient.newCall(reqBuilder.build()).execute().use { response ->
                if (!response.isSuccessful) return@withContext null
                val bytes = response.body.bytes()
                if (bytes.isEmpty()) return@withContext null
                ensureDirectory()
                val ext = detectExtension(bytes)
                val dest = cachedFileForKey(url, ext)
                if (!dest.isFile) {
                    writeAtomically(dest, bytes)
                }
                dest.absolutePath
            }
        } catch (_: IOException) {
            null
        }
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
        private const val DEFAULT_USER_AGENT =
            "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36"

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
