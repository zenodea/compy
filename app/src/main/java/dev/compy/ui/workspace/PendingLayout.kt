package dev.compy.ui.workspace

import dev.compy.rex.SessionView
import dev.compy.rex.WindowView

/**
 * What the person just asked for in a session that the server hasn't shown back yet: another
 * window, another pane, a zoom, a floating pane put away or brought back.
 *
 * The screen shows these at once, laid over the server's view, so a tap answers in the frame it
 * lands instead of a round trip later. Each one goes when a newer view from the server agrees with
 * it, or when the controller gives up on it. A change only counts as agreed by a view newer than
 * the one it was asked on, so a view that was already on its way can't settle it early and make
 * the screen jump back for a moment.
 */
internal data class PendingLayout(val changes: List<Change> = emptyList()) {

    sealed interface Kind {
        /** Changes of the same slot replace each other: only the newest tap counts. */
        val slot: String

        data class Window(val windowId: String) : Kind {
            override val slot get() = "window"
        }

        data class Focus(val windowId: String, val blockId: String) : Kind {
            override val slot get() = "focus:$windowId"
        }

        /** [blockId] null shows every pane again. */
        data class Zoom(val windowId: String, val blockId: String?) : Kind {
            override val slot get() = "zoom:$windowId"
        }

        data class Minimize(val windowId: String, val layerId: String, val minimized: Boolean) : Kind {
            override val slot get() = "layer:$layerId"
        }
    }

    /** [since] is the revision of the view it was asked on; [answered] once the server said yes. */
    data class Change(val token: Long, val kind: Kind, val since: Long, val answered: Boolean = false)

    fun isEmpty() = changes.isEmpty()

    operator fun get(token: Long): Change? = changes.firstOrNull { it.token == token }

    fun with(kind: Kind, token: Long, since: Long) =
        PendingLayout(changes.filterNot { it.kind.slot == kind.slot } + Change(token, kind, since))

    fun answered(token: Long): PendingLayout =
        if (this[token] == null) this else PendingLayout(changes.map { if (it.token == token) it.copy(answered = true) else it })

    fun without(token: Long): PendingLayout =
        if (this[token] == null) this else PendingLayout(changes.filterNot { it.token == token })

    /** Drops what [view] now shows, or what no longer exists to change. The same object when nothing goes. */
    fun settledBy(view: SessionView?): PendingLayout {
        if (view == null || changes.isEmpty()) return this
        val left = changes.filterNot { gone(view, it.kind) || (view.revision > it.since && agrees(view, it.kind)) }
        return if (left.size == changes.size) this else PendingLayout(left)
    }

    /** [view] as it will look once the server has done what was asked. */
    fun applyTo(view: SessionView?, requestedWindow: String? = null): SessionView? {
        if (view == null) return null
        val shown = changes.fold(view) { shown, change -> apply(shown, change.kind) }
        // A tap waiting for a connection is newer than any layout sent to Rex.
        return if (requestedWindow == null) shown else apply(shown, Kind.Window(requestedWindow))
    }

    private companion object {
        fun SessionView.window(id: String): WindowView? = windows.firstOrNull { it.id == id }

        fun WindowView.has(blockId: String) = blocks.any { it.id == blockId }

        fun gone(view: SessionView, kind: Kind): Boolean = when (kind) {
            is Kind.Window -> view.window(kind.windowId) == null
            is Kind.Focus -> view.window(kind.windowId)?.has(kind.blockId) != true
            is Kind.Zoom -> view.window(kind.windowId)?.let { w -> kind.blockId != null && !w.has(kind.blockId) } ?: true
            is Kind.Minimize -> view.window(kind.windowId)?.layers?.none { it.id == kind.layerId } ?: true
        }

        fun agrees(view: SessionView, kind: Kind): Boolean = when (kind) {
            is Kind.Window -> view.activeWindowId == kind.windowId
            is Kind.Focus -> view.window(kind.windowId)?.focusedBlockId == kind.blockId
            is Kind.Zoom -> view.window(kind.windowId)?.zoomedBlockId == kind.blockId
            is Kind.Minimize -> view.window(kind.windowId)?.layers?.firstOrNull { it.id == kind.layerId }?.minimized == kind.minimized
        }

        fun SessionView.changing(windowId: String, change: (WindowView) -> WindowView) =
            copy(windows = windows.map { if (it.id == windowId) change(it) else it })

        fun apply(view: SessionView, kind: Kind): SessionView {
            if (gone(view, kind)) return view
            return when (kind) {
                is Kind.Window -> view.copy(activeWindowId = kind.windowId)
                is Kind.Focus -> view.changing(kind.windowId) { it.copy(focusedBlockId = kind.blockId) }
                is Kind.Zoom -> view.changing(kind.windowId) { it.copy(zoomedBlockId = kind.blockId) }
                is Kind.Minimize -> view.changing(kind.windowId) { w ->
                    val layer = w.layers.first { it.id == kind.layerId }
                    w.copy(
                        layers = w.layers.map { if (it.id == kind.layerId) it.copy(minimized = kind.minimized) else it },
                        // Rex gives a floating pane the keyboard when it comes back.
                        focusedBlockId = if (kind.minimized) w.focusedBlockId else layer.blocks.firstOrNull()?.id ?: w.focusedBlockId,
                    )
                }
            }
        }
    }
}
