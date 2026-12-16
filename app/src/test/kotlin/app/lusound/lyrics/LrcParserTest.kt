package app.lusound.lyrics

import java.nio.charset.Charset
import java.nio.charset.StandardCharsets
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LrcParserTest {
    @Test
    fun parsesOffsetMultiTimestampWordByWordAndSecondaryTracks() {
        val mainLrc = """
            [ti:晴天]
            [offset:250]
            [00:10.00][00:40.00]故事的小黄花
            [00:15.50]<00:15.50>从<00:16.00>出生<00:16.50>那年就飘着
        """.trimIndent()
        val transLrc = """
            [00:10.02][00:40.02]Little yellow flower of the story
            [00:15.55]Floating since the year I was born
        """.trimIndent()
        val romajiLrc = """
            [00:10.00]gu shi de xiao huang hua
        """.trimIndent()

        val doc = LrcParser.parse(
            lrc = mainLrc,
            tlyric = transLrc,
            rlyric = romajiLrc,
            sourceLabel = "网易云",
        )

        assertTrue(doc.isSynced)
        assertEquals(250, doc.offsetMs)
        assertEquals("网易云", doc.sourceLabel)
        assertEquals(3, doc.lines.size)

        val first = doc.lines[0]
        assertEquals(10.0, first.startTimeSec, 1e-6)
        assertEquals(15.5, requireNotNull(first.endTimeSec), 1e-6)
        assertEquals("故事的小黄花", first.text)
        assertEquals("Little yellow flower of the story", first.translation)
        assertEquals("gu shi de xiao huang hua", first.romaji)

        val second = doc.lines[1]
        assertEquals(15.5, second.startTimeSec, 1e-6)
        assertEquals("从出生那年就飘着", second.text)
        assertEquals("Floating since the year I was born", second.translation)
        assertEquals(3, second.words.size)
        assertEquals("从", second.words[0].text)
        assertEquals(15.5, second.words[0].startTimeSec, 1e-6)
        assertEquals(16.0, second.words[0].endTimeSec, 1e-6)

        val repeated = doc.lines[2]
        assertEquals(40.0, repeated.startTimeSec, 1e-6)
        assertEquals("故事的小黄花", repeated.text)
        assertEquals("Little yellow flower of the story", repeated.translation)
    }

    @Test
    fun fallsBackToUnsyncedPlainLyricsAndStripsMetadataTags() {
        val raw = """
            [ti:Plain Song]
            [ar:Artist]
            第一行歌词
            第二行歌词
        """.trimIndent()

        val doc = LrcParser.parse(lrc = raw, sourceLabel = "内嵌")
        assertFalse(doc.isSynced)
        assertEquals(listOf("第一行歌词", "第二行歌词"), doc.lines.map { it.text })
        assertNull(doc.activeLineIndex(1.0))
    }

    @Test
    fun decodesBomAndGb18030LrcBytes() {
        val bom = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) +
            "[00:01.00]中文歌词".toByteArray(StandardCharsets.UTF_8)
        assertEquals("[00:01.00]中文歌词", LrcParser.decodeText(bom))

        val gb = "[00:02.00]繁体與簡體".toByteArray(Charset.forName("GB18030"))
        assertEquals("[00:02.00]繁体與簡體", LrcParser.decodeText(gb))
    }
}
