package app.lusound.playback

import android.Manifest
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.*
import app.lusound.LuSoundApplication
import app.lusound.MainActivity
import app.lusound.cloud.PlexClient
import app.lusound.cloud.streamUrl
import app.lusound.library.NCM_CONTAINER
import app.lusound.library.Track
import app.lusound.ncm.NcmRoutingDataSource
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.SettableFuture
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

const val AUDIO_SESSION_COMMAND: String = "app.lusound.AUDIO_SESSION"

fun playbackStateFile(context: Context): File = File(context.filesDir, "playback-state.json")

/** Owns playback independently of the activity; Media3 manages foreground notification lifetime. */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class PlaybackService : MediaSessionService() {
    private lateinit var session: MediaSession
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val store by lazy { PlaybackStateStore(playbackStateFile(this)) }
    private val persistMutex = Mutex()
    private var restoreCompleted = false
    private var restoreCancelled = false
    private var applyingRestore = false
    private var lastPersisted: PlaybackSnapshot? = null
    private var positionTicker: Job? = null

    override fun onCreate() {
        super.onCreate()
        val app = application as LuSoundApplication
        val http = androidx.media3.datasource.okhttp.OkHttpDataSource.Factory(app.http)
        val localAndHttp = androidx.media3.datasource.DefaultDataSource.Factory(this, http)
        val routed = androidx.media3.datasource.DataSource.Factory { NcmRoutingDataSource(this, localAndHttp) }
        val source = androidx.media3.datasource.ResolvingDataSource.Factory(routed) { spec ->
            if (spec.uri.scheme != "lusound") spec else {
                val serverId = requireNotNull(spec.uri.host) { "在线歌曲缺少服务器 ID" }
                val songId = requireNotNull(spec.uri.lastPathSegment) { "在线歌曲缺少歌曲 ID" }
                val server = app.database.servers().getForRequest(serverId) ?: throw IOException("服务器已移除")
                val url = if (server.kind == "PLEX") PlexClient(server, app.vault.decrypt(server.passwordCipher)).resolveStream(songId) else streamUrl(server, songId)
                spec.withUri(url.toUri())
            }
        }
        val player = ExoPlayer.Builder(this).setMediaSourceFactory(androidx.media3.exoplayer.source.DefaultMediaSourceFactory(source)).build().apply {
            setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build(), true)
            setHandleAudioBecomingNoisy(true)
            setWakeMode(C.WAKE_MODE_NETWORK)
        }
        player.addListener(object : Player.Listener {
            override fun onTimelineChanged(timeline: Timeline, reason: Int) { schedulePersist(player) }
            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) { schedulePersist(player) }
            override fun onPositionDiscontinuity(oldPosition: Player.PositionInfo, newPosition: Player.PositionInfo, reason: Int) { schedulePersist(player) }
            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) { schedulePersist(player) }
            override fun onRepeatModeChanged(repeatMode: Int) { schedulePersist(player) }
            override fun onShuffleModeEnabledChanged(shuffleModeEnabled: Boolean) { schedulePersist(player) }
            override fun onPlaybackStateChanged(playbackState: Int) { schedulePersist(player) }
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                schedulePersist(player)
                positionTicker?.cancel()
                if (isPlaying) {
                    positionTicker = serviceScope.launch {
                        while (isActive && player.isPlaying) {
                            delay(5000L)
                            schedulePersist(player)
                        }
                    }
                }
            }
        })
        val activity = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val bitmapLoader = androidx.media3.datasource.DataSourceBitmapLoader(
            androidx.media3.datasource.DataSourceBitmapLoader.DEFAULT_EXECUTOR_SERVICE.get(),
            androidx.media3.datasource.DefaultDataSource.Factory(this, http))
        session = MediaSession.Builder(this, player).setBitmapLoader(CacheBitmapLoader(bitmapLoader)).setSessionActivity(activity).setCallback(object : MediaSession.Callback {
            override fun onConnect(session: MediaSession, controller: MediaSession.ControllerInfo): MediaSession.ConnectionResult {
                val base = super.onConnect(session, controller)
                if (controller.packageName != packageName && !controller.isTrusted) return MediaSession.ConnectionResult.reject()
                val commands = base.availableSessionCommands.buildUpon()
                if (controller.packageName == packageName) commands.add(SessionCommand(AUDIO_SESSION_COMMAND, Bundle.EMPTY))
                return MediaSession.ConnectionResult.AcceptedResultBuilder(session).setAvailableSessionCommands(commands.build()).build()
            }
            override fun onCustomCommand(session: MediaSession, controller: MediaSession.ControllerInfo, command: SessionCommand, args: Bundle): ListenableFuture<SessionResult> {
                if (command.customAction != AUDIO_SESSION_COMMAND) return Futures.immediateFuture(SessionResult(SessionError.ERROR_NOT_SUPPORTED))
                return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS, Bundle().apply { putInt("audioSessionId", player.audioSessionId) }))
            }
            override fun onPlaybackResumption(mediaSession: MediaSession, controller: MediaSession.ControllerInfo): ListenableFuture<MediaSession.MediaItemsWithStartPosition> {
                val future = SettableFuture.create<MediaSession.MediaItemsWithStartPosition>()
                serviceScope.launch {
                    if (player.mediaItemCount > 0) {
                        val items = (0 until player.mediaItemCount).map { player.getMediaItemAt(it) }
                        future.set(MediaSession.MediaItemsWithStartPosition(items, player.currentMediaItemIndex.coerceIn(0, items.lastIndex), player.currentPosition.coerceAtLeast(0L)))
                        return@launch
                    }
                    val restored = withContext(Dispatchers.IO) { loadRestoredPlayback(app) }
                    if (restored != null && restored.tracks.isNotEmpty()) {
                        restoreCancelled = true
                        restoreCompleted = true
                        player.repeatMode = restored.repeatMode
                        player.shuffleModeEnabled = restored.shuffleEnabled
                        future.set(MediaSession.MediaItemsWithStartPosition(restored.tracks.map(::toMediaItem), restored.startIndex, restored.startPositionMs))
                    } else {
                        future.setException(UnsupportedOperationException("没有可恢复的播放队列"))
                    }
                }
                return future
            }
        }).build()

        serviceScope.launch {
            val restored = withContext(Dispatchers.IO) { loadRestoredPlayback(app) }
            if (restoreCancelled || player.mediaItemCount > 0) {
                restoreCompleted = true
                return@launch
            }
            if (restored != null) {
                applyingRestore = true
                try {
                    player.repeatMode = restored.repeatMode
                    player.shuffleModeEnabled = restored.shuffleEnabled
                    player.playWhenReady = false
                    if (restored.tracks.isNotEmpty()) {
                        // Restore queue metadata and position without preparing or starting audio output.
                        player.setMediaItems(restored.tracks.map(::toMediaItem), restored.startIndex, restored.startPositionMs)
                    }
                } finally {
                    applyingRestore = false
                    restoreCompleted = true
                }
                val snapshot = captureSnapshot(player)
                lastPersisted = snapshot
                if (restored.prunedCount > 0) {
                    launch(Dispatchers.IO) {
                        persistMutex.withLock { writeSnapshot(snapshot) }
                    }
                }
            } else {
                restoreCompleted = true
            }
        }
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession = session

    override fun onTaskRemoved(rootIntent: Intent?) {
        persistSynchronously(session.player)
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        positionTicker?.cancel()
        persistSynchronously(session.player)
        serviceScope.cancel()
        session.player.release()
        session.release()
        super.onDestroy()
    }

    private fun captureSnapshot(player: Player): PlaybackSnapshot {
        val queueUris = (0 until player.mediaItemCount).map { player.getMediaItemAt(it).mediaId }
        val currentIndex = if (queueUris.isEmpty()) 0 else player.currentMediaItemIndex.coerceIn(0, queueUris.lastIndex)
        val positionMs = if (queueUris.isEmpty()) 0L else player.currentPosition.coerceAtLeast(0L)
        return PlaybackSnapshot(
            queueUris = queueUris,
            currentIndex = currentIndex,
            positionMs = positionMs,
            repeatMode = player.repeatMode,
            shuffleEnabled = player.shuffleModeEnabled,
        )
    }

    private fun schedulePersist(player: Player) {
        if (applyingRestore) return
        if (!restoreCompleted) {
            if (player.mediaItemCount > 0) {
                restoreCancelled = true
                restoreCompleted = true
            } else {
                return
            }
        }
        val snapshot = captureSnapshot(player)
        if (snapshot == lastPersisted) return
        lastPersisted = snapshot
        serviceScope.launch(Dispatchers.IO) {
            persistMutex.withLock { writeSnapshot(snapshot) }
        }
    }

    private fun persistSynchronously(player: Player) {
        if (!restoreCompleted || applyingRestore) return
        val snapshot = captureSnapshot(player)
        if (snapshot == lastPersisted) return
        lastPersisted = snapshot
        writeSnapshot(snapshot)
    }

    private fun writeSnapshot(snapshot: PlaybackSnapshot) {
        try {
            store.write(snapshot)
        } catch (error: IOException) {
            Log.w("LuSoundPlayback", "保存播放状态失败：${error.message}")
        }
    }

    private suspend fun loadRestoredPlayback(app: LuSoundApplication): RestoredPlayback? {
        val snapshot = store.read() ?: return null
        val libraryTracks = app.database.library().getTracks()
        val serverIds = app.database.servers().all().map { it.id }.toSet()
        val metadata = app.database.metadata().all()
        val grantedUris = contentResolver.persistedUriPermissions
            .filter { it.isReadPermission }
            .map { it.uri.toString() }
            .toSet()
        val audioPermission = if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_AUDIO else Manifest.permission.READ_EXTERNAL_STORAGE
        val hasMediaStore = ContextCompat.checkSelfPermission(this, audioPermission) == PackageManager.PERMISSION_GRANTED
        val restored = resolveRestoredPlayback(
            snapshot = snapshot,
            libraryTracks = libraryTracks,
            availableServerIds = serverIds,
            grantedUriPermissions = grantedUris,
            hasMediaStorePermission = hasMediaStore,
            fileExists = { raw -> raw.toUri().path?.let { File(it).isFile } == true },
        )
        return restored.copy(tracks = applyMetadataCovers(restored.tracks, metadata))
    }
}

fun toMediaItem(track: Track): MediaItem = MediaItem.Builder()
    .setMediaId(track.uri).setUri(if (track.container == NCM_CONTAINER) app.lusound.ncm.ncmPlaybackUri(track.uri).toString() else track.uri)
    .setMediaMetadata(MediaMetadata.Builder().setTitle(track.title).setArtist(track.artist)
        .setAlbumTitle(track.album).setArtworkUri(track.artworkUri?.toUri()).build()).build()
