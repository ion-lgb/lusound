package app.lusound.playback

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor.AudioFormat
import androidx.media3.common.audio.AudioProcessor.UnhandledAudioFormatException
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Pass-through Media3 [BaseAudioProcessor] that taps rendered PCM audio into [SpectrumAnalyzerEngine]
 * without altering the audio stream, publishing 32 logarithmic bands (~30fps) to [bands].
 */
@UnstableApi
class SpectrumAudioProcessor : BaseAudioProcessor() {
    private val engine = SpectrumAnalyzerEngine()
    private val ring = FloatArray(engine.fftSize)
    private var ringCursor = 0
    private var ringFilled = 0

    private val _bands = MutableStateFlow(List(engine.bandCount) { 0f })
    val bands: StateFlow<List<Float>> = _bands.asStateFlow()

    override fun onConfigure(inputAudioFormat: AudioFormat): AudioFormat {
        if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT &&
            inputAudioFormat.encoding != C.ENCODING_PCM_FLOAT
        ) {
            throw UnhandledAudioFormatException(inputAudioFormat)
        }
        return inputAudioFormat
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val remaining = inputBuffer.remaining()
        if (remaining == 0) return

        tapSamples(inputBuffer)

        val outputBuffer = replaceOutputBuffer(remaining)
        outputBuffer.put(inputBuffer)
        outputBuffer.flip()
    }

    private fun tapSamples(buffer: ByteBuffer) {
        val channels = inputAudioFormat.channelCount.coerceAtLeast(1)
        val sampleRate = inputAudioFormat.sampleRate.toFloat()
        if (sampleRate <= 0f) return

        val dup = buffer.slice().order(buffer.order())
        when (inputAudioFormat.encoding) {
            C.ENCODING_PCM_FLOAT -> {
                val floats = dup.asFloatBuffer()
                val total = floats.remaining()
                var i = 0
                while (i < total) {
                    var mono = 0f
                    var c = 0
                    while (c < channels && i + c < total) {
                        mono += floats.get(i + c)
                        c++
                    }
                    pushMono(mono / c.coerceAtLeast(1))
                    i += channels
                }
            }
            C.ENCODING_PCM_16BIT -> {
                val shorts = dup.asShortBuffer()
                val total = shorts.remaining()
                var i = 0
                while (i < total) {
                    var mono = 0f
                    var c = 0
                    while (c < channels && i + c < total) {
                        mono += shorts.get(i + c) / 32768f
                        c++
                    }
                    pushMono(mono / c.coerceAtLeast(1))
                    i += channels
                }
            }
            else -> return
        }

        if (ringFilled >= 64) {
            val ordered = FloatArray(ringFilled)
            val start = (ringCursor - ringFilled + ring.size) % ring.size
            for (k in 0 until ringFilled) {
                ordered[k] = ring[(start + k) % ring.size]
            }
            engine.processIfDue(ordered, ringFilled, sampleRate)?.let { next ->
                _bands.value = next.toList()
            }
        }
    }

    private fun pushMono(sample: Float) {
        ring[ringCursor] = sample
        ringCursor = (ringCursor + 1) % ring.size
        if (ringFilled < ring.size) ringFilled++
    }

    override fun onFlush() {
        clearState()
    }

    override fun onReset() {
        clearState()
    }

    fun clearBands() {
        clearState()
    }

    private fun clearState() {
        ring.fill(0f)
        ringCursor = 0
        ringFilled = 0
        engine.reset()
        _bands.value = List(engine.bandCount) { 0f }
    }
}
