package app.lusound.lyrics

import app.lusound.core.model.LyricDocument
import app.lusound.core.model.LyricLine
import app.lusound.core.model.LyricPayload
import app.lusound.core.model.LyricWord
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.pow

/**
 * LRC parser supporting standard line timestamps, `[offset:]`, word-by-word `<mm:ss.xx>` karaoke
 * timelines, bilingual translations (`tlyric`), romaji (`rlyric`), and plain text fallback.
 * Ported 1:1 from upstream SonoraLyrics `LrcParser`.
 */
object LrcParser {
    private val LINE_TIME_PATTERN = Regex("\\[(\\d{1,3}):(\\d{1,2})(?:[.:](\\d{1,3}))?(?:-[0-9]+)?]")
    private val WORD_TIME_PATTERN = Regex("<(\\d{1,3}):(\\d{1,2})(?:[.:](\\d{1,3}))?>")
    private val OFFSET_PATTERN = Regex("\\[offset:\\s*([+-]?\\d+)\\s*]", RegexOption.IGNORE_CASE)
    private val METADATA_TAG_PREFIXES = listOf("[ti:", "[ar:", "[al:", "[by:", "[offset:", "[re:", "[ve:")

    fun parse(payload: LyricPayload): LyricDocument = parse(
        lrc = payload.lrc,
        tlyric = payload.tlyric,
        rlyric = payload.rlyric,
        sourceLabel = payload.sourceLabel,
    )

    fun parse(
        lrc: String,
        tlyric: String? = null,
        rlyric: String? = null,
        sourceLabel: String = "",
    ): LyricDocument {
        val (mainLines, offsetMs) = parseSingleLrc(lrc)
        if (mainLines.isEmpty()) {
            val plainLines = lrc
                .replace("\r\n", "\n")
                .replace('\r', '\n')
                .split('\n')
                .map { it.trim() }
                .filter { it.isNotEmpty() && !isMetadataTag(it) }
                .mapIndexed { idx, line ->
                    LyricLine(
                        id = "plain-$idx",
                        startTimeSec = idx.toDouble(),
                        text = line,
                    )
                }
            return LyricDocument(
                lines = plainLines,
                offsetMs = offsetMs,
                sourceLabel = sourceLabel,
                isSynced = false,
            )
        }

        val merged = mainLines.toMutableList()
        if (!tlyric.isNullOrEmpty()) {
            val (transLines, _) = parseSingleLrc(tlyric)
            attachSecondary(transLines, merged, isTranslation = true)
        }
        if (!rlyric.isNullOrEmpty()) {
            val (romajiLines, _) = parseSingleLrc(rlyric)
            attachSecondary(romajiLines, merged, isTranslation = false)
        }

        for (idx in merged.indices) {
            val line = merged[idx]
            if (line.endTimeSec == null && idx + 1 < merged.size) {
                merged[idx] = line.copy(endTimeSec = merged[idx + 1].startTimeSec)
            }
        }

        return LyricDocument(
            lines = merged,
            offsetMs = offsetMs,
            sourceLabel = sourceLabel,
            isSynced = true,
        )
    }

    /** Decodes raw LRC file bytes using UTF-8 BOM, strict UTF-8, GB18030, Shift-JIS, or UTF-8 fallback. */
    fun decodeText(bytes: ByteArray): String {
        if (bytes.size >= 3 &&
            bytes[0] == 0xEF.toByte() &&
            bytes[1] == 0xBB.toByte() &&
            bytes[2] == 0xBF.toByte()
        ) {
            decodeStrict(bytes, 3, bytes.size - 3, StandardCharsets.UTF_8)?.let { return it }
        }
        decodeStrict(bytes, 0, bytes.size, StandardCharsets.UTF_8)?.let { return it }
        val gbCharset = when {
            Charset.isSupported("GB18030") -> Charset.forName("GB18030")
            Charset.isSupported("GBK") -> Charset.forName("GBK")
            else -> null
        }
        if (gbCharset != null) {
            decodeStrict(bytes, 0, bytes.size, gbCharset)?.let { return it }
        }
        if (Charset.isSupported("Shift_JIS")) {
            decodeStrict(bytes, 0, bytes.size, Charset.forName("Shift_JIS"))?.let { return it }
        }
        return String(bytes, StandardCharsets.UTF_8)
    }

    private fun decodeStrict(bytes: ByteArray, offset: Int, length: Int, charset: Charset): String? = try {
        charset.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
            .decode(ByteBuffer.wrap(bytes, offset, length))
            .toString()
    } catch (_: CharacterCodingException) {
        null
    }

    private fun parseSingleLrc(raw: String): Pair<List<LyricLine>, Int> {
        val normalized = raw
            .replace("\r\n", "\n")
            .replace('\r', '\n')
        val rawLines = normalized.split('\n')

        var offsetMs = 0
        val parsed = mutableListOf<LyricLine>()

        for (rawLine in rawLines) {
            val line = rawLine.trim()
            if (line.isEmpty()) continue

            val offsetMatch = OFFSET_PATTERN.find(line)
            if (offsetMatch != null) {
                offsetMs = offsetMatch.groupValues[1].toIntOrNull() ?: offsetMs
                continue
            }

            val matches = LINE_TIME_PATTERN.findAll(line).toList()
            val lastMatch = matches.lastOrNull() ?: continue

            val rawTextPart = line.substring(lastMatch.range.last + 1).trim()
            val timestamps = matches.mapNotNull(::parseTimestampMatch)
            val words = parseWordTimestamps(rawTextPart)
            val cleanText = WORD_TIME_PATTERN.replace(rawTextPart, "").trim()

            if (cleanText.isEmpty() && timestamps.size > 1) {
                continue
            }

            for ((idx, ts) in timestamps.withIndex()) {
                val lineWords = if (idx == 0 && words.isNotEmpty()) words else emptyList()
                parsed.add(
                    LyricLine(
                        id = "$ts-${parsed.size}",
                        startTimeSec = ts,
                        endTimeSec = lineWords.lastOrNull()?.endTimeSec,
                        text = cleanText,
                        words = lineWords,
                    ),
                )
            }
        }

        parsed.sortBy { it.startTimeSec }
        return parsed to offsetMs
    }

    private fun parseWordTimestamps(text: String): List<LyricWord> {
        val matches = WORD_TIME_PATTERN.findAll(text).toList()
        if (matches.isEmpty()) return emptyList()

        val words = mutableListOf<LyricWord>()
        for (i in matches.indices) {
            val match = matches[i]
            val start = parseTimestampMatch(match) ?: continue
            val contentStart = match.range.last + 1
            val contentEnd = if (i + 1 < matches.size) matches[i + 1].range.first else text.length
            if (contentStart > contentEnd) continue
            val wordText = text.substring(contentStart, contentEnd)
            val nextStart = if (i + 1 < matches.size) {
                parseTimestampMatch(matches[i + 1]) ?: (start + 0.4)
            } else {
                start + 0.5
            }
            if (wordText.isNotEmpty()) {
                words.add(
                    LyricWord(
                        startTimeSec = start,
                        endTimeSec = max(start, nextStart),
                        text = wordText,
                    ),
                )
            }
        }
        return words
    }

    private fun parseTimestampMatch(match: MatchResult): Double? {
        val mins = match.groupValues.getOrNull(1)?.toDoubleOrNull() ?: return null
        val secs = match.groupValues.getOrNull(2)?.toDoubleOrNull() ?: return null
        val fracStr = match.groupValues.getOrNull(3).orEmpty()
        val frac = if (fracStr.isNotEmpty()) {
            val rawVal = fracStr.toDoubleOrNull() ?: 0.0
            if (fracStr.length == 3) rawVal / 1000.0 else rawVal / 10.0.pow(fracStr.length.toDouble())
        } else {
            0.0
        }
        return mins * 60.0 + secs + frac
    }

    private fun attachSecondary(
        secondary: List<LyricLine>,
        primary: MutableList<LyricLine>,
        isTranslation: Boolean,
    ) {
        val toleranceSec = 0.08
        for (sec in secondary) {
            val clean = sec.text.trim()
            if (clean.isEmpty()) continue

            var bestIdx: Int? = null
            var bestDiff = Double.MAX_VALUE
            for (idx in primary.indices) {
                val diff = abs(primary[idx].startTimeSec - sec.startTimeSec)
                if (diff <= toleranceSec && diff < bestDiff) {
                    bestDiff = diff
                    bestIdx = idx
                }
            }
            if (bestIdx != null) {
                primary[bestIdx] = if (isTranslation) {
                    primary[bestIdx].copy(translation = clean)
                } else {
                    primary[bestIdx].copy(romaji = clean)
                }
            }
        }
    }

    private fun isMetadataTag(line: String): Boolean {
        val lower = line.lowercase(Locale.US)
        return METADATA_TAG_PREFIXES.any { lower.startsWith(it) }
    }
}
