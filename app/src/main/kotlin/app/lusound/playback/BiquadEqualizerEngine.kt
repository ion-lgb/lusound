package app.lusound.playback

import app.lusound.core.model.EqualizerPreset
import app.lusound.core.model.EqualizerState
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Pure Kotlin 10-band cascading second-order IIR Biquad Equalizer (RBJ Audio EQ Cookbook)
 * matching Sonora's center frequencies: 32, 64, 125, 250, 500, 1K, 2K, 4K, 8K, 16K Hz.
 *
 * Uses immutable `@Volatile` coefficient snapshots so UI state changes apply lock-free on the
 * audio render thread without disturbing existing filter delay states.
 */
class BiquadEqualizerEngine(initialSampleRate: Int = 48_000, initialChannels: Int = 2) {
    private data class BiquadCoeffs(
        val b0: Double,
        val b1: Double,
        val b2: Double,
        val a1: Double,
        val a2: Double,
    )

    private data class Snapshot(
        val sampleRate: Int,
        val bypass: Boolean,
        val preampLinear: Float,
        val bands: Array<BiquadCoeffs>,
    )

    private var sampleRate: Int = initialSampleRate.coerceIn(8_000, 384_000)
    private var channelCount: Int = initialChannels.coerceIn(1, 8)
    private var currentState: EqualizerState = EqualizerState()

    @Volatile
    private var snapshot: Snapshot = buildSnapshot(currentState, sampleRate)

    // Delay state layout: [band * channelCount + ch] -> (z1, z2) in Direct Form II Transposed.
    private var z1: DoubleArray = DoubleArray(BAND_COUNT * channelCount)
    private var z2: DoubleArray = DoubleArray(BAND_COUNT * channelCount)

    fun configure(newSampleRate: Int, newChannelCount: Int) {
        val sr = newSampleRate.coerceIn(8_000, 384_000)
        val ch = newChannelCount.coerceIn(1, 8)
        if (sr != sampleRate || ch != channelCount) {
            sampleRate = sr
            channelCount = ch
            z1 = DoubleArray(BAND_COUNT * ch)
            z2 = DoubleArray(BAND_COUNT * ch)
            snapshot = buildSnapshot(currentState, sr)
        }
    }

    fun updateState(state: EqualizerState) {
        currentState = state
        snapshot = buildSnapshot(state, sampleRate)
    }

    fun isBypassed(): Boolean = snapshot.bypass

    fun reset() {
        z1.fill(0.0)
        z2.fill(0.0)
    }

    /**
     * Processes interleaved 32-bit float PCM samples in-place.
     */
    fun processFloatBlock(samples: FloatArray, sampleCount: Int = samples.size) {
        val snap = snapshot
        if (snap.bypass || sampleCount <= 0) return

        val chCount = channelCount
        val bands = snap.bands
        val preamp = snap.preampLinear
        var ch = 0
        for (i in 0 until sampleCount) {
            var x = (samples[i] * preamp).toDouble()
            for (b in 0 until BAND_COUNT) {
                val c = bands[b]
                val stateIdx = b * chCount + ch
                val y = c.b0 * x + z1[stateIdx]
                z1[stateIdx] = c.b1 * x - c.a1 * y + z2[stateIdx]
                z2[stateIdx] = c.b2 * x - c.a2 * y
                x = y
            }
            samples[i] = x.toFloat().coerceIn(-1.0f, 1.0f)
            ch++
            if (ch >= chCount) ch = 0
        }
    }

    /**
     * Processes interleaved signed 16-bit PCM samples in-place.
     */
    fun processPcm16Block(samples: ShortArray, sampleCount: Int = samples.size) {
        val snap = snapshot
        if (snap.bypass || sampleCount <= 0) return

        val chCount = channelCount
        val bands = snap.bands
        val preamp = snap.preampLinear.toDouble()
        for (i in 0 until sampleCount) {
            val ch = i % chCount
            var x = (samples[i] / 32768.0) * preamp
            for (b in 0 until BAND_COUNT) {
                val c = bands[b]
                val stateIdx = b * chCount + ch
                val y = c.b0 * x + z1[stateIdx]
                z1[stateIdx] = c.b1 * x - c.a1 * y + z2[stateIdx]
                z2[stateIdx] = c.b2 * x - c.a2 * y
                x = y
            }
            val scaled = (x.coerceIn(-1.0, 1.0) * 32767.0).toInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
            samples[i] = scaled.toShort()
        }
    }

    private fun buildSnapshot(state: EqualizerState, sr: Int): Snapshot {
        val gains = if (state.bandGainsDb.size == BAND_COUNT) {
            state.bandGainsDb
        } else {
            EqualizerPreset.FLAT.gainsDb
        }
        val clampedPreamp = state.preampDb.coerceIn(MIN_GAIN_DB, MAX_GAIN_DB)
        val allZero = kotlin.math.abs(clampedPreamp) < 0.01f && gains.all { kotlin.math.abs(it) < 0.01f }
        if (!state.enabled || allZero) {
            return Snapshot(
                sampleRate = sr,
                bypass = true,
                preampLinear = 1.0f,
                bands = Array(BAND_COUNT) { IDENTITY_COEFFS },
            )
        }

        val preampLinear = 10.0.pow(clampedPreamp / 20.0).toFloat()
        val bands = Array(BAND_COUNT) { idx ->
            val gainDb = gains[idx].coerceIn(MIN_GAIN_DB, MAX_GAIN_DB).toDouble()
            val freq = BAND_FREQUENCIES_HZ[idx].toDouble()
            when {
                kotlin.math.abs(gainDb) < 0.01 -> IDENTITY_COEFFS
                idx == 0 -> lowShelf(freq, gainDb, sr.toDouble(), SHELF_SLOPE)
                idx == BAND_COUNT - 1 -> highShelf(freq, gainDb, sr.toDouble(), SHELF_SLOPE)
                else -> peakingEq(freq, gainDb, sr.toDouble(), PEAKING_Q)
            }
        }
        return Snapshot(
            sampleRate = sr,
            bypass = false,
            preampLinear = preampLinear,
            bands = bands,
        )
    }

    private fun peakingEq(freqHz: Double, gainDb: Double, sampleRate: Double, q: Double): BiquadCoeffs {
        val safeFreq = freqHz.coerceIn(10.0, sampleRate * 0.45)
        val a = 10.0.pow(gainDb / 40.0)
        val w0 = 2.0 * PI * safeFreq / sampleRate
        val cosW0 = cos(w0)
        val alpha = sin(w0) / (2.0 * q)

        val b0 = 1.0 + alpha * a
        val b1 = -2.0 * cosW0
        val b2 = 1.0 - alpha * a
        val a0 = 1.0 + alpha / a
        val a1 = -2.0 * cosW0
        val a2 = 1.0 - alpha / a

        return BiquadCoeffs(b0 / a0, b1 / a0, b2 / a0, a1 / a0, a2 / a0)
    }

    private fun lowShelf(freqHz: Double, gainDb: Double, sampleRate: Double, slope: Double): BiquadCoeffs {
        val safeFreq = freqHz.coerceIn(10.0, sampleRate * 0.45)
        val a = 10.0.pow(gainDb / 40.0)
        val w0 = 2.0 * PI * safeFreq / sampleRate
        val cosW0 = cos(w0)
        val sinW0 = sin(w0)
        val alpha = sinW0 / 2.0 * sqrt((a + 1.0 / a) * (1.0 / slope - 1.0) + 2.0)
        val twoSqrtAAlpha = 2.0 * sqrt(a) * alpha

        val b0 = a * ((a + 1.0) - (a - 1.0) * cosW0 + twoSqrtAAlpha)
        val b1 = 2.0 * a * ((a - 1.0) - (a + 1.0) * cosW0)
        val b2 = a * ((a + 1.0) - (a - 1.0) * cosW0 - twoSqrtAAlpha)
        val a0 = (a + 1.0) + (a - 1.0) * cosW0 + twoSqrtAAlpha
        val a1 = -2.0 * ((a - 1.0) + (a + 1.0) * cosW0)
        val a2 = (a + 1.0) + (a - 1.0) * cosW0 - twoSqrtAAlpha

        return BiquadCoeffs(b0 / a0, b1 / a0, b2 / a0, a1 / a0, a2 / a0)
    }

    private fun highShelf(freqHz: Double, gainDb: Double, sampleRate: Double, slope: Double): BiquadCoeffs {
        val safeFreq = freqHz.coerceIn(10.0, sampleRate * 0.45)
        val a = 10.0.pow(gainDb / 40.0)
        val w0 = 2.0 * PI * safeFreq / sampleRate
        val cosW0 = cos(w0)
        val sinW0 = sin(w0)
        val alpha = sinW0 / 2.0 * sqrt((a + 1.0 / a) * (1.0 / slope - 1.0) + 2.0)
        val twoSqrtAAlpha = 2.0 * sqrt(a) * alpha

        val b0 = a * ((a + 1.0) + (a - 1.0) * cosW0 + twoSqrtAAlpha)
        val b1 = -2.0 * a * ((a - 1.0) + (a + 1.0) * cosW0)
        val b2 = a * ((a + 1.0) + (a - 1.0) * cosW0 - twoSqrtAAlpha)
        val a0 = (a + 1.0) - (a - 1.0) * cosW0 + twoSqrtAAlpha
        val a1 = 2.0 * ((a - 1.0) - (a + 1.0) * cosW0)
        val a2 = (a + 1.0) - (a - 1.0) * cosW0 - twoSqrtAAlpha

        return BiquadCoeffs(b0 / a0, b1 / a0, b2 / a0, a1 / a0, a2 / a0)
    }

    companion object {
        const val BAND_COUNT: Int = 10
        const val MIN_GAIN_DB: Float = -12.0f
        const val MAX_GAIN_DB: Float = 12.0f
        private const val PEAKING_Q: Double = 1.414
        private const val SHELF_SLOPE: Double = 0.75
        val BAND_FREQUENCIES_HZ: List<Int> = EqualizerPreset.BAND_FREQUENCIES_HZ
        private val IDENTITY_COEFFS = BiquadCoeffs(1.0, 0.0, 0.0, 0.0, 0.0)
    }
}
