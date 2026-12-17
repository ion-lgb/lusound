/** Convx FloatingNavBar adapter; actual FloatingTabBar/GooeyTransition sources are vendored. */
package app.lusound.ui

import androidx.compose.animation.EnterExitState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.convx.music.ui.component.backdrop.Backdrop
import com.convx.music.ui.component.floatingtabbar.FloatingTabBar
import com.convx.music.ui.component.floatingtabbar.FloatingTabBarDefaults
import com.convx.music.ui.component.floatingtabbar.FloatingTabBarScrollConnection

enum class RootDestination(val key: String, val label: String) {
    HOME("home", "主页"),
    LIBRARY("library", "资料库"),
    SETTINGS("settings", "设置"),
}

@Composable
fun ConvxNavigation(
    selected: RootDestination,
    searchActive: Boolean = false,
    onSelect: (RootDestination) -> Unit,
    onSearch: () -> Unit,
    backdrop: Backdrop,
    scroll: FloatingTabBarScrollConnection,
    accessory: (@Composable (Boolean) -> Unit)? = null,
) {
    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
        val adaptiveSpacing = if (maxWidth >= 380.dp) 14.dp else 12.dp
        val standaloneReserve = 64.dp
        val pillHorizontalPadding = 8.dp
        val adaptiveTabWidth = ((maxWidth - standaloneReserve - adaptiveSpacing - pillHorizontalPadding) / 3f)
            .coerceIn(60.dp, 86.dp)

        FloatingTabBar(
            selectedTabKey = if (searchActive) "search" else selected.key,
            scrollConnection = scroll,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("floating_navigation"),
            tabBarContentModifier = Modifier.glass(backdrop),
            backdrop = backdrop,
            colors = FloatingTabBarDefaults.colors(
                backgroundColor = Color.Transparent,
                accessoryBackgroundColor = Color.Transparent,
            ),
            sizes = FloatingTabBarDefaults.sizes(
                componentSpacing = adaptiveSpacing,
                tabWidth = adaptiveTabWidth,
            ),
            inlineAccessory = accessory?.let { content ->
                { modifier, visibility ->
                    Box(modifier.fillMaxWidth().glass(backdrop)) {
                        content(visibility.transition.targetState == EnterExitState.Visible)
                    }
                }
            },
            expandedAccessory = accessory?.let { content ->
                { modifier, visibility ->
                    Box(modifier.fillMaxWidth().glass(backdrop)) {
                        content(visibility.transition.targetState == EnterExitState.Visible)
                    }
                }
            },
            accentColor = MaterialTheme.colorScheme.primary,
        ) {
            tab(
                RootDestination.HOME.key,
                { Text(RootDestination.HOME.label) },
                { Icon(Icons.Rounded.Home, RootDestination.HOME.label) },
                { onSelect(RootDestination.HOME) },
            )
            tab(
                RootDestination.LIBRARY.key,
                { Text(RootDestination.LIBRARY.label) },
                { Icon(Icons.Rounded.LibraryMusic, RootDestination.LIBRARY.label) },
                { onSelect(RootDestination.LIBRARY) },
            )
            tab(
                RootDestination.SETTINGS.key,
                { Text(RootDestination.SETTINGS.label) },
                { Icon(Icons.Rounded.Settings, RootDestination.SETTINGS.label) },
                { onSelect(RootDestination.SETTINGS) },
            )
            standaloneTab(
                "search",
                {
                    Icon(
                        Icons.Rounded.Search,
                        contentDescription = "搜索音乐",
                        tint = if (searchActive) MaterialTheme.colorScheme.primary else LocalContentColor.current,
                    )
                },
                onSearch,
            )
        }
    }
}
