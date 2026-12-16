package app.lusound.library

import android.content.ContentUris
import android.content.Context
import android.os.Build
import android.os.Environment
import android.os.storage.StorageManager
import android.provider.MediaStore
import androidx.core.net.toUri
import androidx.room.withTransaction
import app.lusound.core.model.LocalOriginKind
import app.lusound.core.model.Track
import app.lusound.core.model.TrackSourceKind
import app.lusound.data.SonoraStore
import java.io.File
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class MediaStoreSnapshot(
    val tracks: List<Track>,
    val mountedVolumes: Set<String>,
)

/**
 * Scans accessible audio from Android's [MediaStore].
 * Provider failures throw [IOException] rather than returning an empty successful scan.
 */
suspend fun scanMediaStore(
    context: Context,
    existingTracks: List<Track>,
): MediaStoreSnapshot = withContext(Dispatchers.IO) {
    val existingById = existingTracks.associateBy { it.id }
    val volumesBefore = mountedMediaVolumes(context)
    val collection = if (Build.VERSION.SDK_INT >= 29) {
        MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL)
    } else {
        MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
    }
    val folderColumn = if (Build.VERSION.SDK_INT >= 29) {
        MediaStore.Audio.Media.RELATIVE_PATH
    } else {
        MediaStore.Audio.Media.DATA
    }

    // Literal column names for API-extension-gated samplerate/bits_per_sample avoid InlinedApi lint
    // false positives while preserving the runtime version/extension guard.
    val hasAudioDetails = Build.VERSION.SDK_INT >= 36 ||
        (Build.VERSION.SDK_INT >= 33 && android.os.ext.SdkExtensions.getExtensionVersion(Build.VERSION_CODES.TIRAMISU) >= 15)
    val qualityColumns = buildList {
        if (Build.VERSION.SDK_INT >= 30) add(MediaStore.MediaColumns.BITRATE)
        if (hasAudioDetails) {
            add("samplerate")
            add("bits_per_sample")
        }
    }
    val identityColumns = arrayOf(
        MediaStore.MediaColumns.DISPLAY_NAME,
        MediaStore.MediaColumns.SIZE,
        MediaStore.MediaColumns.DATE_MODIFIED,
    )
    val baseColumns = if (Build.VERSION.SDK_INT >= 29) {
        arrayOf("_id", "title", "artist", "album", "duration", "album_id", "mime_type", folderColumn, MediaStore.MediaColumns.VOLUME_NAME)
    } else {
        arrayOf("_id", "title", "artist", "album", "duration", "album_id", "mime_type", folderColumn)
    }
    val projection = baseColumns + qualityColumns + identityColumns

    val cursor = context.contentResolver.query(collection, projection, null, null, null)
        ?: throw IOException("MediaStore 查询失败：$collection，媒体提供程序未返回结果")

    val tracks = cursor.use { rows ->
        val bitrateCol = rows.getColumnIndex(MediaStore.MediaColumns.BITRATE)
        val sampleRateCol = rows.getColumnIndex("samplerate")
        val bitDepthCol = rows.getColumnIndex("bits_per_sample")
        val nameCol = rows.getColumnIndex(MediaStore.MediaColumns.DISPLAY_NAME)
        val sizeCol = rows.getColumnIndex(MediaStore.MediaColumns.SIZE)
        val modifiedCol = rows.getColumnIndex(MediaStore.MediaColumns.DATE_MODIFIED)

        fun reportedInt(column: Int): Int? =
            if (column >= 0 && !rows.isNull(column)) rows.getInt(column).takeIf { it > 0 } else null

        fun reportedLong(column: Int): Long? =
            if (column >= 0 && !rows.isNull(column)) rows.getLong(column).takeIf { it > 0L } else null

        fun text(column: Int): String? =
            if (column >= 0 && !rows.isNull(column)) rows.getString(column) else null

        buildList {
            while (rows.moveToNext()) {
                val volumeName = if (Build.VERSION.SDK_INT >= 29) rows.getString(8) else "external"
                val volumeCollection = if (Build.VERSION.SDK_INT >= 29) {
                    MediaStore.Audio.Media.getContentUri(volumeName)
                } else {
                    collection
                }
                val contentUri = ContentUris.withAppendedId(volumeCollection, rows.getLong(0))
                val contentUriStr = contentUri.toString()
                val trackId = "ms:$contentUriStr"
                val existing = existingById[trackId]

                val location = rows.getString(7).orEmpty()
                val folder = if (Build.VERSION.SDK_INT >= 29) {
                    location.trimEnd('/')
                } else {
                    location.substringBeforeLast('/')
                }
                val displayName = text(nameCol).orEmpty()
                val sizeBytes = reportedLong(sizeCol)
                val modifiedSec = reportedLong(modifiedCol)
                val modifiedMs = modifiedSec?.times(1000L)
                val codec = normalizeCodec(rows.getString(6).orEmpty().ifEmpty {
                    displayName.substringAfterLast('.', "")
                }).takeIf { it.isNotEmpty() }
                val bitrateKbps = reportedInt(bitrateCol)?.div(1000)
                val sampleRate = reportedInt(sampleRateCol)
                val bitDepth = reportedInt(bitDepthCol)
                val albumArtUri = ContentUris.withAppendedId(
                    "content://media/external/audio/albumart".toUri(),
                    rows.getLong(5),
                ).toString()

                val rawTitle = rows.getString(1).orEmpty().trim()
                val rawArtist = rows.getString(2).orEmpty().trim()
                val rawAlbum = rows.getString(3).orEmpty().trim()
                val (fallbackArtist, fallbackTitle) = parseFilenameFallback(displayName)

                val extra = buildMap {
                    if (Build.VERSION.SDK_INT < 29 && location.isNotEmpty()) {
                        put("legacy_fs_path", location)
                    }
                }

                add(
                    Track(
                        id = trackId,
                        title = rawTitle.ifEmpty { fallbackTitle },
                        artist = rawArtist.takeIf { it.isNotEmpty() && it != "<unknown>" } ?: fallbackArtist,
                        album = rawAlbum.takeIf { it.isNotEmpty() && it != "<unknown>" }
                            ?: folder.substringAfterLast('/').ifEmpty { "未知专辑" },
                        durationSec = rows.getLong(4).coerceAtLeast(0L) / 1000.0,
                        sourceKind = TrackSourceKind.LOCAL,
                        sourceKey = "local",
                        fileUri = contentUriStr,
                        fileModifiedAtMs = modifiedMs,
                        fileSize = sizeBytes,
                        artworkUrl = albumArtUri,
                        codec = codec,
                        sampleRate = sampleRate,
                        bitDepth = bitDepth,
                        bitrateKbps = bitrateKbps,
                        availableQualities = inferAvailableQualities(codec, sampleRate, bitDepth, bitrateKbps),
                        dateAddedMs = existing?.dateAddedMs ?: System.currentTimeMillis(),
                        isFavorite = existing?.isFavorite ?: false,
                        extraMetadata = extra,
                        originKind = LocalOriginKind.MEDIASTORE,
                        originRef = volumeName,
                        identityKey = fileIdentityKey(
                            displayName = displayName,
                            folder = folder,
                            sizeBytes = sizeBytes ?: -1L,
                            lastModifiedMs = modifiedMs ?: -1L,
                        ),
                    ),
                )
            }
        }
    }

    val volumesAfter = mountedMediaVolumes(context)
    MediaStoreSnapshot(tracks = tracks, mountedVolumes = volumesBefore intersect volumesAfter)
}

/** Reconciles MediaStore tracks transactionally while protecting tracks on unmounted volumes. */
suspend fun reconcileMediaStore(
    context: Context,
    store: SonoraStore,
    snapshot: MediaStoreSnapshot,
) {
    store.db.withTransaction {
        val existing = store.getAllTracks()
        val scannedIds = snapshot.tracks.map { it.id }.toSet()
        val removed = staleMediaStoreTracks(existing, scannedIds) { track ->
            isTrackVolumeMounted(context, track, snapshot.mountedVolumes)
        }
        store.deleteTracks(removed)
        store.upsertTracks(snapshot.tracks)
    }
}

private fun mountedMediaVolumes(context: Context): Set<String> =
    if (Build.VERSION.SDK_INT >= 29) MediaStore.getExternalVolumeNames(context) else setOf("external")

private fun isTrackVolumeMounted(context: Context, track: Track, mountedVolumes: Set<String>): Boolean {
    if (Build.VERSION.SDK_INT >= 29) {
        val vol = track.originRef ?: track.fileUri?.split('/')?.getOrNull(3)
        return vol != null && vol in mountedVolumes
    }
    if ("external" !in mountedVolumes) return false
    val fsPath = track.extraMetadata["legacy_fs_path"] ?: return false
    val storage = context.getSystemService(StorageManager::class.java) ?: return false
    val volume = storage.getStorageVolume(File(fsPath)) ?: return false
    return volume.state == Environment.MEDIA_MOUNTED || volume.state == Environment.MEDIA_MOUNTED_READ_ONLY
}
