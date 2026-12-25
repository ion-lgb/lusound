/** Convx FloatingNavBar adapter; actual FloatingTabBar/GooeyTransition sources are vendored. */
package app.lusound.ui

import androidx.compose.animation.EnterExitState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.GridView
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.convx.music.ui.component.backdrop.Backdrop
import com.convx.music.ui.component.floatingtabbar.FloatingTabBar
import com.convx.music.ui.component.floatingtabbar.FloatingTabBarDefaults
import com.convx.music.ui.component.floatingtabbar.FloatingTabBarScrollConnection

enum class RootDestination(val key: String, val label: String) {
    HOME("home", "主页"),
    EXPLORE("explore", "发现"),
    LIBRARY("library", "资料库"),
    SETTINGS("settings", "设置"),
    SEARCH("search", "搜索"),
}

@Composable
fun ConvxNavigation(
    selected: RootDestination,
    onSelect: (RootDestination) -> Unit,
    backdrop: Backdrop,
    scroll: FloatingTabBarScrollConnection,
    accessory: (@Composable (Boolean) -> Unit)? = null,
) {
    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
        val adaptiveTabWidth = ((maxWidth - 12.dp) / 5f).coerceIn(56.dp, 76.dp)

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
            sizes = FloatingTabBarDefaults.sizes(
                componentSpacing = 8.dp,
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
                { NavTabLabel(RootDestination.HOME.label) },
                { Icon(Icons.Rounded.Home, RootDestination.HOME.label) },
                { onSelect(RootDestination.HOME) },
            )
            tab(
                RootDestination.EXPLORE.key,
                { NavTabLabel(RootDestination.EXPLORE.label) },
                { Icon(Icons.Rounded.GridView, RootDestination.EXPLORE.label) },
                { onSelect(RootDestination.EXPLORE) },
            )
            tab(
                RootDestination.LIBRARY.key,
                { NavTabLabel(RootDestination.LIBRARY.label) },
                { Icon(Icons.Rounded.LibraryMusic, RootDestination.LIBRARY.label) },
                { onSelect(RootDestination.LIBRARY) },
            )
            tab(
                RootDestination.SETTINGS.key,
                { NavTabLabel(RootDestination.SETTINGS.label) },
                { Icon(Icons.Rounded.Settings, RootDestination.SETTINGS.label) },
                { onSelect(RootDestination.SETTINGS) },
            )
            tab(
                RootDestination.SEARCH.key,
                { NavTabLabel(RootDestination.SEARCH.label) },
                { Icon(Icons.Rounded.Search, RootDestination.SEARCH.label) },
                { onSelect(RootDestination.SEARCH) },
            )
        }
    }
}

@Composable
private fun NavTabLabel(text: String) {
    Text(
        text = text,
        fontSize = 10.sp,
        maxLines = 1,
        softWrap = false,
        overflow = TextOverflow.Ellipsis,
    )
}
