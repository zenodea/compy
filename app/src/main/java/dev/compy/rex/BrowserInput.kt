package dev.compy.rex

import dev.compy.term.GhosttyTerminal
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.net.URI
import java.net.URISyntaxException

internal enum class BrowserCommand(val key: RexKey) {
    Back(RexKey.LEFT.copy(mods = "alt")),
    Forward(RexKey.RIGHT.copy(mods = "alt")),
    Reload(RexKey.forChar('r'.code, RexKey.CTRL)),
    Open(RexKey.forChar('l'.code, RexKey.CTRL)),
}

/** Renux's terminal address editor reads ASCII, not UTF-8. Never truncate or strip control bytes. */
internal fun browserAddress(text: String): Boolean {
    if (text.length !in 1..4096 || text.any { it !in '!'..'~' }) return false
    val url = try { URI(text) } catch (_: URISyntaxException) { return false }
    return (url.scheme.equals("https", true) || url.scheme.equals("http", true)) &&
        !url.host.isNullOrEmpty() && url.rawUserInfo == null && !url.rawAuthority.endsWith(':') &&
        (url.port == -1 || url.port in 1..65535)
}

internal fun SessionView?.isBrowserTarget(session: String, block: String): Boolean {
    if (this == null || sessionId != session) return false
    val window = windows.singleOrNull { it.id == activeWindowId } ?: return false
    if (window.focusedBlockId != block || (window.zoomedBlockId != null && window.zoomedBlockId != block)) return false
    val target = window.shownBlocks.singleOrNull { it.id == block } ?: return false
    return target.creator == "dev.renux.web" && target.flavor == "dev.renux.web.browser" && target.hasTerminalUi
}

/** The PTY exists before a local Renux window starts serving Chromium. Only the owner enables these modes. */
internal fun GhosttyTerminal.browserReady(command: BrowserCommand): Boolean = synchronized(lock) {
    render(false, meta[GhosttyTerminal.META_ABOVE])
    meta[GhosttyTerminal.META_ALT] != 0 && meta[GhosttyTerminal.META_MOUSE] != 0 && meta[GhosttyTerminal.META_BRACKETED] != 0 &&
        (command != BrowserCommand.Open || (meta[GhosttyTerminal.META_COLS] >= 18 && meta[GhosttyTerminal.META_ROWS] >= 2))
}

/** A block.event acknowledgement means Rex got the key, not that Renux is taking an address. */
internal fun addressShown(meta: IntArray, cells: IntArray, address: String): Boolean {
    val cols = meta[GhosttyTerminal.META_COLS]
    val rows = meta[GhosttyTerminal.META_ROWS]
    if (cols < 18 || rows < 2 || cols.toLong() * rows > cells.size / GhosttyTerminal.CELL_INTS) return false
    // Renux leaves one cell blank at the right and shows only the end of a long address.
    val hint = "URL (HTTP/S) > ${address.takeLast(cols - 17)}_"
    val start = (rows - 1) * cols
    return (0 until cols).all { i ->
        val code = cells[(start + i) * GhosttyTerminal.CELL_INTS]
        if (i < hint.length) code == hint[i].code else code == 0 || code == ' '.code
    }
}

/** Pin the whole gesture to one socket and block. Direct events bypass Lua key bindings. Never replay. */
internal suspend fun RexControl.browserInput(
    session: String, block: String, terminal: GhosttyTerminal, command: BrowserCommand, address: String,
    current: () -> Boolean,
) {
    if (command == BrowserCommand.Open) require(browserAddress(address))
    suspend fun send(type: String, payload: JsonObject, expected: String? = null) {
        val view = parseView(call("session.view", buildJsonObject { put("session_id", session) }))
        check(view.isBrowserTarget(session, block))
        while (true) {
            check(current() && terminal.browserReady(command))
            if (expected == null || synchronized(terminal.lock) { addressShown(terminal.meta, terminal.cells, expected) }) break
            delay(40)
        }
        call("block.event", buildJsonObject {
            put("session_id", session)
            put("block_id", block)
            put("event", buildJsonObject {
                put("type", type)
                put("payload", payload)
            })
        })
    }

    withTimeout(6_000) {
        send("key", command.key.toJson())
        if (command == BrowserCommand.Open) {
            send("paste", buildJsonObject { put("text", address) }, expected = "")
            send("key", RexKey.ENTER.toJson(), expected = address)
        }
    }
}
