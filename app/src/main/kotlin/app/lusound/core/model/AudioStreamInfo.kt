package app.lusound.core.model

import java.util.Locale
import kotlinx.serialization.Serializable

/**
 * Live or probed telemetry describing the decoded audio stream format.
 * Aligned 1:1 with upstream SonoraCore `AudioFormatInfo` and `ResolvedAudioStream`.
 */
@Serializable
data class AudioFormatInfo(
    val codec: String = "",
    val sampleRate: Int = 0,
    val bitDepth: Int = 0,
    val bitrateKbps: Int = 0,
    val channels: Int = 2,
    val isLossless: Boolean = false,
    val isHiRes: Boolean = false,
    val isDSD: Boolean = false,
) {
    val formattedSampleRate: String
        get() {
            if (sampleRate <= 0) return ""
            val khz = sampleRate / 1000.0
            return if (khz % 1.0 == 0.0) {
                "${khz.toInt()} kHz"
            } else {
                String.format(Locale.US, "%.1f kHz", khz)
            }
        }

    /** Apple Music inspired concise badge label for the Now Playing capsule. */
    val formattedBadge: String
        get() {
            if (isDSD) {
                if (sampleRate >= 5_644_800) return "DSD128"
                if (sampleRate >= 2_822_400) return "DSD64"
                return "DSD"
            }
            if (isHiRes || bitDepth >= 24 || sampleRate > 48_000) {
                return "Hi-Res Lossless"
            }
            if (isLossless) {
                return "Lossless"
            }
            if (bitrateKbps >= 256) {
                return "HQ ${bitrateKbps}k"
            }
            if (bitrateKbps > 0) {
                return "${codec.uppercase(Locale.US)} ${bitrateKbps}k"
            }
            return if (codec.isEmpty()) "Audio" else codec.uppercase(Locale.US)
        }

    /** Detailed telemetry string shown inside the quality sheet. */
    val detailedLabel: String
        get() {
            val parts = mutableListOf<String>()
            if (codec.isNotEmpty()) {
                parts.add(codec.uppercase(Locale.US))
            }
            if (sampleRate > 0) {
                if (bitDepth > 0) {
                    parts.add("$bitDepth-bit/$formattedSampleRate")
                } else {
                    parts.add(formattedSampleRate)
                }
            }
            if (bitrateKbps > 0 && !isLossless && !isDSD) {
                parts.add("$bitrateKbps kbps")
            }
            return parts.joinToString(" · ")
        }
}

/** Concrete playable stream descriptor returned by an [app.lusound.core.contract.AudioStreamResolver]. */
data class ResolvedAudioStream(
    val url: String,
    val headers: Map<String, String> = emptyMap(),
    val quality: AudioQuality,
    val formatHint: String? = null,
    val rangeStartSec: Double? = null,
    val rangeEndSec: Double? = null,
    val sourcePluginId: String? = null,
)
