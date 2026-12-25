package app.lusound.ui

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsTopHeight
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.AddLink
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.CloudDownload
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.Extension
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Headphones
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.util.lerp as lerpFloat
import app.lusound.core.model.Playlist
import app.lusound.core.model.PlaylistTagOption
import app.lusound.core.model.RemotePlaylist
import app.lusound.core.model.RemotePlaylistDetail
import app.lusound.core.model.SonoraThemeId
import app.lusound.core.model.Track
import app.lusound.plugins.ImageUrlNormalizer
import app.lusound.plugins.LxPlatformInfo
import app.lusound.plugins.LxPlaylistTags
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.crossfade
import com.convx.music.ui.component.floatingtabbar.FloatingTabBarScrollConnection
import com.convx.music.ui.component.shapes.ContinuousRoundedRectangle
import java.util.Locale
import kotlin.math.absoluteValue
import kotlinx.coroutines.launch

enum class ListenAgainSource {
    HISTORY,
    FAVORITES,
    LOCAL,
    PLAYLISTS,
}

data class HomeFeedSections(
    val heroPlaylists: List<RemotePlaylist>,
    val gridPlaylists: List<RemotePlaylist>,
    val listenAgainSource: ListenAgainSource,
    val listenAgainTracks: List<Track>,
    val listenAgainPlaylists: List<RemotePlaylist>,
)

private fun Track.listenAgainKey(): String {
    val normTitle = title.trim().lowercase(Locale.US)
    val normArtist = artist.trim().lowercase(Locale.US)
    return if (normTitle.isEmpty() && normArtist.isEmpty()) id else "$normTitle|$normArtist"
}

object HomeFeedLayout {
    fun buildSections(
        playlists: List<RemotePlaylist>,
        historyTracks: List<Track>,
        favoriteTracks: List<Track>,
        localTracks: List<Track>,
        heroLimit: Int = 8,
        listenAgainLimit: Int = 15,
    ): HomeFeedSections {
        val safeHeroLimit = heroLimit.coerceAtLeast(0)
        val safeListenLimit = listenAgainLimit.coerceAtLeast(0)

        val hero = playlists.take(safeHeroLimit)
        val remaining = playlists.drop(hero.size)

        val dedupHistory = historyTracks.distinctBy { it.listenAgainKey() }.take(safeListenLimit)
        val dedupFavorites = favoriteTracks.distinctBy { it.listenAgainKey() }.take(safeListenLimit)
        val recentLocal = localTracks
            .sortedByDescending { it.dateAddedMs }
            .distinctBy { it.listenAgainKey() }
            .take(safeListenLimit)

        return when {
            dedupHistory.isNotEmpty() -> HomeFeedSections(
                heroPlaylists = hero,
                gridPlaylists = remaining,
                listenAgainSource = ListenAgainSource.HISTORY,
                listenAgainTracks = dedupHistory,
                listenAgainPlaylists = emptyList(),
            )
            dedupFavorites.isNotEmpty() -> HomeFeedSections(
                heroPlaylists = hero,
                gridPlaylists = remaining,
                listenAgainSource = ListenAgainSource.FAVORITES,
                listenAgainTracks = dedupFavorites,
                listenAgainPlaylists = emptyList(),
            )
            recentLocal.isNotEmpty() -> HomeFeedSections(
                heroPlaylists = hero,
                gridPlaylists = remaining,
                listenAgainSource = ListenAgainSource.LOCAL,
                listenAgainTracks = recentLocal,
                listenAgainPlaylists = emptyList(),
            )
            else -> HomeFeedSections(
                heroPlaylists = hero,
                gridPlaylists = remaining.drop(8),
                listenAgainSource = ListenAgainSource.PLAYLISTS,
                listenAgainTracks = emptyList(),
                listenAgainPlaylists = remaining.take(8),
            )
        }
    }
}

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
    themeId: SonoraThemeId = SonoraThemeId.DARK,
    onSelectTheme: (SonoraThemeId) -> Unit = {},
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
    historyTracks: List<Track> = emptyList(),
    favoriteTracks: List<Track> = emptyList(),
    localTracks: List<Track> = emptyList(),
    savedPlaylists: List<Playlist> = emptyList(),
    onOpenExplore: () -> Unit = {},
    onOpenHistory: () -> Unit = {},
    onOpenFavorites: () -> Unit = {},
    onOpenLibrarySongs: () -> Unit = {},
    onOpenSavedPlaylist: (Playlist) -> Unit = {},
) {
    var showImportDialog by remember { mutableStateOf(false) }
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
        val colors = MaterialTheme.colorScheme
        val isDark = colors.background.luminance() < 0.5f
        val tags = remember(selectedPlatform) { LxPlaylistTags.forPlatform(selectedPlatform) }
        val sections = remember(playlists, historyTracks, favoriteTracks, localTracks) {
            HomeFeedLayout.buildSections(
                playlists = playlists,
                historyTracks = historyTracks,
                favoriteTracks = favoriteTracks,
                localTracks = localTracks,
            )
        }
        val showListenAgain = sections.listenAgainTracks.isNotEmpty() || sections.listenAgainPlaylists.isNotEmpty()
        val showSavedPlaylists = savedPlaylists.isNotEmpty()
        val listState = rememberLazyListState()
        val scope = rememberCoroutineScope()
        val moreHeaderIndex = 3 + (if (showListenAgain) 1 else 0) + (if (showSavedPlaylists) 1 else 0)

        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(if (isDark) Color(0xFF000000) else colors.background)
                .testTag("discover_home_screen"),
        ) {
            LazyColumn(
                state = listState,
                contentPadding = PaddingValues(
                    top = WindowInsets.statusBars.asPaddingValues().calculateTopPadding(),
                ),
                modifier = Modifier
                    .fillMaxSize()
                    .nestedScroll(navScroll),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                // Item 0: Minimal Top Bar (Wordmark + Single Circular Avatar Menu)
                item(key = "home_header") {
                    EditorialHomeTopBar(
                        activePluginName = activePluginName,
                        selectedPlatform = selectedPlatform,
                        themeId = themeId,
                        isDark = isDark,
                        onOpenPlugins = onOpenPlugins,
                        onImportClick = { showImportDialog = true },
                        onSelectPlatform = onSelectPlatform,
                        onSelectTheme = onSelectTheme,
                    )
                }

                // Item 1: Single Monochrome Dark Filter Pill Row
                item(key = "home_filters") {
                    HomeFilterPillRow(
                        selectedTagValue = selectedTagValue,
                        tags = tags,
                        isDark = isDark,
                        onSelectTag = onSelectTag,
                    )
                }

                // Item 2: Hero Showcase Carousel ("精选推荐 ›")
                item(key = "home_hero") {
                    Column(verticalArrangement = Arrangement.spacedBy(11.dp)) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp)
                                .padding(top = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Row(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(6.dp))
                                    .clickable {
                                        if (sections.gridPlaylists.isNotEmpty()) {
                                            scope.launch { listState.animateScrollToItem(moreHeaderIndex) }
                                        } else {
                                            onOpenExplore()
                                        }
                                    },
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(1.dp),
                            ) {
                                Text(
                                    text = "精选推荐",
                                    fontSize = 18.5.sp,
                                    lineHeight = 23.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = if (isDark) Color.White else colors.onBackground,
                                )
                                Icon(
                                    Icons.Rounded.ChevronRight,
                                    contentDescription = null,
                                    modifier = Modifier.size(19.dp),
                                    tint = if (isDark) Color.White.copy(alpha = 0.85f) else colors.onBackground.copy(alpha = 0.72f),
                                )
                            }
                        }

                        when {
                            loading && sections.heroPlaylists.isEmpty() -> HeroCarouselSkeleton(isDark = isDark)
                            sections.heroPlaylists.isEmpty() -> HeroEmptyCard(onRefresh = onRefresh)
                            else -> HeroPlaylistCarousel(
                                playlists = sections.heroPlaylists,
                                selectedPlatform = selectedPlatform,
                                selectedTagValue = selectedTagValue,
                                isDark = isDark,
                                onOpenPlaylist = onOpenPlaylist,
                            )
                        }
                    }
                }

                // Item 3: "再次聆听 ›" Horizontal 3-Across Square Shelf
                if (showListenAgain) {
                    item(key = "home_listen_again") {
                        val sectionTitle = when (sections.listenAgainSource) {
                            ListenAgainSource.HISTORY -> "再次聆听"
                            ListenAgainSource.FAVORITES -> "我喜欢的音乐"
                            ListenAgainSource.LOCAL -> "本地曲库"
                            ListenAgainSource.PLAYLISTS -> "热门精选"
                        }
                        val firstCover = when (sections.listenAgainSource) {
                            ListenAgainSource.PLAYLISTS -> sections.listenAgainPlaylists.firstOrNull()?.coverUrl
                            else -> sections.listenAgainTracks.firstOrNull()?.let { track ->
                                track.artworkPath
                                    ?: ImageUrlNormalizer.normalizeImageUrl(track.artworkUrl)
                                    ?: resolvedCoverUrls[track.id]
                            }
                        }
                        val onHeaderClick: () -> Unit = when (sections.listenAgainSource) {
                            ListenAgainSource.HISTORY -> onOpenHistory
                            ListenAgainSource.FAVORITES -> onOpenFavorites
                            ListenAgainSource.LOCAL -> onOpenLibrarySongs
                            ListenAgainSource.PLAYLISTS -> onOpenExplore
                        }

                        ListenAgainSection(
                            eyebrow = "LUSOUND",
                            title = sectionTitle,
                            avatarCoverUrl = firstCover,
                            tracks = sections.listenAgainTracks,
                            playlists = sections.listenAgainPlaylists,
                            currentTrackId = currentTrackId,
                            resolvedCoverUrls = resolvedCoverUrls,
                            isDark = isDark,
                            onNeedCover = onNeedCover,
                            onHeaderClick = onHeaderClick,
                            onPlayAll = {
                                if (sections.listenAgainTracks.isNotEmpty()) {
                                    onPlayTrack(sections.listenAgainTracks, 0)
                                }
                            },
                            onPlayTrack = onPlayTrack,
                            onOpenPlaylist = onOpenPlaylist,
                        )
                    }
                }

                // Item 4: "我的歌单 ›" Horizontal Shelf
                if (showSavedPlaylists) {
                    item(key = "home_saved_playlists") {
                        SavedPlaylistsSection(
                            playlists = savedPlaylists,
                            isDark = isDark,
                            onOpenPlaylist = onOpenSavedPlaylist,
                        )
                    }
                }

                // Item 5+: "更多歌单" Borderless 2-Column Grid
                if (sections.gridPlaylists.isNotEmpty()) {
                    item(key = "home_more_header") {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp)
                                .padding(top = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "更多歌单",
                                fontSize = 18.sp,
                                lineHeight = 23.sp,
                                fontWeight = FontWeight.Bold,
                                color = if (isDark) Color.White else colors.onBackground,
                            )
                        }
                    }

                    items(
                        items = sections.gridPlaylists.chunked(2),
                        key = { row -> "grid:" + row.joinToString("|") { it.id } },
                    ) { pair ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            BorderlessPlaylistGridCard(
                                playlist = pair[0],
                                modifier = Modifier.weight(1f),
                                onClick = { onOpenPlaylist(pair[0]) },
                            )
                            if (pair.size > 1) {
                                BorderlessPlaylistGridCard(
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
                        item(key = "home_loading_more") {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 8.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                            }
                        }
                    } else if (hasMore) {
                        item(key = "home_load_more") {
                            Box(
                                modifier = Modifier.fillMaxWidth(),
                                contentAlignment = Alignment.Center,
                            ) {
                                TextButton(onClick = onLoadMore) {
                                    Text(
                                        "加载更多歌单",
                                        fontSize = 13.sp,
                                        color = if (isDark) Color(0xFFD0D0D6) else colors.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                    }
                }

                item(key = "home_bottom_spacer") {
                    Spacer(Modifier.height(156.dp))
                }
            }

            // Subtle top status-bar scrim for scrolled content
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .windowInsetsTopHeight(WindowInsets.statusBars)
                    .align(Alignment.TopCenter)
                    .background(
                        Brush.verticalGradient(
                            listOf(
                                (if (isDark) Color(0xFF000000) else colors.background).copy(alpha = 0.88f),
                                (if (isDark) Color(0xFF000000) else colors.background).copy(alpha = 0.45f),
                                Color.Transparent,
                            ),
                        ),
                    ),
            )
        }
    }

    if (showImportDialog) {
        ImportSharePlaylistDialog(
            syncBusy = syncBusy,
            onDismiss = { showImportDialog = false },
            onImportShareLink = onImportShareLink,
        )
    }
}

@Composable
fun ExplorePlaylistsScreen(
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
        val colors = MaterialTheme.colorScheme
        val isDark = colors.background.luminance() < 0.5f
        val tags = remember(selectedPlatform) { LxPlaylistTags.forPlatform(selectedPlatform) }
        val buttonBg = if (isDark) Color(0xFF1E1E22) else Color(0xFFE5E5EA)
        val buttonRim = if (isDark) Color.White.copy(alpha = 0.22f) else Color.Black.copy(alpha = 0.12f)

        Box(
            modifier = Modifier
                .fillMaxSize()
                .testTag("explore_playlists_screen"),
        ) {
            LazyColumn(
                contentPadding = PaddingValues(
                    top = WindowInsets.statusBars.asPaddingValues().calculateTopPadding(),
                    start = 16.dp,
                    end = 16.dp,
                ),
                modifier = Modifier
                    .fillMaxSize()
                    .nestedScroll(navScroll),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                item {
                    Spacer(Modifier.height(6.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text(
                            "发现",
                            style = MaterialTheme.typography.headlineLarge,
                            maxLines = 1,
                            softWrap = false,
                        )
                        Spacer(Modifier.weight(1f))
                        Box(
                            modifier = Modifier
                                .size(34.dp)
                                .clip(CircleShape)
                                .background(buttonBg)
                                .border(0.8.dp, buttonRim, CircleShape)
                                .clickable(onClick = onOpenPlugins),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                if (activePluginName != null) Icons.Rounded.GraphicEq else Icons.Rounded.Extension,
                                contentDescription = "音源中心",
                                modifier = Modifier.size(18.dp),
                                tint = if (isDark) Color.White else colors.onSurface,
                            )
                        }
                        Box(
                            modifier = Modifier
                                .size(34.dp)
                                .clip(CircleShape)
                                .background(buttonBg)
                                .border(0.8.dp, buttonRim, CircleShape)
                                .clickable { showImportDialog = true },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                Icons.Rounded.AddLink,
                                contentDescription = "导入歌单",
                                modifier = Modifier.size(18.dp),
                                tint = if (isDark) Color.White else colors.onSurface,
                            )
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
                                ConvxFilterPill(
                                    label = LxPlatformInfo.displayName(key),
                                    selected = selectedPlatform == key,
                                    isDark = isDark,
                                    onClick = { onSelectPlatform(key) },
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
                                    ConvxFilterPill(
                                        label = tag.name,
                                        selected = selectedTagValue == tag.value,
                                        isDark = isDark,
                                        onClick = { onSelectTag(tag.value) },
                                    )
                                }
                            }
                        }
                    }
                }

                if (loading && playlists.isEmpty()) {
                    item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
                } else if (playlists.isEmpty()) {
                    item { HeroEmptyCard(onRefresh = onRefresh) }
                } else {
                    items(playlists.chunked(2), key = { row -> "exp:" + row.joinToString("|") { it.id } }) { pair ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            BorderlessPlaylistGridCard(
                                playlist = pair[0],
                                modifier = Modifier.weight(1f),
                                onClick = { onOpenPlaylist(pair[0]) },
                            )
                            if (pair.size > 1) {
                                BorderlessPlaylistGridCard(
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
                                    Text(
                                        "加载更多歌单",
                                        fontSize = 13.sp,
                                        color = if (isDark) Color(0xFFD0D0D6) else colors.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                    }
                }
                item { Spacer(Modifier.height(156.dp)) }
            }

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .windowInsetsTopHeight(WindowInsets.statusBars)
                    .align(Alignment.TopCenter)
                    .background(
                        Brush.verticalGradient(
                            listOf(
                                (if (isDark) Color(0xFF000000) else colors.background).copy(alpha = 0.88f),
                                (if (isDark) Color(0xFF000000) else colors.background).copy(alpha = 0.45f),
                                Color.Transparent,
                            ),
                        ),
                    ),
            )
        }
    }

    if (showImportDialog) {
        ImportSharePlaylistDialog(
            syncBusy = syncBusy,
            onDismiss = { showImportDialog = false },
            onImportShareLink = onImportShareLink,
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ImportSharePlaylistDialog(
    syncBusy: Boolean,
    onDismiss: () -> Unit,
    onImportShareLink: (String, String?, Boolean) -> Unit,
) {
    var shareInput by rememberSaveable { mutableStateOf("") }
    var sharePlatform by rememberSaveable { mutableStateOf<String?>(null) }
    var autoSync by rememberSaveable { mutableStateOf(true) }

    MusicSheet(
        canDismiss = { !syncBusy },
        onDismissRequest = onDismiss,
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
                            onDismiss()
                            shareInput = ""
                        }
                    }
                },
            ) { Text("识别并导入") }
        },
        dismissButton = {
            val complete = LocalMusicSheetComplete.current
            TextButton(onClick = { complete(onDismiss) }) { Text("取消") }
        },
    )
}

@Composable
private fun EditorialHomeTopBar(
    activePluginName: String?,
    selectedPlatform: String,
    themeId: SonoraThemeId,
    isDark: Boolean,
    onOpenPlugins: () -> Unit,
    onImportClick: () -> Unit,
    onSelectPlatform: (String) -> Unit,
    onSelectTheme: (SonoraThemeId) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    var menuExpanded by remember { mutableStateOf(false) }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .padding(top = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = "LUSOUND",
            fontSize = 19.sp,
            lineHeight = 20.sp,
            fontWeight = FontWeight.Black,
            fontStyle = FontStyle.Italic,
            letterSpacing = 1.6.sp,
            color = if (isDark) Color.White else Color(0xFF111113),
            maxLines = 1,
            softWrap = false,
        )

        Spacer(Modifier.weight(1f))

        Box {
            val avatarBg = if (isDark) Color(0xFF1E1E22) else Color(0xFFE5E5EA)
            val avatarRim = if (isDark) Color.White.copy(alpha = 0.28f) else Color.Black.copy(alpha = 0.14f)
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(CircleShape)
                    .background(avatarBg)
                    .border(1.dp, avatarRim, CircleShape)
                    .clickable { menuExpanded = true }
                    .testTag("active_source_capsule"),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = if (activePluginName != null) Icons.Rounded.GraphicEq else Icons.Rounded.Extension,
                    contentDescription = "快捷菜单",
                    modifier = Modifier.size(18.dp),
                    tint = if (isDark) Color.White else colors.onSurface,
                )
            }

            DropdownMenu(
                expanded = menuExpanded,
                onDismissRequest = { menuExpanded = false },
            ) {
                DropdownMenuItem(
                    text = { Text("音源中心") },
                    leadingIcon = { Icon(Icons.Rounded.Extension, contentDescription = null, modifier = Modifier.size(18.dp)) },
                    onClick = {
                        menuExpanded = false
                        onOpenPlugins()
                    },
                )
                DropdownMenuItem(
                    text = { Text("导入歌单") },
                    leadingIcon = { Icon(Icons.Rounded.AddLink, contentDescription = null, modifier = Modifier.size(18.dp)) },
                    onClick = {
                        menuExpanded = false
                        onImportClick()
                    },
                )
                HorizontalDivider()
                LxPlatformInfo.searchablePlatformKeys.forEach { key ->
                    val isSelected = selectedPlatform == key
                    DropdownMenuItem(
                        text = {
                            Text(
                                text = LxPlatformInfo.displayName(key),
                                fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                                color = if (isSelected) colors.primary else colors.onSurface,
                            )
                        },
                        trailingIcon = if (isSelected) {
                            { Icon(Icons.Rounded.Check, contentDescription = null, modifier = Modifier.size(16.dp), tint = colors.primary) }
                        } else {
                            null
                        },
                        onClick = {
                            menuExpanded = false
                            onSelectPlatform(key)
                        },
                    )
                }
                HorizontalDivider()
                val nextTheme = when (themeId) {
                    SonoraThemeId.DARK -> SonoraThemeId.LIGHT
                    SonoraThemeId.LIGHT -> SonoraThemeId.SYSTEM
                    SonoraThemeId.SYSTEM -> SonoraThemeId.DARK
                }
                DropdownMenuItem(
                    text = { Text("主题：${themeId.displayName}") },
                    leadingIcon = { Icon(Icons.Rounded.DarkMode, contentDescription = null, modifier = Modifier.size(18.dp)) },
                    onClick = {
                        menuExpanded = false
                        onSelectTheme(nextTheme)
                    },
                )
            }
        }
    }
}

@Composable
internal fun ConvxFilterPill(
    label: String,
    selected: Boolean,
    isDark: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val pillShape = RoundedCornerShape(10.dp)
    val bg = when {
        isDark && selected -> Color(0xFF28282C)
        isDark -> Color(0xFF141417)
        selected -> colors.onSurface
        else -> Color.Black.copy(alpha = 0.05f)
    }
    val borderColor = when {
        isDark && selected -> Color.White.copy(alpha = 0.20f)
        isDark -> Color.White.copy(alpha = 0.09f)
        selected -> Color.Transparent
        else -> Color.Black.copy(alpha = 0.08f)
    }
    val borderWidth = when {
        isDark && selected -> 0.7.dp
        isDark -> 0.6.dp
        else -> 0.7.dp
    }
    val textColor = when {
        isDark && selected -> Color.White
        isDark -> Color(0xFFCECED4)
        selected -> colors.surface
        else -> colors.onSurfaceVariant
    }

    Box(
        modifier = modifier
            .height(30.dp)
            .clip(pillShape)
            .background(bg)
            .border(borderWidth, borderColor, pillShape)
            .clickable(onClick = onClick)
            .padding(horizontal = 13.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            fontSize = 12.5.sp,
            fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal,
            color = textColor,
            maxLines = 1,
            softWrap = false,
        )
    }
}

@Composable
private fun HomeFilterPillRow(
    selectedTagValue: String,
    tags: List<PlaylistTagOption>,
    isDark: Boolean,
    onSelectTag: (String) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        tags.forEachIndexed { index, tag ->
            ConvxFilterPill(
                label = if (index == 0) "全部" else tag.name,
                selected = selectedTagValue == tag.value,
                isDark = isDark,
                onClick = { onSelectTag(tag.value) },
                modifier = Modifier.testTag("discover_tag_${tag.id}"),
            )
        }
    }
}

@Composable
private fun HeroPlaylistCarousel(
    playlists: List<RemotePlaylist>,
    selectedPlatform: String,
    selectedTagValue: String,
    isDark: Boolean,
    onOpenPlaylist: (RemotePlaylist) -> Unit,
) {
    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
        val cardWidth = (maxWidth * 0.56f).coerceIn(196.dp, 242.dp)
        val cardHeight = cardWidth * 1.38f
        val horizontalPeek = ((maxWidth - cardWidth) / 2f).coerceAtLeast(24.dp)
        val initialHeroPage = if (playlists.size >= 3) 1 else 0
        val pagerState = rememberPagerState(
            initialPage = initialHeroPage,
            pageCount = { playlists.size },
        )

        val resetKey = playlists.firstOrNull()?.id
        LaunchedEffect(selectedPlatform, selectedTagValue, resetKey) {
            if (playlists.isNotEmpty()) {
                val target = if (playlists.size >= 3) 1 else 0
                if (pagerState.currentPage != target && target < playlists.size) {
                    pagerState.scrollToPage(target)
                }
            }
        }

        HorizontalPager(
            state = pagerState,
            contentPadding = PaddingValues(horizontal = horizontalPeek),
            pageSpacing = 12.dp,
            beyondViewportPageCount = 1,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("home_hero_carousel"),
        ) { page ->
            val playlist = playlists[page]
            val pageOffset = ((pagerState.currentPage - page) + pagerState.currentPageOffsetFraction)
                .absoluteValue
                .coerceIn(0f, 1f)
            val scale = lerpFloat(0.96f, 1.0f, 1f - pageOffset)
            val cardAlpha = lerpFloat(0.76f, 1.0f, 1f - pageOffset)

            HeroShowcaseCard(
                playlist = playlist,
                isDark = isDark,
                modifier = Modifier
                    .width(cardWidth)
                    .height(cardHeight)
                    .graphicsLayer {
                        scaleX = scale
                        scaleY = scale
                        alpha = cardAlpha
                    },
                onClick = { onOpenPlaylist(playlist) },
            )
        }
    }
}

@Composable
private fun HeroShowcaseCard(
    playlist: RemotePlaylist,
    isDark: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val context = LocalContext.current
    val shape = ContinuousRoundedRectangle(20.dp)
    val resolvedCover = remember(playlist.coverUrl) {
        ImageUrlNormalizer.normalizeImageUrl(playlist.coverUrl)
    }
    val cardAura = rememberAlbumAura(resolvedCover)
    val footerColor = remember(cardAura) {
        lerp(cardAura.primary, Color(0xFF7D7B78), 0.22f)
    }
    val borderColor = if (isDark) Color.White.copy(alpha = 0.12f) else Color.Black.copy(alpha = 0.08f)

    Box(
        modifier = modifier
            .clip(shape)
            .background(footerColor)
            .border(0.6.dp, borderColor, shape)
            .clickable(onClick = onClick)
            .testTag("discover_playlist_${playlist.remoteId}"),
    ) {
        Icon(
            Icons.Rounded.MusicNote,
            contentDescription = null,
            modifier = Modifier
                .size(56.dp)
                .align(Alignment.Center),
            tint = Color.White.copy(alpha = 0.24f),
        )
        if (resolvedCover != null) {
            val request = remember(resolvedCover, context) {
                ImageRequest.Builder(context)
                    .data(resolvedCover)
                    .crossfade(200)
                    .build()
            }
            AsyncImage(
                model = request,
                contentDescription = playlist.title,
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop,
            )
        }

        // Luminous frosted color-matched footer gradient
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.36f)
                .align(Alignment.BottomCenter)
                .background(
                    Brush.verticalGradient(
                        0.0f to Color.Transparent,
                        0.38f to footerColor.copy(alpha = 0.72f),
                        0.72f to footerColor.copy(alpha = 0.92f),
                        1.0f to footerColor.copy(alpha = 0.98f),
                    ),
                ),
        )

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.BottomCenter)
                .padding(horizontal = 14.dp, vertical = 14.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = playlist.title,
                fontSize = 13.5.sp,
                lineHeight = 17.sp,
                fontWeight = FontWeight.SemiBold,
                color = Color.White,
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            val subtitle = playlist.creator.ifBlank { playlist.playCountText }
            if (subtitle.isNotBlank()) {
                Text(
                    text = subtitle,
                    fontSize = 11.5.sp,
                    lineHeight = 14.sp,
                    color = Color.White.copy(alpha = 0.80f),
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun HeroCarouselSkeleton(isDark: Boolean) {
    val transition = rememberInfiniteTransition(label = "hero_skeleton_pulse")
    val pulse by transition.animateFloat(
        initialValue = 0.35f,
        targetValue = 0.68f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 850, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "skeleton_alpha",
    )
    val baseColor = if (isDark) Color.White.copy(alpha = 0.10f) else Color.Black.copy(alpha = 0.08f)

    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
        val cardWidth = (maxWidth * 0.56f).coerceIn(196.dp, 242.dp)
        val cardHeight = cardWidth * 1.38f
        val sidePeek = ((maxWidth - cardWidth) / 2f).coerceAtLeast(24.dp)

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(cardHeight),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(
                modifier = Modifier
                    .width((sidePeek - 12.dp).coerceAtLeast(16.dp))
                    .height(cardHeight * 0.96f)
                    .clip(ContinuousRoundedRectangle(20.dp))
                    .background(baseColor.copy(alpha = baseColor.alpha * pulse * 0.7f)),
            )
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .clip(ContinuousRoundedRectangle(20.dp))
                    .background(baseColor.copy(alpha = baseColor.alpha * pulse)),
            )
            Box(
                modifier = Modifier
                    .width((sidePeek - 12.dp).coerceAtLeast(16.dp))
                    .height(cardHeight * 0.96f)
                    .clip(ContinuousRoundedRectangle(20.dp))
                    .background(baseColor.copy(alpha = baseColor.alpha * pulse * 0.7f)),
            )
        }
    }
}

@Composable
private fun HeroEmptyCard(onRefresh: () -> Unit) {
    Box(modifier = Modifier.padding(horizontal = 16.dp)) {
        SettingsGroup {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text("暂无歌单", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text(
                    "请检查网络或切换平台重试",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                TextButton(onClick = onRefresh) {
                    Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("刷新")
                }
            }
        }
    }
}

@Composable
private fun ListenAgainSection(
    eyebrow: String,
    title: String,
    avatarCoverUrl: String?,
    tracks: List<Track>,
    playlists: List<RemotePlaylist>,
    currentTrackId: String?,
    resolvedCoverUrls: Map<String, String>,
    isDark: Boolean,
    onNeedCover: (Track) -> Unit,
    onHeaderClick: () -> Unit,
    onPlayAll: () -> Unit,
    onPlayTrack: (List<Track>, Int) -> Unit,
    onOpenPlaylist: (RemotePlaylist) -> Unit,
) {
    val colors = MaterialTheme.colorScheme

    Column(
        modifier = Modifier.padding(top = 4.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Artwork(
                uri = avatarCoverUrl,
                modifier = Modifier
                    .size(34.dp)
                    .clip(RoundedCornerShape(8.dp)),
            )
            Column(
                modifier = Modifier
                    .weight(1f)
                    .clickable(onClick = onHeaderClick),
            ) {
                Text(
                    text = eyebrow,
                    fontSize = 10.5.sp,
                    lineHeight = 13.sp,
                    letterSpacing = 0.8.sp,
                    color = if (isDark) Color(0xFF9898A0) else colors.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(1.dp),
                ) {
                    Text(
                        text = title,
                        fontSize = 18.sp,
                        lineHeight = 22.sp,
                        fontWeight = FontWeight.Bold,
                        color = if (isDark) Color.White else colors.onBackground,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Icon(
                        Icons.Rounded.ChevronRight,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                        tint = if (isDark) Color.White.copy(alpha = 0.82f) else colors.onBackground.copy(alpha = 0.72f),
                    )
                }
            }

            if (tracks.isNotEmpty()) {
                Text(
                    text = "播放全部",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    color = if (isDark) Color(0xFFD0D0D6) else colors.onSurfaceVariant,
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .clickable(onClick = onPlayAll)
                        .padding(horizontal = 4.dp, vertical = 4.dp)
                        .testTag("home_listen_again_play_all"),
                )
            }
        }

        LazyRow(
            contentPadding = PaddingValues(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("home_listen_again_row"),
        ) {
            if (tracks.isNotEmpty()) {
                items(tracks.indices.toList(), key = { "la_track:${tracks[it].id}:$it" }) { index ->
                    val track = tracks[index]
                    val isCurrent = track.id == currentTrackId
                    val cover = track.artworkPath
                        ?: ImageUrlNormalizer.normalizeImageUrl(track.artworkUrl)
                        ?: resolvedCoverUrls[track.id]
                    if (cover == null && track.isRemote) {
                        LaunchedEffect(track.id) { onNeedCover(track) }
                    }
                    SquareShelfCard(
                        coverUrl = cover,
                        title = track.title,
                        subtitle = track.artist,
                        highlight = isCurrent,
                        isDark = isDark,
                        onClick = { onPlayTrack(tracks, index) },
                    )
                }
            } else {
                items(playlists, key = { "la_pl:${it.id}" }) { playlist ->
                    SquareShelfCard(
                        coverUrl = playlist.coverUrl,
                        title = playlist.title,
                        subtitle = playlist.creator.ifBlank { playlist.playCountText },
                        highlight = false,
                        isDark = isDark,
                        onClick = { onOpenPlaylist(playlist) },
                    )
                }
            }
        }
    }
}

@Composable
private fun SavedPlaylistsSection(
    playlists: List<Playlist>,
    isDark: Boolean,
    onOpenPlaylist: (Playlist) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(1.dp),
        ) {
            Text(
                text = "我的歌单",
                fontSize = 18.sp,
                lineHeight = 22.sp,
                fontWeight = FontWeight.Bold,
                color = if (isDark) Color.White else colors.onBackground,
            )
            Icon(
                Icons.Rounded.ChevronRight,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
                tint = if (isDark) Color.White.copy(alpha = 0.82f) else colors.onBackground.copy(alpha = 0.72f),
            )
        }
        LazyRow(
            contentPadding = PaddingValues(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            items(playlists, key = { "saved_pl:${it.id}" }) { playlist ->
                SquareShelfCard(
                    coverUrl = playlist.artworkPath ?: playlist.artworkUrl,
                    title = playlist.name,
                    subtitle = "${playlist.trackCount} 首",
                    highlight = false,
                    isDark = isDark,
                    onClick = { onOpenPlaylist(playlist) },
                )
            }
        }
    }
}

@Composable
private fun SquareShelfCard(
    coverUrl: String?,
    title: String,
    subtitle: String,
    highlight: Boolean,
    isDark: Boolean,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Column(
        modifier = Modifier
            .width(110.dp)
            .clip(RoundedCornerShape(6.dp))
            .clickable(onClick = onClick),
    ) {
        Artwork(
            uri = coverUrl,
            modifier = Modifier
                .size(110.dp)
                .clip(RoundedCornerShape(10.dp)),
        )
        Spacer(Modifier.height(5.dp))
        Text(
            text = title,
            fontSize = 12.5.sp,
            lineHeight = 16.sp,
            fontWeight = FontWeight.SemiBold,
            color = if (highlight) colors.primary else if (isDark) Color.White else colors.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (subtitle.isNotBlank()) {
            Text(
                text = subtitle,
                fontSize = 11.sp,
                lineHeight = 14.sp,
                color = if (isDark) Color(0xFF9898A0) else colors.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun BorderlessPlaylistGridCard(
    playlist: RemotePlaylist,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(6.dp))
            .clickable(onClick = onClick)
            .testTag("discover_playlist_${playlist.remoteId}"),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(1f)
                .clip(ContinuousRoundedRectangle(14.dp)),
        ) {
            Artwork(playlist.coverUrl, Modifier.fillMaxSize())
            if (playlist.playCountText.isNotEmpty()) {
                Row(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(6.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(Color.Black.copy(alpha = 0.56f))
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    Icon(
                        Icons.Rounded.Headphones,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(11.dp),
                    )
                    Text(
                        playlist.playCountText,
                        fontSize = 10.sp,
                        color = Color.White,
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            }
        }
        Text(
            text = playlist.title,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            fontSize = 13.5.sp,
            lineHeight = 17.sp,
            fontWeight = FontWeight.Medium,
            color = MaterialTheme.colorScheme.onSurface,
        )
        if (playlist.creator.isNotBlank()) {
            Text(
                text = playlist.creator,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                fontSize = 11.5.sp,
                lineHeight = 14.sp,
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

        item { Spacer(Modifier.height(140.dp)) }
    }
}
