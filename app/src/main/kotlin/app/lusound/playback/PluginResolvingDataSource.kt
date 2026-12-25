package app.lusound.playback

import android.content.Context
import android.net.Uri
import androidx.core.net.toUri
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.TransferListener
import androidx.media3.datasource.okhttp.OkHttpDataSource
import app.lusound.core.model.AudioQuality
import app.lusound.core.model.PluginException
import app.lusound.core.model.QualityPreference
import app.lusound.core.model.ResolvedAudioStream
import app.lusound.core.model.Track
import app.lusound.core.model.TrackSourceKind
import java.io.EOFException
import java.io.IOException
import java.net.SocketException
import java.net.SocketTimeoutException
import java.util.Locale
import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient

/**
 * Returns true only for transient socket EOF/reset errors worth an immediate single retry.
 * Timeouts and HTTP status errors (e.g. 403/404/410) fail fast straight to refresh/fallback.
 */
@UnstableApi
internal fun isTransientStreamRetryable(error: IOException): Boolean {
    val visited = mutableSetOf<Throwable>()
    var current: Throwable? = error
    while (current != null && visited.add(current)) {
        if (current is SocketTimeoutException || current is HttpDataSource.InvalidResponseCodeException) {
            return false
        }
        if (current is EOFException || current is SocketException) {
            return true
        }
        val msg = current.message?.lowercase(Locale.US).orEmpty()
        if (
            msg.contains("unexpected end of stream") ||
            msg.contains("connection reset") ||
            msg.contains("broken pipe")
        ) {
            return true
        }
        current = current.cause
    }
    return false
}

/**
 * Coordinates opening a resolved remote audio stream with smart retry, cached-URL refresh, and
 * optional quality-tier downgrade when the upstream CDN rejects or drops the stream.
 * [onStreamResolved] is invoked strictly after upstream open succeeds; [onStreamFailed] is
 * invoked if all attempts fail.
 */
@UnstableApi
internal inline fun <R> openResolvedStreamWithFallback(
    track: Track,
    allowFallback: Boolean,
    initialStream: ResolvedAudioStream,
    resolveQuality: (AudioQuality) -> ResolvedAudioStream,
    tryOpenUpstream: (ResolvedAudioStream) -> R,
    onStreamResolved: (String, ResolvedAudioStream) -> Unit,
    onStreamFailed: (String) -> Unit,
    isCachedInitial: Boolean = false,
    noinline refreshInitialStream: (() -> ResolvedAudioStream)? = null,
    shouldRetryError: (IOException) -> Boolean = ::isTransientStreamRetryable,
): R {
    val attemptedUrls = mutableSetOf(initialStream.url.trim())
    var lastError: IOException? = null

    val initialError: IOException = try {
        val result = tryOpenUpstream(initialStream)
        onStreamResolved(track.id, initialStream)
        return result
    } catch (error: IOException) {
        error
    }
    lastError = initialError

    if (isCachedInitial && refreshInitialStream != null) {
        val refreshed = try {
            refreshInitialStream()
        } catch (_: PluginException) {
            null
        } catch (error: IOException) {
            lastError = error
            null
        }
        if (refreshed != null && attemptedUrls.add(refreshed.url.trim())) {
            val refreshAttempts = 2
            for (attempt in 0 until refreshAttempts) {
                try {
                    val result = tryOpenUpstream(refreshed)
                    onStreamResolved(track.id, refreshed)
                    return result
                } catch (error: IOException) {
                    lastError = error
                    if (attempt == 0 && !shouldRetryError(error)) {
                        break
                    }
                }
            }
        }
    } else if (shouldRetryError(initialError)) {
        try {
            val result = tryOpenUpstream(initialStream)
            onStreamResolved(track.id, initialStream)
            return result
        } catch (error: IOException) {
            lastError = error
        }
    }

    if (allowFallback) {
        val fallbackQualities = AudioQuality.fallbackSequence(
            preferred = initialStream.quality,
            available = track.availableQualities,
            allowFallback = true,
        ).filter { it.rank < initialStream.quality.rank }.take(2)

        for (candidateQuality in fallbackQualities) {
            val candidateStream = try {
                resolveQuality(candidateQuality)
            } catch (_: PluginException) {
                continue
            } catch (error: IOException) {
                lastError = error
                continue
            }
            if (!attemptedUrls.add(candidateStream.url.trim())) continue
            try {
                val result = tryOpenUpstream(candidateStream)
                onStreamResolved(track.id, candidateStream)
                return result
            } catch (error: IOException) {
                lastError = error
            }
        }
    }

    onStreamFailed(track.id)
    throw (lastError ?: IOException("音频流打开失败"))
}

/**
 * Media3 [DataSource] intercepting `sonora-remote://` URIs at playback open time to resolve
 * fresh stream URLs + custom headers via enabled LX source plugins, while delegating all local
 * (`content://`, `file://`, CUE) and direct HTTP URIs to [DefaultDataSource].
 */
@UnstableApi
class PluginResolvingDataSource(
    private val defaultDelegate: DataSource,
    private val httpFactory: OkHttpDataSource.Factory,
    private val lookupTrack: (String) -> Track?,
    private val ephemeralStreams: EphemeralStreamMemoryCache,
    private val resolveStream: suspend (Track, QualityPreference) -> ResolvedAudioStream,
    private val onStreamResolved: (String, ResolvedAudioStream) -> Unit,
    private val onStreamFailed: (String) -> Unit = {},
) : DataSource {

    class Factory(
        context: Context,
        httpClient: OkHttpClient,
        private val lookupTrack: (String) -> Track?,
        private val ephemeralStreams: EphemeralStreamMemoryCache,
        private val resolveStream: suspend (Track, QualityPreference) -> ResolvedAudioStream,
        private val onStreamResolved: (String, ResolvedAudioStream) -> Unit,
        private val onStreamFailed: (String) -> Unit = {},
    ) : DataSource.Factory {
        private val appContext = context.applicationContext
        private val httpFactory = OkHttpDataSource.Factory(httpClient)
        private val defaultFactory = DefaultDataSource.Factory(appContext, httpFactory)

        override fun createDataSource(): DataSource = PluginResolvingDataSource(
            defaultDelegate = defaultFactory.createDataSource(),
            httpFactory = httpFactory,
            lookupTrack = lookupTrack,
            ephemeralStreams = ephemeralStreams,
            resolveStream = resolveStream,
            onStreamResolved = onStreamResolved,
            onStreamFailed = onStreamFailed,
        )
    }

    private val listeners = mutableListOf<TransferListener>()
    private var activeDelegate: DataSource? = null
    private var openedUri: Uri? = null

    override fun addTransferListener(transferListener: TransferListener) {
        listeners += transferListener
        activeDelegate?.addTransferListener(transferListener)
    }

    override fun open(dataSpec: DataSpec): Long {
        val rawUri = dataSpec.uri.toString()
        val request = RemoteStreamUri.decode(rawUri)
        if (request == null) {
            openedUri = dataSpec.uri
            activeDelegate = defaultDelegate
            listeners.forEach { defaultDelegate.addTransferListener(it) }
            return defaultDelegate.open(dataSpec)
        }

        val track = lookupTrack(request.trackId) ?: Track(
            id = request.trackId,
            title = request.remoteId,
            sourceKind = TrackSourceKind.REMOTE_PLUGIN,
            sourceKey = request.sourceKey,
            remoteId = request.remoteId,
        )

        val cached = ephemeralStreams.peek(track.id, request.preferredQuality)
        val resolved = try {
            cached ?: runBlocking {
                resolveStream(
                    track,
                    QualityPreference(
                        preferredQuality = request.preferredQuality,
                        allowAutomaticFallback = request.allowFallback,
                    ),
                )
            }
        } catch (error: PluginException) {
            onStreamFailed(track.id)
            throw IOException(error.message ?: "在线音源解析失败", error)
        } catch (error: IOException) {
            onStreamFailed(track.id)
            throw error
        }

        return openResolvedStreamWithFallback(
            track = track,
            allowFallback = request.allowFallback,
            initialStream = resolved,
            resolveQuality = { candidateQuality ->
                runBlocking {
                    resolveStream(
                        track,
                        QualityPreference(
                            preferredQuality = candidateQuality,
                            allowAutomaticFallback = false,
                        ),
                    )
                }
            },
            tryOpenUpstream = { stream -> openUpstream(stream, dataSpec) },
            onStreamResolved = { id, stream ->
                ephemeralStreams.put(id, request.preferredQuality, stream)
                onStreamResolved(id, stream)
            },
            onStreamFailed = { id ->
                ephemeralStreams.invalidate(id, request.preferredQuality)
                onStreamFailed(id)
            },
            isCachedInitial = cached != null,
            refreshInitialStream = {
                ephemeralStreams.invalidate(track.id, request.preferredQuality)
                runBlocking {
                    resolveStream(
                        track,
                        QualityPreference(
                            preferredQuality = request.preferredQuality,
                            allowAutomaticFallback = request.allowFallback,
                        ),
                    )
                }
            },
        )
    }

    private fun openUpstream(resolved: ResolvedAudioStream, dataSpec: DataSpec): Long {
        val parsedHttp = resolved.url.trim().toHttpUrlOrNull()
        if (parsedHttp == null || (parsedHttp.scheme != "http" && parsedHttp.scheme != "https")) {
            throw IOException("插件返回了不安全的音频流协议：${resolved.url}")
        }

        val upstream = httpFactory.createDataSource()
        listeners.forEach { upstream.addTransferListener(it) }

        val resolvedUri = resolved.url.toUri()
        openedUri = resolvedUri
        activeDelegate = upstream

        val rewrittenSpec = dataSpec.buildUpon()
            .setUri(resolvedUri)
            .apply {
                if (resolved.headers.isNotEmpty()) {
                    setHttpRequestHeaders(resolved.headers)
                }
            }
            .build()
        return try {
            upstream.open(rewrittenSpec)
        } catch (error: Throwable) {
            runCatching { upstream.close() }
            activeDelegate = null
            openedUri = null
            throw error
        }
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        val delegate = activeDelegate ?: return C.RESULT_END_OF_INPUT
        return delegate.read(buffer, offset, length)
    }

    override fun getUri(): Uri? = activeDelegate?.uri ?: openedUri

    override fun getResponseHeaders(): Map<String, List<String>> =
        activeDelegate?.responseHeaders ?: emptyMap()

    override fun close() {
        try {
            activeDelegate?.close()
        } finally {
            activeDelegate = null
            openedUri = null
        }
    }
}
