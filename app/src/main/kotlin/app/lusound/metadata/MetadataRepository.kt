package app.lusound.metadata

import android.content.Context
import android.net.Uri
import androidx.core.net.toUri
import androidx.room.withTransaction
import app.lusound.library.LibraryDatabase
import app.lusound.library.Track
import java.io.ByteArrayOutputStream
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

private const val MAX_MANUAL_COVER_BYTES = 5 * 1024 * 1024

/** Serializes metadata requests and stores successes independently from transient lookup failures. */
class MetadataRepository(private val context: Context, private val database: LibraryDatabase) {
    private val mutex = Mutex()
    private val client = MetadataClient()

    suspend fun local(track: Track): TrackMetadata = withContext(Dispatchers.IO) { mutex.withLock { loadLocal(track) } }

    suspend fun searchLyricsCandidates(query: String, track: Track? = null): List<LyricsCandidate> =
        withContext(Dispatchers.IO) { client.searchLyricsCandidates(query, track) }

    suspend fun searchCoverCandidates(query: String, track: Track? = null): List<CoverCandidate> =
        withContext(Dispatchers.IO) { client.searchCoverCandidates(query, track) }

    suspend fun selectManualLyrics(track: Track, text: String, sourceUrl: String?): TrackMetadata =
        withContext(Dispatchers.IO) {
            mutex.withLock {
                val base = loadLocal(track)
                val updated = base.copy(
                    lyrics = text,
                    lyricsSource = MetadataSource.LYRICS_MANUAL,
                    lyricsUrl = sourceUrl,
                    lyricsOffsetMs = 0L,
                    checkedAt = System.currentTimeMillis(),
                    error = null,
                )
                savePresent(updated)
                updated
            }
        }

    suspend fun importManualLyrics(track: Track, uri: Uri): TrackMetadata = withContext(Dispatchers.IO) {
        val raw = readSidecarText(context, uri)
        val usable = usableLyrics(raw) ?: throw IOException("所选文件不包含有效歌词")
        selectManualLyrics(track, usable, null)
    }

    suspend fun selectCoverCandidate(track: Track, candidate: CoverCandidate): TrackMetadata =
        withContext(Dispatchers.IO) {
            val remote = client.downloadCover(candidate)
            mutex.withLock {
                val base = loadLocal(track)
                val savedUri = saveCover(context, candidate.sourceUrl, remote.bytes)
                val updated = base.copy(
                    coverUri = savedUri,
                    coverSource = MetadataSource.COVER_MANUAL,
                    coverUrl = remote.sourceUrl,
                    checkedAt = System.currentTimeMillis(),
                    error = null,
                )
                savePresent(updated)
                updated
            }
        }

    suspend fun importManualCover(track: Track, uri: Uri): TrackMetadata = withContext(Dispatchers.IO) {
        val bytes = readBoundedImageBytes(uri)
        mutex.withLock {
            val base = loadLocal(track)
            val savedUri = saveCover(context, "manual:${track.uri}:${System.currentTimeMillis()}", bytes)
            val updated = base.copy(
                coverUri = savedUri,
                coverSource = MetadataSource.COVER_MANUAL,
                coverUrl = null,
                checkedAt = System.currentTimeMillis(),
                error = null,
            )
            savePresent(updated)
            updated
        }
    }

    suspend fun setLyricsOffset(track: Track, offsetMs: Long): TrackMetadata = withContext(Dispatchers.IO) {
        mutex.withLock {
            val base = loadLocal(track)
            val updated = base.copy(lyricsOffsetMs = clampLyricsOffset(offsetMs))
            savePresent(updated)
            updated
        }
    }

    suspend fun clearManualLyrics(track: Track): TrackMetadata = withContext(Dispatchers.IO) {
        mutex.withLock {
            val existing = database.metadata().get(track.uri)
            if (existing != null && existing.lyricsSource == MetadataSource.LYRICS_MANUAL) {
                savePresent(
                    existing.copy(
                        lyrics = null,
                        lyricsSource = null,
                        lyricsUrl = null,
                        lyricsOffsetMs = 0L,
                        checkedAt = 0L,
                        error = null,
                    ),
                )
            }
            loadLocal(track, forceRead = true)
        }
    }

    suspend fun clearManualCover(track: Track): TrackMetadata = withContext(Dispatchers.IO) {
        mutex.withLock {
            val existing = database.metadata().get(track.uri)
            if (existing != null && existing.coverSource == MetadataSource.COVER_MANUAL) {
                savePresent(
                    existing.copy(
                        coverUri = null,
                        coverSource = null,
                        coverUrl = null,
                        checkedAt = 0L,
                        error = null,
                    ),
                )
            }
            loadLocal(track, forceRead = true)
        }
    }

    /**
     * Merges what the file itself provides with what was already fetched from the network.
     *
     * The rules themselves live in [freshCachedMetadata] and [mergeMetadata], where they are unit
     * tested; this only sequences them around the database and the file read.
     */
    private suspend fun loadLocal(track: Track, forceRead: Boolean = false): TrackMetadata {
        val fingerprint = metadataFingerprint(track)
        val revision = sourceRevision(context, track)
        val cached = database.metadata().get(track.uri)?.takeIf { it.fingerprint == fingerprint }
        if (!forceRead) freshCachedMetadata(cached, revision)?.let { return it }
        val local = readLocalMetadata(context, track)
        val result = mergeMetadata(track.uri, fingerprint, revision, local, cached)
        savePresent(result)
        return result
    }

    private fun readBoundedImageBytes(uri: Uri): ByteArray {
        val stream = try {
            context.contentResolver.openInputStream(uri)
        } catch (error: SecurityException) {
            throw IOException("读取封面图片被拒绝：$uri", error)
        } catch (error: RuntimeException) {
            throw IOException("无法读取封面图片：$uri，${error.message}", error)
        } ?: throw IOException("无法打开所选封面图片：$uri")
        return stream.use { input ->
            val buffer = ByteArrayOutputStream()
            val chunk = ByteArray(16 * 1024)
            while (true) {
                val read = input.read(chunk)
                if (read < 0) break
                buffer.write(chunk, 0, read)
                if (buffer.size() > MAX_MANUAL_COVER_BYTES) throw IOException("封面超过 5 MB 限制")
            }
            buffer.toByteArray()
        }
    }

    suspend fun enrich(track: Track): Unit = withContext(Dispatchers.IO) { mutex.withLock {
        var result = loadLocal(track)
        val lifetime = if (result.error == null) 7 * 24 * 60 * 60 * 1000L else 60 * 60 * 1000L
        if (!metadataEnabled(context) || System.currentTimeMillis() - result.checkedAt < lifetime) return@withLock
        val failures = mutableListOf<String>()
        if (result.lyrics == null && track.title.isNotBlank() && track.artist.isNotBlank() && track.artist != "<unknown>") {
            try {
                val lyrics = client.findLyrics(track)
                if (lyrics != null) result = result.copy(lyrics = lyrics.text, lyricsSource = MetadataSource.LYRICS_REMOTE, lyricsUrl = lyrics.sourceUrl)
            } catch (error: IOException) { failures.add(error.message.orEmpty()) }
            savePresent(result)
        }
        val existingRemoteCover = track.artworkUri.orEmpty().toUri().scheme in setOf("http", "https")
        if (metadataEnabled(context) && result.coverUri == null && !existingRemoteCover) {
            try {
                val cover = client.findCover(track)
                if (cover != null) result = result.copy(coverUri = saveCover(context, cover.sourceUrl, cover.bytes), coverSource = MetadataSource.COVER_REMOTE, coverUrl = cover.sourceUrl)
            } catch (error: IOException) { failures.add(error.message.orEmpty()) }
        }
        result = result.copy(checkedAt = System.currentTimeMillis(), error = failures.takeIf { it.isNotEmpty() }?.joinToString("\n"))
        savePresent(result)
        if (failures.isNotEmpty()) throw IOException(failures.joinToString("\n"))
    } }

    suspend fun recordFailure(track: Track, message: String) {
        val cached = database.metadata().get(track.uri)
        val result = cached?.copy(error = message, checkedAt = System.currentTimeMillis())
            ?: TrackMetadata(track.uri, metadataFingerprint(track), "failed", null, null, null, null, null, null, System.currentTimeMillis(), message)
        savePresent(result)
    }

    /** Removal while a lookup is in flight cancels its result without resurrecting the deleted track. */
    private suspend fun savePresent(metadata: TrackMetadata): Unit = database.withTransaction {
        if (database.library().containsTrack(metadata.uri)) database.metadata().save(metadata)
    }
}
