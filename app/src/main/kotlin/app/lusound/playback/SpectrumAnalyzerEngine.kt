package app.lusound.playback

import android.os.SystemClock
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Pure Kotlin 32-band logarithmic FFT spectrum analyzer ported 1:1 from upstream Sonora
 * `SpectrumAnalyzer.swift`:
 * - Hann window + 1024-point in-place Radix-2 Cooley-Tukey FFT
 * - 32 log-spaced bands from 32 Hz up to min(16 kHz, sampleRate / 2)
 * - dB scaling `(db + 64) / 56` clamped to `[0, 1]`
 * - Asymmetric exponential smoothing (`0.55` rise / `0.22` decay) at ~30fps
 */
class SpectrumAnalyzerEngine(
    val fftSize: Int = 1024,
    val bandCount: Int = 32,
    private val clockMs: () -> Long = { SystemClock.elapsedRealtime() },
) {
    private val half: Int = fftSize / 2
    private val hannWindow: FloatArray = FloatArray(fftSize) { i ->
        (0.5 * (1.0 - cos(2.0 * PI * i / fftSize))).toFloat()
    }
    private val smoothedBands: FloatArray = FloatArray(bandCount)
    private val lock = Any()
    private var lastEmitMs: Long = Long.MIN_VALUE

    // Reusable work buffers under lock
    private val realBuf = FloatArray(fftSize)
    private val imagBuf = FloatArray(fftSize)
    private val magnitudes = FloatArray(half)

    fun reset() {
        synchronized(lock) {
            smoothedBands.fill(0f)
            lastEmitMs = Long.MIN_VALUE
        }
    }

    /**
     * Analyzes mono float samples in `[-1, 1]` and returns [bandCount] smoothed magnitudes in `[0, 1]`
     * when the ~30fps cadence (`>= 32ms`) elapses, or `null` when throttled or too few samples.
     */
    fun processIfDue(samples: FloatArray, count: Int = samples.size, sampleRate: Float): FloatArray? {
        if (count < 64 || sampleRate <= 0f) return null

        val now = clockMs()
        synchronized(lock) {
            if (lastEmitMs != Long.MIN_VALUE && now - lastEmitMs < EMIT_INTERVAL_MS) {
                return null
            }
            lastEmitMs = now

            val n = min(count, fftSize)
            realBuf.fill(0f)
            imagBuf.fill(0f)
            for (i in 0 until n) {
                realBuf[i] = samples[i] * hannWindow[i]
            }

            fftRadix2(realBuf, imagBuf, fftSize)

            // Scale real-input FFT magnitudes to match 0..1 amplitude
            for (k in 0 until half) {
                val re = realBuf[k]
                val im = imagBuf[k]
                magnitudes[k] = re * re + im * im
            }

            val nyquist = max(4_000.0, sampleRate / 2.0)
            val minFreq = 32.0
            val maxFreq = min(16_000.0, nyquist)
            val binHz = nyquist / half.toDouble()

            val out = FloatArray(bandCount)
            for (b in 0 until bandCount) {
                val t0 = b.toDouble() / bandCount
                val t1 = (b + 1).toDouble() / bandCount
                val f0 = minFreq * (maxFreq / minFreq).pow(t0)
                val f1 = minFreq * (maxFreq / minFreq).pow(t1)

                val startBin = (f0 / binHz).toInt().coerceIn(1, half - 1)
                val endBin = (f1 / binHz).toInt().coerceIn(startBin, half - 1)

                var peak = 0f
                for (bin in startBin..endBin) {
                    if (magnitudes[bin] > peak) peak = magnitudes[bin]
                }

                // Coherent gain compensation for Hann window (~0.5) & real symmetry (*2)
                val rms = sqrt(peak.toDouble()) * 2.0 / n.toDouble()
                val db = 20.0 * log10(max(rms, 1e-6))
                val base = ((db + 68.0) / 52.0).toFloat().coerceIn(0f, 1f)
                // Gentle perceptual high-frequency tilt so musical harmonics stay lively without lifting silence
                val tilt = if (base > 0.02f) (b.toFloat() / bandCount) * 0.08f else 0f
                val normalized = (base + tilt).coerceIn(0f, 1f)
                val prev = smoothedBands[b]
                val coeff = if (normalized > prev) RISE_ALPHA else DECAY_ALPHA
                val smoothed = prev + (normalized - prev) * coeff
                smoothedBands[b] = smoothed
                out[b] = smoothed
            }
            return out
        }
    }

    private fun fftRadix2(real: FloatArray, imag: FloatArray, n: Int) {
        // Bit-reversal permutation
        var j = 0
        for (i in 1 until n) {
            var bit = n shr 1
            while ((j and bit) != 0) {
                j = j xor bit
                bit = bit shr 1
            }
            j = j xor bit
            if (i < j) {
                val tr = real[i]
                real[i] = real[j]
                real[j] = tr
                val ti = imag[i]
                imag[i] = imag[j]
                imag[j] = ti
            }
        }

        // Iterative Cooley-Tukey stages
        var len = 2
        while (len <= n) {
            val halfLen = len shr 1
            val angle = -2.0 * PI / len
            val wLenR = cos(angle).toFloat()
            val wLenI = sin(angle).toFloat()

            var start = 0
            while (start < n) {
                var wR = 1f
                var wI = 0f
                for (k in 0 until halfLen) {
                    val evenIdx = start + k
                    val oddIdx = evenIdx + halfLen
                    val tR = wR * real[oddIdx] - wI * imag[oddIdx]
                    val tI = wR * imag[oddIdx] + wI * real[oddIdx]
                    real[oddIdx] = real[evenIdx] - tR
                    imag[oddIdx] = imag[evenIdx] - tI
                    real[evenIdx] = real[evenIdx] + tR
                    imag[evenIdx] = imag[evenIdx] + tI

                    val nextWR = wR * wLenR - wI * wLenI
                    wI = wR * wLenI + wI * wLenR
                    wR = nextWR
                }
                start += len
            }
            len = len shl 1
        }
    }

    companion object {
        const val EMIT_INTERVAL_MS: Long = 32L
        const val RISE_ALPHA: Float = 0.62f
        const val DECAY_ALPHA: Float = 0.20f
    }
}
