package app.lusound.audio

import androidx.core.net.toUri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SonoraAudioBridgeInstrumentedTest {
    @Test
    fun loadsNativeBridgeAndDecodesAiffAndDsfViaFdAvioContext() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        assertTrue("Expected libsonora_ffmpeg.so + FFmpeg 7.1 to load", SonoraAudioBridge.isAvailable)
        val version = SonoraAudioBridge.versionString().orEmpty()
        assertTrue("Expected FFmpeg 7.1 version, got '$version'", version.startsWith("7.1"))

        val workDir = File(context.cacheDir, "ffmpeg_instrumented_test").apply { mkdirs() }
        val aiffFile = File(workDir, "sine_test.aiff")
        val dsfFile = File(workDir, "dsd64_test.dsf")

        try {
            writeTestAiff(aiffFile, durationSeconds = 1.0, sampleRate = 44_100)
            writeTestDsf(dsfFile, blockCount = 44)

            // 1. Verify AIFF metadata probe + float32 PCM decode + seek
            val aiffUri = aiffFile.toUri()
            val aiffMeta = SonoraAudioBridge.probeMetadata(context, aiffUri, aiffFile.name)
            assertNotNull(aiffMeta)
            assertEquals(44_100, aiffMeta!!.sampleRate)
            assertEquals(16, aiffMeta.bitDepth)
            assertEquals(2, aiffMeta.channels)
            assertTrue("AIFF duration expected ~1.0s, got ${aiffMeta.durationSeconds}", aiffMeta.durationSeconds > 0.8)

            SonoraAudioBridge.openDecoder(context, aiffUri, aiffFile.name).use { dec ->
                assertTrue(dec.info.isLossless)
                assertEquals(44_100, dec.info.outputSampleRate)
                assertEquals(2, dec.info.outputChannels)

                val chunk = ByteArray(2048 * 2 * 4)
                val frames = dec.readPcmFloatBytes(chunk, 2048)
                assertTrue("Expected decoded AIFF frames > 0, got $frames", frames > 0)
                assertTrue("Decoded AIFF PCM must carry non-zero sine energy", maxAbsFloat(chunk, frames * 2) > 0.05f)

                assertTrue("AIFF seek(0.25) should succeed", dec.seek(0.25))
                val postSeekFrames = dec.readPcmFloatBytes(chunk, 1024)
                assertTrue("Expected post-seek frames > 0", postSeekFrames > 0)
            }

            // 2. Verify Sony DSF (DSD64) ID3 metadata probe + DSD->PCM float decode
            val dsfUri = dsfFile.toUri()
            val dsfMeta = SonoraAudioBridge.probeMetadata(context, dsfUri, dsfFile.name)
            assertNotNull(dsfMeta)
            assertEquals("DSD Test Track", dsfMeta!!.title)
            assertEquals("LuSound Native", dsfMeta.artist)
            assertEquals(2_822_400, dsfMeta.sampleRate)
            assertEquals(1, dsfMeta.bitDepth)
            assertEquals(2, dsfMeta.channels)
            assertTrue("Expected DSD codec name, got ${dsfMeta.codecName}", dsfMeta.codecName?.contains("dsd") == true)

            SonoraAudioBridge.openDecoder(context, dsfUri, dsfFile.name).use { dec ->
                assertTrue(dec.info.isDsd)
                assertTrue(dec.info.isLossless)
                val chunk = ByteArray(4096 * 2 * 4)
                var totalFrames = 0
                var maxAmp = 0f
                repeat(12) {
                    val f = dec.readPcmFloatBytes(chunk, 4096)
                    if (f > 0) {
                        totalFrames += f
                        maxAmp = maxOf(maxAmp, maxAbsFloat(chunk, f * 2))
                    }
                }
                assertTrue("Expected decoded DSD frames > 0, got $totalFrames", totalFrames > 0)
                assertTrue("Expected non-zero demodulated DSD audio, got maxAmp=$maxAmp", maxAmp > 0.02f)
            }
        } finally {
            workDir.deleteRecursively()
        }
    }

    private fun maxAbsFloat(littleEndianBytes: ByteArray, floatCount: Int): Float {
        val fb = ByteBuffer.wrap(littleEndianBytes).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer()
        var peak = 0f
        for (i in 0 until floatCount) {
            peak = maxOf(peak, abs(fb.get(i)))
        }
        return peak
    }

    private fun writeTestAiff(file: File, durationSeconds: Double, sampleRate: Int) {
        val frames = (durationSeconds * sampleRate).roundToInt()
        val pcmBytes = frames * 2 * 2
        val formSize = 4 + (8 + 18) + (8 + 8 + pcmBytes)
        val out = ByteBuffer.allocate(8 + formSize).order(ByteOrder.BIG_ENDIAN)

        out.put("FORM".toByteArray(Charsets.US_ASCII))
        out.putInt(formSize)
        out.put("AIFF".toByteArray(Charsets.US_ASCII))

        // COMM chunk
        out.put("COMM".toByteArray(Charsets.US_ASCII))
        out.putInt(18)
        out.putShort(2) // channels
        out.putInt(frames)
        out.putShort(16) // bit depth
        // IEEE 754 80-bit extended representation of 44100.0
        out.put(byteArrayOf(0x40, 0x0E, 0xAC.toByte(), 0x44, 0, 0, 0, 0, 0, 0))

        // SSND chunk
        out.put("SSND".toByteArray(Charsets.US_ASCII))
        out.putInt(8 + pcmBytes)
        out.putInt(0) // offset
        out.putInt(0) // blockSize
        for (i in 0 until frames) {
            val s = (sin(2.0 * PI * 440.0 * i / sampleRate) * 16_000.0).roundToInt().toShort()
            out.putShort(s)
            out.putShort(s)
        }
        file.writeBytes(out.array())
    }

    private fun writeTestDsf(file: File, blockCount: Int) {
        val blockBytes = 4096
        val samplesPerChannel = blockCount.toLong() * blockBytes * 8L
        val payloadBytes = blockCount.toLong() * 2L * blockBytes
        val dataChunkSize = 12L + payloadBytes
        val dsdChunkSize = 28L
        val fmtChunkSize = 52L
        val audioEndOffset = dsdChunkSize + fmtChunkSize + dataChunkSize

        val id3Tag = buildId3v2Tag(title = "DSD Test Track", artist = "LuSound Native")
        val totalSize = audioEndOffset + id3Tag.size

        val header = ByteBuffer.allocate((dsdChunkSize + fmtChunkSize + 12L).toInt()).order(ByteOrder.LITTLE_ENDIAN)
        // "DSD " chunk
        header.put("DSD ".toByteArray(Charsets.US_ASCII))
        header.putLong(dsdChunkSize)
        header.putLong(totalSize)
        header.putLong(audioEndOffset)

        // "fmt " chunk
        header.put("fmt ".toByteArray(Charsets.US_ASCII))
        header.putLong(fmtChunkSize)
        header.putInt(1) // formatVersion
        header.putInt(0) // formatId = DSD raw
        header.putInt(2) // channelType = stereo
        header.putInt(2) // channelNum
        header.putInt(2_822_400) // DSD64 sample frequency
        header.putInt(1) // bits per sample
        header.putLong(samplesPerChannel)
        header.putInt(blockBytes)
        header.putInt(0) // reserved

        // "data" chunk header
        header.put("data".toByteArray(Charsets.US_ASCII))
        header.putLong(dataChunkSize)

        // Generate 1-bit sigma-delta modulated 440 Hz sine wave, LSB-first per block per channel.
        val body = ByteArray(payloadBytes.toInt())
        var err = 0.0
        var sampleIdx = 0L
        for (b in 0 until blockCount) {
            val lOff = b * 2 * blockBytes
            val rOff = lOff + blockBytes
            for (byteIdx in 0 until blockBytes) {
                var packed = 0
                for (bitIdx in 0 until 8) {
                    val target = 0.45 * sin(2.0 * PI * 440.0 * sampleIdx / 2_822_400.0)
                    val bit = if (target >= err) 1 else 0
                    val quant = if (bit == 1) 1.0 else -1.0
                    err += quant - target
                    if (bit == 1) packed = packed or (1 shl bitIdx)
                    sampleIdx++
                }
                val bVal = packed.toByte()
                body[lOff + byteIdx] = bVal
                body[rOff + byteIdx] = bVal
            }
        }

        file.outputStream().use { fos ->
            fos.write(header.array())
            fos.write(body)
            fos.write(id3Tag)
        }
    }

    private fun buildId3v2Tag(title: String, artist: String): ByteArray {
        val frames = ByteArrayOutputStream()
        fun writeFrame(id: String, text: String) {
            val payload = ByteArrayOutputStream().apply {
                write(0x03) // UTF-8 encoding
                write(text.toByteArray(Charsets.UTF_8))
                write(0x00)
            }.toByteArray()
            val frameHdr = ByteBuffer.allocate(10).order(ByteOrder.BIG_ENDIAN).apply {
                put(id.toByteArray(Charsets.US_ASCII))
                putInt(payload.size)
                putShort(0)
            }.array()
            frames.write(frameHdr)
            frames.write(payload)
        }
        writeFrame("TIT2", title)
        writeFrame("TPE1", artist)
        val frameBytes = frames.toByteArray()
        val s = frameBytes.size
        val tagHdr = byteArrayOf(
            'I'.code.toByte(), 'D'.code.toByte(), '3'.code.toByte(),
            3, 0, // ID3v2.3
            0,
            ((s shr 21) and 0x7F).toByte(),
            ((s shr 14) and 0x7F).toByte(),
            ((s shr 7) and 0x7F).toByte(),
            (s and 0x7F).toByte(),
        )
        return tagHdr + frameBytes
    }
}
