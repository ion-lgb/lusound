package app.lusound.library

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import app.lusound.core.model.AudioQuality
import app.lusound.core.model.LocalOriginKind
import app.lusound.core.model.Track
import app.lusound.core.model.TrackSourceKind
import app.lusound.data.ArtworkCache
import app.lusound.metadata.readEmbeddedLyrics
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

val SUPPORTED_AUDIO_EXTENSIONS: Set<String> = CueSheetParser.AUDIO_EXTENSIONS.toSet()

val FOLDER_COVER_CANDIDATES: List<String> = listOf(
    "cover.jpg", "cover.jpeg", "cover.png",
    "folder.jpg", "folder.jpeg", "folder.png",
    "front.jpg", "front.png", "album.jpg",
)

fun isEncryptedAudio(extension: String): Boolean {
    val ext = extension.lowercase(Locale.US)
    return ext.startsWith("qmc") || ext in setOf("ncm", "kgm", "kgma", "vpr")
}

data class ProbedAudioFile(
    val fileUri: String,
    val title: String,
    val artist: String,
    val album: String,
    val albumArtist: String,
    val genre: String,
    val year: Int?,
    val trackNumber: Int?,
    val discNumber: Int?,
    val durationSec: Double,
    val embeddedLyrics: String?,
    val artworkPath: String?,
    val codec: String?,
    val sampleRate: Int?,
    val bitDepth: Int?,
    val bitrateKbps: Int?,
    val fileModifiedAtMs: Long?,
    val fileSize: Long?,
)

private val LEADING_TRACK_NUMBER = Regex("^\\d{1,3}[.\\s_-]+")

/** Parses `"01. Artist - Title.flac"` or `"Title.flac"` as fallback `(artist, title)`. */
fun parseFilenameFallback(fileName: String): Pair<String, String> {
    val dot = fileName.lastIndexOf('.')
    var stem = if (dot > 0) fileName.substring(0, dot) else fileName
    stem = LEADING_TRACK_NUMBER.replace(stem, "").trim()
    val parts = stem.split(" - ")
    if (parts.size >= 2) {
        val artist = parts[0].trim()
        val title = parts.drop(1).joinToString(" - ").trim()
        if (artist.isNotEmpty() && title.isNotEmpty()) {
            return artist to title
        }
    }
    return "未知艺人" to stem.ifEmpty { fileName }
}

/** Normalizes a MIME subtype or file extension to a canonical Sonora codec label. */
fun normalizeCodec(mimeOrExt: String): String {
    val cleaned = mimeOrExt.trim()
        .lowercase(Locale.US)
        .removePrefix("audio/")
        .removePrefix("x-")
    return when (cleaned) {
        "mpeg", "mp3" -> "mp3"
        "mp4", "mp4a-latm", "m4a", "aac" -> "aac"
        "alac" -> "alac"
        "flac" -> "flac"
        "wav", "wave", "vnd.wave" -> "wav"
        "ogg", "vorbis" -> "ogg"
        "opus" -> "opus"
        "aiff", "aif" -> "aiff"
        "ape", "monkeys-audio" -> "ape"
        "wv", "wavpack" -> "wv"
        "dsf" -> "dsf"
        "dff", "dsdiff" -> "dff"
        "wma", "x-ms-wma" -> "wma"
        else -> cleaned
    }
}

/** Infers [AudioQuality] tiers from probed stream parameters, aligned with upstream `MetadataExtractor`. */
fun inferAvailableQualities(
    codec: String?,
    sampleRate: Int?,
    bitDepth: Int?,
    bitrateKbps: Int?,
): List<AudioQuality> {
    val lower = (codec ?: "").lowercase(Locale.US)
    val isDSD = lower.contains("dsd") || lower == "dsf" || lower == "dff"
    val isLossless = isDSD || listOf("flac", "alac", "wav", "pcm", "aiff", "ape", "wv", "wavpack")
        .any { lower.contains(it) }
    val isHiRes = isDSD || (bitDepth ?: 0) >= 24 || (sampleRate ?: 0) > 48_000
    return when {
        isDSD -> listOf(AudioQuality.DSD, AudioQuality.ORIGINAL)
        isHiRes && isLossless -> listOf(AudioQuality.HI_RES_24BIT, AudioQuality.ORIGINAL)
        isLossless -> listOf(AudioQuality.LOSSLESS_FLAC, AudioQuality.ORIGINAL)
        (bitrateKbps ?: 0) >= 256 -> listOf(AudioQuality.HIGH_320)
        else -> listOf(AudioQuality.STANDARD_128)
    }
}

fun makeLocalTrack(
    id: String,
    probed: ProbedAudioFile,
    originKind: LocalOriginKind,
    originRef: String?,
    identityKey: String?,
    folderCoverPath: String? = null,
    dateAddedMs: Long = System.currentTimeMillis(),
    isFavorite: Boolean = false,
    extraMetadata: Map<String, String> = emptyMap(),
): Track = Track(
    id = id,
    title = probed.title,
    artist = probed.artist,
    album = probed.album,
    albumArtist = probed.albumArtist,
    genre = probed.genre,
    year = probed.year,
    trackNumber = probed.trackNumber,
    discNumber = probed.discNumber,
    durationSec = probed.durationSec,
    sourceKind = TrackSourceKind.LOCAL,
    sourceKey = "local",
    fileUri = probed.fileUri,
    fileModifiedAtMs = probed.fileModifiedAtMs,
    fileSize = probed.fileSize,
    artworkPath = probed.artworkPath ?: folderCoverPath,
    embeddedLyrics = probed.embeddedLyrics,
    codec = probed.codec,
    sampleRate = probed.sampleRate,
    bitDepth = probed.bitDepth,
    bitrateKbps = probed.bitrateKbps,
    availableQualities = inferAvailableQualities(
        codec = probed.codec,
        sampleRate = probed.sampleRate,
        bitDepth = probed.bitDepth,
        bitrateKbps = probed.bitrateKbps,
    ),
    dateAddedMs = dateAddedMs,
    isFavorite = isFavorite,
    extraMetadata = extraMetadata,
    originKind = originKind,
    originRef = originRef,
    identityKey = identityKey,
)

/**
 * Probes an audio document via Android [MediaMetadataRetriever] + FLAC STREAMINFO + embedded lyrics.
 * Missing technical fields remain `null` ("unknown stays unknown").
 */
suspend fun probeAudioDocument(
    context: Context,
    uri: Uri,
    displayName: String,
    folderName: String,
    mimeType: String?,
    fileSize: Long?,
    fileModifiedAtMs: Long?,
    artworkCache: ArtworkCache,
): ProbedAudioFile = withContext(Dispatchers.IO) {
    val retriever = MediaMetadataRetriever()
    var rawTitle: String? = null
    var rawArtist: String? = null
    var rawAlbum: String? = null
    var rawAlbumArtist: String? = null
    var rawGenre: String? = null
    var rawDate: String? = null
    var trackNumber: Int? = null
    var discNumber: Int? = null
    var durationSec = 0.0
    var bitrateKbps: Int? = null
    var sampleRate: Int? = null
    var bitDepth: Int? = null
    var retrieverMime: String? = null
    var embeddedArtBytes: ByteArray? = null

    try {
        retriever.setDataSource(context, uri)
        rawTitle = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE)?.trim()?.takeIf { it.isNotEmpty() }
        rawArtist = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST)?.trim()?.takeIf { it.isNotEmpty() }
        rawAlbum = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM)?.trim()?.takeIf { it.isNotEmpty() }
        rawAlbumArtist = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUMARTIST)?.trim()?.takeIf { it.isNotEmpty() }
        rawGenre = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_GENRE)?.trim()?.takeIf { it.isNotEmpty() }
        rawDate = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_YEAR)?.trim()
            ?: retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DATE)?.trim()
        trackNumber = parseSlashNumber(retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_CD_TRACK_NUMBER))
        discNumber = parseSlashNumber(retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DISC_NUMBER))
        durationSec = (retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L)
            .coerceAtLeast(0L) / 1000.0
        bitrateKbps = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_BITRATE)
            ?.toLongOrNull()?.takeIf { it > 0L }?.let { (it / 1000L).toInt() }
        retrieverMime = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_MIMETYPE)
        if (Build.VERSION.SDK_INT >= 31) {
            sampleRate = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_SAMPLERATE)
                ?.toIntOrNull()?.takeIf { it > 0 }
            bitDepth = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_BITS_PER_SAMPLE)
                ?.toIntOrNull()?.takeIf { it > 0 }
        }
        embeddedArtBytes = retriever.embeddedPicture
    } catch (_: RuntimeException) {
        // Degrade gracefully to filename fallback and null technical fields.
    } finally {
        runCatching { retriever.release() }
    }

    val ext = displayName.substringAfterLast('.', "").lowercase(Locale.US)
    val resolvedCodec = (ext.takeIf { it.isNotEmpty() } ?: mimeType ?: retrieverMime)
        ?.let(::normalizeCodec)
        ?.takeIf { it.isNotEmpty() }

    if (resolvedCodec == "flac" || sampleRate == null || bitDepth == null) {
        val flacInfo = flacStreamInfo(context, uri)
        if (flacInfo != null) {
            if (sampleRate == null) sampleRate = flacInfo.sampleRateHz
            if (bitDepth == null) bitDepth = flacInfo.bitDepth
        }
    }

    val (fallbackArtist, fallbackTitle) = parseFilenameFallback(displayName)
    val title = rawTitle ?: fallbackTitle
    val artist = rawArtist ?: fallbackArtist
    val album = rawAlbum ?: folderName.ifEmpty { "未知专辑" }
    val albumArtist = rawAlbumArtist ?: artist
    val year = rawDate?.take(4)?.toIntOrNull()

    val artworkPath = if (embeddedArtBytes != null && embeddedArtBytes.isNotEmpty()) {
        runCatching { artworkCache.store(embeddedArtBytes) }.getOrNull()
    } else {
        null
    }

    val embeddedLyrics = runCatching { readEmbeddedLyrics(context, title, uri) }.getOrNull()

    ProbedAudioFile(
        fileUri = uri.toString(),
        title = title,
        artist = artist,
        album = album,
        albumArtist = albumArtist,
        genre = rawGenre.orEmpty(),
        year = year,
        trackNumber = trackNumber,
        discNumber = discNumber,
        durationSec = durationSec,
        embeddedLyrics = embeddedLyrics,
        artworkPath = artworkPath,
        codec = resolvedCodec,
        sampleRate = sampleRate,
        bitDepth = bitDepth,
        bitrateKbps = bitrateKbps,
        fileModifiedAtMs = fileModifiedAtMs,
        fileSize = fileSize,
    )
}

private fun parseSlashNumber(raw: String?): Int? {
    val head = raw?.trim()?.substringBefore('/')?.trim() ?: return null
    return head.toIntOrNull()?.takeIf { it > 0 }
}
