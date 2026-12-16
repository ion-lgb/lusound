package app.lusound.lyrics

import android.content.Context
import androidx.core.net.toUri
import app.lusound.core.model.LyricDocument
import app.lusound.core.model.LyricPayload
import app.lusound.core.model.Track
import java.io.ByteArrayOutputStream
import java.io.IOException

private const val MAX_LRC_BYTES: Int = 2 * 1024 * 1024

/**
 * Resolves lyrics in 4 priority tiers aligned with the Sonora migration plan:
 * 1. Embedded metadata lyrics on the audio file
 * 2. Sidecar `.lrc` file inside the SAF folder
 * 3. Track's own online platform lyrics
 * 4. Cross-platform fallback lyrics by title + artist
 */
class LyricsCoordinator(
    private val embeddedLyricsReader: suspend (Track) -> String? = { it.embeddedLyrics },
    private val sidecarLrcReader: suspend (Track) -> LyricPayload? = { null },
    private val platformLyricFetcher: suspend (Track) -> LyricPayload? = { null },
    private val crossSourceLyricFetcher: suspend (Track) -> LyricPayload? = { null },
) {
    suspend fun loadLyrics(forTrack: Track): LyricDocument {
        val embedded = embeddedLyricsReader(forTrack)?.trim()?.takeIf { it.isNotEmpty() }
        if (embedded != null) {
            val doc = LrcParser.parse(lrc = embedded, sourceLabel = "内嵌歌词")
            if (!doc.isEmpty) return doc
        }

        val sidecar = sidecarLrcReader(forTrack)
        if (sidecar != null) {
            val doc = LrcParser.parse(sidecar)
            if (!doc.isEmpty) return doc
        }

        val platform = platformLyricFetcher(forTrack)
        if (platform != null) {
            val doc = LrcParser.parse(platform)
            if (!doc.isEmpty) return doc
        }

        val crossSource = crossSourceLyricFetcher(forTrack)
        if (crossSource != null) {
            val doc = LrcParser.parse(crossSource)
            if (!doc.isEmpty) return doc
        }

        return LyricDocument()
    }
}

/** Reads a sidecar `.lrc` referenced in `track.extraMetadata["sidecar_lrc_uri"]` via Android SAF. */
fun readSafSidecarLrc(context: Context, track: Track): LyricPayload? {
    val uriStr = track.extraMetadata["sidecar_lrc_uri"] ?: return null
    val bytes = try {
        context.contentResolver.openInputStream(uriStr.toUri())?.use { stream ->
            val out = ByteArrayOutputStream()
            val buffer = ByteArray(4096)
            var total = 0
            while (true) {
                val read = stream.read(buffer)
                if (read < 0) break
                total += read
                if (total > MAX_LRC_BYTES) return null
                out.write(buffer, 0, read)
            }
            out.toByteArray()
        }
    } catch (_: IOException) {
        null
    } catch (_: SecurityException) {
        null
    } ?: return null

    val text = LrcParser.decodeText(bytes).trim()
    return if (text.isNotEmpty()) LyricPayload(lrc = text, sourceLabel = "本地 LRC") else null
}
