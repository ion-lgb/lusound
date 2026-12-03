package app.lusound.metadata

/**
 * The cache rules behind a track's lyrics and cover.
 *
 * These decide when a cached result is trusted and when the file has to be read again, which is what
 * keeps a stale match from outliving the file it was made for. They are pure functions so the rules are
 * checked on every build instead of only on a device with real audio files.
 */

/**
 * The cached row that can be handed back without reading the file again, or null when the file must be
 * read. The caller has already discarded a row whose fingerprint is not this track's.
 *
 * Two conditions, and both matter: the row must still have been read at the file's current revision,
 * and it must actually hold lyrics. A row without lyrics is re-read even at a matching revision,
 * because a `.lrc` can appear next to the audio without the audio file's own revision changing, and
 * re-reading is the only way a refresh can notice it.
 *
 * A provider that reports no revision (`unversioned`) never short-circuits: an unknown version is not
 * evidence that the cached lyrics still belong to this file.
 */
fun freshCachedMetadata(cached: TrackMetadata?, revision: String): TrackMetadata? =
    cached?.takeIf { it.lyrics != null && revision != "unversioned" && it.sourceRevision == revision }

/**
 * What to store for a track, given what its file provides and what the user or network previously provided.
 *
 * Precedence is: explicit manual choice ([MetadataSource.LYRICS_MANUAL] / [MetadataSource.COVER_MANUAL]),
 * then the audio file's own tags, then a sidecar `.lrc`, then the cached remote result. Only a
 * *remote* or *manual* cached source is kept when the file itself has nothing, so a local source that
 * disappeared cannot be kept alive by the cache.
 *
 * `lyricsOffsetMs` stays attached as long as the merged lyrics match the cached lyrics text; when
 * different lyrics take over, the old offset is reset to `0`.
 */
fun mergeMetadata(uri: String, fingerprint: String, revision: String, local: LocalMetadata, cached: TrackMetadata?): TrackMetadata {
    val manualLyrics = cached?.takeIf { it.lyricsSource == MetadataSource.LYRICS_MANUAL && it.lyrics != null }
    val manualCover = cached?.takeIf { it.coverSource == MetadataSource.COVER_MANUAL && it.coverUri != null }
    val remoteLyrics = cached?.takeIf { it.lyricsSource == MetadataSource.LYRICS_REMOTE }
    val remoteCover = cached?.takeIf { it.coverSource == MetadataSource.COVER_REMOTE }

    val mergedLyrics = manualLyrics?.lyrics ?: local.lyrics ?: remoteLyrics?.lyrics
    val mergedLyricsSource = when {
        manualLyrics != null -> manualLyrics.lyricsSource
        local.lyrics != null -> local.lyricsSource
        else -> remoteLyrics?.lyricsSource
    }
    val mergedLyricsUrl = when {
        manualLyrics != null -> manualLyrics.lyricsUrl
        local.lyrics != null -> local.lyricsUrl
        else -> remoteLyrics?.lyricsUrl
    }

    val mergedCoverUri = manualCover?.coverUri ?: local.cover ?: remoteCover?.coverUri
    val mergedCoverSource = when {
        manualCover != null -> manualCover.coverSource
        local.cover != null -> MetadataSource.EMBEDDED
        else -> remoteCover?.coverSource
    }
    val mergedCoverUrl = when {
        manualCover != null -> manualCover.coverUrl
        local.cover != null -> null
        else -> remoteCover?.coverUrl
    }

    val mergedOffset = if (mergedLyrics != null && mergedLyrics == cached?.lyrics) cached.lyricsOffsetMs else 0L

    return TrackMetadata(
        uri, fingerprint, revision,
        mergedLyrics, mergedLyricsSource, mergedLyricsUrl,
        mergedCoverUri, mergedCoverSource, mergedCoverUrl,
        cached?.checkedAt ?: 0, cached?.error,
        mergedOffset,
    )
}
