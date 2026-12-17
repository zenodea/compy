package dev.compy.rex

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Panes and floating panes this phone has just asked Rex to close or minimize. They leave the
 * screen at once and the rest of the window takes their room, instead of everything waiting for
 * Rex to answer. Each one is let go when the screen sees Rex's answer, when the request fails, or
 * after a few seconds, so one Rex never acted on comes back rather than staying hidden.
 */
class ClosingPanes(private val scope: CoroutineScope) {
    private val _ids = MutableStateFlow<Set<String>>(emptySet())
    /** Block ids of closing panes and layer ids of closing or minimizing floating panes. */
    val ids: StateFlow<Set<String>> = _ids.asStateFlow()
    private val timers = HashMap<String, Job>()

    fun start(id: String) {
        _ids.update { it + id }
        synchronized(timers) {
            timers.remove(id)?.cancel()
            timers[id] = scope.launch {
                delay(GIVE_UP_MS)
                _ids.update { it - id }
            }
        }
    }

    /** Rex has answered, or the request failed: [id] goes back to showing what Rex says. */
    fun end(id: String) {
        if (id !in _ids.value) return
        _ids.update { it - id }
        synchronized(timers) { timers.remove(id)?.cancel() }
    }

    private companion object {
        const val GIVE_UP_MS = 4_000L
    }
}

/**
 * The layout as it will be once the panes [gone] are closed: each one's neighbour takes its room,
 * as Rex does. Null when nothing is left.
 */
fun LayoutNode.without(gone: Set<String>): LayoutNode? {
    if (gone.isEmpty()) return this
    return when (this) {
        is LayoutNode.Leaf -> takeUnless { blockId in gone }
        is LayoutNode.Split -> {
            val first = before.without(gone)
            val second = after.without(gone)
            when {
                first == null -> second
                second == null -> first
                first === before && second === after -> this
                else -> copy(before = first, after = second)
            }
        }
    }
}
