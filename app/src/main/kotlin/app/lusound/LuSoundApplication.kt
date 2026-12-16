package app.lusound

import android.app.Application
import android.content.Context
import app.lusound.data.ArtworkCache
import app.lusound.data.SonoraDatabase
import app.lusound.data.SonoraStore
import app.lusound.data.openSonoraDatabase
import app.lusound.data.runLegacyUpgradeIfNeeded
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient

/** Application-scoped connectors shared by the UI, playback service, and WorkManager. */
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

    override fun onCreate() {
        super.onCreate()
        appScope.launch {
            runLegacyUpgradeIfNeeded(this@LuSoundApplication, store)
        }
    }

    override fun newImageLoader(context: Context): ImageLoader = ImageLoader.Builder(context)
        .components { add(OkHttpNetworkFetcherFactory(callFactory = { http })) }
        .build()
}
