package dev.compy.ui.workspace

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import dev.compy.ui.common.Motion
import dev.compy.ui.common.RoundButton

/**
 * The ring around the focused pane, 2 dp so it can be seen on a phone in daylight. [amount] is
 * read only while drawing. The pane is clipped to its shape, so the inner half of the stroke shows,
 * drawn over the terminal so its text can't hide it.
 */
internal fun Modifier.focusRing(shape: Shape, color: Color, amount: () -> Float): Modifier = drawWithContent {
    drawContent()
    val a = amount()
    if (a <= 0f) return@drawWithContent
    val outline = shape.createOutline(size, layoutDirection, this)
    drawOutline(outline, color.copy(alpha = a), style = Stroke(4.dp.toPx()))
}

/**
 * A button on a floating pane's bar. The round button stays small so the bar does too, and the
 * room around it up to a finger's width takes the tap as well.
 */
@Composable
internal fun BarButton(icon: ImageVector, description: String, onClick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    Box(
        Modifier
            .width(44.dp)
            .fillMaxHeight()
            .clickable(remember { MutableInteractionSource() }, indication = null, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        RoundButton(icon, description, size = 30.dp, filled = false, tint = scheme.onSurfaceVariant, onClick = onClick)
    }
}

/**
 * Dims the panes in the layout a little while a floating pane has the focus, so the one being
 * typed into stands out. It takes no touches: tapping a pane under it focuses that pane.
 */
@Composable
internal fun FloatingScrim(shown: Boolean) {
    val alpha = animateFloatAsState(if (shown) 1f else 0f, Motion.effects(), label = "float-scrim")
    val scrim = MaterialTheme.colorScheme.scrim
    Box(
        Modifier
            .zIndex(1.5f)
            .fillMaxSize()
            .drawBehind { if (alpha.value > 0f) drawRect(scrim.copy(alpha = 0.32f * alpha.value)) },
    )
}
