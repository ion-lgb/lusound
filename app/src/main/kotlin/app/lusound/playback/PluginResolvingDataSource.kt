package app.lusound.playback

import android.content.Context
import android.net.Uri
import androidx.core.net.toUri
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.TransferListener
import androidx.media3.datasource.okhttp.OkHttpDataSource
import app.lusound.core.model.PluginException
import app.lusound.core.model.QualityPreference
import app.lusound.core.model.ResolvedAudioStream
import app.lusound.core.model.Track
import app.lusound.core.model.TrackSourceKind
import java.io.IOException
import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient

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
) : DataSource {

    class Factory(
        context: Context,
        httpClient: OkHttpClient,
        private val lookupTrack: (String) -> Track?,
        private val ephemeralStreams: EphemeralStreamMemoryCache,
        private val resolveStream: suspend (Track, QualityPreference) -> ResolvedAudioStream,
        private val onStreamResolved: (String, ResolvedAudioStream) -> Unit,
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

        val resolved = try {
            ephemeralStreams.consume(track.id, request.preferredQuality)
                ?: runBlocking {
                    resolveStream(
                        track,
                        QualityPreference(
                            preferredQuality = request.preferredQuality,
                            allowAutomaticFallback = request.allowFallback,
                        ),
                    )
                }
        } catch (error: PluginException) {
            throw IOException(error.message ?: "在线音源解析失败", error)
        } catch (error: IOException) {
            throw error
        }

        val parsedHttp = resolved.url.trim().toHttpUrlOrNull()
        if (parsedHttp == null || (parsedHttp.scheme != "http" && parsedHttp.scheme != "https")) {
            throw IOException("插件返回了不安全的音频流协议：${resolved.url}")
        }

        onStreamResolved(track.id, resolved)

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
        return upstream.open(rewrittenSpec)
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
