package dev.compy

import androidx.compose.runtime.mutableStateMapOf

internal data class WindowKey(val serverId: String, val sessionId: String, val windowId: String)

/** Local reminders, independent of Rex's pane activity and agent status. */
internal class UnreadWindows {
    private val marks = mutableStateMapOf<WindowKey, Unit>()
    private var current: WindowKey? = null

    operator fun contains(key: WindowKey) = key in marks

    fun toggle(key: WindowKey) {
        if (key in marks) marks.remove(key) else marks[key] = Unit
    }

    fun leave() {
        current = null
    }

    fun visit(key: WindowKey) {
        // Recreating the workspace or focusing another pane isn't a return visit.
        if (current == key) return
        current = key
        marks.remove(key)
    }
}
