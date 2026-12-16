package app.lusound.playback

import app.lusound.core.model.EqualizerState
import kotlin.math.PI
import kotlin.math.sin
import kotlin.math.sqrt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

private fun generateSineBlock(freqHz: Double, sampleRate: Int, frames: Int, amplitude: Double = 0.25): FloatArray {
    val out = FloatArray(frames * 2)
    for (i in 0 until frames) {
        val sample = (amplitude * sin(2.0 * PI * freqHz * i / sampleRate)).toFloat()
        out[i * 2] = sample
        out[i * 2 + 1] = sample
    }
    return out
}

private fun rms(samples: FloatArray, skipFirstFrames: Int = 512): Double {
    val startIdx = skipFirstFrames * 2
    var sum = 0.0
    var count = 0
    for (i in startIdx until samples.size) {
        val s = samples[i].toDouble()
        sum += s * s
        count++
    }
    return sqrt(sum / count.coerceAtLeast(1))
}

class BiquadEqualizerEngineTest {
    @Test
    fun disabledOrFlatEqBypassesCleanlyWithoutAlteringSamples() {
        val engine = BiquadEqualizerEngine(48_000, 2)
        assertTrue(engine.isBypassed())

        val orig = generateSineBlock(1_000.0, 48_000, 1024)
        val copy = orig.copyOf()
        engine.processFloatBlock(copy)
        for (i in orig.indices) {
            assertEquals(orig[i], copy[i], 0.0f)
        }

        engine.updateState(EqualizerState(enabled = true)) // Still flat 0 dB
        assertTrue(engine.isBypassed())
    }

    @Test
    fun peakingBoostRaisesTargetBandSignificantlyWhileLeavingDistantBandNearUnity() {
        val sr = 48_000
        val engine = BiquadEqualizerEngine(sr, 2)
        // Band 5 = 1000 Hz; boost +12 dB
        val gains = MutableList(10) { if (it == 5) 12.0f else 0.0f }
        engine.updateState(EqualizerState(enabled = true, preampDb = 0f, bandGainsDb = gains))
        assertFalse(engine.isBypassed())

        val in1k = generateSineBlock(1_000.0, sr, 4096, amplitude = 0.1)
        val expectedIn1kRms = rms(in1k)
        engine.processFloatBlock(in1k)
        val out1kRms = rms(in1k)
        // +12 dB ~= 3.98x voltage amplitude
        assertTrue("Expected significant boost at 1kHz, ratio=${out1kRms / expectedIn1kRms}", out1kRms > expectedIn1kRms * 3.0)

        engine.reset()
        val in64 = generateSineBlock(64.0, sr, 4096, amplitude = 0.1)
        val expectedIn64Rms = rms(in64)
        engine.processFloatBlock(in64)
        val out64Rms = rms(in64)
        val ratio64 = out64Rms / expectedIn64Rms
        assertTrue("Expected distant 64Hz band near unity, ratio=$ratio64", ratio64 in 0.85..1.18)
    }

    @Test
    fun handlesPreampClampingPcm16AndLowSampleRatesWithoutNaNOrOverflow() {
        // Low sample rate (22.05 kHz < 2 * 16 kHz) tests Nyquist clamping for band 9 (16 kHz)
        val engine = BiquadEqualizerEngine(22_050, 2)
        engine.updateState(
            EqualizerState(
                enabled = true,
                preampDb = 12f,
                bandGainsDb = List(10) { 12f },
            ),
        )

        val loudFloats = generateSineBlock(1_000.0, 22_050, 2048, amplitude = 0.8)
        engine.processFloatBlock(loudFloats)
        assertTrue(loudFloats.all { it.isFinite() && it in -1.0f..1.0f })

        val pcm16 = ShortArray(2048) { (10_000 * sin(2.0 * PI * 1_000.0 * (it / 2) / 22_050.0)).toInt().toShort() }
        engine.processPcm16Block(pcm16)
        assertTrue(pcm16.any { it.toInt() != 0 })
    }
}
