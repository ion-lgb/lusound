package app.lusound.library

import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets
import java.util.Locale

data class ParsedCueSheet(
    val cueFileUri: String,
    val albumTitle: String,
    val albumPerformer: String,
    val genre: String,
    val year: Int?,
    val referencedFileName: String?,
    val audioFileUri: String?,
    val audioFileName: String?,
    val entries: List<CueTrackEntry>,
) {
    data class CueTrackEntry(
        val trackNumber: Int,
        val title: String,
        val performer: String,
        val startTimeSec: Double,
        val endTimeSec: Double?,
    )
}

/**
 * CUE sheet parser ported 1:1 from upstream SonoraLibrary `CueSheetParser`,
 * adapted to SAF document trees and JVM testing.
 */
object CueSheetParser {
    val AUDIO_EXTENSIONS: List<String> = listOf(
        "flac", "ape", "wv", "wav", "aiff", "aif", "m4a", "alac", "mp3", "ogg", "opus", "dsf", "dff", "aac",
    )

    private data class RawTrack(
        val number: Int,
        var title: String? = null,
        var performer: String? = null,
        var index01: Double? = null,
        var index00: Double? = null,
    )

    /** Decodes raw CUE bytes using UTF-8 BOM, strict UTF-8, GB18030, Shift-JIS, or fallback UTF-8. */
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

    fun parse(
        bytes: ByteArray,
        cueFileName: String,
        cueFileUri: String,
        siblingFiles: Map<String, String> = emptyMap(),
    ): ParsedCueSheet = parse(
        content = decodeText(bytes),
        cueFileName = cueFileName,
        cueFileUri = cueFileUri,
        siblingFiles = siblingFiles,
    )

    fun parse(
        content: String,
        cueFileName: String,
        cueFileUri: String,
        siblingFiles: Map<String, String> = emptyMap(),
    ): ParsedCueSheet {
        val lines = content
            .replace("\r\n", "\n")
            .replace('\r', '\n')
            .split('\n')

        var albumTitle = fileStem(cueFileName)
        var albumPerformer = ""
        var genre = ""
        var year: Int? = null
        var referencedFileName: String? = null

        val rawTracks = mutableListOf<RawTrack>()
        var currentTrackIdx: Int? = null

        for (rawLine in lines) {
            val line = rawLine.trim()
            if (line.isEmpty()) continue
            val upper = line.uppercase(Locale.US)

            if (upper.startsWith("REM ")) {
                val rest = line.drop(4).trim()
                val restUpper = rest.uppercase(Locale.US)
                if (restUpper.startsWith("GENRE ")) {
                    genre = unquote(rest.drop(6))
                } else if (restUpper.startsWith("DATE ")) {
                    val dateStr = unquote(rest.drop(5))
                    year = dateStr.take(4).toIntOrNull() ?: year
                }
                continue
            }

            if (upper.startsWith("FILE ")) {
                val extracted = extractFileName(line)
                if (extracted != null && referencedFileName == null) {
                    referencedFileName = extracted
                }
                continue
            }

            if (upper.startsWith("TRACK ")) {
                val parts = line.split(Regex("\\s+"))
                val num = parts.getOrNull(1)?.toIntOrNull()
                if (num != null) {
                    rawTracks.add(RawTrack(number = num))
                    currentTrackIdx = rawTracks.lastIndex
                }
                continue
            }

            if (upper.startsWith("TITLE ")) {
                val value = unquote(line.drop(6))
                val idx = currentTrackIdx
                if (idx != null) {
                    rawTracks[idx].title = value
                } else {
                    albumTitle = value
                }
                continue
            }

            if (upper.startsWith("PERFORMER ")) {
                val value = unquote(line.drop(10))
                val idx = currentTrackIdx
                if (idx != null) {
                    rawTracks[idx].performer = value
                } else {
                    albumPerformer = value
                }
                continue
            }

            if (upper.startsWith("INDEX ")) {
                val idx = currentTrackIdx ?: continue
                val parts = line.split(Regex("\\s+"))
                val time = parts.getOrNull(2)?.let(::parseCueTimestamp)
                if (time != null) {
                    when (parts[1]) {
                        "01" -> rawTracks[idx].index01 = time
                        "00" -> rawTracks[idx].index00 = time
                    }
                }
            }
        }

        val entries = buildList {
            for (i in rawTracks.indices) {
                val rt = rawTracks[i]
                val start = rt.index01 ?: rt.index00 ?: continue
                val end = if (i + 1 < rawTracks.size) {
                    val nextTrack = rawTracks[i + 1]
                    nextTrack.index00 ?: nextTrack.index01
                } else {
                    null
                }
                add(
                    ParsedCueSheet.CueTrackEntry(
                        trackNumber = rt.number,
                        title = rt.title?.takeIf { it.isNotEmpty() } ?: "Track ${rt.number}",
                        performer = rt.performer?.takeIf { it.isNotEmpty() }
                            ?: albumPerformer.ifEmpty { "未知艺人" },
                        startTimeSec = start,
                        endTimeSec = end,
                    ),
                )
            }
        }

        val resolved = resolveAudioFile(
            referencedFileName = referencedFileName,
            cueFileName = cueFileName,
            siblingFiles = siblingFiles,
        )

        return ParsedCueSheet(
            cueFileUri = cueFileUri,
            albumTitle = albumTitle,
            albumPerformer = albumPerformer.ifEmpty { "未知艺人" },
            genre = genre,
            year = year,
            referencedFileName = referencedFileName,
            audioFileUri = resolved?.second,
            audioFileName = resolved?.first,
            entries = entries,
        )
    }

    /** Converts MM:SS:FF (75 frames per second) into seconds. */
    fun parseCueTimestamp(raw: String): Double? {
        val parts = raw.trim().split(':')
        if (parts.size != 3) return null
        val mins = parts[0].toDoubleOrNull() ?: return null
        val secs = parts[1].toDoubleOrNull() ?: return null
        val frames = parts[2].toDoubleOrNull() ?: return null
        return mins * 60.0 + secs + (frames / 75.0)
    }

    private fun resolveAudioFile(
        referencedFileName: String?,
        cueFileName: String,
        siblingFiles: Map<String, String>,
    ): Pair<String, String>? {
        if (siblingFiles.isEmpty()) return null
        val byLowerName = siblingFiles.entries.associate { (name, uri) ->
            name.lowercase(Locale.US) to (name to uri)
        }

        if (referencedFileName != null) {
            val baseName = referencedFileName.replace('\\', '/').substringAfterLast('/')
            byLowerName[baseName.lowercase(Locale.US)]?.let { return it }

            val stem = fileStem(baseName)
            for (ext in AUDIO_EXTENSIONS) {
                byLowerName["$stem.$ext".lowercase(Locale.US)]?.let { return it }
            }
        }

        val cueStem = fileStem(cueFileName)
        for (ext in AUDIO_EXTENSIONS) {
            byLowerName["$cueStem.$ext".lowercase(Locale.US)]?.let { return it }
        }
        return null
    }

    private fun fileStem(name: String): String {
        val dot = name.lastIndexOf('.')
        return if (dot > 0) name.substring(0, dot) else name
    }

    private fun unquote(raw: String): String {
        var s = raw.trim()
        if (s.startsWith('"') && s.endsWith('"') && s.length >= 2) {
            s = s.substring(1, s.length - 1)
        }
        return s.trim()
    }

    private fun extractFileName(line: String): String? {
        val firstQuote = line.indexOf('"')
        val lastQuote = line.lastIndexOf('"')
        if (firstQuote in 0 until lastQuote) {
            return line.substring(firstQuote + 1, lastQuote)
        }
        val parts = line.split(Regex("\\s+"))
        return parts.getOrNull(1)
    }
}
