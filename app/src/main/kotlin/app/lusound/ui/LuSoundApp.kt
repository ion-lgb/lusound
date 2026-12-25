package app.lusound.ui

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Album
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Extension
import androidx.compose.material.icons.rounded.FastForward
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import app.lusound.core.model.AudioQuality
import app.lusound.core.model.EqualizerPreset
import app.lusound.core.model.EqualizerState
import app.lusound.core.model.PlaybackCacheConfig
import app.lusound.core.model.Playlist
import app.lusound.core.model.QualityPreference
import app.lusound.core.model.RepeatMode
import app.lusound.core.model.SonoraThemeId
import app.lusound.core.model.Track
import app.lusound.core.model.TrackSourceKind
import app.lusound.library.AggregatedSearchResult
import app.lusound.library.FolderHealth
import app.lusound.library.LocalLibraryViewModel
import app.lusound.library.ManagedFolder
import app.lusound.library.SafScanProgress
import app.lusound.playback.toMediaItem
import app.lusound.plugins.ImageUrlNormalizer
import app.lusound.plugins.LxPlatformInfo
import com.convx.music.ui.component.backdrop.Backdrop
import com.convx.music.ui.component.backdrop.backdrops.layerBackdrop
import com.convx.music.ui.component.backdrop.backdrops.rememberLayerBackdrop
import com.convx.music.ui.component.floatingtabbar.FloatingTabBarScrollConnection
import com.convx.music.ui.component.floatingtabbar.rememberFloatingTabBarScrollConnection
import com.convx.music.ui.utils.Motion
import kotlinx.coroutines.delay

private enum class LibraryCategory(val key: String, val label: String, val icon: ImageVector) {
    RECENT("recent", "最近添加", Icons.Rounded.Schedule),
    ARTISTS("artists", "艺人", Icons.Rounded.Person),
    ALBUMS("albums", "专辑", Icons.Rounded.Album),
    SONGS("songs", "歌曲", Icons.Rounded.MusicNote),
    LOSSLESS_CUE("lossless_cue", "无损与 CUE", Icons.Rounded.GraphicEq),
    FAVORITES("favorites", "我喜欢的音乐", Icons.Rounded.Favorite),
    PLAYLISTS("playlists", "我的歌单", Icons.AutoMirrored.Rounded.QueueMusic),
    HISTORY("history", "播放历史", Icons.Rounded.History),
}

private data class MiniPlayerSnapshot(
    val mediaId: String? = null,
    val title: String = "",
    val artist: String = "",
    val artwork: String? = null,
    val playing: Boolean = false,
    val buffering: Boolean = false,
)

@Composable
fun LuSoundApp(
    library: LocalLibraryViewModel,
    controller: MediaController?,
    hasAudioPermission: Boolean,
    onRequestAudioPermission: () -> Unit,
    onPickFolder: (Uri?) -> Unit,
    onPickPluginFile: () -> Unit,
) {
    val themeId by library.themeId.collectAsStateWithLifecycle()
    val darkTheme = when (themeId) {
        SonoraThemeId.SYSTEM -> isSystemInDarkTheme()
        SonoraThemeId.LIGHT -> false
        SonoraThemeId.DARK -> true
    }

    LuSoundTheme(darkTheme = darkTheme) {
        val colors = MaterialTheme.colorScheme
        val focus = LocalFocusManager.current
        CompositionLocalProvider(LocalContentColor provides colors.onBackground) {
            var destination by rememberSaveable { mutableStateOf(RootDestination.HOME) }
            var showPluginCenter by rememberSaveable { mutableStateOf(false) }
            var showFullPlayer by rememberSaveable { mutableStateOf(false) }
            var selectedCategoryKey by rememberSaveable { mutableStateOf<String?>(null) }
            var selectedGroup by rememberSaveable { mutableStateOf<String?>(null) }
            var selectedPlaylistId by rememberSaveable { mutableStateOf<String?>(null) }
            var createPlaylistDialog by remember { mutableStateOf(false) }
            var newPlaylistName by remember { mutableStateOf("") }

            val tracks by library.visibleTracks.collectAsStateWithLifecycle()
            val allTracks by library.allTracks.collectAsStateWithLifecycle()
            val favoriteTracks by library.favoriteTracks.collectAsStateWithLifecycle()
            val playlists by library.playlists.collectAsStateWithLifecycle()
            val selectedPlaylist = playlists.firstOrNull { it.id == selectedPlaylistId }
            val selectedPlaylistTracks by remember(selectedPlaylistId) {
                library.observePlaylistTracks(selectedPlaylistId.orEmpty())
            }.collectAsStateWithLifecycle(emptyList())
            val managedFolders by library.managedFolders.collectAsStateWithLifecycle()
            val history by library.playHistory.collectAsStateWithLifecycle()
            val plugins by library.plugins.collectAsStateWithLifecycle()
            val updateAlerts by library.updateAlerts.collectAsStateWithLifecycle()
            val pluginBusy by library.pluginBusy.collectAsStateWithLifecycle()
            val pendingWebUpdateUrl by library.pendingWebUpdateUrl.collectAsStateWithLifecycle()
            val discoverPlatform by library.discoverPlatform.collectAsStateWithLifecycle()
            val discoverTagValue by library.discoverTagValue.collectAsStateWithLifecycle()
            val discoverPlaylists by library.discoverPlaylists.collectAsStateWithLifecycle()
            val discoverLoading by library.discoverLoading.collectAsStateWithLifecycle()
            val discoverHasMore by library.discoverHasMore.collectAsStateWithLifecycle()
            val selectedRemotePlaylist by library.selectedRemotePlaylist.collectAsStateWithLifecycle()
            val remotePlaylistLoading by library.remotePlaylistLoading.collectAsStateWithLifecycle()
            val playlistSyncBusy by library.playlistSyncBusy.collectAsStateWithLifecycle()
            val cacheConfig by library.cacheConfig.collectAsStateWithLifecycle()
            val qualityPreference by library.qualityPreference.collectAsStateWithLifecycle()
            val equalizerState by library.equalizerState.collectAsStateWithLifecycle()
            val spectrumBands by library.spectrumBands.collectAsStateWithLifecycle()
            val resolvedStreams by library.resolvedStreams.collectAsStateWithLifecycle()
            val resolvedCoverUrls by library.resolvedCoverUrls.collectAsStateWithLifecycle()
            val cacheUsageBytes by library.cacheUsageBytes.collectAsStateWithLifecycle()
            val scanning by library.scanning.collectAsStateWithLifecycle()
            val scanProgress by library.scanProgress.collectAsStateWithLifecycle()
            val error by library.error.collectAsStateWithLifecycle()

            var restoredOnce by rememberSaveable { mutableStateOf(false) }
            LaunchedEffect(controller) {
                val player = controller ?: return@LaunchedEffect
                if (!restoredOnce && player.mediaItemCount == 0) {
                    restoredOnce = true
                    library.loadRestoredQueue()?.let { (snapshot, restoredTracks) ->
                        val items = restoredTracks.map { toMediaItem(it, qualityPreference) }
                        if (items.isNotEmpty()) {
                            val idx = snapshot.currentIndex.coerceIn(0, items.lastIndex)
                            player.setMediaItems(items, idx, snapshot.positionMs.coerceAtLeast(0L))
                            player.repeatMode = when (snapshot.repeatMode) {
                                RepeatMode.ALL -> Player.REPEAT_MODE_ALL
                                RepeatMode.ONE -> Player.REPEAT_MODE_ONE
                                RepeatMode.OFF -> Player.REPEAT_MODE_OFF
                            }
                            player.shuffleModeEnabled = snapshot.shuffleEnabled
                            player.prepare()
                        }
                    }
                }
            }

            var miniState by remember { mutableStateOf(MiniPlayerSnapshot()) }
            DisposableEffect(controller) {
                if (controller == null) {
                    miniState = MiniPlayerSnapshot()
                    onDispose { }
                } else {
                    fun sync() {
                        val item = controller.currentMediaItem
                        val meta = controller.mediaMetadata
                        miniState = MiniPlayerSnapshot(
                            mediaId = item?.mediaId,
                            title = meta.title?.toString().orEmpty(),
                            artist = meta.artist?.toString().orEmpty(),
                            artwork = meta.artworkUri?.toString(),
                            playing = controller.isPlaying,
                            buffering = controller.playbackState == Player.STATE_BUFFERING && controller.playWhenReady,
                        )
                    }
                    sync()
                    val listener = object : Player.Listener {
                        override fun onEvents(player: Player, events: Player.Events) {
                            sync()
                        }

                        override fun onPlayerError(error: PlaybackException) {
                            library.clearResolvedStream(controller.currentMediaItem?.mediaId ?: miniState.mediaId)
                            library.reportError(
                                error.cause?.message ?: error.message ?: "音频播放失败，请检查音源插件或网络",
                            )
                        }
                    }
                    controller.addListener(listener)
                    onDispose { controller.removeListener(listener) }
                }
            }

            val backdrop = rememberLayerBackdrop()
            val navScroll = rememberFloatingTabBarScrollConnection()
            val pageState = rememberSaveableStateHolder()
            val snackbar = remember { SnackbarHostState() }
            LaunchedEffect(error) {
                error?.let {
                    snackbar.showSnackbar(it)
                    library.clearError()
                }
            }

            fun playQueue(queue: List<Track>, startIndex: Int) {
                if (startIndex !in queue.indices) return
                val hydratedQueue = queue.map { track ->
                    val fallbackUrl = if (track.artworkUrl.isNullOrBlank()) resolvedCoverUrls[track.id] else null
                    if (fallbackUrl != null) track.copy(artworkUrl = fallbackUrl) else track
                }
                val target = hydratedQueue[startIndex]
                val player = controller
                if (player == null) {
                    library.reportError("播放服务尚未连接，请稍后重试。")
                    return
                }
                library.prepareQueueForPlayback(hydratedQueue)
                library.ensureTrackCover(target)
                val items = hydratedQueue.map { toMediaItem(it, qualityPreference) }
                player.setMediaItems(items, startIndex, 0L)
                player.prepare()
                player.play()
                library.recordPlay(target)
            }

            BackHandler(
                showFullPlayer ||
                    destination == RootDestination.SEARCH ||
                    showPluginCenter ||
                    selectedPlaylistId != null ||
                    selectedGroup != null ||
                    selectedCategoryKey != null ||
                    ((destination == RootDestination.HOME || destination == RootDestination.EXPLORE) && selectedRemotePlaylist != null),
            ) {
                when {
                    showFullPlayer -> showFullPlayer = false
                    (destination == RootDestination.HOME || destination == RootDestination.EXPLORE) && selectedRemotePlaylist != null -> library.closeRemotePlaylist()
                    selectedPlaylistId != null -> selectedPlaylistId = null
                    selectedGroup != null -> selectedGroup = null
                    selectedCategoryKey != null -> selectedCategoryKey = null
                    showPluginCenter -> showPluginCenter = false
                    destination == RootDestination.SEARCH -> destination = RootDestination.HOME
                }
            }

            val activeMiniTrack = miniState.mediaId?.let { id ->
                allTracks.firstOrNull { it.id == id } ?: library.findTrackById(id)
            }
            val effectiveMiniArtwork = miniState.artwork?.takeIf { it.isNotBlank() }
                ?.let(ImageUrlNormalizer::normalizeImageUrl)
                ?: activeMiniTrack?.let { t ->
                    t.artworkPath ?: ImageUrlNormalizer.normalizeImageUrl(t.artworkUrl) ?: resolvedCoverUrls[t.id]
                }
                ?: miniState.mediaId?.let { resolvedCoverUrls[it] }

            LaunchedEffect(activeMiniTrack?.id, effectiveMiniArtwork) {
                if (effectiveMiniArtwork == null && activeMiniTrack != null) {
                    library.ensureTrackCover(activeMiniTrack)
                }
            }

            Box(
                Modifier
                    .fillMaxSize()
                    .background(colors.background)
                    .testTag("lusound_root"),
            ) {
                Box(
                    Modifier
                        .fillMaxSize()
                        .layerBackdrop(backdrop),
                ) {
                    if (destination == RootDestination.HOME && darkTheme) {
                        Box(Modifier.fillMaxSize().background(Color(0xFF000000)))
                    } else {
                        MusicAtmosphere(artwork = effectiveMiniArtwork)
                    }
                    AnimatedContent(
                        targetState = destination.key,
                        modifier = Modifier.fillMaxSize(),
                        transitionSpec = {
                            (fadeIn(tween(200)) + slideInHorizontally(Motion.push()) { it / 8 }) togetherWith
                                (fadeOut(tween(160)) + slideOutHorizontally(Motion.push()) { -it / 8 })
                        },
                        label = "root_navigation",
                    ) { activeKey ->
                        pageState.SaveableStateProvider(activeKey) {
                            when (activeKey) {
                                RootDestination.SEARCH.key -> SearchScreen(
                                    navScroll = navScroll,
                                    library = library,
                                    historyTracks = history.mapNotNull { it.track },
                                    currentTrackId = miniState.mediaId,
                                    resolvedCoverUrls = resolvedCoverUrls,
                                    onNeedCover = library::ensureTrackCover,
                                    onPlay = { list, index -> playQueue(list, index) },
                                    onToggleFavorite = library::toggleFavorite,
                                )

                                RootDestination.EXPLORE.key -> ExplorePlaylistsScreen(
                                    navScroll = navScroll,
                                    activePluginName = plugins.firstOrNull { it.isEnabled && it.isPrimaryStreamSource }
                                        ?.metadata?.name ?: plugins.firstOrNull { it.isEnabled }?.metadata?.name,
                                    selectedPlatform = discoverPlatform,
                                    selectedTagValue = discoverTagValue,
                                    playlists = discoverPlaylists,
                                    loading = discoverLoading,
                                    hasMore = discoverHasMore,
                                    selectedPlaylistDetail = selectedRemotePlaylist,
                                    detailLoading = remotePlaylistLoading,
                                    syncBusy = playlistSyncBusy,
                                    currentTrackId = miniState.mediaId,
                                    resolvedCoverUrls = resolvedCoverUrls,
                                    onNeedCover = library::ensureTrackCover,
                                    onOpenPlugins = {
                                        showPluginCenter = true
                                        destination = RootDestination.SETTINGS
                                    },
                                    onSelectPlatform = library::selectDiscoverPlatform,
                                    onSelectTag = library::selectDiscoverTag,
                                    onRefresh = library::loadDiscoverPlaylists,
                                    onLoadMore = library::loadMoreDiscoverPlaylists,
                                    onOpenPlaylist = library::openRemotePlaylist,
                                    onClosePlaylist = library::closeRemotePlaylist,
                                    onImportPlaylist = { detail, autoSync ->
                                        library.importRemotePlaylist(detail, autoSync) { saved ->
                                            library.reportError("已导入歌单：${saved.name}（${saved.trackCount} 首）")
                                        }
                                    },
                                    onImportShareLink = { input, platform, autoSync ->
                                        library.importPlaylistFromShareInput(input, platform, autoSync) { saved ->
                                            library.reportError("已导入歌单：${saved.name}（${saved.trackCount} 首）")
                                        }
                                    },
                                    onPlayTrack = { list, index -> playQueue(list, index) },
                                    onToggleFavorite = library::toggleFavorite,
                                )

                                RootDestination.HOME.key -> DiscoverHomeScreen(
                                    navScroll = navScroll,
                                    activePluginName = plugins.firstOrNull { it.isEnabled && it.isPrimaryStreamSource }
                                        ?.metadata?.name ?: plugins.firstOrNull { it.isEnabled }?.metadata?.name,
                                    selectedPlatform = discoverPlatform,
                                    selectedTagValue = discoverTagValue,
                                    playlists = discoverPlaylists,
                                    loading = discoverLoading,
                                    hasMore = discoverHasMore,
                                    selectedPlaylistDetail = selectedRemotePlaylist,
                                    detailLoading = remotePlaylistLoading,
                                    syncBusy = playlistSyncBusy,
                                    currentTrackId = miniState.mediaId,
                                    resolvedCoverUrls = resolvedCoverUrls,
                                    themeId = themeId,
                                    onSelectTheme = library::setTheme,
                                    onNeedCover = library::ensureTrackCover,
                                    onOpenPlugins = {
                                        showPluginCenter = true
                                        destination = RootDestination.SETTINGS
                                    },
                                    onSelectPlatform = library::selectDiscoverPlatform,
                                    onSelectTag = library::selectDiscoverTag,
                                    onRefresh = library::loadDiscoverPlaylists,
                                    onLoadMore = library::loadMoreDiscoverPlaylists,
                                    onOpenPlaylist = library::openRemotePlaylist,
                                    onClosePlaylist = library::closeRemotePlaylist,
                                    onImportPlaylist = { detail, autoSync ->
                                        library.importRemotePlaylist(detail, autoSync) { saved ->
                                            library.reportError("已导入歌单：${saved.name}（${saved.trackCount} 首）")
                                        }
                                    },
                                    onImportShareLink = { input, platform, autoSync ->
                                        library.importPlaylistFromShareInput(input, platform, autoSync) { saved ->
                                            library.reportError("已导入歌单：${saved.name}（${saved.trackCount} 首）")
                                        }
                                    },
                                    onPlayTrack = { list, index -> playQueue(list, index) },
                                    onToggleFavorite = library::toggleFavorite,
                                    historyTracks = history.mapNotNull { it.track },
                                    favoriteTracks = favoriteTracks,
                                    localTracks = tracks,
                                    savedPlaylists = playlists,
                                    onOpenExplore = { destination = RootDestination.EXPLORE },
                                    onOpenHistory = {
                                        selectedCategoryKey = LibraryCategory.HISTORY.key
                                        selectedGroup = null
                                        selectedPlaylistId = null
                                        destination = RootDestination.LIBRARY
                                    },
                                    onOpenFavorites = {
                                        selectedCategoryKey = LibraryCategory.FAVORITES.key
                                        selectedGroup = null
                                        selectedPlaylistId = null
                                        destination = RootDestination.LIBRARY
                                    },
                                    onOpenLibrarySongs = {
                                        selectedCategoryKey = LibraryCategory.SONGS.key
                                        selectedGroup = null
                                        selectedPlaylistId = null
                                        destination = RootDestination.LIBRARY
                                    },
                                    onOpenSavedPlaylist = { playlist ->
                                        selectedCategoryKey = LibraryCategory.PLAYLISTS.key
                                        selectedGroup = null
                                        selectedPlaylistId = playlist.id
                                        destination = RootDestination.LIBRARY
                                    },
                                )

                                RootDestination.LIBRARY.key -> LibraryScreen(
                                    navScroll = navScroll,
                                    tracks = tracks,
                                    favoriteTracks = favoriteTracks,
                                    playlists = playlists,
                                    selectedPlaylist = selectedPlaylist,
                                    selectedPlaylistTracks = selectedPlaylistTracks,
                                    playlistSyncBusy = playlistSyncBusy,
                                    historyTracks = history.mapNotNull { it.track },
                                    folderCount = managedFolders.size,
                                    scanning = scanning,
                                    scanProgress = scanProgress,
                                    selectedCategoryKey = selectedCategoryKey,
                                    selectedGroup = selectedGroup,
                                    currentTrackId = miniState.mediaId,
                                    resolvedCoverUrls = resolvedCoverUrls,
                                    onNeedCover = library::ensureTrackCover,
                                    onSelectCategory = {
                                        selectedCategoryKey = it?.key
                                        selectedGroup = null
                                        selectedPlaylistId = null
                                    },
                                    onSelectGroup = { selectedGroup = it },
                                    onSelectPlaylist = { selectedPlaylistId = it?.id },
                                    onSyncPlaylist = library::syncRemotePlaylist,
                                    onPlay = { list, index -> playQueue(list, index) },
                                    onToggleFavorite = library::toggleFavorite,
                                    onPickFolder = { onPickFolder(null) },
                                    onCreatePlaylist = { createPlaylistDialog = true },
                                    onDeletePlaylist = { id ->
                                        if (selectedPlaylistId == id) selectedPlaylistId = null
                                        library.deletePlaylist(id)
                                    },
                                )

                                RootDestination.SETTINGS.key -> if (showPluginCenter) {
                                    PluginCenterScreen(
                                        navScroll = navScroll,
                                        plugins = plugins,
                                        updateAlerts = updateAlerts,
                                        busy = pluginBusy,
                                        pendingWebUpdateUrl = pendingWebUpdateUrl,
                                        onBack = { showPluginCenter = false },
                                        onPickLocalScript = onPickPluginFile,
                                        onImportUrl = library::importPluginFromUrl,
                                        onImportSamples = library::installSamplePlugins,
                                        onSetEnabled = library::setPluginEnabled,
                                        onSetPrimary = library::setPrimaryPlugin,
                                        onRemove = library::removePlugin,
                                        onUpdatePluginInPlace = library::updatePluginInPlace,
                                        onDismissUpdateAlert = library::dismissUpdateAlert,
                                        onDismissPendingWebUpdate = library::dismissPendingWebUpdate,
                                        onLoadLogs = library::loadPluginLogs,
                                    )
                                } else {
                                    SettingsScreen(
                                        navScroll = navScroll,
                                        managedFolders = managedFolders,
                                        pluginCount = plugins.size,
                                        onOpenPluginCenter = { showPluginCenter = true },
                                        hasAudioPermission = hasAudioPermission,
                                        onRequestAudioPermission = onRequestAudioPermission,
                                        onScanMediaStore = library::scanMediaStore,
                                        onAddFolder = { onPickFolder(null) },
                                        onRescanFolder = library::rescanFolder,
                                        onRescanAllFolders = library::rescanAllFolders,
                                        onRemoveFolder = library::removeWatchedFolder,
                                        themeId = themeId,
                                        onSelectTheme = library::setTheme,
                                        qualityPreference = qualityPreference,
                                        onSelectQuality = library::setPreferredQuality,
                                        onToggleQualityFallback = library::setAllowQualityFallback,
                                        equalizerState = equalizerState,
                                        onToggleEqualizer = library::setEqualizerEnabled,
                                        onSelectEqualizerPreset = library::applyEqualizerPreset,
                                        onChangeEqualizerBand = library::setEqualizerBandGain,
                                        onChangeEqualizerPreamp = library::setEqualizerPreamp,
                                        cacheConfig = cacheConfig,
                                        cacheUsageBytes = cacheUsageBytes,
                                        onToggleCache = library::setCacheEnabled,
                                        onClearCache = library::clearPlaybackCache,
                                    )
                                }
                            }
                        }
                    }
                }

                Box(
                    Modifier
                        .align(Alignment.BottomCenter)
                        .navigationBarsPadding()
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                ) {
                    ConvxNavigation(
                        selected = destination,
                        onSelect = { next ->
                            focus.clearFocus()
                            if (next != RootDestination.SETTINGS || destination == RootDestination.SETTINGS) {
                                showPluginCenter = false
                            }
                            destination = next
                            navScroll.expand()
                        },
                        backdrop = backdrop,
                        scroll = navScroll,
                        accessory = if (miniState.mediaId != null) {
                            { _ ->
                                CompactMiniPlayer(
                                    snapshot = miniState,
                                    artworkUri = effectiveMiniArtwork,
                                    onExpand = {
                                        focus.clearFocus(force = true)
                                        showFullPlayer = true
                                    },
                                    onTogglePlay = {
                                        controller?.let {
                                            if (it.isPlaying) it.pause() else it.play()
                                        }
                                    },
                                    onNext = { controller?.seekToNextMediaItem() },
                                )
                            }
                        } else {
                            null
                        },
                    )
                }

                LaunchedEffect(showFullPlayer) {
                    if (showFullPlayer) {
                        focus.clearFocus(force = true)
                    }
                }

                AnimatedVisibility(
                    visible = showFullPlayer && controller != null && miniState.mediaId != null,
                    enter = slideInVertically(tween(280)) { it / 2 } + fadeIn(tween(220)),
                    exit = slideOutVertically(tween(240)) { it / 2 } + fadeOut(tween(180)),
                ) {
                    val activeController = controller
                    if (activeController != null) {
                        val activeTrack = miniState.mediaId?.let { id ->
                            allTracks.firstOrNull { it.id == id } ?: library.findTrackById(id)
                        }
                        FullPlayerScreen(
                            controller = activeController,
                            currentTrack = activeTrack,
                            resolvedArtworkUrl = effectiveMiniArtwork,
                            qualityPreference = qualityPreference,
                            resolvedStream = miniState.mediaId?.let { resolvedStreams[it] },
                            equalizerState = equalizerState,
                            spectrumBands = spectrumBands,
                            onNeedCover = library::ensureTrackCover,
                            onCollapse = { showFullPlayer = false },
                            onToggleFavorite = library::toggleFavorite,
                            onLoadLyrics = library::loadLyrics,
                            onSelectQuality = { track, targetQuality, posMs, wasPlaying ->
                                library.switchTrackQuality(track, targetQuality, posMs, wasPlaying) { _, resumeMs, playAfter ->
                                    val idx = activeController.currentMediaItemIndex
                                    if (idx in 0 until activeController.mediaItemCount) {
                                        val nextItem = toMediaItem(
                                            track,
                                            qualityPreference.copy(preferredQuality = targetQuality),
                                        )
                                        activeController.replaceMediaItem(idx, nextItem)
                                        activeController.seekTo(idx, resumeMs)
                                        activeController.prepare()
                                        if (playAfter) activeController.play() else activeController.pause()
                                    }
                                }
                            },
                            onToggleQualityFallback = library::setAllowQualityFallback,
                            onToggleEqualizer = library::setEqualizerEnabled,
                            onSelectEqualizerPreset = library::applyEqualizerPreset,
                            onChangeEqualizerBand = library::setEqualizerBandGain,
                            onChangeEqualizerPreamp = library::setEqualizerPreamp,
                        )
                    }
                }

                SnackbarHost(snackbar, Modifier.align(Alignment.TopCenter).statusBarsPadding())
            }

            if (createPlaylistDialog) {
                MusicSheet(
                    canDismiss = { true },
                    onDismissRequest = { createPlaylistDialog = false },
                    title = { Text("新建歌单") },
                    text = {
                        OutlinedTextField(
                            value = newPlaylistName,
                            onValueChange = { newPlaylistName = it },
                            label = { Text("歌单名称") },
                            colors = musicFieldColors(),
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth().testTag("playlist_name"),
                        )
                    },
                    confirmButton = {
                        val complete = LocalMusicSheetComplete.current
                        TextButton(
                            onClick = {
                                if (newPlaylistName.isNotBlank()) {
                                    library.createPlaylist(newPlaylistName)
                                    complete {
                                        createPlaylistDialog = false
                                        newPlaylistName = ""
                                    }
                                }
                            },
                        ) { Text("创建") }
                    },
                    dismissButton = {
                        val complete = LocalMusicSheetComplete.current
                        TextButton(onClick = { complete { createPlaylistDialog = false } }) { Text("取消") }
                    },
                )
            }
        }
    }
}

@Composable
private fun CompactMiniPlayer(
    snapshot: MiniPlayerSnapshot,
    artworkUri: String?,
    onExpand: () -> Unit,
    onTogglePlay: () -> Unit,
    onNext: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val isDark = colors.background.luminance() < 0.5f
    val capsuleBg = Color.White.copy(alpha = if (isDark) 0.20f else 0.36f)
    val capsuleBorder = Color.White.copy(alpha = if (isDark) 0.24f else 0.32f)
    val iconTint = if (isDark) Color.White else colors.onSurface

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onExpand)
            .padding(start = 10.dp, end = 6.dp, top = 6.dp, bottom = 6.dp)
            .testTag("mini_player"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Artwork(
            uri = artworkUri,
            modifier = Modifier
                .size(36.dp)
                .clip(RoundedCornerShape(8.dp)),
        )
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Text(
                snapshot.title.ifEmpty { "正在播放" },
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                fontSize = 13.sp,
                lineHeight = 16.sp,
                fontWeight = FontWeight.SemiBold,
                color = colors.onSurface,
            )
            if (snapshot.artist.isNotEmpty()) {
                Text(
                    snapshot.artist,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    fontSize = 11.sp,
                    lineHeight = 14.sp,
                    color = colors.onSurfaceVariant,
                )
            }
        }
        Row(
            modifier = Modifier
                .height(40.dp)
                .clip(RoundedCornerShape(20.dp))
                .background(capsuleBg)
                .border(0.6.dp, capsuleBorder, RoundedCornerShape(20.dp))
                .padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(
                onClick = onTogglePlay,
                modifier = Modifier.size(34.dp),
            ) {
                if (snapshot.buffering) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp,
                        color = iconTint,
                    )
                } else {
                    Icon(
                        if (snapshot.playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                        contentDescription = if (snapshot.playing) "暂停" else "播放",
                        modifier = Modifier.size(22.dp),
                        tint = iconTint,
                    )
                }
            }
            IconButton(
                onClick = onNext,
                modifier = Modifier.size(34.dp),
            ) {
                Icon(
                    Icons.Rounded.FastForward,
                    contentDescription = "下一首",
                    modifier = Modifier.size(21.dp),
                    tint = iconTint,
                )
            }
        }
    }
}

@Composable
private fun LibraryScreen(
    navScroll: FloatingTabBarScrollConnection,
    tracks: List<Track>,
    favoriteTracks: List<Track>,
    playlists: List<Playlist>,
    selectedPlaylist: Playlist?,
    selectedPlaylistTracks: List<Track>,
    playlistSyncBusy: Boolean,
    historyTracks: List<Track>,
    folderCount: Int,
    scanning: Boolean,
    scanProgress: SafScanProgress?,
    selectedCategoryKey: String?,
    selectedGroup: String?,
    currentTrackId: String?,
    resolvedCoverUrls: Map<String, String> = emptyMap(),
    onNeedCover: (Track) -> Unit = {},
    onSelectCategory: (LibraryCategory?) -> Unit,
    onSelectGroup: (String?) -> Unit,
    onSelectPlaylist: (Playlist?) -> Unit,
    onSyncPlaylist: (Playlist) -> Unit,
    onPlay: (List<Track>, Int) -> Unit,
    onToggleFavorite: (Track) -> Unit,
    onPickFolder: () -> Unit,
    onCreatePlaylist: () -> Unit,
    onDeletePlaylist: (String) -> Unit,
) {
    val activeCategory = LibraryCategory.entries.firstOrNull { it.key == selectedCategoryKey }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .nestedScroll(navScroll)
            .statusBarsPadding()
            .padding(horizontal = 20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Spacer(Modifier.height(12.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (activeCategory != null) {
                    IconButton(
                        onClick = {
                            when {
                                selectedPlaylist != null -> onSelectPlaylist(null)
                                selectedGroup != null -> onSelectGroup(null)
                                else -> onSelectCategory(null)
                            }
                        },
                    ) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "返回")
                    }
                }
                Column(Modifier.weight(1f)) {
                    Text(
                        text = selectedPlaylist?.name ?: selectedGroup ?: activeCategory?.label ?: "资料库",
                        style = MaterialTheme.typography.headlineLarge,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (activeCategory == null) {
                        Text(
                            "${tracks.size} 首本地 · ${playlists.size} 个歌单 · ${favoriteTracks.size} 首喜欢",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    } else if (selectedPlaylist != null) {
                        val platform = selectedPlaylist.remoteSourceKey
                            ?.takeIf { selectedPlaylist.isRemoteSynced && it.isNotBlank() }
                            ?.let { " · ${LxPlatformInfo.displayName(it)}" }
                            .orEmpty()
                        Text(
                            "${selectedPlaylistTracks.size} 首歌曲$platform",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                if (activeCategory == LibraryCategory.PLAYLISTS && selectedPlaylist == null) {
                    IconButton(onClick = onCreatePlaylist) {
                        Icon(Icons.Rounded.Add, contentDescription = "新建歌单")
                    }
                } else if (selectedPlaylist != null && selectedPlaylist.isRemoteSynced) {
                    IconButton(enabled = !playlistSyncBusy, onClick = { onSyncPlaylist(selectedPlaylist) }) {
                        Icon(Icons.Rounded.Refresh, contentDescription = "立即同步")
                    }
                }
            }
        }

        if (scanning) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                    Text(
                        scanProgress?.let { "正在扫描：${it.currentFileName}" } ?: "正在扫描本地曲库...",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        if (activeCategory == null) {
            item {
                val losslessCount = tracks.count {
                    it.sourceKind == TrackSourceKind.CUE || it.formatInfo.isLossless
                }
                val favCount = favoriteTracks.size
                val counts = mapOf(
                    LibraryCategory.RECENT to tracks.size,
                    LibraryCategory.ARTISTS to tracks.map { it.artist }.distinct().size,
                    LibraryCategory.ALBUMS to tracks.map { it.album }.distinct().size,
                    LibraryCategory.SONGS to tracks.size,
                    LibraryCategory.LOSSLESS_CUE to losslessCount,
                    LibraryCategory.FAVORITES to favCount,
                    LibraryCategory.PLAYLISTS to playlists.size,
                    LibraryCategory.HISTORY to historyTracks.size,
                )
                SettingsGroup {
                    LibraryCategory.entries.forEachIndexed { index, category ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onSelectCategory(category) }
                                .padding(horizontal = 20.dp, vertical = 14.dp)
                                .testTag("library_cat_${category.key}"),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(14.dp),
                        ) {
                            Icon(category.icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                            Text(category.label, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                            Text(
                                "${counts[category] ?: 0}",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Icon(
                                Icons.Rounded.ChevronRight,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f),
                            )
                        }
                        if (index < LibraryCategory.entries.lastIndex) ConvxSettingsDivider()
                    }
                }
            }
            if (tracks.isEmpty()) {
                item {
                    SettingsGroup {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable(onClick = onPickFolder)
                                .padding(20.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Icon(Icons.Rounded.Folder, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                            Column(Modifier.weight(1f)) {
                                Text("添加本地音乐", style = MaterialTheme.typography.titleMedium)
                                Text(
                                    "选择文件夹以导入歌曲",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            }
        } else {
            when (activeCategory) {
                LibraryCategory.ARTISTS -> {
                    if (selectedGroup == null) {
                        val grouped = tracks.groupBy { it.artist }.toSortedMap(String.CASE_INSENSITIVE_ORDER)
                        if (grouped.isEmpty()) {
                            item { EmptyCategoryPlaceholder(Icons.Rounded.Person, "暂无艺人") }
                        } else {
                            items(grouped.keys.toList(), key = { "artist:$it" }) { artist ->
                                GroupRow(
                                    title = artist,
                                    subtitle = "${grouped[artist]?.size ?: 0} 首歌曲",
                                    onClick = { onSelectGroup(artist) },
                                )
                            }
                        }
                    } else {
                        val filtered = tracks.filter { it.artist == selectedGroup }
                        items(filtered.indices.toList(), key = { filtered[it].id }) { index ->
                            val track = filtered[index]
                            TrackListRow(
                                track = track,
                                current = track.id == currentTrackId,
                                resolvedCoverUrl = resolvedCoverUrls[track.id],
                                onNeedCover = onNeedCover,
                                onPlay = { onPlay(filtered, index) },
                                onToggleFavorite = { onToggleFavorite(track) },
                            )
                        }
                    }
                }

                LibraryCategory.ALBUMS -> {
                    if (selectedGroup == null) {
                        val grouped = tracks.groupBy { it.album }.toSortedMap(String.CASE_INSENSITIVE_ORDER)
                        if (grouped.isEmpty()) {
                            item { EmptyCategoryPlaceholder(Icons.Rounded.Album, "暂无专辑") }
                        } else {
                            items(grouped.keys.toList(), key = { "album:$it" }) { album ->
                                val sample = grouped[album]?.firstOrNull()
                                val sampleArt = sample?.let { t ->
                                    t.artworkPath ?: ImageUrlNormalizer.normalizeImageUrl(t.artworkUrl) ?: resolvedCoverUrls[t.id]
                                }
                                GroupRow(
                                    title = album,
                                    subtitle = "${sample?.effectiveAlbumArtist.orEmpty()} · ${grouped[album]?.size ?: 0} 首",
                                    artwork = sampleArt,
                                    onClick = { onSelectGroup(album) },
                                )
                            }
                        }
                    } else {
                        val filtered = tracks
                            .filter { it.album == selectedGroup }
                            .sortedWith(compareBy({ it.discNumber ?: 0 }, { it.trackNumber ?: Int.MAX_VALUE }, { it.title }))
                        items(filtered.indices.toList(), key = { filtered[it].id }) { index ->
                            val track = filtered[index]
                            TrackListRow(
                                track = track,
                                current = track.id == currentTrackId,
                                resolvedCoverUrl = resolvedCoverUrls[track.id],
                                onNeedCover = onNeedCover,
                                onPlay = { onPlay(filtered, index) },
                                onToggleFavorite = { onToggleFavorite(track) },
                            )
                        }
                    }
                }

                LibraryCategory.PLAYLISTS -> {
                    if (selectedPlaylist == null) {
                        if (playlists.isEmpty()) {
                            item { EmptyCategoryPlaceholder(Icons.AutoMirrored.Rounded.QueueMusic, "暂无歌单，可点击右上角 + 创建") }
                        } else {
                            items(playlists, key = { it.id }) { playlist ->
                                SettingsGroup {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clickable { onSelectPlaylist(playlist) }
                                            .padding(horizontal = 20.dp, vertical = 14.dp)
                                            .testTag("playlist_row_${playlist.id}"),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                                    ) {
                                        Artwork(playlist.artworkPath ?: playlist.artworkUrl, Modifier.size(44.dp))
                                        Column(Modifier.weight(1f)) {
                                            Text(
                                                playlist.name,
                                                style = MaterialTheme.typography.titleMedium,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                            val platform = playlist.remoteSourceKey
                                                ?.takeIf { playlist.isRemoteSynced && it.isNotBlank() }
                                                ?.let { " · ${LxPlatformInfo.displayName(it)}" }
                                                .orEmpty()
                                            Text(
                                                "${playlist.trackCount} 首歌曲$platform",
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            )
                                        }
                                        if (playlist.isRemoteSynced) {
                                            IconButton(
                                                enabled = !playlistSyncBusy,
                                                onClick = { onSyncPlaylist(playlist) },
                                            ) {
                                                Icon(Icons.Rounded.Refresh, contentDescription = "同步歌单")
                                            }
                                        }
                                        if (!playlist.isSystem) {
                                            IconButton(onClick = { onDeletePlaylist(playlist.id) }) {
                                                Icon(Icons.Rounded.DeleteOutline, contentDescription = "删除歌单")
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    } else {
                        if (playlistSyncBusy) {
                            item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
                        }
                        if (selectedPlaylistTracks.isEmpty() && !playlistSyncBusy) {
                            item { EmptyCategoryPlaceholder(Icons.Rounded.MusicNote, "歌单内暂无歌曲") }
                        } else {
                            items(selectedPlaylistTracks.indices.toList(), key = { "pl:${selectedPlaylistTracks[it].id}:$it" }) { index ->
                                val track = selectedPlaylistTracks[index]
                                TrackListRow(
                                    track = track,
                                    current = track.id == currentTrackId,
                                    resolvedCoverUrl = resolvedCoverUrls[track.id],
                                    onNeedCover = onNeedCover,
                                    onPlay = { onPlay(selectedPlaylistTracks, index) },
                                    onToggleFavorite = { onToggleFavorite(track) },
                                )
                            }
                        }
                    }
                }

                LibraryCategory.RECENT,
                LibraryCategory.SONGS,
                LibraryCategory.LOSSLESS_CUE,
                LibraryCategory.FAVORITES,
                LibraryCategory.HISTORY -> {
                    val list = when (activeCategory) {
                        LibraryCategory.RECENT -> tracks.sortedByDescending { it.dateAddedMs }
                        LibraryCategory.SONGS -> tracks.sortedBy { it.title.lowercase() }
                        LibraryCategory.LOSSLESS_CUE -> tracks.filter {
                            it.sourceKind == TrackSourceKind.CUE || it.formatInfo.isLossless
                        }
                        LibraryCategory.FAVORITES -> favoriteTracks
                        LibraryCategory.HISTORY -> historyTracks
                    }
                    if (list.isEmpty()) {
                        val emptyText = when (activeCategory) {
                            LibraryCategory.FAVORITES -> "暂无喜欢的音乐"
                            LibraryCategory.HISTORY -> "暂无播放历史"
                            LibraryCategory.LOSSLESS_CUE -> "暂无无损或 CUE 曲目"
                            else -> "暂无本地歌曲"
                        }
                        item { EmptyCategoryPlaceholder(activeCategory.icon, emptyText) }
                    } else {
                        items(list.indices.toList(), key = { "${activeCategory.key}:${list[it].id}:$it" }) { index ->
                            val track = list[index]
                            TrackListRow(
                                track = track,
                                current = track.id == currentTrackId,
                                resolvedCoverUrl = resolvedCoverUrls[track.id],
                                onNeedCover = onNeedCover,
                                onPlay = { onPlay(list, index) },
                                onToggleFavorite = { onToggleFavorite(track) },
                            )
                        }
                    }
                }
            }
        }

        item { Spacer(Modifier.height(140.dp)) }
    }
}

@Composable
private fun EmptyCategoryPlaceholder(icon: ImageVector, message: String) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 64.dp, horizontal = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(
            icon,
            contentDescription = null,
            modifier = Modifier.size(38.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f),
        )
        Text(
            text = message,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun GroupRow(
    title: String,
    subtitle: String,
    artwork: String? = null,
    onClick: () -> Unit,
) {
    SettingsGroup {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onClick)
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Artwork(artwork, Modifier.size(44.dp))
            Column(Modifier.weight(1f)) {
                Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium)
                Text(subtitle, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
internal fun TrackListRow(
    track: Track,
    current: Boolean,
    onPlay: () -> Unit,
    onToggleFavorite: () -> Unit,
    resolvedCoverUrl: String? = null,
    onNeedCover: ((Track) -> Unit)? = null,
) {
    val artwork = track.artworkPath
        ?: ImageUrlNormalizer.normalizeImageUrl(track.artworkUrl)
        ?: resolvedCoverUrl
    if (artwork == null && track.isRemote && onNeedCover != null) {
        LaunchedEffect(track.id) {
            onNeedCover(track)
        }
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(
                if (current) MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)
                else MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.72f),
            )
            .clickable(onClick = onPlay)
            .padding(horizontal = 12.dp, vertical = 10.dp)
            .testTag("track_${track.id}"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Artwork(artwork, Modifier.size(48.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    track.title,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.Medium,
                    color = if (current) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f, fill = false),
                )
                val badge = when {
                    track.sourceKind == TrackSourceKind.CUE -> "CUE"
                    track.primaryQualityBadge in setOf("FLAC", "Hi-Res", "母带", "SQ", "HR", "DSD") ->
                        track.primaryQualityBadge
                    else -> ""
                }
                if (badge.isNotEmpty()) {
                    RowBadge(badge)
                }
            }
            val metaParts = buildList {
                if (track.artist.isNotBlank()) add(track.artist)
                if (track.album.isNotBlank() && track.album != "未知专辑") add(track.album)
            }
            Text(
                metaParts.joinToString(" · "),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        IconButton(onClick = onToggleFavorite) {
            Icon(
                if (track.isFavorite) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                contentDescription = if (track.isFavorite) "取消喜欢" else "喜欢",
                tint = if (track.isFavorite) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun RowBadge(label: String) {
    Text(
        text = label,
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerHighest)
            .padding(horizontal = 5.dp, vertical = 1.dp),
    )
}

@Composable
private fun SettingsScreen(
    navScroll: FloatingTabBarScrollConnection,
    managedFolders: List<ManagedFolder>,
    pluginCount: Int,
    onOpenPluginCenter: () -> Unit,
    hasAudioPermission: Boolean,
    onRequestAudioPermission: () -> Unit,
    onScanMediaStore: () -> Unit,
    onAddFolder: () -> Unit,
    onRescanFolder: (String) -> Unit,
    onRescanAllFolders: () -> Unit,
    onRemoveFolder: (String) -> Unit,
    themeId: SonoraThemeId,
    onSelectTheme: (SonoraThemeId) -> Unit,
    qualityPreference: QualityPreference,
    onSelectQuality: (AudioQuality) -> Unit,
    onToggleQualityFallback: (Boolean) -> Unit,
    equalizerState: EqualizerState,
    onToggleEqualizer: (Boolean) -> Unit,
    onSelectEqualizerPreset: (EqualizerPreset) -> Unit,
    onChangeEqualizerBand: (Int, Float) -> Unit,
    onChangeEqualizerPreamp: (Float) -> Unit,
    cacheConfig: PlaybackCacheConfig,
    cacheUsageBytes: Long,
    onToggleCache: (Boolean) -> Unit,
    onClearCache: () -> Unit,
) {
    var showEqSheet by remember { mutableStateOf(false) }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .nestedScroll(navScroll)
            .statusBarsPadding()
            .padding(horizontal = 20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item {
            Spacer(Modifier.height(12.dp))
            Text("设置", style = MaterialTheme.typography.headlineLarge)
        }
        item {
            ConvxSettingsHeader("音源")
            SettingsGroup {
                ConvxSettingsAction(
                    icon = Icons.Rounded.Extension,
                    title = if (pluginCount > 0) "插件中心（$pluginCount）" else "插件中心",
                    tag = "settings_plugin_center",
                    enabled = true,
                    action = onOpenPluginCenter,
                )
            }
        }
        item {
            ConvxSettingsHeader("本地音乐")
            SettingsGroup {
                ConvxSettingsAction(
                    icon = Icons.Rounded.Folder,
                    title = "添加音乐文件夹",
                    tag = "settings_add_folder",
                    enabled = true,
                    action = onAddFolder,
                )
                ConvxSettingsDivider()
                ConvxSettingsAction(
                    icon = Icons.Rounded.Refresh,
                    title = if (hasAudioPermission) "扫描本地曲库" else "授予存储读取权限",
                    tag = "settings_scan_media",
                    enabled = true,
                    action = {
                        if (hasAudioPermission) {
                            onScanMediaStore()
                            onRescanAllFolders()
                        } else {
                            onRequestAudioPermission()
                        }
                    },
                )
            }
        }
        if (managedFolders.isNotEmpty()) {
            item {
                SettingsGroup {
                    managedFolders.forEachIndexed { index, folder ->
                        val statusLabel = when (folder.health) {
                            FolderHealth.ACTIVE -> "${folder.trackCount} 首"
                            FolderHealth.PERMISSION_EXPIRED -> "权限已失效"
                            FolderHealth.SCAN_FAILED -> folder.lastError ?: "扫描失败"
                        }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 20.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(folder.displayPath, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(statusLabel, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            IconButton(onClick = { onRescanFolder(folder.treeUri) }) {
                                Icon(Icons.Rounded.Refresh, contentDescription = "重扫")
                            }
                            IconButton(onClick = { onRemoveFolder(folder.treeUri) }) {
                                Icon(Icons.Rounded.DeleteOutline, contentDescription = "移除")
                            }
                        }
                        if (index < managedFolders.lastIndex) ConvxSettingsDivider()
                    }
                }
            }
        }
        item {
            ConvxSettingsHeader("音频")
            SettingsGroup {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text("默认在线音质", style = MaterialTheme.typography.titleMedium)
                    @OptIn(ExperimentalLayoutApi::class)
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        val tiers = listOf(
                            AudioQuality.STANDARD_128,
                            AudioQuality.HIGH_320,
                            AudioQuality.LOSSLESS_FLAC,
                            AudioQuality.HI_RES_24BIT,
                            AudioQuality.HI_RES,
                            AudioQuality.MASTER,
                        )
                        val isDark = MaterialTheme.colorScheme.background.luminance() < 0.5f
                        tiers.forEach { quality ->
                            val selected = qualityPreference.preferredQuality == quality
                            val pillShape = RoundedCornerShape(10.dp)
                            val bg = when {
                                selected -> MaterialTheme.colorScheme.primary.copy(alpha = if (isDark) 0.20f else 0.14f)
                                isDark -> Color(0xFF141417)
                                else -> Color.Black.copy(alpha = 0.05f)
                            }
                            val borderColor = when {
                                selected -> MaterialTheme.colorScheme.primary.copy(alpha = if (isDark) 0.55f else 0.40f)
                                isDark -> Color.White.copy(alpha = 0.09f)
                                else -> Color.Black.copy(alpha = 0.08f)
                            }
                            val textColor = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                            Box(
                                modifier = Modifier
                                    .height(32.dp)
                                    .clip(pillShape)
                                    .background(bg)
                                    .border(0.7.dp, borderColor, pillShape)
                                    .clickable { onSelectQuality(quality) }
                                    .padding(horizontal = 13.dp)
                                    .testTag("settings_quality_${quality.rawValue}"),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = quality.shortBadge,
                                    fontSize = 12.5.sp,
                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                    color = textColor,
                                    maxLines = 1,
                                    softWrap = false,
                                )
                            }
                        }
                    }
                }
                ConvxSettingsDivider()
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("自动适配音质", style = MaterialTheme.typography.titleMedium)
                        Text(
                            "不可用时自动切换其他档位",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    ConvxSettingsSwitch(
                        checked = qualityPreference.allowAutomaticFallback,
                        onCheckedChange = onToggleQualityFallback,
                        modifier = Modifier.testTag("settings_quality_fallback"),
                    )
                }
                ConvxSettingsDivider()
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("均衡器", style = MaterialTheme.typography.titleMedium)
                        val presetName = EqualizerPreset.entries
                            .firstOrNull { it.id == equalizerState.presetId }?.displayName ?: "自定义"
                        Text(
                            if (equalizerState.enabled) presetName else "关闭",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    ConvxSettingsSwitch(
                        checked = equalizerState.enabled,
                        onCheckedChange = onToggleEqualizer,
                        modifier = Modifier.testTag("settings_eq_switch"),
                    )
                }
                if (equalizerState.enabled) {
                    ConvxSettingsDivider()
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 20.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            EqualizerPreset.entries.forEach { preset ->
                                FilterChip(
                                    selected = equalizerState.presetId == preset.id,
                                    onClick = { onSelectEqualizerPreset(preset) },
                                    label = { Text(preset.displayName) },
                                    modifier = Modifier.testTag("settings_eq_preset_${preset.id}"),
                                )
                            }
                        }
                        TextButton(onClick = { showEqSheet = true }) {
                            Text("自定义频段")
                        }
                    }
                }
            }
        }
        item {
            ConvxSettingsHeader("外观与缓存")
            SettingsGroup {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text("外观主题", style = MaterialTheme.typography.titleMedium)
                    val isDark = MaterialTheme.colorScheme.background.luminance() < 0.5f
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        SonoraThemeId.entries.forEach { option ->
                            val selected = themeId == option
                            val pillShape = RoundedCornerShape(10.dp)
                            val bg = when {
                                selected -> MaterialTheme.colorScheme.primary.copy(alpha = if (isDark) 0.20f else 0.14f)
                                isDark -> Color(0xFF141417)
                                else -> Color.Black.copy(alpha = 0.05f)
                            }
                            val borderColor = when {
                                selected -> MaterialTheme.colorScheme.primary.copy(alpha = if (isDark) 0.55f else 0.40f)
                                isDark -> Color.White.copy(alpha = 0.09f)
                                else -> Color.Black.copy(alpha = 0.08f)
                            }
                            val textColor = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .height(34.dp)
                                    .clip(pillShape)
                                    .background(bg)
                                    .border(0.7.dp, borderColor, pillShape)
                                    .clickable { onSelectTheme(option) },
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = option.displayName,
                                    fontSize = 12.5.sp,
                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                    color = textColor,
                                    maxLines = 1,
                                    softWrap = false,
                                )
                            }
                        }
                    }
                }
                ConvxSettingsDivider()
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("播放缓存", style = MaterialTheme.typography.titleMedium)
                        val usedMb = cacheUsageBytes / (1024.0 * 1024.0)
                        Text(
                            String.format(
                                java.util.Locale.US,
                                "%.1f MB / %d MB",
                                usedMb,
                                cacheConfig.maxSizeMb,
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    TextButton(
                        onClick = onClearCache,
                        modifier = Modifier.testTag("settings_clear_cache"),
                    ) { Text("清空") }
                    ConvxSettingsSwitch(
                        checked = cacheConfig.enabled,
                        onCheckedChange = onToggleCache,
                        modifier = Modifier.testTag("settings_cache_switch"),
                    )
                }
            }
        }
        item { Spacer(Modifier.height(140.dp)) }
    }

    if (showEqSheet) {
        EqualizerSheet(
            state = equalizerState,
            onToggleEnabled = onToggleEqualizer,
            onSelectPreset = onSelectEqualizerPreset,
            onChangeBand = onChangeEqualizerBand,
            onChangePreamp = onChangeEqualizerPreamp,
            onDismiss = { showEqSheet = false },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SearchScreen(
    navScroll: FloatingTabBarScrollConnection,
    library: LocalLibraryViewModel,
    historyTracks: List<Track>,
    currentTrackId: String?,
    resolvedCoverUrls: Map<String, String> = emptyMap(),
    onNeedCover: (Track) -> Unit = {},
    onPlay: (List<Track>, Int) -> Unit,
    onToggleFavorite: (Track) -> Unit,
) {
    val isDark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    var query by rememberSaveable { mutableStateOf("") }
    var selectedFilter by rememberSaveable { mutableStateOf("all") }
    var searching by remember { mutableStateOf(false) }
    var aggregated by remember { mutableStateOf(AggregatedSearchResult(emptyList(), emptyList())) }

    val quickTags = remember {
        listOf("华语", "流行", "欧美", "日语", "轻音乐", "ACG", "摇滚", "Lo-fi")
    }
    val recentQuickTracks = remember(historyTracks) {
        historyTracks
            .distinctBy {
                val t = it.title.trim().lowercase(java.util.Locale.US)
                val a = it.artist.trim().lowercase(java.util.Locale.US)
                if (t.isEmpty() && a.isEmpty()) it.id else "$t|$a"
            }
            .take(5)
    }

    LaunchedEffect(query) {
        val clean = query.trim()
        if (clean.isEmpty()) {
            searching = false
            aggregated = AggregatedSearchResult(emptyList(), emptyList())
            return@LaunchedEffect
        }
        delay(350L)
        searching = true
        try {
            aggregated = library.searchAggregated(clean)
        } finally {
            searching = false
        }
    }

    val displayedTracks = remember(aggregated, selectedFilter) {
        when (selectedFilter) {
            "local" -> aggregated.localTracks
            "all" -> aggregated.localTracks + aggregated.remotePages.flatMap { it.tracks }
            else -> aggregated.remotePages.firstOrNull { it.sourceName == selectedFilter }?.tracks
                ?: (aggregated.localTracks + aggregated.remotePages.flatMap { it.tracks })
        }
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .nestedScroll(navScroll)
            .statusBarsPadding()
            .padding(horizontal = 20.dp)
            .testTag("search_screen"),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Spacer(Modifier.height(12.dp))
            Text("搜索", style = MaterialTheme.typography.headlineLarge)
        }
        item {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("search_input"),
                shape = CircleShape,
                leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
                trailingIcon = {
                    if (query.isNotEmpty()) {
                        IconButton(onClick = { query = "" }) {
                            Icon(Icons.Rounded.Close, contentDescription = "清空")
                        }
                    }
                },
                placeholder = { Text("搜索歌曲、艺人、专辑") },
                colors = musicFieldColors(),
                singleLine = true,
            )
        }
        if (query.isBlank()) {
            item {
                Spacer(Modifier.height(4.dp))
                Text(
                    "热门发现",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                )
            }
            item {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    quickTags.forEach { tag ->
                        ConvxFilterPill(
                            label = tag,
                            selected = false,
                            isDark = isDark,
                            onClick = { query = tag },
                            modifier = Modifier.height(32.dp),
                        )
                    }
                }
            }
            if (recentQuickTracks.isNotEmpty()) {
                item {
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "最近常听",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                    )
                }
                items(recentQuickTracks.indices.toList(), key = { "sq:${recentQuickTracks[it].id}:$it" }) { index ->
                    val track = recentQuickTracks[index]
                    TrackListRow(
                        track = track,
                        current = track.id == currentTrackId,
                        resolvedCoverUrl = resolvedCoverUrls[track.id],
                        onNeedCover = onNeedCover,
                        onPlay = { onPlay(recentQuickTracks, index) },
                        onToggleFavorite = { onToggleFavorite(track) },
                    )
                }
            }
        } else {
            item {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    val totalCount = aggregated.localTracks.size + aggregated.remotePages.sumOf { it.tracks.size }
                    ConvxFilterPill(
                        label = "全部 ($totalCount)",
                        selected = selectedFilter == "all",
                        isDark = isDark,
                        onClick = { selectedFilter = "all" },
                    )
                    ConvxFilterPill(
                        label = "本地 (${aggregated.localTracks.size})",
                        selected = selectedFilter == "local",
                        isDark = isDark,
                        onClick = { selectedFilter = "local" },
                    )
                    aggregated.remotePages.forEach { page ->
                        ConvxFilterPill(
                            label = "${page.sourceName} (${page.tracks.size})",
                            selected = selectedFilter == page.sourceName,
                            isDark = isDark,
                            onClick = { selectedFilter = page.sourceName },
                        )
                    }
                }
            }
            if (searching) {
                item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
            }
            if (!searching && displayedTracks.isEmpty()) {
                item { EmptyCategoryPlaceholder(Icons.Rounded.Search, "未找到相关歌曲") }
            } else {
                items(displayedTracks.indices.toList(), key = { "sr:${displayedTracks[it].id}:$it" }) { index ->
                    val track = displayedTracks[index]
                    TrackListRow(
                        track = track,
                        current = track.id == currentTrackId,
                        resolvedCoverUrl = resolvedCoverUrls[track.id],
                        onNeedCover = onNeedCover,
                        onPlay = { onPlay(displayedTracks, index) },
                        onToggleFavorite = { onToggleFavorite(track) },
                    )
                }
            }
        }
        item { Spacer(Modifier.height(156.dp)) }
    }
}
