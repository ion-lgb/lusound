package app.lusound.playback

import kotlin.math.PI
import kotlin.math.sin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SpectrumAnalyzerEngineTest {
    @Test
    fun detectsPeakNear1kHzAppliesSmoothingAndEnforces30FpsThrottle() {
        var fakeTimeMs = 1_000L
        val engine = SpectrumAnalyzerEngine(fftSize = 1024, bandCount = 32, clockMs = { fakeTimeMs })

        // Too few samples returns null
        assertNull(engine.processIfDue(FloatArray(32), sampleRate = 48_000f))

        val sr = 48_000f
        val tone1k = FloatArray(1024) { i ->
            (0.8 * sin(2.0 * PI * 1_000.0 * i / sr)).toFloat()
        }

        val first = engine.processIfDue(tone1k, sampleRate = sr)
        assertNotNull(first)
        assertEquals(32, first!!.size)

        // Immediately calling again within 32ms is throttled
        fakeTimeMs += 16L
        assertNull(engine.processIfDue(tone1k, sampleRate = sr))

        // After >= 32ms interval, new frame emits & peak bin lies in mid-frequency 1kHz band (bands 14..21)
        fakeTimeMs += 20L
        val second = engine.processIfDue(tone1k, sampleRate = sr)!!
        val peakBandIdx = second.indices.maxByOrNull { second[it] }!!
        assertTrue("Expected 1kHz peak around bands 14..21, got $peakBandIdx", peakBandIdx in 14..21)
        assertTrue(second[peakBandIdx] > first[peakBandIdx] - 0.01f)

        // Silence should decay smoothly rather than dropping straight to 0 in one frame (DECAY_ALPHA = 0.22)
        fakeTimeMs += 40L
        val silence = FloatArray(1024)
        val afterSilence = engine.processIfDue(silence, sampleRate = sr)!!
        assertTrue(afterSilence[peakBandIdx] in 0.01f..second[peakBandIdx])
    }
}
