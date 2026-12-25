package dev.compy.ui.workspace

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import dev.compy.ui.common.Motion

/**
 * A slim moving line along the top edge of a pane whose own stream is on its way back, while the
 * rest of the connection is fine. It covers no text, unlike a label would, and stays away for a
 * stream that is back within a moment, so a quick resume shows nothing at all.
 */
@Composable
internal fun PaneWaitingLine(waiting: Boolean, modifier: Modifier = Modifier) {
    var shown by remember { mutableStateOf(false) }
    LaunchedEffect(waiting) {
        if (waiting) delay(WAIT_BEFORE_SHOWING_MS)
        shown = waiting
    }
    val alpha = animateFloatAsState(if (shown) 1f else 0f, if (shown) Motion.enter(Motion.SHORT) else Motion.exit(), label = "waiting-line")
    if (!shown && alpha.value == 0f) return
    val color = MaterialTheme.colorScheme.primary
    val sweep = rememberInfiniteTransition(label = "waiting-sweep")
    val at = sweep.animateFloat(0f, 1f, infiniteRepeatable(tween(1_100, easing = LinearEasing), RepeatMode.Restart), label = "waiting-at")
    Box(
        modifier
            .fillMaxWidth()
            .height(2.dp)
            .semantics { contentDescription = "Reconnecting" }
            // Read only while drawing, so the line moves without composing anything again.
            .drawBehind {
                val a = alpha.value
                drawRect(color.copy(alpha = 0.25f * a))
                val w = size.width * 0.3f
                val x = (size.width + w) * at.value - w
                drawRect(color.copy(alpha = a), Offset(x, 0f), Size(w, size.height))
            },
    )
}

private const val WAIT_BEFORE_SHOWING_MS = 400L
