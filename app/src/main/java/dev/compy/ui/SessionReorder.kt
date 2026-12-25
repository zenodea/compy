package dev.compy.ui

import androidx.compose.animation.core.animate
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LocalPinnableContainer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import dev.compy.rex.ServerConnection
import dev.compy.rex.SessionSummary
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import dev.compy.ui.common.LocalHaptics
import dev.compy.ui.common.Motion
import dev.compy.ui.workspace.moved

/** Where one session's rows are in the list on screen, from the top of its name to the end of its last row. */
internal data class SessionSlot(val id: String, val top: Float, val bottom: Float)

/**
 * One step of a drag: the order after the dragged session's middle, at [centre], passed the
 * middle of the session above or below it, or null when it stays where it is. [slots] are the
 * sessions on screen in the order they're drawn. When that isn't yet the order being shown (the
 * list hasn't been laid out again since the last swap), it waits rather than judge by old places.
 */
internal fun reorderStep(order: List<String>, slots: List<SessionSlot>, dragged: String, centre: Float): List<String>? {
    val shown = slots.map { it.id }
    if (order.filter { it in shown } != shown) return null
    val at = order.indexOf(dragged)
    if (at < 0) return null
    val next = order.getOrNull(at + 1)?.let { id -> slots.firstOrNull { it.id == id } }
    val previous = order.getOrNull(at - 1)?.let { id -> slots.firstOrNull { it.id == id } }
    val swapWith = when {
        next != null && centre > (next.top + next.bottom) / 2 -> at + 1
        previous != null && centre < (previous.top + previous.bottom) / 2 -> at - 1
        else -> return null
    }
    return order.toMutableList().also {
        it[at] = it[swapWith]
        it[swapWith] = dragged
    }
}

/**
 * Moving sessions up and down a server's list by holding one's name and dragging it. The order
 * belongs to the server, the same for every device, so a drop asks Rex to move the session. The
 * list keeps the new order until Rex's own list agrees, so it doesn't jump back in between.
 *
 * The rows are items of a lazy list, so the dragged session is only its name while it moves (its
 * windows come back when it's let go), the others glide round it, and the list scrolls by itself
 * when it's held near the top or bottom.
 */
internal class SessionReorder(private val onMove: (sessionId: String, beforeId: String?) -> Unit) {
    var dragging by mutableStateOf<String?>(null)
        private set
    /** Where the dragged name is drawn, from the top of the list on screen. It follows the finger. */
    var shownTop by mutableFloatStateOf(0f)
        private set
    /** The session just let go of, gliding into its new place, and how far it still has to go. */
    var settling by mutableStateOf<String?>(null)
        private set
    var settleOffset by mutableFloatStateOf(0f)
        private set
    /** The order shown while dragging, and after a drop until the server's list agrees. */
    var pending by mutableStateOf<List<String>?>(null)
        private set
    private var startOrder: List<String> = emptyList()
    /** When the last drag ended, so the tap that ends a long press without moving isn't also a tap. */
    var droppedAt = 0L
        private set

    fun ordered(sessions: List<SessionSummary>): List<SessionSummary> {
        val order = pending ?: return sessions
        val byId = sessions.associateBy { it.id }
        // Sessions started meanwhile go at the end, and ended ones drop out.
        return order.mapNotNull { byId[it] } + sessions.filter { it.id !in order }
    }

    /** How far [id]'s rows are drawn from where the list placed them, given where the list put its name. */
    fun lift(id: String, laidOutTop: Float?): Float = when (id) {
        dragging -> if (laidOutTop == null) 0f else shownTop - laidOutTop
        settling -> settleOffset
        else -> 0f
    }

    fun start(id: String, sessions: List<SessionSummary>, top: Float) {
        startOrder = ordered(sessions).map { it.id }
        pending = startOrder
        settling = null
        dragging = id
        shownTop = top
    }

    /** Moves the dragged name by [dy]. Returns true when it passed a neighbour and swapped places. */
    fun drag(dy: Float, height: Float, slots: List<SessionSlot>): Boolean {
        val id = dragging ?: return false
        shownTop += dy
        val order = pending ?: return false
        val moved = reorderStep(order, slots, id, shownTop + height / 2) ?: return false
        pending = moved
        return true
    }

    /** Lets go. [laidOutTop] is where the list has the name now, which it glides into from where it's drawn. */
    suspend fun end(laidOutTop: Float?) {
        val id = dragging ?: return
        droppedAt = System.currentTimeMillis()
        val from = if (laidOutTop == null) 0f else shownTop - laidOutTop
        dragging = null
        pending?.let { order ->
            if (order == startOrder) pending = null else onMove(id, order.getOrNull(order.indexOf(id) + 1))
        }
        settling = id
        settleOffset = from
        try {
            animate(from, 0f, animationSpec = Motion.spatial()) { value, _ -> settleOffset = value }
        } finally {
            if (settling == id) {
                settling = null
                settleOffset = 0f
            }
        }
    }

    fun cancel() {
        dragging = null
        settling = null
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

/**
 * Draws one of a session's rows lifted and following the finger while the session is dragged, and
 * gliding into place after. [laidOutTop] reads where the list has put the session's name right now.
 */
@Composable
internal fun Modifier.sessionSlot(reorder: SessionReorder, id: String, laidOutTop: () -> Float?): Modifier {
    val lifted = reorder.dragging == id
    val moving = lifted || reorder.settling == id
    val scheme = MaterialTheme.colorScheme
    // A dragged name scrolled far from where it began stays alive, or the drag would end.
    val pinnable = LocalPinnableContainer.current
    DisposableEffect(lifted, pinnable) {
        val handle = if (lifted) pinnable?.pin() else null
        onDispose { handle?.release() }
    }
    return this
        .zIndex(if (moving) 1f else 0f)
        .graphicsLayer {
            if (moving) {
                translationY = reorder.lift(id, laidOutTop())
                shadowElevation = if (lifted) 12.dp.toPx() else 0f
                shape = RoundedCornerShape(16.dp)
                clip = true
            }
            if (lifted) {
                scaleX = 1.02f
                scaleY = 1.02f
            }
        }
        .then(if (lifted) Modifier.clip(RoundedCornerShape(16.dp)).background(scheme.surfaceContainerHigh) else Modifier)
}

/**
 * Hold a session's name, then drag, to move it. Off while the list is filtered by a search.
 * [slots] are this server's sessions on screen, and [laidOutTop] where the list has a session's name.
 */
@Composable
internal fun Modifier.sessionHandle(
    reorder: SessionReorder,
    id: String,
    sessions: List<SessionSummary>,
    enabled: Boolean,
    list: LazyListState,
    slots: () -> List<SessionSlot>,
    laidOutTop: (String) -> Float?,
): Modifier {
    if (!enabled) return this
    val haptics = LocalHaptics.current
    val scope = rememberCoroutineScope()
    val current by rememberUpdatedState(sessions)
    val currentSlots by rememberUpdatedState(slots)
    val edge = with(LocalDensity.current) { 64.dp.toPx() }
    val fastest = with(LocalDensity.current) { 18.dp.toPx() }
    var height by remember { mutableFloatStateOf(0f) }
    // Held near the top or bottom of the list, it scrolls the list, faster the closer to the edge.
    if (reorder.dragging == id) {
        LaunchedEffect(id) {
            while (true) {
                withFrameNanos { }
                val info = list.layoutInfo
                val top = reorder.shownTop
                val bottom = top + height
                val start = info.viewportStartOffset.toFloat()
                val end = info.viewportEndOffset.toFloat()
                val step = when {
                    top < start + edge && list.canScrollBackward -> -fastest * ((start + edge - top) / edge).coerceIn(0f, 1f)
                    bottom > end - edge && list.canScrollForward -> fastest * ((bottom - (end - edge)) / edge).coerceIn(0f, 1f)
                    else -> 0f
                }
                if (step != 0f) {
                    list.scrollBy(step)
                    if (reorder.drag(0f, height, currentSlots())) haptics.tick()
                }
            }
        }
    }
    return pointerInput(reorder, id) {
        detectDragGesturesAfterLongPress(
            onDragStart = {
                height = size.height.toFloat()
                reorder.start(id, current, laidOutTop(id) ?: 0f)
                haptics.lift()
            },
            onDrag = { change, amount ->
                change.consume()
                if (reorder.drag(amount.y, height, currentSlots())) haptics.tick()
            },
            onDragEnd = {
                haptics.drop()
                scope.launch { reorder.end(laidOutTop(id)) }
            },
            onDragCancel = { reorder.cancel() },
        )
    }
}
