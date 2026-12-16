package app.lusound.core.model

import java.util.Locale
import java.util.UUID
import kotlin.math.floor
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
enum class TrackSourceKind(val rawValue: String) {
    @SerialName("local")
    LOCAL("local"),

    @SerialName("cue")
    CUE("cue"),

    @SerialName("remotePlugin")
    REMOTE_PLUGIN("remotePlugin");

    companion object {
        fun fromRawValue(raw: String): TrackSourceKind =
            entries.firstOrNull { it.rawValue == raw } ?: LOCAL
    }
}

/** Explicit Android local scan provider origin used for reconciliation and dual-source deduplication. */
@Serializable
enum class LocalOriginKind(val rawValue: String) {
    @SerialName("saf")
    SAF("saf"),

    @SerialName("mediastore")
    MEDIASTORE("mediastore");

    companion object {
        fun fromRawValue(raw: String?): LocalOriginKind? =
            entries.firstOrNull { it.rawValue == raw }
    }
}

@Serializable
data class Track(
    val id: String = UUID.randomUUID().toString(),
    val title: String,
    val artist: String = "未知艺人",
    val album: String = "未知专辑",
    val albumArtist: String = artist,
    val genre: String = "",
    val year: Int? = null,
    val trackNumber: Int? = null,
    val discNumber: Int? = null,
    val durationSec: Double = 0.0,
    val sourceKind: TrackSourceKind = TrackSourceKind.LOCAL,
    val sourceKey: String = "local",
    val remoteId: String? = null,
    val fileUri: String? = null,
    val cueFileUri: String? = null,
    val cueStartTimeSec: Double? = null,
    val cueEndTimeSec: Double? = null,
    val fileModifiedAtMs: Long? = null,
    val fileSize: Long? = null,
    val artworkPath: String? = null,
    val artworkUrl: String? = null,
    val embeddedLyrics: String? = null,
    val codec: String? = null,
    val sampleRate: Int? = null,
    val bitDepth: Int? = null,
    val bitrateKbps: Int? = null,
    val availableQualities: List<AudioQuality> = emptyList(),
    val dateAddedMs: Long = System.currentTimeMillis(),
    val isFavorite: Boolean = false,
    val extraMetadata: Map<String, String> = emptyMap(),
    val originKind: LocalOriginKind? = null,
    val originRef: String? = null,
    val identityKey: String? = null,
) {
    val effectiveAlbumArtist: String
        get() = albumArtist.ifEmpty { artist }

    val isRemote: Boolean
        get() = sourceKind == TrackSourceKind.REMOTE_PLUGIN

    val formatInfo: AudioFormatInfo
        get() {
            val lowerCodec = (codec ?: "").lowercase(Locale.US)
            val isDSD = lowerCodec.contains("dsd") || lowerCodec == "dsf" || lowerCodec == "dff"
            val isLossless = isDSD || LOSSLESS_CODECS.any { lowerCodec.contains(it) }
            val sr = sampleRate ?: 0
            val bd = bitDepth ?: 0
            val isHiRes = (bd >= 24) || (sr > 48_000) || isDSD
            return AudioFormatInfo(
                codec = codec.orEmpty(),
                sampleRate = sr,
                bitDepth = bd,
                bitrateKbps = bitrateKbps ?: 0,
                channels = 2,
                isLossless = isLossless,
                isHiRes = isHiRes,
                isDSD = isDSD,
            )
        }

    val primaryQualityBadge: String
        get() {
            if (isRemote) {
                val highest = availableQualities.maxByOrNull { it.rank }
                if (highest != null) return highest.shortBadge
                return sourceKey.uppercase(Locale.US)
            }
            return formatInfo.formattedBadge
        }

    val displayDuration: String
        get() = formatTime(durationSec)

    companion object {
        private val LOSSLESS_CODECS = listOf(
            "flac", "alac", "wav", "pcm_s16le", "pcm_s24le", "pcm_s32le", "pcm_f32le",
            "aiff", "ape", "wv", "wavpack",
        )

        fun formatTime(seconds: Double): String {
            if (!seconds.isFinite() || seconds < 0.0) return "0:00"
            val totalSeconds = floor(seconds).toLong()
            val hours = totalSeconds / 3600L
            val mins = (totalSeconds % 3600L) / 60L
            val secs = totalSeconds % 60L
            return if (hours > 0) {
                String.format(Locale.US, "%d:%02d:%02d", hours, mins, secs)
            } else {
                String.format(Locale.US, "%d:%02d", mins, secs)
            }
        }
    }
}
