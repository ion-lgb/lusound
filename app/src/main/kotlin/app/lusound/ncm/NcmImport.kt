package app.lusound.ncm

import android.content.Context
import android.net.Uri
import app.lusound.library.Track
import java.io.File
import java.security.MessageDigest

/** Only already-visible cover artwork may be cached. Neither compressed audio nor PCM is written. */
fun readNcmTrack(context: Context, uri: Uri): Track = openNcmFile(context, uri).use { file ->
    val header = file.header
    val availableAudio = (file.length - header.audioOffset).coerceAtLeast(0L)
    if (availableAudio < 4L) throw NcmException("NCM 文件截断或没有完整音频头", null)
    val probeLength = minOf(NCM_HEADER_PROBE_BYTES.toLong(), availableAudio).toInt()
    val encryptedPrefix = ByteArray(probeLength)
    java.io.DataInputStream(file.input).readFully(encryptedPrefix)
    val decryptedPrefix = decryptNcmBytes(encryptedPrefix, 0, header.keyStream)
    if (!payloadMatchesDeclaredFormat(header.metadata.format, decryptedPrefix)) {
        throw NcmException("NCM 解密后的音频标识与声明格式不一致", null)
    }
    val flacInfo = ncmFlacStreamInfo(header.metadata.format, decryptedPrefix)
    val artwork = if (header.coverLength > 0) {
        file.input.channel.position(file.startOffset + header.coverOffset)
        val bytes = ByteArray(header.coverLength)
        java.io.DataInputStream(file.input).readFully(bytes)
        val name = MessageDigest.getInstance("SHA-256").digest(uri.toString().toByteArray()).joinToString("") { "%02x".format(it) }
        val folder = File(context.cacheDir, "ncm-covers")
        if (!folder.isDirectory && !folder.mkdirs()) throw NcmException("无法创建 NCM 封面缓存目录", null)
        val cover = File(folder, "$name.img")
        cover.writeBytes(bytes)
        Uri.fromFile(cover).toString()
    } else null
    Track(
        uri = uri.toString(),
        title = header.metadata.title,
        artist = header.metadata.artist,
        album = header.metadata.album,
        folder = "授权导入",
        durationMs = header.metadata.durationMs,
        artworkUri = artwork,
        container = app.lusound.library.NCM_CONTAINER,
        sourceKind = app.lusound.library.TrackSource.DOCUMENT,
        sourceRef = null,
        sampleRateHz = flacInfo?.sampleRateHz,
        bitDepth = flacInfo?.bitDepth,
    )
}
