package app.lusound.ui

import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import com.convx.music.ui.component.shapes.ContinuousRoundedRectangle

/** Uses Convx's source-included backdrop renderer. API26–30 translucent material is an explicit product choice. */
@Composable
fun Modifier.glass(backdrop: Backdrop): Modifier {
    val shape = ContinuousRoundedRectangle(28.dp)
    val isDark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val tint = if (isDark) {
        Color(0xFF161619).copy(alpha = 0.64f)
    } else {
        MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.62f)
    }
    val rimColor = if (isDark) {
        Color.White.copy(alpha = 0.14f)
    } else {
        Color.Black.copy(alpha = 0.08f)
    }
    if (Build.VERSION.SDK_INT < 31) {
        return clip(shape)
            .background(if (isDark) Color(0xFF161619).copy(alpha = 0.88f) else MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.90f))
            .border(0.6.dp, rimColor, shape)
    }
    val effects: BackdropEffectScope.() -> Unit = remember {
        {
            blur(20.dp.toPx())
            if (Build.VERSION.SDK_INT >= 33) lens(16.dp.toPx(), 22.dp.toPx())
        }
    }
    return drawBackdrop(
        backdrop = backdrop,
        shape = { shape },
        effects = effects,
        onDrawSurface = { drawRect(tint) },
    ).border(0.6.dp, rimColor, shape)
}
