package app.lusound.playback

import app.lusound.library.Track
import app.lusound.library.TrackSource
import app.lusound.library.representativeByUri
import app.lusound.metadata.TrackMetadata
import app.lusound.metadata.metadataFingerprint
import java.io.File
import java.io.IOException
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

const val SNAPSHOT_VERSION: Int = 1

@Serializable
data class PlaybackSnapshot(
    val version: Int = SNAPSHOT_VERSION,
    val queueUris: List<String>,
    val currentIndex: Int,
    val positionMs: Long,
    val repeatMode: Int,
    val shuffleEnabled: Boolean,
)

data class RestoredPlayback(
    val tracks: List<Track>,
    val startIndex: Int,
    val startPositionMs: Long,
    val repeatMode: Int,
    val shuffleEnabled: Boolean,
    val prunedCount: Int,
)

/** Persists the last playback queue and position as JSON using atomic file replacement. */
class PlaybackStateStore(private val file: File) {
    private val ioLock = Any()
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    fun read(): PlaybackSnapshot? = synchronized(ioLock) {
        if (!file.isFile) return@synchronized null
        try {
            val snapshot = json.decodeFromString<PlaybackSnapshot>(file.readText(Charsets.UTF_8))
            snapshot.takeIf { it.version == SNAPSHOT_VERSION }
        } catch (_: IOException) {
            null
        } catch (_: SerializationException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    fun write(snapshot: PlaybackSnapshot) {
        synchronized(ioLock) {
            val parent = file.parentFile
            if (parent != null && !parent.exists() && !parent.mkdirs() && !parent.isDirectory) {
                throw IOException("无法创建播放状态目录：$parent")
            }
            val tmp = File(parent ?: File("."), "${file.name}.tmp")
            try {
                tmp.writeText(json.encodeToString(snapshot), Charsets.UTF_8)
                try {
                    Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
                } catch (_: AtomicMoveNotSupportedException) {
                    Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
                }
            } finally {
                if (tmp.exists()) tmp.delete()
            }
        }
    }

    fun clear() {
        synchronized(ioLock) {
            if (file.exists()) file.delete()
        }
    }
}

/**
 * Reconciles a persisted [PlaybackSnapshot] against the current library, server list and grants.
 *
 * Duplicate queue entries are preserved verbatim; deleted files, revoked permissions and removed
 * servers are pruned, shifting [RestoredPlayback.startIndex] and resetting [RestoredPlayback.startPositionMs]
 * to `0` if the previously active item was removed.
 */
fun resolveRestoredPlayback(
    snapshot: PlaybackSnapshot,
    libraryTracks: List<Track>,
    availableServerIds: Set<String>,
    grantedUriPermissions: Set<String>,
    hasMediaStorePermission: Boolean,
    fileExists: (String) -> Boolean,
): RestoredPlayback {
    val repeatMode = if (snapshot.repeatMode in 0..2) snapshot.repeatMode else 0
    if (snapshot.queueUris.isEmpty()) {
        return RestoredPlayback(emptyList(), 0, 0L, repeatMode, snapshot.shuffleEnabled, 0)
    }

    val redirect = representativeByUri(libraryTracks)
    val trackByUri = libraryTracks.associateBy { it.uri }

    fun isTrackAvailable(track: Track): Boolean = when (track.sourceKind) {
        TrackSource.CLOUD -> track.sourceRef != null && track.sourceRef in availableServerIds
        TrackSource.MEDIASTORE -> if (track.uri.startsWith("file://")) fileExists(track.uri) else hasMediaStorePermission
        TrackSource.DOCUMENT_TREE -> {
            if (track.uri.startsWith("file://")) fileExists(track.uri)
            else track.sourceRef != null && track.sourceRef in grantedUriPermissions
        }
        TrackSource.DOCUMENT -> {
            if (track.uri.startsWith("file://")) fileExists(track.uri)
            else track.uri in grantedUriPermissions
        }
        else -> false
    }

    val targetOriginalIndex = snapshot.currentIndex.coerceIn(0, snapshot.queueUris.lastIndex)
    val resolvedTracks = mutableListOf<Track>()
    var prunedCount = 0
    var currentSurvived = false
    var restoredIndex = 0
    var nextSurvivingAfterCurrent: Int? = null

    for ((origIndex, rawUri) in snapshot.queueUris.withIndex()) {
        val resolvedUri = redirect[rawUri] ?: rawUri
        val track = trackByUri[resolvedUri]?.takeIf(::isTrackAvailable)
            ?: trackByUri[rawUri]?.takeIf(::isTrackAvailable)
        if (track != null) {
            val newIndex = resolvedTracks.size
            resolvedTracks.add(track)
            if (origIndex == targetOriginalIndex) {
                currentSurvived = true
                restoredIndex = newIndex
            } else if (!currentSurvived && origIndex > targetOriginalIndex && nextSurvivingAfterCurrent == null) {
                nextSurvivingAfterCurrent = newIndex
            }
        } else {
            prunedCount++
        }
    }

    if (resolvedTracks.isEmpty()) {
        return RestoredPlayback(emptyList(), 0, 0L, repeatMode, snapshot.shuffleEnabled, prunedCount)
    }

    val finalIndex = if (currentSurvived) restoredIndex else nextSurvivingAfterCurrent ?: resolvedTracks.lastIndex
    val finalPosition = if (!currentSurvived) {
        0L
    } else {
        val clamped = snapshot.positionMs.coerceAtLeast(0L)
        val duration = resolvedTracks[finalIndex].durationMs
        if (duration > 0L) clamped.coerceAtMost(duration) else clamped
    }

    return RestoredPlayback(resolvedTracks, finalIndex, finalPosition, repeatMode, snapshot.shuffleEnabled, prunedCount)
}

/** Overlays cached metadata covers onto restored tracks, mirroring [app.lusound.library.LibraryViewModel.tracks]. */
fun applyMetadataCovers(tracks: List<Track>, metadata: List<TrackMetadata>): List<Track> {
    if (tracks.isEmpty() || metadata.isEmpty()) return tracks
    val byUri = metadata.associateBy { it.uri }
    return tracks.map { track ->
        byUri[track.uri]?.takeIf { it.fingerprint == metadataFingerprint(track) }?.coverUri?.let {
            track.copy(artworkUri = it)
        } ?: track
    }
}
