package app.lusound.ui

import android.os.Build
import androidx.compose.foundation.background
import com.convx.music.ui.component.shapes.ContinuousRoundedRectangle
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.dp
import com.convx.music.ui.component.backdrop.Backdrop
import com.convx.music.ui.component.backdrop.BackdropEffectScope
import com.convx.music.ui.component.backdrop.drawBackdrop
import com.convx.music.ui.component.backdrop.effects.blur
import com.convx.music.ui.component.backdrop.effects.lens

/** Uses Convx's source-included backdrop renderer. API26–30 translucent material is an explicit product choice. */
@Composable
fun Modifier.glass(backdrop: Backdrop): Modifier {
    val shape = ContinuousRoundedRectangle(28.dp)
    val isDark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val tint = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = if (isDark) 0.42f else 0.62f)
    if (Build.VERSION.SDK_INT < 31) return clip(shape).background(MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.9f))
    val effects: BackdropEffectScope.() -> Unit = remember {
        {
            blur(18.dp.toPx())
            if (Build.VERSION.SDK_INT >= 33) lens(18.dp.toPx(), 24.dp.toPx())
        }
    }
    return drawBackdrop(backdrop = backdrop, shape = { shape }, effects = effects,
        onDrawSurface = { drawRect(tint) })
}
