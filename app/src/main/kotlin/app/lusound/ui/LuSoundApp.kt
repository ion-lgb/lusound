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
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Album
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Extension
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
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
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
            var destination by rememberSaveable { mutableStateOf(RootDestination.LIBRARY) }
            var showSearch by rememberSaveable { mutableStateOf(false) }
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
                        )
                    }
                    sync()
                    val listener = object : Player.Listener {
                        override fun onEvents(player: Player, events: Player.Events) {
                            sync()
                        }

                        override fun onPlayerError(error: PlaybackException) {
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
                val target = queue[startIndex]
                val player = controller
                if (player == null) {
                    library.reportError("播放服务尚未连接，请稍后重试。")
                    return
                }
                library.prepareQueueForPlayback(queue)
                val items = queue.map { toMediaItem(it, qualityPreference) }
                player.setMediaItems(items, startIndex, 0L)
                player.prepare()
                player.play()
                library.recordPlay(target)
                if (target.isRemote) {
                    library.refreshCacheUsage()
                }
            }

            BackHandler(
                showFullPlayer ||
                    showSearch ||
                    showPluginCenter ||
                    selectedPlaylistId != null ||
                    selectedGroup != null ||
                    selectedCategoryKey != null ||
                    (destination == RootDestination.HOME && selectedRemotePlaylist != null),
            ) {
                when {
                    showFullPlayer -> showFullPlayer = false
                    showSearch -> showSearch = false
                    destination == RootDestination.HOME && selectedRemotePlaylist != null -> library.closeRemotePlaylist()
                    selectedPlaylistId != null -> selectedPlaylistId = null
                    selectedGroup != null -> selectedGroup = null
                    selectedCategoryKey != null -> selectedCategoryKey = null
                    showPluginCenter -> showPluginCenter = false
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
                    MusicAtmosphere(artwork = miniState.artwork)
                    AnimatedContent(
                        targetState = if (showSearch) "search" else destination.key,
                        modifier = Modifier.fillMaxSize(),
                        transitionSpec = {
                            (fadeIn(tween(200)) + slideInHorizontally(Motion.push()) { it / 8 }) togetherWith
                                (fadeOut(tween(160)) + slideOutHorizontally(Motion.push()) { -it / 8 })
                        },
                        label = "root_navigation",
                    ) { activeKey ->
                        pageState.SaveableStateProvider(activeKey) {
                            when (activeKey) {
                                "search" -> SearchScreen(
                                    navScroll = navScroll,
                                    library = library,
                                    currentTrackId = miniState.mediaId,
                                    onPlay = { list, index -> playQueue(list, index) },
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
                                    onOpenPlugins = {
                                        showSearch = false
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
                            showSearch = false
                            if (next != RootDestination.SETTINGS || destination == RootDestination.SETTINGS) {
                                showPluginCenter = false
                            }
                            destination = next
                            navScroll.expand()
                        },
                        onSearch = {
                            focus.clearFocus()
                            showSearch = true
                            navScroll.expand()
                        },
                        backdrop = backdrop,
                        scroll = navScroll,
                        accessory = if (miniState.mediaId != null) {
                            { _ ->
                                val resolvedQuality = miniState.mediaId?.let { resolvedStreams[it]?.quality }
                                CompactMiniPlayer(
                                    snapshot = miniState,
                                    resolvedQuality = resolvedQuality,
                                    spectrumBands = spectrumBands,
                                    onExpand = { showFullPlayer = true },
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
                            qualityPreference = qualityPreference,
                            resolvedStream = miniState.mediaId?.let { resolvedStreams[it] },
                            equalizerState = equalizerState,
                            spectrumBands = spectrumBands,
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
    resolvedQuality: AudioQuality?,
    spectrumBands: List<Float>,
    onExpand: () -> Unit,
    onTogglePlay: () -> Unit,
    onNext: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onExpand)
            .padding(horizontal = 12.dp, vertical = 6.dp)
            .testTag("mini_player"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Artwork(snapshot.artwork, Modifier.size(36.dp))
        Column(Modifier.weight(1f)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    snapshot.title.ifEmpty { "正在播放" },
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (resolvedQuality != null) {
                    RowBadge(resolvedQuality.shortBadge)
                }
            }
            if (snapshot.artist.isNotEmpty()) {
                Text(
                    snapshot.artist,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        if (snapshot.playing && spectrumBands.isNotEmpty()) {
            MiniSpectrumBarRow(spectrumBands, Modifier.height(18.dp))
        }
        IconButton(onClick = onTogglePlay, modifier = Modifier.size(36.dp)) {
            Icon(
                if (snapshot.playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                contentDescription = if (snapshot.playing) "暂停" else "播放",
            )
        }
        IconButton(onClick = onNext, modifier = Modifier.size(36.dp)) {
            Icon(Icons.Rounded.SkipNext, contentDescription = "下一首")
        }
    }
}

@Composable
private fun MiniSpectrumBarRow(bands: List<Float>, modifier: Modifier = Modifier) {
    val barColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.78f)
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.Bottom,
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        val sampleCount = 8
        val step = (bands.size / sampleCount).coerceAtLeast(1)
        for (i in 0 until sampleCount) {
            val idx = (i * step).coerceIn(0, bands.lastIndex)
            val level = bands[idx].coerceIn(0.12f, 1f)
            Box(
                Modifier
                    .width(2.dp)
                    .height((4f + level * 14f).dp)
                    .clip(RoundedCornerShape(1.dp))
                    .background(barColor),
            )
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
                            "授权目录 $folderCount 个 · 曲目 ${tracks.size} 首",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    } else if (selectedPlaylist != null) {
                        val syncText = if (selectedPlaylist.isRemoteSynced) {
                            " · ${LxPlatformInfo.displayName(selectedPlaylist.remoteSourceKey.orEmpty())} · 远端同步"
                        } else {
                            ""
                        }
                        Text(
                            "${selectedPlaylistTracks.size} 首歌曲$syncText",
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
                                Text("添加本地音乐文件夹", style = MaterialTheme.typography.titleMedium)
                                Text(
                                    "支持 FLAC / ALAC / WAV / MP3 与 CUE 分轨、旁置 .lrc 歌词",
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
                        items(grouped.keys.toList(), key = { "artist:$it" }) { artist ->
                            GroupRow(
                                title = artist,
                                subtitle = "${grouped[artist]?.size ?: 0} 首歌曲",
                                onClick = { onSelectGroup(artist) },
                            )
                        }
                    } else {
                        val filtered = tracks.filter { it.artist == selectedGroup }
                        items(filtered.indices.toList(), key = { filtered[it].id }) { index ->
                            TrackListRow(
                                track = filtered[index],
                                current = filtered[index].id == currentTrackId,
                                onPlay = { onPlay(filtered, index) },
                                onToggleFavorite = { onToggleFavorite(filtered[index]) },
                            )
                        }
                    }
                }

                LibraryCategory.ALBUMS -> {
                    if (selectedGroup == null) {
                        val grouped = tracks.groupBy { it.album }.toSortedMap(String.CASE_INSENSITIVE_ORDER)
                        items(grouped.keys.toList(), key = { "album:$it" }) { album ->
                            val sample = grouped[album]?.firstOrNull()
                            GroupRow(
                                title = album,
                                subtitle = "${sample?.effectiveAlbumArtist.orEmpty()} · ${grouped[album]?.size ?: 0} 首",
                                artwork = sample?.artworkPath ?: sample?.artworkUrl,
                                onClick = { onSelectGroup(album) },
                            )
                        }
                    } else {
                        val filtered = tracks
                            .filter { it.album == selectedGroup }
                            .sortedWith(compareBy({ it.discNumber ?: 0 }, { it.trackNumber ?: Int.MAX_VALUE }, { it.title }))
                        items(filtered.indices.toList(), key = { filtered[it].id }) { index ->
                            TrackListRow(
                                track = filtered[index],
                                current = filtered[index].id == currentTrackId,
                                onPlay = { onPlay(filtered, index) },
                                onToggleFavorite = { onToggleFavorite(filtered[index]) },
                            )
                        }
                    }
                }

                LibraryCategory.PLAYLISTS -> {
                    if (selectedPlaylist == null) {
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
                                        val syncTag = if (playlist.isRemoteSynced) {
                                            " · ${LxPlatformInfo.displayName(playlist.remoteSourceKey.orEmpty())} · 远端同步"
                                        } else {
                                            ""
                                        }
                                        Text(
                                            "${playlist.trackCount} 首歌曲$syncTag",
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
                    } else {
                        if (playlistSyncBusy) {
                            item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
                        }
                        items(selectedPlaylistTracks.indices.toList(), key = { "pl:${selectedPlaylistTracks[it].id}:$it" }) { index ->
                            TrackListRow(
                                track = selectedPlaylistTracks[index],
                                current = selectedPlaylistTracks[index].id == currentTrackId,
                                onPlay = { onPlay(selectedPlaylistTracks, index) },
                                onToggleFavorite = { onToggleFavorite(selectedPlaylistTracks[index]) },
                            )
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
                    items(list.indices.toList(), key = { "${activeCategory.key}:${list[it].id}:$it" }) { index ->
                        TrackListRow(
                            track = list[index],
                            current = list[index].id == currentTrackId,
                            onPlay = { onPlay(list, index) },
                            onToggleFavorite = { onToggleFavorite(list[index]) },
                        )
                    }
                }
            }
        }

        item { Spacer(Modifier.height(120.dp)) }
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
) {
    val artwork = track.artworkPath ?: track.artworkUrl
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(
                if (current) MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)
                else MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.72f),
            )
            .clickable(onClick = onPlay)
            .padding(horizontal = 14.dp, vertical = 10.dp)
            .testTag("track_${track.id}"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Artwork(artwork, Modifier.size(46.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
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
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (track.isRemote) {
                    RowBadge(LxPlatformInfo.displayName(track.sourceKey))
                } else if (track.sourceKind == TrackSourceKind.CUE) {
                    RowBadge("CUE")
                }
                val qualityBadge = track.primaryQualityBadge
                if (qualityBadge.isNotEmpty()) {
                    RowBadge(qualityBadge)
                }
            }
            val detail = track.formatInfo.detailedLabel
            val metaParts = buildList {
                add(track.artist)
                if (track.album.isNotEmpty()) add(track.album)
                if (detail.isNotEmpty()) add(detail)
                if (track.durationSec > 0.0) add(track.displayDuration)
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
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.12f))
            .padding(horizontal = 6.dp, vertical = 2.dp),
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
    var expandEqBands by rememberSaveable { mutableStateOf(false) }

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
            ConvxSettingsHeader("音源与插件")
            SettingsGroup {
                ConvxSettingsAction(
                    icon = Icons.Rounded.Extension,
                    title = "插件中心（已安装 $pluginCount 个）",
                    tag = "settings_plugin_center",
                    enabled = true,
                    action = onOpenPluginCenter,
                )
            }
        }
        item {
            ConvxSettingsHeader("本地资料库与监控文件夹")
            SettingsGroup {
                ConvxSettingsAction(
                    icon = Icons.Rounded.Folder,
                    title = "添加监控文件夹（支持 CUE / .lrc）",
                    tag = "settings_add_folder",
                    enabled = true,
                    action = onAddFolder,
                )
                ConvxSettingsDivider()
                ConvxSettingsAction(
                    icon = Icons.Rounded.Refresh,
                    title = if (hasAudioPermission) "立即扫描系统媒体库与全部目录" else "授权系统音频读取权限",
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
            ConvxSettingsHeader("默认音质与 10 段参数均衡器")
            SettingsGroup {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text("默认在线音质", style = MaterialTheme.typography.titleMedium)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        val tiers = listOf(
                            AudioQuality.STANDARD_128,
                            AudioQuality.HIGH_320,
                            AudioQuality.LOSSLESS_FLAC,
                            AudioQuality.HI_RES_24BIT,
                            AudioQuality.HI_RES,
                        )
                        tiers.forEach { quality ->
                            FilterChip(
                                selected = qualityPreference.preferredQuality == quality,
                                onClick = { onSelectQuality(quality) },
                                label = { Text(quality.shortBadge) },
                                modifier = Modifier.testTag("settings_quality_${quality.rawValue}"),
                            )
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
                        Text("自动音质降级", style = MaterialTheme.typography.titleMedium)
                        Text(
                            "目标音质不可用时按顺序尝试次高音质",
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
                        Text("10 段 IIR 参数均衡器", style = MaterialTheme.typography.titleMedium)
                        val presetName = EqualizerPreset.entries
                            .firstOrNull { it.id == equalizerState.presetId }?.displayName ?: "自定义"
                        Text(
                            if (equalizerState.enabled) "已启用 · $presetName" else "直通模式（Media3 管线内处理）",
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
                        verticalArrangement = Arrangement.spacedBy(6.dp),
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
                        TextButton(onClick = { expandEqBands = !expandEqBands }) {
                            Text(if (expandEqBands) "收起 10 频段滑块" else "微调 10 频段与前级（±12 dB）")
                        }
                        if (expandEqBands) {
                            Text(
                                "前级增益 ${String.format(java.util.Locale.US, "%+.1f", equalizerState.preampDb)} dB",
                                style = MaterialTheme.typography.bodySmall,
                            )
                            Slider(
                                value = equalizerState.preampDb,
                                onValueChange = onChangeEqualizerPreamp,
                                valueRange = -12f..12f,
                            )
                            val labels = listOf("32", "64", "125", "250", "500", "1K", "2K", "4K", "8K", "16K")
                            labels.forEachIndexed { idx, freqLabel ->
                                val g = equalizerState.bandGainsDb.getOrElse(idx) { 0f }
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        "$freqLabel Hz",
                                        style = MaterialTheme.typography.labelSmall,
                                        modifier = Modifier.width(54.dp),
                                    )
                                    Slider(
                                        value = g,
                                        onValueChange = { onChangeEqualizerBand(idx, it) },
                                        valueRange = -12f..12f,
                                        modifier = Modifier.weight(1f),
                                    )
                                    Text(
                                        String.format(java.util.Locale.US, "%+.1f", g),
                                        style = MaterialTheme.typography.labelSmall,
                                        modifier = Modifier.width(42.dp),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
        item {
            ConvxSettingsHeader("外观与播放缓存")
            SettingsGroup {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("外观模式", style = MaterialTheme.typography.titleMedium)
                        Text(themeId.displayName, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    TextButton(
                        onClick = {
                            val entries = SonoraThemeId.entries
                            onSelectTheme(entries[(entries.indexOf(themeId) + 1) % entries.size])
                        },
                    ) { Text("切换") }
                }
                ConvxSettingsDivider()
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("轻量 LRU 播放缓存", style = MaterialTheme.typography.titleMedium)
                        val usedMb = cacheUsageBytes / (1024.0 * 1024.0)
                        Text(
                            String.format(
                                java.util.Locale.US,
                                "已用 %.1f MB / 上限 %d MB · 不提供离线下载",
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
        item { Spacer(Modifier.height(120.dp)) }
    }
}

@Composable
private fun SearchScreen(
    navScroll: FloatingTabBarScrollConnection,
    library: LocalLibraryViewModel,
    currentTrackId: String?,
    onPlay: (List<Track>, Int) -> Unit,
    onToggleFavorite: (Track) -> Unit,
) {
    var query by rememberSaveable { mutableStateOf("") }
    var selectedFilter by rememberSaveable { mutableStateOf("all") }
    var searching by remember { mutableStateOf(false) }
    var aggregated by remember { mutableStateOf(AggregatedSearchResult(emptyList(), emptyList())) }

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
                    .clip(RoundedCornerShape(16.dp))
                    .testTag("search_input"),
                leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
                label = { Text("聚合搜索本地 FTS4（简繁）与在线平台 / 插件目录") },
                colors = musicFieldColors(),
                singleLine = true,
            )
        }
        if (query.isNotBlank()) {
            item {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    val totalCount = aggregated.localTracks.size + aggregated.remotePages.sumOf { it.tracks.size }
                    FilterChip(
                        selected = selectedFilter == "all",
                        onClick = { selectedFilter = "all" },
                        label = { Text("全部 ($totalCount)") },
                    )
                    FilterChip(
                        selected = selectedFilter == "local",
                        onClick = { selectedFilter = "local" },
                        label = { Text("本地 (${aggregated.localTracks.size})") },
                    )
                    aggregated.remotePages.forEach { page ->
                        FilterChip(
                            selected = selectedFilter == page.sourceName,
                            onClick = { selectedFilter = page.sourceName },
                            label = { Text("${page.sourceName} (${page.tracks.size})") },
                        )
                    }
                }
            }
        }
        if (searching) {
            item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
        }
        items(displayedTracks.indices.toList(), key = { "sr:${displayedTracks[it].id}:$it" }) { index ->
            TrackListRow(
                track = displayedTracks[index],
                current = displayedTracks[index].id == currentTrackId,
                onPlay = { onPlay(displayedTracks, index) },
                onToggleFavorite = { onToggleFavorite(displayedTracks[index]) },
            )
        }
        item { Spacer(Modifier.height(120.dp)) }
    }
}
