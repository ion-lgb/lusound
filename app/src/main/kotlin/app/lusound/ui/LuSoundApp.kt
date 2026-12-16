package app.lusound.ui

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import app.lusound.core.model.PlaybackCacheConfig
import app.lusound.core.model.Playlist
import app.lusound.core.model.SonoraThemeId
import app.lusound.core.model.Track
import app.lusound.core.model.TrackSourceKind
import app.lusound.library.FolderHealth
import app.lusound.library.LocalLibraryViewModel
import app.lusound.library.ManagedFolder
import app.lusound.library.SafScanProgress
import app.lusound.playback.toMediaItem
import com.convx.music.ui.component.backdrop.Backdrop
import com.convx.music.ui.component.backdrop.backdrops.layerBackdrop
import com.convx.music.ui.component.backdrop.backdrops.rememberLayerBackdrop
import com.convx.music.ui.component.floatingtabbar.FloatingTabBarScrollConnection
import com.convx.music.ui.component.floatingtabbar.rememberFloatingTabBarScrollConnection
import com.convx.music.ui.utils.Motion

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
            var selectedCategoryKey by rememberSaveable { mutableStateOf<String?>(null) }
            var selectedGroup by rememberSaveable { mutableStateOf<String?>(null) }
            var createPlaylistDialog by remember { mutableStateOf(false) }
            var newPlaylistName by remember { mutableStateOf("") }

            val tracks by library.visibleTracks.collectAsStateWithLifecycle()
            val playlists by library.playlists.collectAsStateWithLifecycle()
            val managedFolders by library.managedFolders.collectAsStateWithLifecycle()
            val history by library.playHistory.collectAsStateWithLifecycle()
            val plugins by library.plugins.collectAsStateWithLifecycle()
            val updateAlerts by library.updateAlerts.collectAsStateWithLifecycle()
            val pluginBusy by library.pluginBusy.collectAsStateWithLifecycle()
            val pendingWebUpdateUrl by library.pendingWebUpdateUrl.collectAsStateWithLifecycle()
            val cacheConfig by library.cacheConfig.collectAsStateWithLifecycle()
            val scanning by library.scanning.collectAsStateWithLifecycle()
            val scanProgress by library.scanProgress.collectAsStateWithLifecycle()
            val error by library.error.collectAsStateWithLifecycle()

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
                val player = controller
                if (player == null) {
                    library.reportError("播放服务尚未连接，请稍后重试。")
                    return
                }
                if (startIndex !in queue.indices) return
                player.setMediaItems(queue.map(::toMediaItem), startIndex, 0L)
                player.prepare()
                player.play()
                library.recordPlay(queue[startIndex])
            }

            BackHandler(showSearch || showPluginCenter || selectedGroup != null || selectedCategoryKey != null) {
                when {
                    showSearch -> showSearch = false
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
                                    backdrop = backdrop,
                                    activePluginName = plugins.firstOrNull { it.isEnabled && it.isPrimaryStreamSource }
                                        ?.metadata?.name ?: plugins.firstOrNull { it.isEnabled }?.metadata?.name,
                                    onOpenPlugins = {
                                        showSearch = false
                                        showPluginCenter = true
                                        destination = RootDestination.SETTINGS
                                    },
                                )

                                RootDestination.LIBRARY.key -> LibraryScreen(
                                    navScroll = navScroll,
                                    tracks = tracks,
                                    playlists = playlists,
                                    historyTracks = history.mapNotNull { it.track },
                                    folderCount = managedFolders.size,
                                    scanning = scanning,
                                    scanProgress = scanProgress,
                                    selectedCategoryKey = selectedCategoryKey,
                                    selectedGroup = selectedGroup,
                                    currentTrackId = miniState.mediaId,
                                    onSelectCategory = { selectedCategoryKey = it?.key; selectedGroup = null },
                                    onSelectGroup = { selectedGroup = it },
                                    onPlay = { list, index -> playQueue(list, index) },
                                    onToggleFavorite = library::toggleFavorite,
                                    onPickFolder = { onPickFolder(null) },
                                    onCreatePlaylist = { createPlaylistDialog = true },
                                    onDeletePlaylist = library::deletePlaylist,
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
                                        cacheConfig = cacheConfig,
                                        onToggleCache = library::setCacheEnabled,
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
                                CompactMiniPlayer(
                                    snapshot = miniState,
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
    onTogglePlay: () -> Unit,
    onNext: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 6.dp)
            .testTag("mini_player"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Artwork(snapshot.artwork, Modifier.size(36.dp))
        Column(Modifier.weight(1f)) {
            Text(
                snapshot.title.ifEmpty { "正在播放" },
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
            )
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
private fun DiscoverHomeScreen(
    navScroll: FloatingTabBarScrollConnection,
    backdrop: Backdrop,
    activePluginName: String?,
    onOpenPlugins: () -> Unit,
) {
    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .nestedScroll(navScroll)
            .statusBarsPadding()
            .padding(horizontal = 20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        item {
            Spacer(Modifier.height(12.dp))
            Text("主页", style = MaterialTheme.typography.headlineLarge)
        }
        item {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .glass(backdrop)
                    .clickable(onClick = onOpenPlugins)
                    .padding(horizontal = 16.dp, vertical = 14.dp)
                    .testTag("active_source_capsule"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Icon(Icons.Rounded.Extension, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                Column(Modifier.weight(1f)) {
                    Text(
                        text = activePluginName ?: "未启用在线音源插件",
                        style = MaterialTheme.typography.titleMedium,
                    )
                    Text(
                        text = "点击前往插件中心管理 LX v2 与目录脚本",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
        item {
            SettingsGroup {
                Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("歌单广场", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Text(
                        "Phase 3 将接入 5 大公开平台歌单广场与分享链接导入同步。",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
        item { Spacer(Modifier.height(120.dp)) }
    }
}

@Composable
private fun LibraryScreen(
    navScroll: FloatingTabBarScrollConnection,
    tracks: List<Track>,
    playlists: List<Playlist>,
    historyTracks: List<Track>,
    folderCount: Int,
    scanning: Boolean,
    scanProgress: SafScanProgress?,
    selectedCategoryKey: String?,
    selectedGroup: String?,
    currentTrackId: String?,
    onSelectCategory: (LibraryCategory?) -> Unit,
    onSelectGroup: (String?) -> Unit,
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
                            if (selectedGroup != null) onSelectGroup(null) else onSelectCategory(null)
                        },
                    ) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "返回")
                    }
                }
                Column(Modifier.weight(1f)) {
                    Text(
                        text = selectedGroup ?: activeCategory?.label ?: "资料库",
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
                    }
                }
                if (activeCategory == LibraryCategory.PLAYLISTS) {
                    IconButton(onClick = onCreatePlaylist) {
                        Icon(Icons.Rounded.Add, contentDescription = "新建歌单")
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
                val favCount = tracks.count { it.isFavorite }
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
                            LocalTrackRow(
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
                            LocalTrackRow(
                                track = filtered[index],
                                current = filtered[index].id == currentTrackId,
                                onPlay = { onPlay(filtered, index) },
                                onToggleFavorite = { onToggleFavorite(filtered[index]) },
                            )
                        }
                    }
                }

                LibraryCategory.PLAYLISTS -> {
                    items(playlists, key = { it.id }) { playlist ->
                        SettingsGroup {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 20.dp, vertical = 14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text(playlist.name, style = MaterialTheme.typography.titleMedium)
                                    Text(
                                        "${playlist.trackCount} 首歌曲" + if (playlist.isRemoteSynced) " · 远端同步" else "",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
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
                        LibraryCategory.FAVORITES -> tracks.filter { it.isFavorite }
                        LibraryCategory.HISTORY -> historyTracks
                    }
                    items(list.indices.toList(), key = { "${activeCategory.key}:${list[it].id}:$it" }) { index ->
                        LocalTrackRow(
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
private fun LocalTrackRow(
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
        Column(Modifier.weight(1f)) {
            Text(
                track.title,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium,
            )
            val cueTag = if (track.sourceKind == TrackSourceKind.CUE) "CUE · " else ""
            val detail = track.formatInfo.detailedLabel.ifEmpty { track.primaryQualityBadge }
            Text(
                "$cueTag${track.artist} · ${track.album} · $detail · ${track.displayDuration}",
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
    cacheConfig: PlaybackCacheConfig,
    onToggleCache: (Boolean) -> Unit,
) {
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
                        Text(
                            "默认上限 ${cacheConfig.maxSizeMb} MB · 不提供离线下载",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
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
    var results by remember { mutableStateOf<List<Track>>(emptyList()) }

    LaunchedEffect(query) {
        results = if (query.isBlank()) emptyList() else library.searchLocal(query)
    }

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
            Text("搜索", style = MaterialTheme.typography.headlineLarge)
        }
        item {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp)),
                leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
                label = { Text("搜索本地歌曲 / 艺人 / 专辑（支持简繁）") },
                colors = musicFieldColors(),
                singleLine = true,
            )
        }
        items(results.indices.toList(), key = { results[it].id }) { index ->
            LocalTrackRow(
                track = results[index],
                current = results[index].id == currentTrackId,
                onPlay = { onPlay(results, index) },
                onToggleFavorite = { onToggleFavorite(results[index]) },
            )
        }
        item { Spacer(Modifier.height(120.dp)) }
    }
}
