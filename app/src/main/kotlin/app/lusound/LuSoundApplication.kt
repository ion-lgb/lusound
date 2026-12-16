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
import app.lusound.plugins.ImageUrlNormalizer
import app.lusound.plugins.LxPlatformCatalogProvider
import app.lusound.plugins.PluginManager
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import java.io.File
import java.io.IOException
import java.net.Inet4Address
import java.net.InetAddress
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import okhttp3.Dns
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Response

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

    /**
     * Artwork-tuned HTTP client: prefers IPv4 (avoiding broken TUN/IPv6 TLS handshakes),
     * rewrites legacy CDN hosts like `qpic.y.qq.com` -> `p.qpic.cn`, attaches CDN Referer/UA headers,
     * and retries transient TLS/edge failures across NetEase `p1..p4` hosts.
     */
    val imageHttp: OkHttpClient by lazy {
        val ipv4PreferredDns = object : Dns {
            override fun lookup(hostname: String): List<InetAddress> {
                val all = Dns.SYSTEM.lookup(hostname)
                val v4 = all.filterIsInstance<Inet4Address>()
                return if (v4.isEmpty()) all else v4 + all.filterNot { it is Inet4Address }
            }
        }
        OkHttpClient.Builder()
            .dns(ipv4PreferredDns)
            .fastFallback(false)
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .addInterceptor { chain ->
                val initialReq = chain.request()
                val normalizedUrl = ImageUrlNormalizer.normalizeImageUrl(initialReq.url.toString())
                    ?.toHttpUrlOrNull() ?: initialReq.url
                val builder = initialReq.newBuilder().url(normalizedUrl)
                if (initialReq.header("User-Agent") == null) {
                    builder.header("User-Agent", LxPlatformCatalogProvider.BROWSER_UA)
                }
                if (initialReq.header("Referer") == null) {
                    ImageUrlNormalizer.refererForHost(normalizedUrl.host)?.let {
                        builder.header("Referer", it)
                    }
                }
                val baseReq = builder.build()
                val altHosts = ImageUrlNormalizer.neteaseAlternateHosts(normalizedUrl.host)
                val candidateUrls = listOf(normalizedUrl) +
                    altHosts.map { host -> normalizedUrl.newBuilder().host(host).build() }

                var lastError: IOException? = null
                var response: Response? = null
                val maxAttempts = if (baseReq.method == "GET") 3 else 1
                for (attempt in 0 until maxAttempts) {
                    response?.close()
                    response = null
                    val attemptUrl = candidateUrls[attempt % candidateUrls.size]
                    val attemptReq = if (attemptUrl == baseReq.url) {
                        baseReq
                    } else {
                        baseReq.newBuilder().url(attemptUrl).build()
                    }
                    try {
                        val resp = chain.proceed(attemptReq)
                        if (resp.isSuccessful || resp.code < 500 || attempt == maxAttempts - 1) {
                            return@addInterceptor resp
                        }
                        response = resp
                    } catch (error: IOException) {
                        lastError = error
                        if (attempt == maxAttempts - 1) throw error
                    }
                }
                response ?: throw (lastError ?: IOException("Artwork request failed"))
            }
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
        .components { add(OkHttpNetworkFetcherFactory(callFactory = { imageHttp })) }
        .apply {
            if ((applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0) {
                logger(coil3.util.DebugLogger())
            }
        }
        .build()
}
