package app.lusound.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.AddLink
import androidx.compose.material.icons.rounded.CloudDownload
import androidx.compose.material.icons.rounded.Extension
import androidx.compose.material.icons.rounded.Headphones
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.lusound.core.model.RemotePlaylist
import app.lusound.core.model.RemotePlaylistDetail
import app.lusound.core.model.Track
import app.lusound.plugins.LxPlatformInfo
import app.lusound.plugins.LxPlaylistTags
import com.convx.music.ui.component.floatingtabbar.FloatingTabBarScrollConnection

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DiscoverHomeScreen(
    navScroll: FloatingTabBarScrollConnection,
    activePluginName: String?,
    selectedPlatform: String,
    selectedTagValue: String,
    playlists: List<RemotePlaylist>,
    loading: Boolean,
    hasMore: Boolean,
    selectedPlaylistDetail: RemotePlaylistDetail?,
    detailLoading: Boolean,
    syncBusy: Boolean,
    currentTrackId: String?,
    resolvedCoverUrls: Map<String, String> = emptyMap(),
    onNeedCover: (Track) -> Unit = {},
    onOpenPlugins: () -> Unit,
    onSelectPlatform: (String) -> Unit,
    onSelectTag: (String) -> Unit,
    onRefresh: () -> Unit,
    onLoadMore: () -> Unit,
    onOpenPlaylist: (RemotePlaylist) -> Unit,
    onClosePlaylist: () -> Unit,
    onImportPlaylist: (RemotePlaylistDetail, Boolean) -> Unit,
    onImportShareLink: (String, String?, Boolean) -> Unit,
    onPlayTrack: (List<Track>, Int) -> Unit,
    onToggleFavorite: (Track) -> Unit,
) {
    var showImportDialog by remember { mutableStateOf(false) }
    var shareInput by rememberSaveable { mutableStateOf("") }
    var sharePlatform by rememberSaveable { mutableStateOf<String?>(null) }
    var autoSync by rememberSaveable { mutableStateOf(true) }
    var attemptedInitialLoad by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        if (!attemptedInitialLoad && playlists.isEmpty() && !loading) {
            attemptedInitialLoad = true
            onRefresh()
        }
    }

    if (selectedPlaylistDetail != null) {
        RemotePlaylistDetailView(
            navScroll = navScroll,
            detail = selectedPlaylistDetail,
            loading = detailLoading,
            syncBusy = syncBusy,
            currentTrackId = currentTrackId,
            resolvedCoverUrls = resolvedCoverUrls,
            onNeedCover = onNeedCover,
            onBack = onClosePlaylist,
            onImportAndSync = { onImportPlaylist(selectedPlaylistDetail, true) },
            onPlayTrack = onPlayTrack,
            onToggleFavorite = onToggleFavorite,
        )
    } else {
        val tags = remember(selectedPlatform) { LxPlaylistTags.forPlatform(selectedPlatform) }

        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .nestedScroll(navScroll)
                .statusBarsPadding()
                .padding(horizontal = 20.dp)
                .testTag("discover_home_screen"),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                Spacer(Modifier.height(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        "主页",
                        style = MaterialTheme.typography.headlineLarge,
                        maxLines = 1,
                        softWrap = false,
                    )
                    Spacer(Modifier.weight(1f))
                    Surface(
                        shape = RoundedCornerShape(50),
                        color = if (activePluginName != null) {
                            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.68f)
                        } else {
                            MaterialTheme.colorScheme.surfaceContainerHigh
                        },
                        modifier = Modifier
                            .widthIn(max = 180.dp)
                            .clip(RoundedCornerShape(50))
                            .clickable(onClick = onOpenPlugins)
                            .testTag("active_source_capsule"),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            Icon(
                                Icons.Rounded.Extension,
                                contentDescription = null,
                                modifier = Modifier.size(15.dp),
                                tint = if (activePluginName != null) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                            )
                            Text(
                                text = activePluginName ?: "音源设置",
                                style = MaterialTheme.typography.labelMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    FilledTonalIconButton(
                        onClick = { showImportDialog = true },
                        modifier = Modifier
                            .size(36.dp)
                            .testTag("home_import_playlist"),
                    ) {
                        Icon(Icons.Rounded.AddLink, contentDescription = "导入歌单", modifier = Modifier.size(19.dp))
                    }
                }
            }

            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        LxPlatformInfo.searchablePlatformKeys.forEach { key ->
                            FilterChip(
                                selected = selectedPlatform == key,
                                onClick = { onSelectPlatform(key) },
                                label = { Text(LxPlatformInfo.displayName(key)) },
                                modifier = Modifier.testTag("discover_platform_$key"),
                            )
                        }
                    }

                    if (tags.isNotEmpty()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            tags.forEach { tag ->
                                FilterChip(
                                    selected = selectedTagValue == tag.value,
                                    onClick = { onSelectTag(tag.value) },
                                    label = { Text(tag.name) },
                                    modifier = Modifier.testTag("discover_tag_${tag.id}"),
                                )
                            }
                        }
                    }
                }
            }

            if (loading && playlists.isEmpty()) {
                item {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                }
            }

            if (!loading && playlists.isEmpty()) {
                item {
                    SettingsGroup {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(20.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text("暂无歌单", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                            Text(
                                "请检查网络或切换平台重试",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            TextButton(onClick = onRefresh) {
                                Icon(Icons.Rounded.Refresh, contentDescription = null)
                                Spacer(Modifier.padding(start = 4.dp))
                                Text("刷新")
                            }
                        }
                    }
                }
            } else {
                items(playlists.chunked(2), key = { row -> row.joinToString("|") { it.id } }) { pair ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        DiscoverPlaylistCard(
                            playlist = pair[0],
                            modifier = Modifier.weight(1f),
                            onClick = { onOpenPlaylist(pair[0]) },
                        )
                        if (pair.size > 1) {
                            DiscoverPlaylistCard(
                                playlist = pair[1],
                                modifier = Modifier.weight(1f),
                                onClick = { onOpenPlaylist(pair[1]) },
                            )
                        } else {
                            Spacer(Modifier.weight(1f))
                        }
                    }
                }

                if (loading) {
                    item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
                } else if (hasMore) {
                    item {
                        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                            TextButton(onClick = onLoadMore) {
                                Text("加载更多歌单")
                            }
                        }
                    }
                }
            }

            item { Spacer(Modifier.height(120.dp)) }
        }
    }

    if (showImportDialog) {
        MusicSheet(
            canDismiss = { !syncBusy },
            onDismissRequest = { showImportDialog = false },
            title = { Text("导入歌单") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = shareInput,
                        onValueChange = { shareInput = it },
                        label = { Text("歌单链接或 ID") },
                        colors = musicFieldColors(),
                        singleLine = false,
                        maxLines = 3,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("import_playlist_input"),
                    )
                    Text(
                        "指定平台（可选）",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        LxPlatformInfo.searchablePlatformKeys.forEach { key ->
                            FilterChip(
                                selected = sharePlatform == key,
                                onClick = { sharePlatform = if (sharePlatform == key) null else key },
                                label = { Text(LxPlatformInfo.displayName(key)) },
                            )
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text("自动同步", style = MaterialTheme.typography.titleSmall)
                            Text(
                                "保留来源以便后续更新",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        ConvxSettingsSwitch(
                            checked = autoSync,
                            onCheckedChange = { autoSync = it },
                            modifier = Modifier.testTag("import_playlist_autosync"),
                        )
                    }
                }
            },
            confirmButton = {
                val complete = LocalMusicSheetComplete.current
                TextButton(
                    enabled = shareInput.isNotBlank() && !syncBusy,
                    onClick = {
                        val trimmed = shareInput.trim()
                        if (trimmed.isNotEmpty()) {
                            onImportShareLink(trimmed, sharePlatform, autoSync)
                            complete {
                                showImportDialog = false
                                shareInput = ""
                            }
                        }
                    },
                ) { Text("识别并导入") }
            },
            dismissButton = {
                val complete = LocalMusicSheetComplete.current
                TextButton(onClick = { complete { showImportDialog = false } }) { Text("取消") }
            },
        )
    }
}

@Composable
private fun DiscoverPlaylistCard(
    playlist: RemotePlaylist,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(18.dp))
            .background(MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.78f))
            .clickable(onClick = onClick)
            .padding(10.dp)
            .testTag("discover_playlist_${playlist.remoteId}"),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(1f),
        ) {
            Artwork(playlist.coverUrl, Modifier.fillMaxSize())
            if (playlist.playCountText.isNotEmpty()) {
                Row(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(6.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(Color.Black.copy(alpha = 0.56f))
                        .padding(horizontal = 7.dp, vertical = 3.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    Icon(
                        Icons.Rounded.Headphones,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(12.dp),
                    )
                    Text(
                        playlist.playCountText,
                        style = MaterialTheme.typography.labelSmall,
                        color = Color.White,
                    )
                }
            }
        }
        Text(
            playlist.title,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.Medium,
        )
        if (playlist.creator.isNotBlank()) {
            Text(
                playlist.creator,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun RemotePlaylistDetailView(
    navScroll: FloatingTabBarScrollConnection,
    detail: RemotePlaylistDetail,
    loading: Boolean,
    syncBusy: Boolean,
    currentTrackId: String?,
    resolvedCoverUrls: Map<String, String>,
    onNeedCover: (Track) -> Unit,
    onBack: () -> Unit,
    onImportAndSync: () -> Unit,
    onPlayTrack: (List<Track>, Int) -> Unit,
    onToggleFavorite: (Track) -> Unit,
) {
    val playlist = detail.playlist
    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .nestedScroll(navScroll)
            .statusBarsPadding()
            .padding(horizontal = 20.dp)
            .testTag("remote_playlist_detail"),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack, modifier = Modifier.testTag("remote_playlist_back")) {
                    Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "返回歌单广场")
                }
                Text(
                    LxPlatformInfo.displayName(playlist.sourceKey),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
        }

        item {
            SettingsGroup {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Artwork(playlist.coverUrl, Modifier.size(84.dp))
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(
                                playlist.title.ifEmpty { "加载中..." },
                                style = MaterialTheme.typography.titleLarge,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                "${playlist.creator} · ${detail.tracks.size} 首",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    if (playlist.descriptionText.isNotBlank()) {
                        Text(
                            playlist.descriptionText,
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Button(
                        onClick = onImportAndSync,
                        enabled = !loading && !syncBusy && detail.tracks.isNotEmpty(),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Icon(Icons.Rounded.CloudDownload, contentDescription = null)
                        Spacer(Modifier.padding(start = 6.dp))
                        Text(if (syncBusy) "正在同步到我的歌单..." else "导入并同步到我的歌单")
                    }
                }
            }
        }

        if (loading) {
            item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
        }

        items(detail.tracks.indices.toList(), key = { "${detail.tracks[it].id}:$it" }) { index ->
            val track = detail.tracks[index]
            TrackListRow(
                track = track,
                current = track.id == currentTrackId,
                onPlay = { onPlayTrack(detail.tracks, index) },
                onToggleFavorite = { onToggleFavorite(track) },
                resolvedCoverUrl = resolvedCoverUrls[track.id],
                onNeedCover = onNeedCover,
            )
        }

        item { Spacer(Modifier.height(120.dp)) }
    }
}
