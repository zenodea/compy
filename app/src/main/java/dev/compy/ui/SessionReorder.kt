package dev.compy.ui

import android.view.HapticFeedbackConstants
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import dev.compy.rex.ServerConnection
import dev.compy.rex.SessionSummary
import kotlinx.coroutines.delay

/**
 * Moving sessions up and down a server's list by holding one's name and dragging it. The order
 * belongs to the server, the same for every device, so a drop asks Rex to move the session. The
 * list keeps the new order until Rex's own list agrees, so it doesn't jump back in between.
 */
internal class SessionReorder(private val onMove: (sessionId: String, beforeId: String?) -> Unit) {
    var dragging by mutableStateOf<String?>(null)
        private set
    var offset by mutableFloatStateOf(0f)
        private set
    /** The order shown while dragging, and after a drop until the server's list agrees. */
    var pending by mutableStateOf<List<String>?>(null)
        private set
    private var startOrder: List<String> = emptyList()
    /** Each session's top and height in the list, as last laid out. */
    private val bounds = HashMap<String, Pair<Float, Float>>()

    fun ordered(sessions: List<SessionSummary>): List<SessionSummary> {
        val order = pending ?: return sessions
        val byId = sessions.associateBy { it.id }
        // Sessions started meanwhile go at the end, and ended ones drop out.
        return order.mapNotNull { byId[it] } + sessions.filter { it.id !in order }
    }

    fun laidOut(id: String, top: Float, height: Float) {
        // The dragged one is drawn moved, and its place is kept by hand below.
        if (id != dragging) bounds[id] = top to height
    }

    fun start(id: String, sessions: List<SessionSummary>) {
        startOrder = ordered(sessions).map { it.id }
        pending = startOrder
        dragging = id
        offset = 0f
    }

    /** Moves the dragged session by [dy]. Returns true when it passed a neighbour and swapped places. */
    fun drag(dy: Float): Boolean {
        val id = dragging ?: return false
        val order = pending?.toMutableList() ?: return false
        offset += dy
        val at = order.indexOf(id)
        val (top, height) = bounds[id] ?: return false
        val middle = top + offset + height / 2
        val next = order.getOrNull(at + 1)?.let { n -> bounds[n]?.let { n to it } }
        val previous = order.getOrNull(at - 1)?.let { p -> bounds[p]?.let { p to it } }
        if (next != null && middle > next.second.first + next.second.second / 2) {
            val (nextId, nextBounds) = next
            order[at] = nextId
            order[at + 1] = id
            bounds[nextId] = top to nextBounds.second
            bounds[id] = top + nextBounds.second to height
            offset -= nextBounds.second
        } else if (previous != null && middle < previous.second.first + previous.second.second / 2) {
            val (previousId, previousBounds) = previous
            order[at] = previousId
            order[at - 1] = id
            bounds[id] = previousBounds.first to height
            bounds[previousId] = previousBounds.first + height to previousBounds.second
            offset += previousBounds.second
        } else {
            return false
        }
        pending = order
        return true
    }

    fun end() {
        val id = dragging ?: return
        dragging = null
        offset = 0f
        val order = pending ?: return
        if (order == startOrder) {
            pending = null
            return
        }
        onMove(id, order.getOrNull(order.indexOf(id) + 1))
    }

    fun cancel() {
        dragging = null
        offset = 0f
        pending = null
    }

    /** The server's list changed: once it matches what was dropped, show it as it is. */
    fun serverOrder(ids: List<String>) {
        val order = pending ?: return
        if (dragging == null && ids.filter { it in order } == order.filter { it in ids }) pending = null
    }

    fun giveUp() {
        if (dragging == null) pending = null
    }
}

@Composable
internal fun rememberSessionReorder(connection: ServerConnection, sessions: List<SessionSummary>, onMessage: (String) -> Unit): SessionReorder {
    val reorder = remember(connection) {
        SessionReorder { id, before -> connection.moveSession(id, before) { message -> onMessage(message) } }
    }
    LaunchedEffect(sessions) { reorder.serverOrder(sessions.map { it.id }) }
    // A move Rex refused, or one whose news never came, shouldn't hold the list in place.
    LaunchedEffect(reorder.pending, reorder.dragging) {
        if (reorder.pending != null && reorder.dragging == null) {
            delay(4_000)
            reorder.giveUp()
        }
    }
    return reorder
}

/** Where a session sits in the list, drawn lifted and following the finger while it's dragged. */
@Composable
internal fun Modifier.sessionSlot(reorder: SessionReorder, id: String): Modifier {
    val lifted = reorder.dragging == id
    val scheme = MaterialTheme.colorScheme
    return this
        .zIndex(if (lifted) 1f else 0f)
        .onGloballyPositioned { reorder.laidOut(id, it.positionInParent().y, it.size.height.toFloat()) }
        .graphicsLayer {
            translationY = if (lifted) reorder.offset else 0f
            if (lifted) {
                scaleX = 1.02f
                scaleY = 1.02f
                shadowElevation = 12.dp.toPx()
                shape = RoundedCornerShape(16.dp)
                clip = true
            }
        }
        .then(if (lifted) Modifier.clip(RoundedCornerShape(16.dp)).background(scheme.surfaceContainerHigh) else Modifier)
}

/** Hold a session's name, then drag, to move it. Off while the list is filtered by a search. */
@Composable
internal fun Modifier.sessionHandle(reorder: SessionReorder, id: String, sessions: List<SessionSummary>, enabled: Boolean): Modifier {
    if (!enabled) return this
    val view = LocalView.current
    return pointerInput(reorder, id, sessions) {
        detectDragGesturesAfterLongPress(
            onDragStart = {
                reorder.start(id, sessions)
                view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            },
            onDrag = { change, amount ->
                change.consume()
                if (reorder.drag(amount.y)) view.performHapticFeedback(HapticFeedbackConstants.SEGMENT_TICK)
            },
            onDragEnd = {
                reorder.end()
                view.performHapticFeedback(HapticFeedbackConstants.GESTURE_END)
            },
            onDragCancel = { reorder.cancel() },
        )
    }
}
