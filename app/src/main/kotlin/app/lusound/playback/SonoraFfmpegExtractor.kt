package app.lusound.playback

import android.content.Context
import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.ParsableByteArray
import androidx.media3.common.util.UnstableApi
import androidx.media3.extractor.DefaultExtractorsFactory
import androidx.media3.extractor.Extractor
import androidx.media3.extractor.ExtractorInput
import androidx.media3.extractor.ExtractorOutput
import androidx.media3.extractor.ExtractorsFactory
import androidx.media3.extractor.PositionHolder
import androidx.media3.extractor.SeekMap
import androidx.media3.extractor.SeekPoint
import androidx.media3.extractor.TrackOutput
import app.lusound.audio.SonoraAudioBridge
import app.lusound.audio.SonoraAudioFormatSniffer
import app.lusound.audio.SonoraNativeDecoder
import java.io.IOException

private const val FFMPEG_READ_FRAMES: Int = 4096

/**
 * Media3 [Extractor] backed by [SonoraAudioBridge] (`AVIOContext` over SAF/file `fd`), enabling
 * zero-temp-file decoding of `APE`, `WavPack`, `AIFF/AIFC`, and `DSD (DSF/DFF)` inside
 * [PlaybackService] with full EQ, FFT spectrum, and CUE clipping support.
 */
@UnstableApi
class SonoraFfmpegExtractor(
    private val context: Context,
    private val uri: Uri?,
) : Extractor {
    private var output: ExtractorOutput? = null
    private var trackOutput: TrackOutput? = null
    private var decoder: SonoraNativeDecoder? = null
    private var pcmByteBuffer = ByteArray(0)
    private var scratchArray = ParsableByteArray(pcmByteBuffer)
    private var sampleRate: Int = 44_100
    private var channels: Int = 2
    private var currentPtsUs: Long = 0L

    override fun sniff(input: ExtractorInput): Boolean {
        if (!SonoraAudioBridge.isAvailable || uri == null) return false
        val length = input.length
        val probeLen = if (length != C.LENGTH_UNSET.toLong()) {
            minOf(SonoraAudioFormatSniffer.HEADER_SNIFF_BYTES.toLong(), length).toInt()
        } else {
            SonoraAudioFormatSniffer.HEADER_SNIFF_BYTES
        }
        if (probeLen < 4) return false

        val header = ByteArray(SonoraAudioFormatSniffer.HEADER_SNIFF_BYTES)
        val ok = runCatching { input.peekFully(header, 0, probeLen, true) }.getOrDefault(false)
        if (!ok) return false
        return SonoraAudioFormatSniffer.matchesAudiophileMagic(header, probeLen)
    }

    override fun init(output: ExtractorOutput) {
        this.output = output
        this.trackOutput = output.track(0, C.TRACK_TYPE_AUDIO)
        output.endTracks()
    }

    @Throws(IOException::class)
    override fun read(input: ExtractorInput, seekPosition: PositionHolder): Int {
        val activeOutput = output ?: return Extractor.RESULT_END_OF_INPUT
        val trackOut = trackOutput ?: return Extractor.RESULT_END_OF_INPUT

        val activeDecoder = decoder ?: openAndConfigureDecoder(activeOutput, trackOut)
        val framesRead = activeDecoder.readPcmFloatBytes(pcmByteBuffer, FFMPEG_READ_FRAMES)
        return when {
            framesRead > 0 -> {
                val byteCount = framesRead * channels * Float.SIZE_BYTES
                scratchArray.reset(pcmByteBuffer, byteCount)
                trackOut.sampleData(scratchArray, byteCount)
                trackOut.sampleMetadata(
                    currentPtsUs,
                    C.BUFFER_FLAG_KEY_FRAME,
                    byteCount,
                    0,
                    null,
                )
                currentPtsUs += (framesRead.toLong() * 1_000_000L) / sampleRate.toLong().coerceAtLeast(1L)
                Extractor.RESULT_CONTINUE
            }
            framesRead == 0 -> Extractor.RESULT_CONTINUE
            framesRead == -1 -> Extractor.RESULT_END_OF_INPUT
            else -> throw IOException("FFmpeg 音频帧解码失败（code=$framesRead）")
        }
    }

    override fun seek(position: Long, timeUs: Long) {
        val clampedUs = timeUs.coerceAtLeast(0L)
        currentPtsUs = clampedUs
        decoder?.seek(clampedUs / 1_000_000.0)
    }

    override fun release() {
        decoder?.abort()
        decoder?.close()
        decoder = null
        output = null
        trackOutput = null
    }

    @Throws(IOException::class)
    private fun openAndConfigureDecoder(
        extractorOutput: ExtractorOutput,
        trackOut: TrackOutput,
    ): SonoraNativeDecoder {
        val targetUri = uri ?: throw IOException("缺少音频 URI，无法打开原生解码器")
        val opened = SonoraAudioBridge.openDecoder(
            context = context,
            uri = targetUri,
            filenameHint = targetUri.lastPathSegment,
        )
        val info = opened.info
        sampleRate = info.outputSampleRate.coerceAtLeast(1)
        channels = info.outputChannels.coerceAtLeast(1)

        val requiredBytes = FFMPEG_READ_FRAMES * channels * Float.SIZE_BYTES
        if (pcmByteBuffer.size < requiredBytes) {
            pcmByteBuffer = ByteArray(requiredBytes)
            scratchArray = ParsableByteArray(pcmByteBuffer)
        }

        val format = Format.Builder()
            .setSampleMimeType(MimeTypes.AUDIO_RAW)
            .setPcmEncoding(C.ENCODING_PCM_FLOAT)
            .setChannelCount(channels)
            .setSampleRate(sampleRate)
            .setAverageBitrate(if (info.bitrateKbps > 0) info.bitrateKbps * 1000 else Format.NO_VALUE)
            .build()
        trackOut.format(format)

        val durationUs = if (info.durationSeconds > 0.0) {
            (info.durationSeconds * 1_000_000.0).toLong()
        } else {
            C.TIME_UNSET
        }
        extractorOutput.seekMap(FfmpegSeekMap(durationUs))

        if (currentPtsUs > 0L) {
            opened.seek(currentPtsUs / 1_000_000.0)
        }
        decoder = opened
        return opened
    }

    private class FfmpegSeekMap(private val durationUs: Long) : SeekMap {
        override fun isSeekable(): Boolean = durationUs != C.TIME_UNSET && durationUs > 0L
        override fun getDurationUs(): Long = durationUs
        override fun getSeekPoints(timeUs: Long): SeekMap.SeekPoints {
            val clamped = if (durationUs != C.TIME_UNSET) {
                timeUs.coerceIn(0L, durationUs)
            } else {
                timeUs.coerceAtLeast(0L)
            }
            val point = SeekPoint(clamped, 0L)
            return SeekMap.SeekPoints(point)
        }
    }
}

/**
 * [ExtractorsFactory] prepending [SonoraFfmpegExtractor] before [DefaultExtractorsFactory]
 * for audiophile containers (`APE`, `WavPack`, `AIFF`, `DSD`) while leaving FLAC/MP3/AAC/OPUS
 * to Media3's native extractors.
 */
@UnstableApi
class SonoraExtractorsFactory(context: Context) : ExtractorsFactory {
    private val appContext = context.applicationContext
    private val defaultFactory = DefaultExtractorsFactory()

    override fun createExtractors(): Array<Extractor> = defaultFactory.createExtractors()

    override fun createExtractors(
        uri: Uri,
        responseHeaders: MutableMap<String, MutableList<String>>,
    ): Array<Extractor> {
        val defaults = defaultFactory.createExtractors(uri, responseHeaders)
        val scheme = uri.scheme?.lowercase()
        val isRemote = scheme == "http" || scheme == "https" || scheme == RemoteStreamUri.SCHEME
        return if (!isRemote && SonoraAudioBridge.isAvailable) {
            arrayOf(SonoraFfmpegExtractor(appContext, uri), *defaults)
        } else {
            defaults
        }
    }
}
