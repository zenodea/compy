package dev.compy.ui.workspace

import android.content.res.Configuration
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalConfiguration
import dev.compy.rex.LayoutNode
import dev.compy.rex.SessionView
import dev.compy.rex.WindowView
import dev.compy.ui.common.RenameDialog
import dev.compy.ui.common.undoClose

/** A command the palette lists under "This terminal": its title, more words to find it by, and what it does. */
internal data class PaletteCommand(val title: String, val search: String, val first: Boolean = false, val run: () -> Unit)

/** Which name the palette asked to change. */
enum class RenameWhat { Window, Session }

/** Layout sums for the pane commands. Plain functions, so they can be tested. */
internal object PaneMoves {
    /** One border to move: the split between [beforeId]'s side and [afterId]'s side gets [ratio]. */
    data class Border(val horizontal: Boolean, val beforeId: String, val afterId: String, val ratio: Float)

    /**
     * The borders to move so panes side by side share their row evenly, and panes stacked share
     * their column, as tmux's even layouts do. Borders already in place are left alone.
     */
    fun balance(node: LayoutNode?): List<Border> {
        val split = node as? LayoutNode.Split ?: return emptyList()
        val before = count(split.before, split.horizontal)
        val after = count(split.after, split.horizontal)
        val ratio = before.toFloat() / (before + after)
        val here = if (kotlin.math.abs(ratio - split.ratio) < 0.01f) {
            emptyList()
        } else {
            listOf(Border(split.horizontal, firstBlock(split.before), firstBlock(split.after), ratio))
        }
        return here + balance(split.before) + balance(split.after)
    }

    /** How many panes share a row (or a column, when not [horizontal]) under a node. */
    private fun count(node: LayoutNode, horizontal: Boolean): Int =
        if (node is LayoutNode.Split && node.horizontal == horizontal) count(node.before, horizontal) + count(node.after, horizontal) else 1

    private fun firstBlock(node: LayoutNode): String = when (node) {
        is LayoutNode.Leaf -> node.blockId
        is LayoutNode.Split -> firstBlock(node.before)
    }

    /** Side by side when a pane is at least as wide as it is tall, so both halves stay usable. */
    fun bestFitSideBySide(widthPx: Int, heightPx: Int): Boolean = widthPx >= heightPx
}

/**
 * The palette's commands for finding your way and moving panes about: going anywhere, undoing a
 * close, splitting in any direction, floating, balancing, moving a pane to another window,
 * renaming, copying a pane's id and muting a window's alerts.
 */
@Composable
internal fun paneCommands(
    controller: WorkspaceController,
    window: WindowView?,
    onGoTo: () -> Unit,
    onRename: (RenameWhat) -> Unit,
    onMessage: (String) -> Unit,
): List<PaletteCommand> {
    val connection = controller.connection
    val session = controller.sessionId
    val focused = controller.focusedBlockId
    val view = connection.views.value[session]
    val portrait = LocalConfiguration.current.orientation != Configuration.ORIENTATION_LANDSCAPE
    val muted = window?.id?.let { it in controller.app.settings.value.mutedTabs } == true
    val canUndo = connection.undo.available.value
    return buildList {
        fun add(title: String, search: String, first: Boolean = false, run: () -> Unit) = add(PaletteCommand(title, search, first, run))
        add("Go to anything", "switch jump find open session tab window pane search", first = true, run = onGoTo)
        if (canUndo) {
            add("Undo close", "reopen restore bring back closed pane tab window session", first = true) {
                undoClose(controller.app, connection, onMessage)
            }
        }
        if (focused != null && window != null) {
            add("Split left", "pane new") { connection.newSplit(session, focused, horizontal = true, before = true, onError = onMessage) }
            add("Split up", "pane new above") { connection.newSplit(session, focused, horizontal = false, before = true, onError = onMessage) }
            add("Split best fit", "pane new auto longer side") {
                val shown = controller.focusedView()
                val sideBySide = if (shown != null && shown.width > 0) PaneMoves.bestFitSideBySide(shown.width, shown.height) else !portrait
                connection.newSplit(session, focused, horizontal = sideBySide, onError = onMessage)
            }
            val layer = window.layerOf(focused)
            val tiled = window.tiledLayer?.blocks.orEmpty()
            if (layer?.floating == true) {
                tiled.firstOrNull()?.let { anchor ->
                    add("Dock pane", "unfloat un-float tile layout") {
                        connection.moveBlock(session, focused, anchor.id, horizontal = !portrait, before = false, onError = onMessage)
                    }
                }
                add("Minimize pane", "floating hide tray") { controller.minimizeLayer(layer.id, true) }
            } else if (tiled.size > 1) {
                add("Float pane", "floating popup layer overlay") { connection.floatBlock(session, focused, nextFloatBounds(window), onMessage) }
            }
            val borders = PaneMoves.balance(window.tiledLayer?.layout)
            if (borders.isNotEmpty()) {
                add("Balance splits", "even equal sizes layout resize panes") {
                    borders.forEach { connection.resizePane(session, it.horizontal, it.beforeId, it.afterId, it.ratio) }
                }
            }
            if (window.blocks.size > 1) {
                add("Move pane to a new window", "tab break out own") { connection.placeInNewWindow(session, focused, onMessage) }
            }
            val windows = view?.windows.orEmpty()
            val names = windows.map { it.displayTitle(connection.titles.value) }
            windows.forEachIndexed { index, other ->
                if (other.id == window.id) return@forEachIndexed
                val anchor = other.focusedBlockId ?: other.tiledLayer?.blocks?.firstOrNull()?.id ?: return@forEachIndexed
                // The palette tells its rows apart by title, so two windows of one name need more.
                val name = names[index].let { if (names.count { n -> n == it } > 1) "$it (window ${index + 1})" else it }
                add("Move pane to $name", "tab window join send") {
                    connection.moveBlock(session, focused, anchor, horizontal = !portrait, before = false, onError = onMessage)
                }
            }
            add("Copy pane id", "block id identifier") {
                controller.copy(focused)
                onMessage("Copied the pane's id")
            }
        }
        if (window != null) {
            add("Rename window", "tab title label name") { onRename(RenameWhat.Window) }
            add(if (muted) "Unmute this window" else "Mute this window", "tab alerts notifications quiet silence attention") {
                controller.app.setTabMuted(connection, window, !muted)
                onMessage(if (muted) "Alerts from this window are back on" else "This window won't alert you")
            }
        }
        add("Rename session", "title label name") { onRename(RenameWhat.Session) }
    }
}

/** The rename dialog the palette opens, shown by the workspace once the palette has closed. */
@Composable
internal fun PaletteRenameDialog(
    controller: WorkspaceController,
    view: SessionView?,
    window: WindowView?,
    what: RenameWhat,
    onDone: () -> Unit,
    onMessage: (String) -> Unit,
) {
    val connection = controller.connection
    val session = controller.sessionId
    val isWindow = what == RenameWhat.Window
    RenameDialog(
        title = if (isWindow) "Rename window" else "Rename session",
        initial = if (isWindow) window?.label.orEmpty() else view?.label.orEmpty(),
        onDismiss = onDone,
    ) { label ->
        onDone()
        if (isWindow) {
            window?.let { connection.renameWindow(session, it.id, label, onMessage) }
        } else {
            connection.renameSession(session, label, onMessage)
        }
    }
}
