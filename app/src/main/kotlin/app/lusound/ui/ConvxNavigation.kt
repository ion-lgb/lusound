/** Convx FloatingNavBar adapter; actual FloatingTabBar/GooeyTransition sources are vendored. */
package app.lusound.ui

import androidx.compose.animation.EnterExitState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Icon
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
    onSelect: (RootDestination) -> Unit,
    onSearch: () -> Unit,
    backdrop: Backdrop,
    scroll: FloatingTabBarScrollConnection,
    accessory: (@Composable (Boolean) -> Unit)? = null,
) {
    FloatingTabBar(
        selectedTabKey = selected.key,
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
        inlineAccessory = accessory?.let { content ->
            { modifier, visibility ->
                Box(modifier.widthIn(min = 120.dp, max = 320.dp).glass(backdrop)) {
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
            { Icon(Icons.Rounded.Search, "搜索音乐") },
            onSearch,
        )
    }
}
