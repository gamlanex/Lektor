package pl.caraudio.lektor

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color

/**
 * App palette, dark (default, best in a car at night) or light. Colors are read through
 * [light], a Compose state, so switching the theme in settings recolors the whole screen at once.
 */
object LektorColors {
    var light by mutableStateOf(false)

    private fun pick(dark: Long, light: Long) = Color(if (this.light) light else dark)

    val Background get() = pick(0xFF0D1524, 0xFFF3F5F9)
    val Surface get() = pick(0xFF16213A, 0xFFFFFFFF)
    val SurfaceHigh get() = pick(0xFF213052, 0xFFE3E8F0)

    /** Mini player: a lighter shade than the cards so the list scrolling under it stays apart. */
    val Player get() = pick(0xFF2C3D63, 0xFFDCE3EE)

    val Accent get() = pick(0xFFFFB547, 0xFFD27C00)
    val OnAccent get() = pick(0xFF2B1A00, 0xFFFFFFFF)
    val AccentDim get() = pick(0xFF3A2A0A, 0xFFFFEFD2)
    val Text get() = pick(0xFFE8EDF7, 0xFF141B2D)
    val TextDim get() = pick(0xFF9AA6BF, 0xFF5B6478)
    val Error get() = pick(0xFFFF7A6B, 0xFFD13B2D)

    // One color per mode, also used by the mic bar, so it is clear what speaking will do.
    val Search get() = Accent
    val Chat get() = pick(0xFF7FA8FF, 0xFF3366D6)
    val MyList get() = pick(0xFF4ADE80, 0xFF1E9E4F)
    val Books get() = pick(0xFFE38BFF, 0xFF9B3FC4)

    /** Progress bars: green = listened, yellow just ahead of it = ready without coverage (buffered / downloaded). */
    val Listened get() = MyList
    val Buffered get() = Accent

    /** Text/icons on a filled mode color. */
    val OnMode get() = pick(0xFF0D1524, 0xFFFFFFFF)
}

@Composable
fun LektorTheme(content: @Composable () -> Unit) {
    val c = LektorColors
    val scheme = if (c.light) {
        lightColorScheme(
            primary = c.Accent, onPrimary = c.OnAccent,
            primaryContainer = c.AccentDim, onPrimaryContainer = c.Accent,
            secondaryContainer = c.AccentDim, onSecondaryContainer = c.Accent,
            background = c.Background, onBackground = c.Text,
            surface = c.Background, onSurface = c.Text,
            surfaceVariant = c.Surface, onSurfaceVariant = c.TextDim,
            surfaceContainer = c.Surface, surfaceContainerHigh = c.Surface,
            outline = c.SurfaceHigh, error = c.Error,
        )
    } else {
        darkColorScheme(
            primary = c.Accent, onPrimary = c.OnAccent,
            primaryContainer = c.AccentDim, onPrimaryContainer = c.Accent,
            secondaryContainer = c.AccentDim, onSecondaryContainer = c.Accent,
            background = c.Background, onBackground = c.Text,
            surface = c.Background, onSurface = c.Text,
            surfaceVariant = c.Surface, onSurfaceVariant = c.TextDim,
            surfaceContainer = c.Surface, surfaceContainerHigh = c.SurfaceHigh,
            outline = c.SurfaceHigh, error = c.Error,
        )
    }
    MaterialTheme(colorScheme = scheme, typography = Typography(), content = content)
}
