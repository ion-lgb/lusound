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
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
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
    val colors = MaterialTheme.colorScheme
    val isDark = colors.background.luminance() < 0.5f
    val accent = colors.primary
    val inactiveTint = if (isDark) Color.White.copy(alpha = 0.78f) else colors.onSurfaceVariant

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
            accentColor = accent,
        ) {
            listOf(
                RootDestination.HOME to Icons.Rounded.Home,
                RootDestination.EXPLORE to Icons.Rounded.GridView,
                RootDestination.LIBRARY to Icons.Rounded.LibraryMusic,
                RootDestination.SETTINGS to Icons.Rounded.Settings,
                RootDestination.SEARCH to Icons.Rounded.Search,
            ).forEach { (dest, icon) ->
                val active = selected == dest
                val tint = if (active) accent else inactiveTint
                tab(
                    dest.key,
                    { NavTabLabel(dest.label, selected = active, color = tint) },
                    { Icon(icon, dest.label, tint = tint) },
                    { onSelect(dest) },
                )
            }
        }
    }
}

@Composable
private fun NavTabLabel(text: String, selected: Boolean, color: Color) {
    Text(
        text = text,
        fontSize = 10.sp,
        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
        color = color,
        maxLines = 1,
        softWrap = false,
        overflow = TextOverflow.Ellipsis,
    )
}
