package dev.compy.ui.common

import androidx.activity.BackEventCompat
import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * A full screen that follows the finger during the back gesture, the way the workspace does on
 * its way back to the session list: it shrinks a little, rounds its corners and leans away from
 * the edge the swipe came from, over a darker backdrop. Let go and [onBack] runs; change your
 * mind and it springs back. Only the screen's drawing is touched, so nothing inside it is laid out
 * again while the finger moves.
 */
@Composable
fun PredictiveBackSurface(
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    content: @Composable () -> Unit,
) {
    val progress = remember { Animatable(0f) }
    var edge by remember { mutableIntStateOf(BackEventCompat.EDGE_LEFT) }
    val scope = rememberCoroutineScope()
    PredictiveBackHandler(enabled) { events ->
        try {
            events.collect {
                edge = it.swipeEdge
                progress.snapTo(it.progress)
            }
        } catch (e: CancellationException) {
            // Run outside the handler, which is being cancelled with the gesture.
            scope.launch { progress.animateTo(0f, Motion.spatial()) }
            throw e
        }
        onBack()
        // Usually this screen is leaving and takes the shrunk look with it. If it stays, as when
        // back only closed something inside it, it grows back rather than staying small.
        scope.launch {
            delay(Motion.SLOW.toLong())
            progress.animateTo(0f, Motion.spatial())
        }
    }
    val backdrop = MaterialTheme.colorScheme.surfaceContainerHighest
    Box(
        modifier
            .fillMaxSize()
            .drawBehind { if (progress.value > 0f) drawRect(backdrop) },
    ) {
        Box(
            Modifier
                .fillMaxSize()
                .graphicsLayer {
                    val p = progress.value.coerceIn(0f, 1f)
                    if (p > 0f) {
                        val scale = 1f - 0.1f * p
                        scaleX = scale
                        scaleY = scale
                        translationX = (if (edge == BackEventCompat.EDGE_RIGHT) -1 else 1) * 8.dp.toPx() * p
                        shape = RoundedCornerShape(28.dp * minOf(1f, p * 4f))
                        clip = true
                    }
                },
        ) { content() }
    }
}
