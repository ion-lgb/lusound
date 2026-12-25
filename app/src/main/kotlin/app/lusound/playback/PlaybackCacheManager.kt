package app.lusound.playback

import android.content.Context
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import app.lusound.core.model.PlaybackCacheConfig
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Owns the single application-wide Media3 LRU [SimpleCache] used strictly for streamed remote
 * audio segments (`sonora-remote://`) when enabled. Local SAF/MediaStore files bypass the cache,
 * and no offline download or export API is exposed.
 */
@UnstableApi
class PlaybackCacheManager(
    context: Context,
    initialConfig: PlaybackCacheConfig = PlaybackCacheConfig(),
) {
    private val appContext = context.applicationContext
    private val cacheDir = File(appContext.cacheDir, "media3-playback-cache").apply { mkdirs() }
    private val databaseProvider = StandaloneDatabaseProvider(appContext)
    private val cacheLock = Any()

    @Volatile
    private var config: PlaybackCacheConfig = initialConfig

    private var activeMaxMb: Int = initialConfig.maxSizeMb.coerceIn(32, 2048)
    private var simpleCache: SimpleCache? = null

    fun updateConfig(newConfig: PlaybackCacheConfig) {
        val clampedMb = newConfig.maxSizeMb.coerceIn(32, 2048)
        synchronized(cacheLock) {
            config = newConfig.copy(maxSizeMb = clampedMb)
            if (clampedMb != activeMaxMb) {
                activeMaxMb = clampedMb
                simpleCache?.release()
                simpleCache = null
            }
        }
    }

    fun wrapDataSourceFactory(upstreamFactory: DataSource.Factory): DataSource.Factory =
        DataSource.Factory {
            ConditionalCacheDataSource(
                upstreamFactory = upstreamFactory,
                cacheProvider = { getOrCreateCache() },
                isEnabled = { config.enabled },
            )
        }

    suspend fun warmUp() = withContext(Dispatchers.IO) {
        if (config.enabled) {
            runCatching { getOrCreateCache() }
        }
    }

    suspend fun currentUsageBytes(): Long = withContext(Dispatchers.IO) {
        synchronized(cacheLock) {
            simpleCache?.cacheSpace ?: directorySizeBytes(cacheDir)
        }
    }

    suspend fun clearCache(): Long = withContext(Dispatchers.IO) {
        synchronized(cacheLock) {
            val existing = simpleCache
            if (existing != null) {
                existing.keys.toList().forEach { key ->
                    runCatching { existing.removeResource(key) }
                }
                existing.cacheSpace
            } else {
                cacheDir.deleteRecursively()
                cacheDir.mkdirs()
                0L
            }
        }
    }

    fun release() {
        synchronized(cacheLock) {
            simpleCache?.release()
            simpleCache = null
        }
    }

    private fun getOrCreateCache(): SimpleCache = synchronized(cacheLock) {
        simpleCache ?: SimpleCache(
            cacheDir,
            LeastRecentlyUsedCacheEvictor(activeMaxMb.toLong() * 1024L * 1024L),
            databaseProvider,
        ).also { simpleCache = it }
    }

    private fun directorySizeBytes(dir: File): Long {
        if (!dir.exists()) return 0L
        var total = 0L
        dir.walkTopDown().forEach { f ->
            if (f.isFile) total += f.length()
        }
        return total
    }

    private class ConditionalCacheDataSource(
        private val upstreamFactory: DataSource.Factory,
        private val cacheProvider: () -> SimpleCache,
        private val isEnabled: () -> Boolean,
    ) : DataSource {
        private val listeners = mutableListOf<TransferListener>()
        private var active: DataSource? = null

        override fun addTransferListener(transferListener: TransferListener) {
            listeners += transferListener
            active?.addTransferListener(transferListener)
        }

        override fun open(dataSpec: DataSpec): Long {
            val useCache = isEnabled() && RemoteStreamUri.isRemoteStreamUri(dataSpec.uri.toString())
            val target = if (useCache) {
                CacheDataSource.Factory()
                    .setCache(cacheProvider())
                    .setUpstreamDataSourceFactory(upstreamFactory)
                    .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
                    .createDataSource()
            } else {
                upstreamFactory.createDataSource()
            }
            listeners.forEach { target.addTransferListener(it) }
            active = target
            return target.open(dataSpec)
        }

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int =
            active?.read(buffer, offset, length) ?: 0

        override fun getUri() = active?.uri

        override fun getResponseHeaders(): Map<String, List<String>> =
            active?.responseHeaders ?: emptyMap()

        override fun close() {
            try {
                active?.close()
            } finally {
                active = null
            }
        }
    }
}
