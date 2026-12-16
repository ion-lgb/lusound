package app.lusound.library

import java.nio.charset.Charset
import java.nio.charset.StandardCharsets
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CueSheetParserTest {
    @Test
    fun decodesUtf8BomUtf8Gb18030AndShiftJis() {
        val utf8Bom = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) +
            "TITLE \"范特西\"".toByteArray(StandardCharsets.UTF_8)
        assertEquals("TITLE \"范特西\"", CueSheetParser.decodeText(utf8Bom))

        val gbText = "PERFORMER \"周杰伦\""
        val gbBytes = gbText.toByteArray(Charset.forName("GB18030"))
        assertEquals(gbText, CueSheetParser.decodeText(gbBytes))

        val sjisText = "TITLE \"ｱﾙﾊﾞﾑ\""
        val sjisBytes = sjisText.toByteArray(Charset.forName("Shift_JIS"))
        assertEquals(sjisText, CueSheetParser.decodeText(sjisBytes))
    }

    @Test
    fun parsesCueTimestampsAndTrackIntervalsIncludingIndex00() {
        val cue = """
            REM GENRE Pop
            REM DATE 2001
            PERFORMER "周杰伦"
            TITLE "范特西"
            FILE "Album.wav" WAVE
              TRACK 01 AUDIO
                TITLE "爱在西元前"
                INDEX 01 00:00:00
              TRACK 02 AUDIO
                TITLE "爸我回来了"
                PERFORMER "Jay Chou"
                INDEX 00 03:50:00
                INDEX 01 03:54:15
              TRACK 03 AUDIO
                TITLE "简单爱"
                INDEX 01 07:45:30
        """.trimIndent()

        val parsed = CueSheetParser.parse(
            content = cue,
            cueFileName = "Fantasy.cue",
            cueFileUri = "content://tree/Fantasy.cue",
            siblingFiles = mapOf(
                "Album.flac" to "content://tree/Album.flac",
                "Other.mp3" to "content://tree/Other.mp3",
            ),
        )

        assertEquals("范特西", parsed.albumTitle)
        assertEquals("周杰伦", parsed.albumPerformer)
        assertEquals("Pop", parsed.genre)
        assertEquals(2001, parsed.year)
        assertEquals("content://tree/Album.flac", parsed.audioFileUri)
        assertEquals("Album.flac", parsed.audioFileName)
        assertEquals(3, parsed.entries.size)

        val t1 = parsed.entries[0]
        assertEquals(1, t1.trackNumber)
        assertEquals("爱在西元前", t1.title)
        assertEquals("周杰伦", t1.performer)
        assertEquals(0.0, t1.startTimeSec, 1e-6)
        assertEquals(230.0, requireNotNull(t1.endTimeSec), 1e-6) // Track 2 INDEX 00

        val t2 = parsed.entries[1]
        assertEquals("Jay Chou", t2.performer)
        assertEquals(234.2, t2.startTimeSec, 1e-6) // 3*60 + 54 + 15/75
        assertEquals(465.4, requireNotNull(t2.endTimeSec), 1e-6) // 7*60 + 45 + 30/75

        val t3 = parsed.entries[2]
        assertNull(t3.endTimeSec)
    }

    @Test
    fun resolvesByCueStemWhenReferencedFileIsMissing() {
        val cue = """
            TITLE "Live"
            FILE "C:\Rip\MissingName.wav" WAVE
              TRACK 01 AUDIO
                TITLE "Intro"
                INDEX 01 00:00:00
        """.trimIndent()

        val parsed = CueSheetParser.parse(
            content = cue,
            cueFileName = "LiveDisc.cue",
            cueFileUri = "content://tree/LiveDisc.cue",
            siblingFiles = mapOf("LiveDisc.ape" to "content://tree/LiveDisc.ape"),
        )

        assertEquals("content://tree/LiveDisc.ape", parsed.audioFileUri)
        assertEquals("LiveDisc.ape", parsed.audioFileName)
    }
}
