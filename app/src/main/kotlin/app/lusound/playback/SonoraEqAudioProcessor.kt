package app.lusound.playback

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor.AudioFormat
import androidx.media3.common.audio.AudioProcessor.UnhandledAudioFormatException
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import app.lusound.core.model.EqualizerState
import java.nio.ByteBuffer

/**
 * Media3 [BaseAudioProcessor] applying [BiquadEqualizerEngine] 10-band IIR filtering inline
 * inside ExoPlayer's `DefaultAudioSink` pipeline for both 16-bit integer and 32-bit float PCM.
 */
@UnstableApi
class SonoraEqAudioProcessor : BaseAudioProcessor() {
    private val engine = BiquadEqualizerEngine()
    private var floatScratch = FloatArray(0)
    private var shortScratch = ShortArray(0)

    fun applyState(state: EqualizerState) {
        engine.updateState(state)
    }

    override fun onConfigure(inputAudioFormat: AudioFormat): AudioFormat {
        if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT &&
            inputAudioFormat.encoding != C.ENCODING_PCM_FLOAT
        ) {
            throw UnhandledAudioFormatException(inputAudioFormat)
        }
        if (inputAudioFormat.sampleRate > 0 && inputAudioFormat.channelCount > 0) {
            engine.configure(inputAudioFormat.sampleRate, inputAudioFormat.channelCount)
        }
        return inputAudioFormat
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val remaining = inputBuffer.remaining()
        if (remaining == 0) return

        val outputBuffer = replaceOutputBuffer(remaining)
        if (engine.isBypassed()) {
            outputBuffer.put(inputBuffer)
            outputBuffer.flip()
            return
        }

        val order = inputBuffer.order()
        outputBuffer.order(order)

        when (inputAudioFormat.encoding) {
            C.ENCODING_PCM_FLOAT -> {
                val sampleCount = remaining / 4
                if (floatScratch.size < sampleCount) {
                    floatScratch = FloatArray(sampleCount)
                }
                inputBuffer.asFloatBuffer().get(floatScratch, 0, sampleCount)
                inputBuffer.position(inputBuffer.position() + sampleCount * 4)
                engine.processFloatBlock(floatScratch, sampleCount)
                outputBuffer.asFloatBuffer().put(floatScratch, 0, sampleCount)
                outputBuffer.position(sampleCount * 4)
                outputBuffer.flip()
            }
            C.ENCODING_PCM_16BIT -> {
                val sampleCount = remaining / 2
                if (shortScratch.size < sampleCount) {
                    shortScratch = ShortArray(sampleCount)
                }
                inputBuffer.asShortBuffer().get(shortScratch, 0, sampleCount)
                inputBuffer.position(inputBuffer.position() + sampleCount * 2)
                engine.processPcm16Block(shortScratch, sampleCount)
                outputBuffer.asShortBuffer().put(shortScratch, 0, sampleCount)
                outputBuffer.position(sampleCount * 2)
                outputBuffer.flip()
            }
            else -> {
                outputBuffer.put(inputBuffer)
                outputBuffer.flip()
            }
        }
    }

    override fun onFlush() {
        engine.reset()
    }

    override fun onReset() {
        engine.reset()
        floatScratch = FloatArray(0)
        shortScratch = ShortArray(0)
    }
}
