package app.lusound.playback

import android.content.Context
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import app.lusound.core.model.EqualizerState
import app.lusound.core.model.PlaybackCacheConfig
import app.lusound.core.model.QualityPreference
import app.lusound.core.model.ResolvedAudioStream
import app.lusound.core.model.Track
import app.lusound.core.model.TrackSourceKind
import app.lusound.data.SonoraStore
import app.lusound.plugins.PluginManager
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient

/**
 * Application-scoped playback coordinator owning Media3 DSP processors, `PluginResolvingDataSource`,
 * the single [PlaybackCacheManager], ephemeral stream hand-off, and live quality switching.
 */
@UnstableApi
class PlaybackHub(
    context: Context,
    private val store: SonoraStore,
    private val httpClient: OkHttpClient,
    private val pluginManager: PluginManager,
) {
    val eqProcessor: SonoraEqAudioProcessor = SonoraEqAudioProcessor()
    val spectrumProcessor: SpectrumAudioProcessor = SpectrumAudioProcessor()
    val cacheManager: PlaybackCacheManager = PlaybackCacheManager(context)
    val ephemeralStreams: EphemeralStreamMemoryCache = EphemeralStreamMemoryCache(ttlMs = 180_000L)

    private val hubScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val inFlightResolutions = ConcurrentHashMap<String, CompletableDeferred<ResolvedAudioStream>>()
    private val registeredTracks = ConcurrentHashMap<String, Track>()
    private val _resolvedStreams = MutableStateFlow<Map<String, ResolvedAudioStream>>(emptyMap())
    val resolvedStreams: StateFlow<Map<String, ResolvedAudioStream>> = _resolvedStreams.asStateFlow()

    val spectrumBands: StateFlow<List<Float>>
        get() = spectrumProcessor.bands

    val qualitySwitchCoordinator: QualitySwitchCoordinator = QualitySwitchCoordinator(
        ephemeralStreams = ephemeralStreams,
        resolveStream = ::resolveStreamCoalesced,
    )

    suspend fun resolveStreamCoalesced(
        track: Track,
        preference: QualityPreference,
    ): ResolvedAudioStream {
        val key = "${track.id}|${preference.preferredQuality.rawValue}|${if (preference.allowAutomaticFallback) 1 else 0}"
        inFlightResolutions[key]?.let { existing ->
            return existing.await()
        }
        val deferred = CompletableDeferred<ResolvedAudioStream>()
        val raced = inFlightResolutions.putIfAbsent(key, deferred)
        if (raced != null) {
            return raced.await()
        }
        hubScope.launch {
            try {
                val resolved = pluginManager.resolveStream(
                    track,
                    preference,
                    allowFallback = preference.allowAutomaticFallback,
                )
                deferred.complete(resolved)
            } catch (error: Throwable) {
                deferred.completeExceptionally(error)
            } finally {
                inFlightResolutions.remove(key, deferred)
            }
        }
        return deferred.await()
    }

    suspend fun prefetchRemoteStream(request: RemoteStreamRequest) {
        if (ephemeralStreams.peek(request.trackId, request.preferredQuality) != null) return
        val track = lookupTrack(request.trackId) ?: Track(
            id = request.trackId,
            title = request.remoteId,
            sourceKind = TrackSourceKind.REMOTE_PLUGIN,
            sourceKey = request.sourceKey,
            remoteId = request.remoteId,
        )
        runCatching {
            val resolved = resolveStreamCoalesced(
                track,
                QualityPreference(
                    preferredQuality = request.preferredQuality,
                    allowAutomaticFallback = request.allowFallback,
                ),
            )
            ephemeralStreams.put(track.id, request.preferredQuality, resolved)
        }
    }

    fun registerTracks(tracks: Collection<Track>) {
        tracks.forEach { track ->
            registeredTracks[track.id] = track
        }
    }

    suspend fun lookupTrack(trackId: String): Track? {
        registeredTracks[trackId]?.let { return it }
        return store.db.tracks().getById(trackId)?.let { entity ->
            // Read via store when registered map doesn't yet contain the restored track
            store.getAllTracks().firstOrNull { it.id == trackId }
        }?.also { registeredTracks[it.id] = it }
    }

    fun lookupTrackSync(trackId: String): Track? = registeredTracks[trackId]

    fun recordResolvedStream(trackId: String, stream: ResolvedAudioStream) {
        _resolvedStreams.value = _resolvedStreams.value + (trackId to stream)
    }

    fun clearResolvedStream(trackId: String?) {
        if (trackId != null) {
            _resolvedStreams.value = _resolvedStreams.value - trackId
        }
    }

    fun applyEqualizerState(state: EqualizerState) {
        eqProcessor.applyState(state)
    }

    fun applyCacheConfig(config: PlaybackCacheConfig) {
        cacheManager.updateConfig(config)
    }

    fun buildCachedMediaDataSourceFactory(context: Context): DataSource.Factory {
        val resolvingFactory = PluginResolvingDataSource.Factory(
            context = context,
            httpClient = httpClient,
            lookupTrack = ::lookupTrackSync,
            ephemeralStreams = ephemeralStreams,
            resolveStream = ::resolveStreamCoalesced,
            onStreamResolved = ::recordResolvedStream,
            onStreamFailed = ::clearResolvedStream,
        )
        return cacheManager.wrapDataSourceFactory(resolvingFactory)
    }
}
