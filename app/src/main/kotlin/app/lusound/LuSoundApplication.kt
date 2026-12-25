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
import okhttp3.ConnectionPool
import okhttp3.Dispatcher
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
    private val ipv4PreferredDns = object : Dns {
        override fun lookup(hostname: String): List<InetAddress> {
            val all = Dns.SYSTEM.lookup(hostname)
            val v4 = all.filterIsInstance<Inet4Address>()
            return if (v4.isEmpty()) all else v4 + all.filterNot { it is Inet4Address }
        }
    }

    val http: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .dns(ipv4PreferredDns)
            .fastFallback(false)
            .retryOnConnectionFailure(true)
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .addInterceptor { chain ->
                val request = chain.request()
                val canRetry = request.method == "GET" && request.body == null
                if (!canRetry) return@addInterceptor chain.proceed(request)
                try {
                    chain.proceed(request)
                } catch (firstError: IOException) {
                    try {
                        Thread.sleep(120L)
                    } catch (_: InterruptedException) {
                        Thread.currentThread().interrupt()
                        throw firstError
                    }
                    val retryReq = request.newBuilder().header("Connection", "close").build()
                    chain.proceed(retryReq)
                }
            }
            .build()
    }

    /**
     * Artwork-tuned HTTP client: limits per-host concurrency, prefers IPv4 (avoiding broken TUN/IPv6
     * TLS handshakes), rewrites legacy CDN hosts like `qpic.y.qq.com` -> `p.qpic.cn`, attaches CDN
     * Referer/UA headers, and retries transient TLS/edge failures across alternate hosts + HTTP fallback.
     */
    val imageHttp: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .dispatcher(
                Dispatcher().apply {
                    maxRequests = 24
                    maxRequestsPerHost = 4
                },
            )
            .dns(ipv4PreferredDns)
            .fastFallback(false)
            .retryOnConnectionFailure(true)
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
                val httpsCandidates = listOf(normalizedUrl) +
                    altHosts.map { host -> normalizedUrl.newBuilder().host(host).build() }
                val httpFallbacks = if (ImageUrlNormalizer.isNeteaseImageHost(normalizedUrl.host)) {
                    listOfNotNull(altHosts.firstOrNull(), normalizedUrl.host).distinct().map { host ->
                        normalizedUrl.newBuilder().scheme("http").host(host).build()
                    }
                } else {
                    emptyList()
                }
                val candidateUrls = httpsCandidates + httpFallbacks

                var lastError: IOException? = null
                var response: Response? = null
                val maxAttempts = if (baseReq.method == "GET") candidateUrls.size.coerceAtMost(5) else 1
                for (attempt in 0 until maxAttempts) {
                    response?.close()
                    response = null
                    val attemptUrl = candidateUrls[attempt % candidateUrls.size]
                    val attemptReq = baseReq.newBuilder()
                        .url(attemptUrl)
                        .apply {
                            if (attempt > 0) header("Connection", "close")
                        }
                        .build()
                    try {
                        val resp = chain.proceed(attemptReq)
                        if (resp.isSuccessful || resp.code < 500 || attempt == maxAttempts - 1) {
                            return@addInterceptor resp
                        }
                        response = resp
                    } catch (error: IOException) {
                        lastError = error
                        if (attempt == maxAttempts - 1) throw error
                        try {
                            Thread.sleep(120L * (attempt + 1))
                        } catch (_: InterruptedException) {
                            Thread.currentThread().interrupt()
                            throw error
                        }
                    }
                }
                response ?: throw (lastError ?: IOException("Artwork request failed"))
            }
            .build()
    }
    /**
     * Fast-fail HTTP client for QuickJS plugin resolution (`musicUrl` / `lyric`).
     * No extra GET retry interceptor here so retries never multiply across layers.
     */
    val pluginHttp: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .dns(ipv4PreferredDns)
            .fastFallback(false)
            .retryOnConnectionFailure(true)
            .connectionPool(ConnectionPool(8, 5, TimeUnit.MINUTES))
            .connectTimeout(5, TimeUnit.SECONDS)
            .readTimeout(7, TimeUnit.SECONDS)
            .writeTimeout(7, TimeUnit.SECONDS)
            .callTimeout(9, TimeUnit.SECONDS)
            .build()
    }

    /**
     * Dedicated HTTP client for Media3 audio streaming (`OkHttpDataSource`).
     * Keeps warm keep-alive sockets and relies strictly on DataSource/ExoPlayer retry policies.
     */
    val streamHttp: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .dns(ipv4PreferredDns)
            .fastFallback(false)
            .retryOnConnectionFailure(true)
            .connectionPool(ConnectionPool(10, 5, TimeUnit.MINUTES))
            .connectTimeout(6, TimeUnit.SECONDS)
            .readTimeout(10, TimeUnit.SECONDS)
            .writeTimeout(10, TimeUnit.SECONDS)
            .build()
    }

    val pluginManager: PluginManager by lazy {
        PluginManager(
            store = store,
            pluginsDirectory = File(filesDir, "plugins"),
            httpClient = pluginHttp,
        )
    }
    val catalogProvider: LxPlatformCatalogProvider by lazy { LxPlatformCatalogProvider(http) }

    val playbackHub: PlaybackHub by lazy { PlaybackHub(this, store, streamHttp, pluginManager) }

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
            playbackHub.cacheManager.warmUp()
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
