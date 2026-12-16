package app.lusound.ui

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
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Extension
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.session.MediaController
import app.lusound.core.model.PlaybackCacheConfig
import app.lusound.core.model.SonoraThemeId
import app.lusound.data.SonoraStore
import com.convx.music.ui.component.backdrop.Backdrop
import com.convx.music.ui.component.backdrop.backdrops.layerBackdrop
import com.convx.music.ui.component.backdrop.backdrops.rememberLayerBackdrop
import com.convx.music.ui.component.floatingtabbar.FloatingTabBarScrollConnection
import com.convx.music.ui.component.floatingtabbar.rememberFloatingTabBarScrollConnection
import com.convx.music.ui.utils.Motion
import kotlinx.coroutines.launch

@Composable
fun LuSoundApp(
    store: SonoraStore,
    @Suppress("UNUSED_PARAMETER") controller: MediaController?,
) {
    val themeId by store.observeTheme().collectAsStateWithLifecycle(initialValue = SonoraThemeId.SYSTEM)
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
            var showSearch by rememberSaveable { mutableStateOf(false) }
            var showPluginCenter by rememberSaveable { mutableStateOf(false) }

            val tracks by store.observeTracks().collectAsStateWithLifecycle(initialValue = emptyList())
            val folders by store.observeWatchedFolders().collectAsStateWithLifecycle(initialValue = emptyList())
            val plugins by store.observePlugins().collectAsStateWithLifecycle(initialValue = emptyList())
            val cacheConfig by store.observePlaybackCacheConfig().collectAsStateWithLifecycle(
                initialValue = PlaybackCacheConfig(),
            )

            val backdrop = rememberLayerBackdrop()
            val navScroll = rememberFloatingTabBarScrollConnection()
            val pageState = rememberSaveableStateHolder()
            val scope = rememberCoroutineScope()

            BackHandler(showSearch || showPluginCenter) {
                when {
                    showSearch -> showSearch = false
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
                    MusicAtmosphere(artwork = null)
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
                                "search" -> SearchPlaceholderScreen(
                                    navScroll = navScroll,
                                    trackCount = tracks.size,
                                )

                                RootDestination.HOME.key -> DiscoverHomePlaceholderScreen(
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

                                RootDestination.LIBRARY.key -> LibraryPlaceholderScreen(
                                    navScroll = navScroll,
                                    trackCount = tracks.size,
                                    folderCount = folders.size,
                                )

                                RootDestination.SETTINGS.key -> SettingsPlaceholderScreen(
                                    navScroll = navScroll,
                                    folderCount = folders.size,
                                    pluginCount = plugins.size,
                                    showPluginCenter = showPluginCenter,
                                    onTogglePluginCenter = { showPluginCenter = it },
                                    cacheConfig = cacheConfig,
                                    onToggleCache = { enabled ->
                                        scope.launch {
                                            store.setPlaybackCacheConfig(cacheConfig.copy(enabled = enabled))
                                        }
                                    },
                                )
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
                            if (next != RootDestination.SETTINGS) showPluginCenter = false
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
                    )
                }
            }
        }
    }
}

@Composable
private fun DiscoverHomePlaceholderScreen(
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
private fun LibraryPlaceholderScreen(
    navScroll: FloatingTabBarScrollConnection,
    trackCount: Int,
    folderCount: Int,
) {
    val categories = listOf(
        "最近添加",
        "艺人",
        "专辑",
        "歌曲 ($trackCount)",
        "无损与 CUE",
        "我喜欢的音乐",
        "我的歌单",
        "播放历史",
    )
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
            Text("资料库", style = MaterialTheme.typography.headlineLarge)
            Text(
                "已同步授权目录：$folderCount 个 · 曲目：$trackCount 首",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        item {
            SettingsGroup {
                categories.forEachIndexed { index, label ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 20.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Icon(
                            Icons.Rounded.LibraryMusic,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                        )
                        Text(label, style = MaterialTheme.typography.titleMedium)
                    }
                    if (index < categories.lastIndex) ConvxSettingsDivider()
                }
            }
        }
        item { Spacer(Modifier.height(120.dp)) }
    }
}

@Composable
private fun SettingsPlaceholderScreen(
    navScroll: FloatingTabBarScrollConnection,
    folderCount: Int,
    pluginCount: Int,
    showPluginCenter: Boolean,
    onTogglePluginCenter: (Boolean) -> Unit,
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
            Text(if (showPluginCenter) "插件中心" else "设置", style = MaterialTheme.typography.headlineLarge)
        }
        item {
            ConvxSettingsHeader("音源与插件")
            SettingsGroup {
                ConvxSettingsAction(
                    icon = Icons.Rounded.Extension,
                    title = "插件中心（已安装 $pluginCount 个）",
                    tag = "settings_plugin_center",
                    enabled = true,
                    action = { onTogglePluginCenter(!showPluginCenter) },
                )
            }
        }
        item {
            ConvxSettingsHeader("本地资料库")
            SettingsGroup {
                ConvxSettingsAction(
                    icon = Icons.Rounded.Folder,
                    title = "监控文件夹（已导入 $folderCount 个）",
                    tag = "settings_watched_folders",
                    enabled = true,
                    action = {},
                )
            }
        }
        item {
            ConvxSettingsHeader("播放缓存")
            SettingsGroup {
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
private fun SearchPlaceholderScreen(
    navScroll: FloatingTabBarScrollConnection,
    trackCount: Int,
) {
    var query by rememberSaveable { mutableStateOf("") }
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
                label = { Text("本地曲库 ($trackCount) 与在线公开搜索") },
                colors = musicFieldColors(),
                singleLine = true,
            )
        }
        item { Spacer(Modifier.height(120.dp)) }
    }
}
