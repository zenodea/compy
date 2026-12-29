package dev.compy.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.changedToUp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import dev.compy.ui.common.LocalHaptics
import dev.compy.ui.common.Motion
import kotlin.math.abs

internal fun horizontalIntent(dx: Float, dy: Float) = abs(dx) > 1.5f * abs(dy)

// Watch from the stationary parent. Reject vertical scrolling before consuming any movement.
// With no callbacks (selection mode), swallow sideways drags so they don't become taps.
internal fun Modifier.windowGestures(
    pinned: Boolean = false, onDrag: (Float, Boolean) -> Unit = { _, _ -> }, onRelease: (Float) -> Unit = {},
): Modifier = pointerInput(pinned) {
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        val threshold = minOf(112.dp.toPx(), size.width * 0.36f)
        var claimed = false
        try {
            while (true) {
                val change = awaitPointerEvent().changes.singleOrNull() ?: break
                if (change.id != down.id || change.isConsumed) break
                val delta = change.position - down.position
                if (!claimed) {
                    if (!change.pressed) break
                    if (delta.getDistance() <= viewConfiguration.touchSlop) continue
                    if (!horizontalIntent(delta.x, delta.y)) break
                    claimed = true
                }
                val released = change.changedToUp()
                change.consume()
                if (abs(delta.y) > 48.dp.toPx() && !horizontalIntent(delta.x, delta.y)) break
                if (released) {
                    if (abs(delta.x) >= threshold && horizontalIntent(delta.x, delta.y)) onRelease(delta.x)
                    break
                }
                onDrag(delta.x.coerceIn(-threshold * 1.25f, threshold * 1.25f), abs(delta.x) >= threshold)
            }
        } finally {
            if (claimed) onDrag(0f, false)
        }
    }
}

/** Only release past the detent commits. A fast, short flick or cancelled scroll never closes a window. */
@Composable
internal fun WindowSwipe(pinned: Boolean, onPin: () -> Unit, onClose: () -> Unit, content: @Composable () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val haptics = LocalHaptics.current
    val pin by rememberUpdatedState(onPin)
    val close by rememberUpdatedState(onClose)
    var drag by remember { mutableFloatStateOf(0f) }
    var armed by remember { mutableStateOf(false) }
    val offset by animateFloatAsState(drag, if (drag == 0f) Motion.spatial() else snap(), label = "Window swipe")
    Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).windowGestures(
        pinned,
        onDrag = { distance, ready ->
            if (ready && !armed) haptics.detent()
            armed = ready
            drag = distance
        },
        onRelease = { if (it < 0) close() else pin() },
    )) {
        if (offset != 0f) {
            val left = offset < 0f
            val tint = if (left) scheme.onErrorContainer else scheme.onPrimaryContainer
            val background = if (left) scheme.errorContainer else scheme.primaryContainer
            Box(Modifier.matchParentSize().padding(horizontal = 8.dp, vertical = 1.dp)
                .background(background.copy(alpha = if (armed) 1f else 0.55f), RoundedCornerShape(16.dp)),
                contentAlignment = if (left) AbsoluteAlignment.CenterRight else AbsoluteAlignment.CenterLeft,
            ) {
                Column(Modifier.padding(horizontal = 18.dp), horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center) {
                    Icon(if (left) Icons.Rounded.Close else Icons.Rounded.PushPin, null, Modifier.size(18.dp), tint = tint)
                    Text(if (left) "Close" else if (pinned) "Unpin" else "Pin", style = MaterialTheme.typography.labelSmall, color = tint)
                }
            }
        }
        Box(Modifier.graphicsLayer { translationX = offset }.background(scheme.surfaceContainerLow)) { content() }
    }
}
