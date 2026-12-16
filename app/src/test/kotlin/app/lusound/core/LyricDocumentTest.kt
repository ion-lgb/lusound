package app.lusound.core

import app.lusound.core.model.LyricDocument
import app.lusound.core.model.LyricLine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LyricDocumentTest {
    private val doc = LyricDocument(
        lines = listOf(
            LyricLine(id = "1", startTimeSec = 10.0, text = "Line 1"),
            LyricLine(id = "2", startTimeSec = 15.0, text = "Line 2"),
            LyricLine(id = "3", startTimeSec = 22.0, text = "Line 3"),
        ),
        offsetMs = 500,
        isSynced = true,
    )

    @Test
    fun activeLineIndexRespectsOffsetAndBinarySearch() {
        // offsetMs = 500 -> adjusted = timeSec - 0.5
        assertNull(doc.activeLineIndex(10.4))
        assertEquals(0, doc.activeLineIndex(10.5))
        assertEquals(1, doc.activeLineIndex(15.5))
        assertEquals(2, doc.activeLineIndex(30.0))
    }

    @Test
    fun lineProgressClampsWithinLineSpan() {
        // Line 0: 10.0..15.0 (span 5.0); at timeSec=13.0 -> adjusted=12.5 -> (12.5-10.0)/5.0 = 0.5
        assertEquals(0.5, doc.lineProgress(13.0, 0), 1e-6)
        assertEquals(0.0, doc.lineProgress(5.0, 0), 1e-6)
        assertEquals(1.0, doc.lineProgress(20.0, 0), 1e-6)
    }
}
