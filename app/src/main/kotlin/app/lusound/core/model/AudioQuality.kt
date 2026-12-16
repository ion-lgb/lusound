package app.lusound.core.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * Supported playback and source quality tiers, aligned 1:1 with upstream SonoraCore `AudioQuality`.
 */
@Serializable
enum class AudioQuality(val rawValue: String, val rank: Int) {
    @SerialName("32k")
    LOW_32("32k", 1),

    @SerialName("64k")
    LOW_64("64k", 2),

    @SerialName("128k")
    STANDARD_128("128k", 3),

    @SerialName("256k")
    MEDIUM_256("256k", 4),

    @SerialName("320k")
    HIGH_320("320k", 5),

    @SerialName("flac")
    LOSSLESS_FLAC("flac", 6),

    @SerialName("flac24bit")
    HI_RES_24BIT("flac24bit", 7),

    @SerialName("hires")
    HI_RES("hires", 8),

    @SerialName("atmos")
    ATMOS("atmos", 9),

    @SerialName("atmos_plus")
    ATMOS_PLUS("atmos_plus", 10),

    @SerialName("master")
    MASTER("master", 11),

    @SerialName("dsd")
    DSD("dsd", 12),

    @SerialName("original")
    ORIGINAL("original", 13);

    /** Exact quality key string sent to LX Music custom source scripts. */
    val lxKey: String
        get() = if (this == ORIGINAL) "flac24bit" else rawValue

    /** Apple Music style concise badge label. */
    val shortBadge: String
        get() = when (this) {
            LOW_32 -> "32k"
            LOW_64 -> "64k"
            STANDARD_128 -> "SQ 128k"
            MEDIUM_256 -> "256k"
            HIGH_320 -> "HQ 320k"
            LOSSLESS_FLAC -> "Lossless"
            HI_RES_24BIT -> "Hi-Res 24bit"
            HI_RES -> "Hi-Res"
            ATMOS -> "Dolby Atmos"
            ATMOS_PLUS -> "Atmos+"
            MASTER -> "Master"
            DSD -> "DSD"
            ORIGINAL -> "Original"
        }

    /** Localized user-facing name for quality menus. */
    val displayName: String
        get() = when (this) {
            LOW_32 -> "流畅音质 (32k)"
            LOW_64 -> "省流音质 (64k)"
            STANDARD_128 -> "标准音质 (128k)"
            MEDIUM_256 -> "高品音质 (256k)"
            HIGH_320 -> "极高音质 (320k)"
            LOSSLESS_FLAC -> "无损音质 (FLAC)"
            HI_RES_24BIT -> "Hi-Res 24bit (FLAC)"
            HI_RES -> "Hi-Res 高解析"
            ATMOS -> "杜比全景声 (Atmos)"
            ATMOS_PLUS -> "臻品全景声 (Atmos+)"
            MASTER -> "超清母带 (Master)"
            DSD -> "DSD 母带"
            ORIGINAL -> "原始无损"
        }

    val detailDescription: String
        get() = when (this) {
            LOW_32, LOW_64 -> "极省流量低码率音频"
            STANDARD_128 -> "节省流量 · MP3/AAC 128 kbps"
            MEDIUM_256 -> "均衡高品 · AAC/MP3 256 kbps"
            HIGH_320 -> "高解析有损 · 320 kbps"
            LOSSLESS_FLAC -> "CD 级无损 · 16-bit / 44.1 kHz"
            HI_RES_24BIT -> "高解析无损 · 24-bit / 96 kHz+"
            HI_RES -> "高解析度无损音频流"
            ATMOS -> "沉浸空间音频 / 全景声"
            ATMOS_PLUS -> "增强版臻品空间全景声"
            MASTER -> "录音室母带级高解析音频"
            DSD -> "1-bit Direct Stream Digital"
            ORIGINAL -> "本地原生母带直出"
        }

    val isLossless: Boolean
        get() = when (this) {
            LOSSLESS_FLAC, HI_RES_24BIT, HI_RES, ATMOS, ATMOS_PLUS, MASTER, DSD, ORIGINAL -> true
            else -> false
        }

    val isHiRes: Boolean
        get() = when (this) {
            HI_RES_24BIT, HI_RES, ATMOS, ATMOS_PLUS, MASTER, DSD -> true
            else -> false
        }

    companion object {
        /** Standard selectable online tiers for global preference pickers. */
        val selectableOnlineTiers: List<AudioQuality> = listOf(
            MASTER, ATMOS_PLUS, ATMOS, HI_RES, HI_RES_24BIT, LOSSLESS_FLAC, HIGH_320, STANDARD_128
        )

        fun fromRawValue(raw: String): AudioQuality? =
            entries.firstOrNull { it.rawValue == raw }

        fun fromLxKey(lxKey: String): AudioQuality? = when (lxKey.trim().lowercase()) {
            "32k", "32" -> LOW_32
            "64k", "64" -> LOW_64
            "128k", "128", "sq", "standard" -> STANDARD_128
            "256k", "256" -> MEDIUM_256
            "320k", "320", "hq", "high" -> HIGH_320
            "flac", "lossless" -> LOSSLESS_FLAC
            "flac24bit", "flac_24bit", "24bit" -> HI_RES_24BIT
            "hires", "hi-res", "hi_res" -> HI_RES
            "atmos", "dolby" -> ATMOS
            "atmos_plus", "atmos2", "atmos+" -> ATMOS_PLUS
            "master", "jymaster" -> MASTER
            "dsd", "dsf", "dff" -> DSD
            "original", "raw" -> ORIGINAL
            else -> null
        }

        /** Computes the ordered list of qualities to attempt when resolving a remote audio stream. */
        fun fallbackSequence(
            preferred: AudioQuality,
            available: List<AudioQuality>,
            allowFallback: Boolean,
        ): List<AudioQuality> {
            val deduped = available.distinct()
            if (deduped.isEmpty()) {
                if (allowFallback) {
                    val standardPool = listOf(MASTER, HI_RES, HI_RES_24BIT, LOSSLESS_FLAC, HIGH_320, STANDARD_128)
                    val lower = standardPool.filter { it.rank < preferred.rank }.sortedByDescending { it.rank }
                    val higher = standardPool.filter { it.rank > preferred.rank }.sortedBy { it.rank }
                    return listOf(preferred) + lower + higher
                }
                return listOf(preferred)
            }

            if (!allowFallback) {
                return if (preferred in deduped) listOf(preferred) else emptyList()
            }

            val ordered = mutableListOf<AudioQuality>()
            if (preferred in deduped) {
                ordered.add(preferred)
            }
            ordered.addAll(deduped.filter { it.rank < preferred.rank }.sortedByDescending { it.rank })
            if (ordered.isEmpty()) {
                ordered.addAll(deduped.filter { it.rank > preferred.rank }.sortedBy { it.rank })
            }
            return ordered
        }
    }
}
