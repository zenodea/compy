package dev.compy.rex

import dev.compy.term.GhosttyTerminal
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

internal enum class BrowserCommand(val key: RexKey) {
    Back(RexKey.LEFT.copy(mods = "alt")),
    Forward(RexKey.RIGHT.copy(mods = "alt")),
    Reload(RexKey.forChar('r'.code, RexKey.CTRL)),
    Open(RexKey.forChar('l'.code, RexKey.CTRL)),
}

internal fun SessionView?.isBrowserTarget(session: String, block: String): Boolean {
    if (this == null || sessionId != session) return false
    val window = windows.singleOrNull { it.id == activeWindowId } ?: return false
    if (window.focusedBlockId != block || (window.zoomedBlockId != null && window.zoomedBlockId != block)) return false
    val target = window.shownBlocks.singleOrNull { it.id == block } ?: return false
    return target.creator == "dev.renux.web" && target.windowType == WindowType.Web && target.hasTerminalUi
}

/** The PTY exists before a local Renux window starts serving Chromium. Only the owner enables these modes. */
internal fun GhosttyTerminal.browserReady(command: BrowserCommand): Boolean = synchronized(lock) {
    render(false, meta[GhosttyTerminal.META_ABOVE])
    meta[GhosttyTerminal.META_ALT] != 0 && meta[GhosttyTerminal.META_MOUSE] != 0 && meta[GhosttyTerminal.META_BRACKETED] != 0 &&
        (command != BrowserCommand.Open || (meta[GhosttyTerminal.META_COLS] >= 18 && meta[GhosttyTerminal.META_ROWS] >= 2))
}

/** Only send one shortcut. A shared address prompt can disappear before a subsequent paste or Enter. */
internal suspend fun RexControl.browserInput(session: String, block: String, command: BrowserCommand, current: () -> Boolean) {
    val view = parseView(call("session.view", buildJsonObject { put("session_id", session) }))
    check(view.isBrowserTarget(session, block) && current())
    call("block.event", buildJsonObject {
        put("session_id", session)
        put("block_id", block)
        put("event", buildJsonObject {
            put("type", "key")
            put("payload", command.key.toJson())
        })
    })
}
