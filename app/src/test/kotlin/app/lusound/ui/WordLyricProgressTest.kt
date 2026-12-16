package app.lusound.ui

import app.lusound.core.model.LyricDocument
import app.lusound.core.model.LyricLine
import app.lusound.core.model.LyricWord
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class WordLyricProgressTest {
    @Test
    fun wordFillFractionClampsBeforeDuringAndAfterSpanAndHandlesZeroLength() {
        val word = LyricWord(startTimeSec = 10.0, endTimeSec = 12.0, text = "Sonora")
        assertEquals(0f, wordFillFraction(word, 9.5), 1e-4f)
        assertEquals(0.25f, wordFillFraction(word, 10.5), 1e-4f)
        assertEquals(1f, wordFillFraction(word, 12.0), 1e-4f)
        assertEquals(1f, wordFillFraction(word, 14.0), 1e-4f)

        val instant = LyricWord(startTimeSec = 5.0, endTimeSec = 5.0, text = "Hi")
        assertEquals(0f, wordFillFraction(instant, 4.9), 1e-4f)
        assertEquals(1f, wordFillFraction(instant, 5.0), 1e-4f)
    }

    @Test
    fun activeLineIndexRespectsOffsetMsAdjustments() {
        val doc = LyricDocument(
            lines = listOf(
                LyricLine(id = "1", startTimeSec = 5.0, text = "Line 1"),
                LyricLine(id = "2", startTimeSec = 10.0, text = "Line 2"),
                LyricLine(id = "3", startTimeSec = 15.0, text = "Line 3"),
            ),
            offsetMs = 1000, // delays lyrics by 1s -> Line 2 triggers at 11.0s
            isSynced = true,
        )
        assertNull(doc.activeLineIndex(5.5))
        assertEquals(0, doc.activeLineIndex(6.5))
        assertEquals(0, doc.activeLineIndex(10.5))
        assertEquals(1, doc.activeLineIndex(11.0))
        assertEquals(2, doc.activeLineIndex(16.2))
    }
}
