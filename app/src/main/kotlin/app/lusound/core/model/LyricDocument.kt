package app.lusound.core.model

import java.util.UUID
import kotlin.math.max
import kotlin.math.min
import kotlinx.serialization.Serializable

@Serializable
data class LyricWord(
    val startTimeSec: Double,
    val endTimeSec: Double,
    val text: String,
) {
    val id: String
        get() = "$startTimeSec-$text"
}

@Serializable
data class LyricLine(
    val id: String = UUID.randomUUID().toString(),
    val startTimeSec: Double,
    val endTimeSec: Double? = null,
    val text: String,
    val translation: String? = null,
    val romaji: String? = null,
    val words: List<LyricWord> = emptyList(),
)

@Serializable
data class LyricPayload(
    val lrc: String,
    val tlyric: String? = null,
    val rlyric: String? = null,
    val sourceLabel: String = "",
)

@Serializable
data class LyricDocument(
    val lines: List<LyricLine> = emptyList(),
    val offsetMs: Int = 0,
    val sourceLabel: String = "",
    val isSynced: Boolean = true,
) {
    val isEmpty: Boolean
        get() = lines.isEmpty()

    /** Binary search for the active lyric line index at a given playback timestamp in seconds. */
    fun activeLineIndex(timeSec: Double): Int? {
        if (!isSynced || lines.isEmpty()) return null
        val adjusted = timeSec - (offsetMs / 1000.0)
        if (adjusted < lines[0].startTimeSec) return null

        var low = 0
        var high = lines.lastIndex
        var result = 0
        while (low <= high) {
            val mid = low + (high - low) / 2
            if (lines[mid].startTimeSec <= adjusted) {
                result = mid
                low = mid + 1
            } else {
                high = mid - 1
            }
        }
        return result
    }

    /** Computes normalized 0..1 progress within the currently active line. */
    fun lineProgress(timeSec: Double, lineIndex: Int): Double {
        if (!isSynced || lineIndex !in lines.indices) return 0.0
        val adjusted = timeSec - (offsetMs / 1000.0)
        val line = lines[lineIndex]
        val nextStart = when {
            line.endTimeSec != null && line.endTimeSec > line.startTimeSec -> line.endTimeSec
            lineIndex + 1 < lines.size -> lines[lineIndex + 1].startTimeSec
            else -> line.startTimeSec + 4.0
        }
        val span = max(0.2, nextStart - line.startTimeSec)
        return min(1.0, max(0.0, (adjusted - line.startTimeSec) / span))
    }
}
