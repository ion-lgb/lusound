package app.lusound.playback

import app.lusound.core.model.AudioQuality
import app.lusound.core.model.QualityPreference
import app.lusound.core.model.ResolvedAudioStream
import app.lusound.core.model.Track
import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap

data class RemoteStreamRequest(
    val trackId: String,
    val sourceKey: String,
    val remoteId: String,
    val preferredQuality: AudioQuality,
    val allowFallback: Boolean,
) {
    val logicalCacheKey: String
        get() = RemoteStreamUri.logicalCacheKey(sourceKey, remoteId, preferredQuality)
}

/**
 * Pure JVM-safe URI codec for lazy remote stream resolution (`sonora-remote://track?...`).
 * Stream URLs are never persisted; cache keys are derived deterministically from `(source, remoteId, quality)`.
 */
object RemoteStreamUri {
    const val SCHEME: String = "sonora-remote"
    private const val HOST: String = "track"

    fun isRemoteStreamUri(rawUri: String?): Boolean =
        rawUri != null && rawUri.startsWith("$SCHEME://", ignoreCase = true)

    fun encode(track: Track, preference: QualityPreference = QualityPreference()): String {
        val remoteId = track.remoteId ?: track.id
        return encode(
            trackId = track.id,
            sourceKey = track.sourceKey,
            remoteId = remoteId,
            preferredQuality = preference.preferredQuality,
            allowFallback = preference.allowAutomaticFallback,
        )
    }

    fun encode(
        trackId: String,
        sourceKey: String,
        remoteId: String,
        preferredQuality: AudioQuality,
        allowFallback: Boolean,
    ): String = buildString {
        append("$SCHEME://$HOST?")
        append("trackId=").append(urlEncode(trackId))
        append("&source=").append(urlEncode(sourceKey))
        append("&id=").append(urlEncode(remoteId))
        append("&q=").append(urlEncode(preferredQuality.rawValue))
        append("&fallback=").append(if (allowFallback) "1" else "0")
    }

    fun decode(rawUri: String): RemoteStreamRequest? {
        if (!isRemoteStreamUri(rawUri)) return null
        val parsed = runCatching { URI(rawUri) }.getOrNull() ?: return null
        val query = parsed.rawQuery ?: return null
        val params = buildMap {
            for (pair in query.split('&')) {
                val eq = pair.indexOf('=')
                if (eq <= 0) continue
                val key = urlDecode(pair.substring(0, eq))
                val value = urlDecode(pair.substring(eq + 1))
                put(key, value)
            }
        }
        val trackId = params["trackId"]?.takeIf { it.isNotEmpty() } ?: return null
        val source = params["source"]?.takeIf { it.isNotEmpty() } ?: return null
        val id = params["id"]?.takeIf { it.isNotEmpty() } ?: return null
        val quality = params["q"]?.let(AudioQuality::fromLxKey) ?: AudioQuality.LOSSLESS_FLAC
        val fallback = params["fallback"] != "0"
        return RemoteStreamRequest(
            trackId = trackId,
            sourceKey = source,
            remoteId = id,
            preferredQuality = quality,
            allowFallback = fallback,
        )
    }

    fun logicalCacheKey(sourceKey: String, remoteId: String, quality: AudioQuality): String =
        "sonora:${sourceKey.lowercase()}:$remoteId:${quality.rawValue}"

    private fun urlEncode(value: String): String =
        URLEncoder.encode(value, Charsets.UTF_8.name())

    private fun urlDecode(value: String): String =
        URLDecoder.decode(value, Charsets.UTF_8.name())
}

/**
 * Memory-only short-TTL cache holding pre-resolved stream URLs (e.g., from [QualitySwitchCoordinator])
 * so playback does not resolve the same stream twice during an immediate switch. Never written to disk.
 */
class EphemeralStreamMemoryCache(
    private val ttlMs: Long = 30_000L,
    private val clockMs: () -> Long = { System.currentTimeMillis() },
) {
    private data class Entry(
        val stream: ResolvedAudioStream,
        val expiresAtMs: Long,
    )

    private val entries = ConcurrentHashMap<String, Entry>()

    fun put(trackId: String, requestedQuality: AudioQuality, stream: ResolvedAudioStream) {
        pruneExpired()
        val key = key(trackId, requestedQuality)
        entries[key] = Entry(stream = stream, expiresAtMs = clockMs() + ttlMs)
    }

    fun consume(trackId: String, requestedQuality: AudioQuality): ResolvedAudioStream? {
        val entry = entries.remove(key(trackId, requestedQuality)) ?: return null
        return if (entry.expiresAtMs >= clockMs()) entry.stream else null
    }

    /** Non-destructive lookup so seeks, range opens, and replays reuse the live URL in RAM. */
    fun peek(trackId: String, requestedQuality: AudioQuality): ResolvedAudioStream? {
        val entryKey = key(trackId, requestedQuality)
        val entry = entries[entryKey] ?: return null
        if (entry.expiresAtMs < clockMs()) {
            entries.remove(entryKey, entry)
            return null
        }
        return entry.stream
    }

    fun invalidate(trackId: String, requestedQuality: AudioQuality) {
        entries.remove(key(trackId, requestedQuality))
    }

    fun clear() {
        entries.clear()
    }

    private fun pruneExpired() {
        val now = clockMs()
        entries.entries.removeIf { it.value.expiresAtMs < now }
    }

    private fun key(trackId: String, quality: AudioQuality): String = "$trackId|${quality.rawValue}"
}
