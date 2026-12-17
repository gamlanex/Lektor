package pl.caraudio.lektor

import android.graphics.Rect
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.Dp

/**
 * Inside a full-screen Dialog: how far its window reaches down past the visible display frame,
 * i.e. under the system navigation bar. Compose does not get the dialog's insets on every device,
 * so this measures the window itself.
 */
@Composable
fun dialogBottomOverlap(): Dp {
    val view = LocalView.current
    var px by remember { mutableIntStateOf(0) }
    DisposableEffect(view) {
        val measure = {
            val root = view.rootView
            val visible = Rect().also { root.getWindowVisibleDisplayFrame(it) }
            val loc = IntArray(2).also { root.getLocationOnScreen(it) }
            px = (loc[1] + root.height - visible.bottom).coerceAtLeast(0)
        }
        val listener = android.view.ViewTreeObserver.OnGlobalLayoutListener { measure() }
        view.viewTreeObserver.addOnGlobalLayoutListener(listener)
        measure()
        onDispose { view.viewTreeObserver.removeOnGlobalLayoutListener(listener) }
    }
    return with(LocalDensity.current) { px.toDp() }
}
