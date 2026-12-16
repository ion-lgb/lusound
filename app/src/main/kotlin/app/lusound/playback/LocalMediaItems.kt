package app.lusound.playback

import androidx.core.net.toUri
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import app.lusound.core.model.QualityPreference
import app.lusound.core.model.Track
import app.lusound.core.model.TrackSourceKind
import app.lusound.plugins.ImageUrlNormalizer
import java.io.File

/**
 * Converts a [Track] to a Media3 [MediaItem]:
 * - [TrackSourceKind.CUE] tracks attach `ClippingConfiguration` for gapless exact-range playback.
 * - [TrackSourceKind.REMOTE_PLUGIN] tracks use a lazy `sonora-remote://` URI + deterministic logical
 *   cache key so ephemeral stream URLs are resolved right at playback start and never persisted.
 */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
fun toMediaItem(
    track: Track,
    qualityPreference: QualityPreference = QualityPreference(),
): MediaItem {
    val artworkUri = track.artworkPath?.let { File(it).toUri() }
        ?: ImageUrlNormalizer.normalizeImageUrl(track.artworkUrl)?.toUri()
    val builder = MediaItem.Builder()
        .setMediaId(track.id)
        .setMediaMetadata(
            MediaMetadata.Builder()
                .setTitle(track.title)
                .setArtist(track.artist)
                .setAlbumTitle(track.album)
                .setArtworkUri(artworkUri)
                .build(),
        )

    if (track.isRemote && track.fileUri.isNullOrBlank()) {
        val remoteId = track.remoteId ?: track.id
        builder.setUri(RemoteStreamUri.encode(track, qualityPreference))
        builder.setCustomCacheKey(
            RemoteStreamUri.logicalCacheKey(track.sourceKey, remoteId, qualityPreference.preferredQuality),
        )
    } else {
        builder.setUri(track.fileUri.orEmpty())
    }

    if (track.sourceKind == TrackSourceKind.CUE) {
        val startMs = ((track.cueStartTimeSec ?: 0.0) * 1000.0).toLong().coerceAtLeast(0L)
        val clipping = MediaItem.ClippingConfiguration.Builder().setStartPositionMs(startMs)
        val endSec = track.cueEndTimeSec
        if (endSec != null && endSec > (track.cueStartTimeSec ?: 0.0)) {
            clipping.setEndPositionMs((endSec * 1000.0).toLong())
        }
        builder.setClippingConfiguration(clipping.build())
    }

    return builder.build()
}
