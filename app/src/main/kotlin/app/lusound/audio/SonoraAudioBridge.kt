package app.lusound.audio

import android.content.Context
import android.net.Uri
import android.os.ParcelFileDescriptor
import androidx.annotation.Keep
import java.io.File
import java.io.IOException

/**
 * Technical stream descriptor populated by native `sonora_decoder_open_fd`.
 * Field names and types are referenced directly from `sonora_jni.c`.
 */
@Keep
class NativeStreamInfo {
    @JvmField var durationSeconds: Double = 0.0
    @JvmField var sourceSampleRate: Int = 0
    @JvmField var outputSampleRate: Int = 0
    @JvmField var sourceChannels: Int = 0
    @JvmField var outputChannels: Int = 0
    @JvmField var bitDepth: Int = 0
    @JvmField var bitrateKbps: Int = 0
    @JvmField var codecName: String? = null
    @JvmField var isDsd: Boolean = false
    @JvmField var isLossless: Boolean = false
    @JvmField var errorMessage: String? = null
}

/**
 * Metadata and embedded cover art extracted by native `sonora_probe_metadata_fd`.
 * Field names and types are referenced directly from `sonora_jni.c`.
 */
@Keep
class NativeProbedMetadata {
    @JvmField var title: String? = null
    @JvmField var artist: String? = null
    @JvmField var album: String? = null
    @JvmField var albumArtist: String? = null
    @JvmField var genre: String? = null
    @JvmField var date: String? = null
    @JvmField var lyrics: String? = null
    @JvmField var codecName: String? = null
    @JvmField var trackNumber: Int = 0
    @JvmField var discNumber: Int = 0
    @JvmField var durationSeconds: Double = 0.0
    @JvmField var sampleRate: Int = 0
    @JvmField var bitDepth: Int = 0
    @JvmField var bitrateKbps: Int = 0
    @JvmField var channels: Int = 0
    @JvmField var artworkData: ByteArray? = null
}

/** Pure-Kotlin container header magic sniffer for audiophile formats handled via FFmpeg. */
object SonoraAudioFormatSniffer {
    const val HEADER_SNIFF_BYTES: Int = 16

    fun matchesAudiophileMagic(header: ByteArray, length: Int = header.size): Boolean {
        val len = minOf(length, header.size)
        if (len < 4) return false

        // Monkey's Audio: "MAC "
        if (matchesAscii(header, 0, "MAC ")) return true
        // WavPack: "wvpk"
        if (matchesAscii(header, 0, "wvpk")) return true
        // Sony DSF: "DSD "
        if (matchesAscii(header, 0, "DSD ")) return true
        // AIFF / AIFC: "FORM" + 4-byte size + ("AIFF" | "AIFC")
        if (len >= 12 && matchesAscii(header, 0, "FORM") &&
            (matchesAscii(header, 8, "AIFF") || matchesAscii(header, 8, "AIFC"))
        ) {
            return true
        }
        // DSDIFF (DFF): "FRM8" + 8-byte size + "DSD "
        if (len >= 16 && matchesAscii(header, 0, "FRM8") && matchesAscii(header, 12, "DSD ")) {
            return true
        }
        return false
    }

    private fun matchesAscii(buf: ByteArray, offset: Int, ascii: String): Boolean {
        if (offset < 0 || offset + ascii.length > buf.size) return false
        for (i in ascii.indices) {
            if (buf[offset + i] != ascii[i].code.toByte()) return false
        }
        return true
    }
}

/** Active native FFmpeg audio decoder instance backed by `sonora_decoder_t`. */
class SonoraNativeDecoder internal constructor(
    private var handle: Long,
    val info: NativeStreamInfo,
    private val releaseBridge: (Long) -> Unit,
    private val readBridge: (Long, ByteArray, Int) -> Int,
    private val seekBridge: (Long, Double) -> Int,
    private val abortBridge: (Long) -> Unit,
) : AutoCloseable {
    val isOpen: Boolean
        get() = handle != 0L

    fun readPcmFloatBytes(outLittleEndianBytes: ByteArray, maxFrames: Int): Int {
        val ptr = handle
        if (ptr == 0L) return -1
        return readBridge(ptr, outLittleEndianBytes, maxFrames)
    }

    fun seek(relativeSeconds: Double): Boolean {
        val ptr = handle
        if (ptr == 0L) return false
        return seekBridge(ptr, relativeSeconds.coerceAtLeast(0.0)) >= 0
    }

    fun abort() {
        val ptr = handle
        if (ptr != 0L) {
            abortBridge(ptr)
        }
    }

    override fun close() {
        val ptr = handle
        if (ptr != 0L) {
            handle = 0L
            releaseBridge(ptr)
        }
    }
}

/**
 * Safe JNI facade over C11 `SonoraAudioBridge` + Android SAF `fd` `AVIOContext`.
 * Gracefully degrades with `isAvailable == false` under JVM unit tests or environments
 * lacking native `.so` artifacts.
 */
@Keep
object SonoraAudioBridge {
    val isAvailable: Boolean = runCatching {
        System.loadLibrary("avutil")
        System.loadLibrary("swresample")
        System.loadLibrary("avcodec")
        System.loadLibrary("avformat")
        System.loadLibrary("sonora_ffmpeg")
        true
    }.getOrDefault(false)

    @JvmStatic
    private external fun nativeVersion(): String?

    @JvmStatic
    private external fun nativeProbeFd(fd: Int, filenameHint: String?): NativeProbedMetadata?

    @JvmStatic
    private external fun nativeOpenFd(
        fd: Int,
        filenameHint: String?,
        rangeStart: Double,
        rangeEnd: Double,
        targetSampleRate: Int,
        outInfo: NativeStreamInfo,
    ): Long

    @JvmStatic
    private external fun nativeReadPcmFloatBytes(
        handle: Long,
        outLittleEndianBytes: ByteArray,
        maxFrames: Int,
    ): Int

    @JvmStatic
    private external fun nativeSeek(handle: Long, relativeSeconds: Double): Int

    @JvmStatic
    private external fun nativeAbort(handle: Long)

    @JvmStatic
    private external fun nativeClose(handle: Long)

    fun versionString(): String? {
        if (!isAvailable) return null
        return runCatching { nativeVersion() }.getOrNull()
    }

    fun probeMetadata(
        context: Context,
        uri: Uri,
        displayName: String? = null,
    ): NativeProbedMetadata? {
        if (!isAvailable) return null
        val pfd = openParcelFd(context, uri) ?: return null
        return pfd.use { descriptor ->
            val hint = displayName ?: uri.lastPathSegment
            runCatching { nativeProbeFd(descriptor.fd, hint) }.getOrNull()
        }
    }

    @Throws(IOException::class)
    fun openDecoder(
        context: Context,
        uri: Uri,
        filenameHint: String? = null,
        rangeStartSec: Double = 0.0,
        rangeEndSec: Double = 0.0,
        targetSampleRate: Int = 0,
    ): SonoraNativeDecoder {
        if (!isAvailable) {
            throw IOException("Sonora FFmpeg 原生解码库未加载")
        }
        val pfd = openParcelFd(context, uri)
            ?: throw IOException("无法打开音频文件描述符：$uri")
        val info = NativeStreamInfo()
        val handle = pfd.use { descriptor ->
            val hint = filenameHint ?: uri.lastPathSegment
            nativeOpenFd(descriptor.fd, hint, rangeStartSec, rangeEndSec, targetSampleRate, info)
        }
        if (handle == 0L) {
            throw IOException(info.errorMessage ?: "FFmpeg 无法打开音频流")
        }
        return SonoraNativeDecoder(
            handle = handle,
            info = info,
            releaseBridge = ::nativeClose,
            readBridge = ::nativeReadPcmFloatBytes,
            seekBridge = ::nativeSeek,
            abortBridge = ::nativeAbort,
        )
    }

    private fun openParcelFd(context: Context, uri: Uri): ParcelFileDescriptor? {
        return try {
            when (uri.scheme?.lowercase()) {
                null, "", "file" -> {
                    val path = uri.path ?: uri.toString()
                    ParcelFileDescriptor.open(File(path), ParcelFileDescriptor.MODE_READ_ONLY)
                }
                else -> context.contentResolver.openFileDescriptor(uri, "r")
            }
        } catch (_: Throwable) {
            null
        }
    }
}
