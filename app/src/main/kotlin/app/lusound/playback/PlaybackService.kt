package app.lusound.playback

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.datasource.DataSourceBitmapLoader
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy
import androidx.media3.session.CacheBitmapLoader
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionError
import androidx.media3.session.SessionResult
import app.lusound.LuSoundApplication
import app.lusound.MainActivity
import app.lusound.core.model.PluginException
import app.lusound.core.model.RepeatMode
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

const val AUDIO_SESSION_COMMAND: String = "app.lusound.AUDIO_SESSION"

/**
 * Owns Media3 ExoPlayer playback independently of the activity:
 * - Wires [SonoraEqAudioProcessor] and [SpectrumAudioProcessor] inline into [DefaultAudioSink]
 * - Uses [PluginResolvingDataSource] + optional [PlaybackCacheManager] for lazy remote resolution
 * - Persists playback queue/position restoration snapshots without ever storing stream URLs
 */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class PlaybackService : MediaSessionService() {
    private lateinit var session: MediaSession
    private lateinit var app: LuSoundApplication
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var prefetchJob: Job? = null

    override fun onCreate() {
        super.onCreate()
        app = application as LuSoundApplication
        val hub = app.playbackHub

        serviceScope.launch {
            app.store.observeEqualizerState().collect { state ->
                hub.applyEqualizerState(state)
            }
        }
        serviceScope.launch {
            app.store.observePlaybackCacheConfig().collect { config ->
                hub.applyCacheConfig(config)
            }
        }

        val renderersFactory = object : DefaultRenderersFactory(this) {
            override fun buildAudioSink(
                context: Context,
                enableFloatOutput: Boolean,
                enableAudioTrackPlaybackParams: Boolean,
            ): AudioSink = DefaultAudioSink.Builder(context)
                .setEnableFloatOutput(false)
                .setEnableAudioTrackPlaybackParams(enableAudioTrackPlaybackParams)
                .setAudioProcessors(arrayOf(hub.eqProcessor, hub.spectrumProcessor))
                .build()
        }

        val mediaDataSourceFactory = hub.buildCachedMediaDataSourceFactory(this)
        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(15_000, 50_000, 500, 1_200)
            .setPrioritizeTimeOverSizeThresholds(true)
            .build()
        val fastErrorPolicy = object : DefaultLoadErrorHandlingPolicy(1) {
            override fun getMinimumLoadableRetryCount(dataType: Int): Int = 1

            override fun getRetryDelayMsFor(loadErrorInfo: LoadErrorHandlingPolicy.LoadErrorInfo): Long {
                if (loadErrorInfo.errorCount > 1) return C.TIME_UNSET
                var cause: Throwable? = loadErrorInfo.exception
                val seen = mutableSetOf<Throwable>()
                while (cause != null && seen.add(cause)) {
                    if (cause is PluginException) return C.TIME_UNSET
                    if (cause is HttpDataSource.InvalidResponseCodeException && cause.responseCode in 400..499) {
                        return C.TIME_UNSET
                    }
                    cause = cause.cause
                }
                return 300L
            }
        }
        val mediaSourceFactory = DefaultMediaSourceFactory(mediaDataSourceFactory, SonoraExtractorsFactory(this))
            .setLoadErrorHandlingPolicy(fastErrorPolicy)
        val player = ExoPlayer.Builder(this, renderersFactory)
            .setLoadControl(loadControl)
            .setMediaSourceFactory(mediaSourceFactory)
            .build()
            .apply {
                setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(C.USAGE_MEDIA)
                        .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                        .build(),
                    true,
                )
                setHandleAudioBecomingNoisy(true)
                setWakeMode(C.WAKE_MODE_NETWORK)
            }

        player.addListener(
            object : Player.Listener {
                override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                    persistCurrentSnapshot(player)
                    if (player.isPlaying || player.playWhenReady) {
                        scheduleNextTrackPrefetch(player)
                    }
                }

                override fun onIsPlayingChanged(isPlaying: Boolean) {
                    if (isPlaying) {
                        scheduleNextTrackPrefetch(player)
                    } else {
                        hub.spectrumProcessor.clearBands()
                    }
                    persistCurrentSnapshot(player)
                }

                override fun onRepeatModeChanged(repeatMode: Int) {
                    persistCurrentSnapshot(player)
                }

                override fun onShuffleModeEnabledChanged(shuffleModeEnabled: Boolean) {
                    persistCurrentSnapshot(player)
                }
            },
        )

        val activityIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val bitmapDataSourceFactory = DefaultDataSource.Factory(this, OkHttpDataSource.Factory(app.imageHttp))
        val bitmapLoader = DataSourceBitmapLoader(
            DataSourceBitmapLoader.DEFAULT_EXECUTOR_SERVICE.get(),
            bitmapDataSourceFactory,
        )

        session = MediaSession.Builder(this, player)
            .setBitmapLoader(CacheBitmapLoader(bitmapLoader))
            .setSessionActivity(activityIntent)
            .setCallback(
                object : MediaSession.Callback {
                    override fun onConnect(
                        session: MediaSession,
                        controller: MediaSession.ControllerInfo,
                    ): MediaSession.ConnectionResult {
                        val base = super.onConnect(session, controller)
                        if (controller.packageName != packageName && !controller.isTrusted) {
                            return MediaSession.ConnectionResult.reject()
                        }
                        val commands = base.availableSessionCommands.buildUpon()
                        if (controller.packageName == packageName) {
                            commands.add(SessionCommand(AUDIO_SESSION_COMMAND, Bundle.EMPTY))
                        }
                        return MediaSession.ConnectionResult.AcceptedResultBuilder(session)
                            .setAvailableSessionCommands(commands.build())
                            .build()
                    }

                    override fun onCustomCommand(
                        session: MediaSession,
                        controller: MediaSession.ControllerInfo,
                        command: SessionCommand,
                        args: Bundle,
                    ): ListenableFuture<SessionResult> {
                        if (command.customAction != AUDIO_SESSION_COMMAND) {
                            return Futures.immediateFuture(SessionResult(SessionError.ERROR_NOT_SUPPORTED))
                        }
                        return Futures.immediateFuture(
                            SessionResult(
                                SessionResult.RESULT_SUCCESS,
                                Bundle().apply { putInt("audioSessionId", player.audioSessionId) },
                            ),
                        )
                    }
                },
            )
            .build()
    }

    private fun persistCurrentSnapshot(player: Player) {
        val count = player.mediaItemCount
        if (count <= 0) return
        val ids = (0 until count).map { idx -> player.getMediaItemAt(idx).mediaId }
        val snapshot = PlaybackRestorationSnapshot(
            queueTrackIds = ids,
            currentIndex = player.currentMediaItemIndex.coerceIn(0, ids.lastIndex),
            positionMs = player.currentPosition.coerceAtLeast(0L),
            repeatMode = when (player.repeatMode) {
                Player.REPEAT_MODE_ALL -> RepeatMode.ALL
                Player.REPEAT_MODE_ONE -> RepeatMode.ONE
                else -> RepeatMode.OFF
            },
            shuffleEnabled = player.shuffleModeEnabled,
        )
        serviceScope.launch(Dispatchers.IO) {
            PlaybackRestoration.save(app.store, snapshot)
        }
    }

    private fun scheduleNextTrackPrefetch(player: Player) {
        prefetchJob?.cancel()
        val nextIndex = player.nextMediaItemIndex
        if (nextIndex == C.INDEX_UNSET || nextIndex !in 0 until player.mediaItemCount) return
        val nextUri = player.getMediaItemAt(nextIndex).localConfiguration?.uri?.toString() ?: return
        val request = RemoteStreamUri.decode(nextUri) ?: return
        prefetchJob = serviceScope.launch(Dispatchers.IO) {
            delay(1_200L)
            app.playbackHub.prefetchRemoteStream(request)
        }
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession = session

    override fun onDestroy() {
        prefetchJob?.cancel()
        persistCurrentSnapshot(session.player)
        app.playbackHub.spectrumProcessor.clearBands()
        session.player.release()
        session.release()
        serviceScope.cancel()
        super.onDestroy()
    }
}
