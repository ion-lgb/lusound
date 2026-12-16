package app.lusound.playback

import androidx.core.net.toUri
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import app.lusound.core.model.Track
import app.lusound.core.model.TrackSourceKind
import java.io.File

/**
 * Converts a [Track] to a Media3 [MediaItem], applying [MediaItem.ClippingConfiguration]
 * for [TrackSourceKind.CUE] tracks so exact disc slice start/end bounds are honoured.
 */
fun toMediaItem(track: Track): MediaItem {
    val artworkUri = track.artworkPath?.let { File(it).toUri() } ?: track.artworkUrl?.toUri()
    val builder = MediaItem.Builder()
        .setMediaId(track.id)
        .setUri(track.fileUri.orEmpty())
        .setMediaMetadata(
            MediaMetadata.Builder()
                .setTitle(track.title)
                .setArtist(track.artist)
                .setAlbumTitle(track.album)
                .setArtworkUri(artworkUri)
                .build(),
        )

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
