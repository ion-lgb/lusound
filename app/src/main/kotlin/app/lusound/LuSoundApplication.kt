package app.lusound

import android.app.Application
import android.content.Context
import app.lusound.data.ArtworkCache
import app.lusound.data.SonoraDatabase
import app.lusound.data.SonoraStore
import app.lusound.data.openSonoraDatabase
import app.lusound.data.runLegacyUpgradeIfNeeded
import app.lusound.lyrics.LyricsCoordinator
import app.lusound.lyrics.readSafSidecarLrc
import app.lusound.playback.PlaybackHub
import app.lusound.plugins.LxPlatformCatalogProvider
import app.lusound.plugins.PluginManager
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import java.io.File
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient

/** Application-scoped connectors shared by the UI, playback service, and WorkManager. */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class LuSoundApplication : Application(), SingletonImageLoader.Factory {
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    val database: SonoraDatabase by lazy { openSonoraDatabase(this) }
    val store: SonoraStore by lazy { SonoraStore(database) }
    val artworkCache: ArtworkCache by lazy { ArtworkCache(this) }
    val http: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .build()
    }
    val pluginManager: PluginManager by lazy {
        PluginManager(
            store = store,
            pluginsDirectory = File(filesDir, "plugins"),
            httpClient = http,
        )
    }
    val catalogProvider: LxPlatformCatalogProvider by lazy { LxPlatformCatalogProvider(http) }

    val playbackHub: PlaybackHub by lazy { PlaybackHub(this, store, http, pluginManager) }

    val lyricsCoordinator: LyricsCoordinator by lazy {
        LyricsCoordinator(
            sidecarLrcReader = { track -> readSafSidecarLrc(this, track) },
            platformLyricFetcher = { track ->
                pluginManager.fetchLyricFromPlugins(track)
                    ?: catalogProvider.fetchLyric(track)
            },
            crossSourceLyricFetcher = { track ->
                catalogProvider.fetchCrossPlatformFallbackLyric(track, excluding = track.sourceKey)
            },
        )
    }

    override fun onCreate() {
        super.onCreate()
        appScope.launch {
            runLegacyUpgradeIfNeeded(this@LuSoundApplication, store)
            pluginManager.loadAll()
        }
    }

    override fun newImageLoader(context: Context): ImageLoader = ImageLoader.Builder(context)
        .components { add(OkHttpNetworkFetcherFactory(callFactory = { http })) }
        .apply {
            if ((applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0) {
                logger(coil3.util.DebugLogger())
            }
        }
        .build()
}
