package dev.compy.rex

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlin.math.floor

/** A rectangle in fractions of a window's width and height. */
data class FractionRect(val x: Float, val y: Float, val w: Float, val h: Float)

/**
 * A floating layer's bounds as sent to the server, which refuses any that don't fit the window. A
 * float's rounding can push an edge just past 1, so these stay a hair inside it.
 */
internal fun layerBounds(r: FractionRect): List<Double> {
    fun down(v: Float) = floor(v.toDouble() * BOUNDS_STEPS) / BOUNDS_STEPS
    val x = down(r.x).coerceIn(0.0, 0.9)
    val y = down(r.y).coerceIn(0.0, 0.9)
    val margin = 1.0 / BOUNDS_STEPS
    return listOf(x, y, down(r.w).coerceAtMost(1.0 - x - margin), down(r.h).coerceAtMost(1.0 - y - margin))
}

private const val BOUNDS_STEPS = 10_000.0

data class SessionSummary(val id: String, val label: String)

enum class WindowType(val flavor: String, val title: String) {
    Shell("com.superlogical.terminal.shell", "Terminal"),
    Yazi("dev.renux.yazi.browser", "Yazi"),
    Nvim("dev.renux.nvim.editor", "Neovim"),
    Lazygit("dev.renux.lazygit.repository", "Lazygit"),
    Browser("com.superlogical.fs.browser", "File browser"),
    Viewer("com.superlogical.viewer.file", "File viewer"),
    Markdown("dev.renux.markdown.document", "Markdown"),
    System("dev.renux.system.monitor", "System monitor"),
    Web("dev.renux.web.browser", "Browser"),
}

internal fun windowTypes(result: JsonElement?): List<WindowType> {
    val flavors = result.obj()?.get("creators").arr().orEmpty().flatMap { creator ->
        val info = creator.obj() ?: return@flatMap emptyList()
        val availability = info["availability"].obj()?.get("state").str()
        if (availability != null && availability != "available") return@flatMap emptyList()
        info["flavors"].arr().orEmpty().mapNotNull { it.obj()?.get("flavor").str() }
    }
    return WindowType.entries.filter { it.flavor in flavors }
}

data class BlockInfo(
    val id: String,
    val label: String,
    val creator: String,
    val flavor: String,
    val owner: String?,
    private val terminalUi: Boolean = false,
) {
    val windowType get() = WindowType.entries.firstOrNull { it.flavor == flavor }
    val isShell get() = creator.endsWith(".terminal")
    // Older sessions omit ui for shells.
    val hasTerminalUi get() = isShell || terminalUi
    // Markdown interprets ordinary letters (including q) as commands; browser input can target a page.
    val acceptsSharedText get() = hasTerminalUi && windowType != WindowType.Markdown && windowType != WindowType.Web
}

sealed interface LayoutNode {
    val rect: FractionRect

    data class Leaf(override val rect: FractionRect, val blockId: String) : LayoutNode

    data class Split(
        override val rect: FractionRect,
        val splitId: String,
        val horizontal: Boolean,
        val ratio: Float,
        val before: LayoutNode,
        val after: LayoutNode,
    ) : LayoutNode
}

data class LayerView(
    val id: String,
    val floating: Boolean,
    val minimized: Boolean,
    val bounds: FractionRect,
    val layout: LayoutNode?,
    val blocks: List<BlockInfo>,
) {
    /** This layer on its own, for interface parts that show a window's icon and title. */
    fun asWindow() = WindowView(id, "", blocks.firstOrNull()?.id, null, listOf(this))
}

/** A block that keeps running outside every window, shown like a window of its own. */
fun BlockInfo.asWindow() = WindowView(
    id, label, id, null,
    listOf(LayerView(id, floating = false, minimized = false, FractionRect(0f, 0f, 1f, 1f), LayoutNode.Leaf(FractionRect(0f, 0f, 1f, 1f), id), listOf(this))),
)

data class WindowView(
    val id: String,
    val label: String,
    val focusedBlockId: String?,
    val zoomedBlockId: String?,
    val layers: List<LayerView>,
) {
    val blocks: List<BlockInfo> get() = layers.flatMap { it.blocks }
    val focusedBlock: BlockInfo? get() = if (focusedBlockId == null) blocks.firstOrNull() else blocks.firstOrNull { it.id == focusedBlockId }

    /** Blocks that can be seen, leaving out those in minimized floating layers. */
    val shownBlocks: List<BlockInfo> get() = layers.filterNot { it.minimized }.flatMap { it.blocks }

    val tiledLayer: LayerView? get() = layers.firstOrNull { !it.floating }
    val floatingLayers: List<LayerView> get() = layers.filter { it.floating }
    val minimizedLayers: List<LayerView> get() = layers.filter { it.floating && it.minimized }

    fun layerOf(blockId: String): LayerView? = layers.firstOrNull { l -> l.blocks.any { it.id == blockId } }
    fun isShell(blockId: String?) = layers.any { layer -> layer.blocks.any { it.id == blockId && it.isShell } }

    /** The window's label, unless Rex generated it, when the program's own title says more. */
    fun displayTitle(titles: Map<String, String>): String {
        val generated = label.isEmpty() || GENERATED_LABEL.matches(label)
        if (!generated) return label
        val block = focusedBlock ?: blocks.firstOrNull() ?: return "Window"
        return titles[block.id]?.ifEmpty { null } ?: block.label.ifEmpty { null }
            ?: block.windowType?.takeUnless { it == WindowType.Shell }?.title
            ?: "Window"
    }

    private companion object {
        val GENERATED_LABEL = Regex("Window [0-9a-f]{8}")
    }
}

data class SessionView(
    val revision: Long,
    val sessionId: String,
    val label: String,
    val activeWindowId: String?,
    val windows: List<WindowView>,
) {
    val activeWindow: WindowView? get() = windows.firstOrNull { it.id == activeWindowId } ?: windows.firstOrNull()
    fun windowOf(blockId: String) = windows.firstOrNull { w -> w.blocks.any { it.id == blockId } }
    fun isShell(blockId: String) = windows.any { it.isShell(blockId) }
}

private val VERSION_NAME = Regex("""\d+(\.\d+)+""")

/**
 * What a pane runs, as `name` or `name/script`, from what the host says about its foreground
 * process. An interpreter's script says more than its name, so node running claude counts as claude.
 */
fun programName(process: String, argv0: String?, invokedPath: String?, script: String?): String {
    val called = argv0?.substringAfterLast('/')?.takeIf { it.isNotBlank() }
    // Claude Code's native build runs as a file named after its version, such as 2.1.319.
    val name = if (VERSION_NAME.matches(process)) called ?: process else process
    // A program that renames itself, as Pi does under node, is known only by the name it took.
    val renamed = called?.takeIf { it != name && it != invokedPath?.substringAfterLast('/') }
    val part = script?.substringAfterLast('/')?.takeIf { it.isNotBlank() } ?: renamed
    return listOfNotNull(name, part).joinToString("/")
}

/** What a program in a terminal last reported with OSC 7501. */
data class ProgramStatus(
    val state: String,
    val kind: String?,
    val app: String?,
    val message: String?,
    /** Percent complete, when the program reports it. */
    val progress: Int? = null,
    /** When the report arrived, by the server's clock, as an RFC 3339 timestamp. */
    val updatedAt: String? = null,
    /** The program's own short name for what it is doing, such as a task's name. */
    val task: String? = null,
    /** When this state began, on the phone's clock since it started, or 0 before that is known. */
    val since: Long = 0,
    /** A paste targets the whole pane, not an individual status record. */
    val ambiguousReply: Boolean = false,
) {
    val isBlocked get() = state == "blocked"
    val isWorking get() = state == "working"
    val isDone get() = state == "done"
    val isError get() = state == "error"

    /** What a blocked program is waiting for, to follow its name: "needs your permission". */
    val blockedReason: String
        get() = when (kind) {
            "permission" -> "needs your permission"
            "question" -> "has a question"
            "auth" -> "needs a password"
            else -> "needs you"
        }
}

data class HostEntry(val id: String, val label: String, val endpoint: String)

class RexError(val code: String, message: String, val status: Int) : Exception(message)

internal fun JsonElement?.obj(): JsonObject? = this as? JsonObject
internal fun JsonElement?.arr(): JsonArray? = this as? JsonArray
internal fun JsonElement?.str(): String? =
    (this as? JsonPrimitive)?.takeIf { it !is JsonNull && it.isString }?.content
internal fun JsonElement?.int(): Int? = (this as? JsonPrimitive)?.takeIf { it !is JsonNull }?.intOrNull
internal fun JsonElement?.long(): Long? = (this as? JsonPrimitive)?.takeIf { it !is JsonNull }?.longOrNull
internal fun JsonElement?.float(): Float? = (this as? JsonPrimitive)?.takeIf { it !is JsonNull }?.doubleOrNull?.toFloat()
internal fun JsonElement?.bool(): Boolean? = (this as? JsonPrimitive)?.takeIf { it !is JsonNull }?.booleanOrNull

private fun rectOf(e: JsonElement?): FractionRect {
    val a = e.arr()
    if (a == null || a.size < 4) return FractionRect(0f, 0f, 1f, 1f)
    return FractionRect(a[0].float() ?: 0f, a[1].float() ?: 0f, a[2].float() ?: 1f, a[3].float() ?: 1f)
}

internal fun parseLayout(e: JsonElement?): LayoutNode? {
    val o = e.obj() ?: return null
    val rect = rectOf(o["rect"])
    val split = o["split"].obj()
    if (split != null) {
        val before = parseLayout(split["before"]) ?: return parseLayout(split["after"])
        val after = parseLayout(split["after"]) ?: return before
        return LayoutNode.Split(
            rect = rect,
            splitId = split["split_id"].str().orEmpty(),
            // The docs say to draw an unknown direction as horizontal.
            horizontal = split["direction"].str() != "vertical",
            ratio = split["ratio"].float() ?: 0.5f,
            before = before,
            after = after,
        )
    }
    val block = o["block_id"].str() ?: return null
    return LayoutNode.Leaf(rect, block)
}

internal fun parseView(e: JsonElement?): SessionView? {
    val o = e.obj() ?: return null
    return SessionView(
        revision = o["revision"].long() ?: 0,
        sessionId = o["session_id"].str() ?: return null,
        label = o["label"].str().orEmpty(),
        activeWindowId = o["active_window_id"].str(),
        windows = o["windows"].arr().orEmpty().mapNotNull { w ->
            val win = w.obj() ?: return@mapNotNull null
            WindowView(
                id = win["window_id"].str() ?: return@mapNotNull null,
                label = win["label"].str().orEmpty(),
                focusedBlockId = win["focused_block_id"].str(),
                zoomedBlockId = win["zoomed_block_id"].str(),
                layers = win["layers"].arr().orEmpty().mapNotNull { parseLayer(it) },
            )
        },
    )
}

/** The blocks in a session.list_blocks reply that aren't in a window. */
internal fun parseDetachedBlocks(e: JsonElement?): List<BlockInfo> =
    e.arr().orEmpty().mapNotNull { b ->
        val block = b.obj() ?: return@mapNotNull null
        // The docs say to treat a placement we don't recognize like detached.
        if (block["placement"].str() == "placed") return@mapNotNull null
        // The terminal that sets a host up for chat is the app's own, and gone in seconds.
        if (block["label"].str() == HOST_INSTALL_LABEL) return@mapNotNull null
        // A tunnel, such as a port forward, has nothing to show as a pane.
        if (block["creator_name"].str() == "com.superlogical.tunnel") return@mapNotNull null
        parseBlock(block)
    }

private fun parseBlock(block: JsonObject): BlockInfo? = BlockInfo(
    id = block["block_id"].str() ?: return null,
    label = block["label"].str().orEmpty(),
    creator = block["creator_name"].str().orEmpty(),
    flavor = block["flavor"].str().orEmpty(),
    owner = block["owner"].str(),
    terminalUi = block["ui"].arr().orEmpty().any { it.str() == "terminal" },
)

private fun parseLayer(e: JsonElement?): LayerView? {
    val l = e.obj() ?: return null
    return LayerView(
        id = l["layer_id"].str().orEmpty(),
        // The docs say to draw a kind we don't know as floating.
        floating = l["kind"].str() != "tiled",
        minimized = l["state"].str() == "minimized",
        bounds = rectOf(l["bounds"]),
        layout = parseLayout(l["layout"]),
        blocks = l["blocks"].arr().orEmpty().mapNotNull { b -> b.obj()?.let(::parseBlock) },
    )
}

internal fun parseSessions(e: JsonElement?): List<SessionSummary> =
    e.arr().orEmpty().mapNotNull { s ->
        val o = s.obj() ?: return@mapNotNull null
        val id = o["session_id"].str() ?: return@mapNotNull null
        SessionSummary(id, o["label"].str().orEmpty())
    }

internal fun parseStatusRecord(e: JsonElement?): ProgramStatus? {
    val o = e.obj() ?: return null
    return ProgramStatus(
        state = o["state"].str() ?: return null,
        kind = o["kind"].str(),
        app = o["effective_app"].str() ?: o["app"].str(),
        message = o["msg"].str(),
        progress = o["progress"].int(),
        updatedAt = o["updated_at"].str(),
        task = o["title"].str(),
    )
}

/** The status to show for a block: the most urgent record it holds. */
internal fun mostUrgent(records: List<ProgramStatus>): ProgramStatus? =
    records.maxByOrNull {
        when (it.state) {
            "blocked" -> 4
            "error" -> 3
            "working" -> 2
            "done" -> 1
            else -> 0
        }
    }

/** A reported directory as a path, shortened under a home folder: `~/compy`. */
fun shortFolder(pwd: String?): String? {
    if (pwd.isNullOrBlank()) return null
    var path: String = pwd
    if (path.startsWith("file://")) {
        path = path.removePrefix("file://")
        path = if ('/' in path) path.substring(path.indexOf('/')) else "/"
        path = runCatching { java.net.URLDecoder.decode(path.replace("+", "%2B"), "UTF-8") }.getOrDefault(path)
    }
    for (prefix in listOf("/Users/", "/home/")) {
        if (!path.startsWith(prefix)) continue
        val rest = path.removePrefix(prefix)
        return if ('/' in rest) "~" + rest.substring(rest.indexOf('/')) else "~"
    }
    return if (path == "/root") "~" else path
}

/**
 * A reported directory as a whole path on its host: what a shell reports is a URL such as
 * `file://host/Users/me/my%20work`, read here without the host and with `%20` and the like turned
 * back into characters. Null when there is no usable path in it.
 */
fun folderPath(pwd: String?): String? {
    if (pwd.isNullOrBlank()) return null
    var path: String = pwd
    if (path.startsWith("file://")) {
        path = path.removePrefix("file://")
        if ('/' !in path) return null
        path = path.substring(path.indexOf('/'))
        path = runCatching { java.net.URLDecoder.decode(path.replace("+", "%2B"), "UTF-8") }.getOrDefault(path)
    }
    return path.takeIf { it.startsWith("/") }
}

/** One entry of a folder on a host. */
data class DirEntry(val name: String, val isFile: Boolean)

/** A folder on a host: its whole path, and its folders ahead of its files, each in name order. */
data class DirListing(val path: String, val entries: List<DirEntry>)

internal fun parseDirListing(e: JsonElement?): DirListing? {
    val o = e.obj() ?: return null
    val path = o["path"].str()?.takeIf { it.isNotEmpty() } ?: return null
    val entries = o["entries"].arr().orEmpty().mapNotNull { entry ->
        val item = entry.obj() ?: return@mapNotNull null
        DirEntry(item["name"].str() ?: return@mapNotNull null, item["file"].bool() == true)
    }
    return DirListing(path, entries.sortedWith(compareBy<DirEntry> { it.isFile }.thenBy(String.CASE_INSENSITIVE_ORDER) { it.name }))
}

/** The last part of a reported directory, from a file:// URL or a plain path. */
fun folderName(pwd: String?): String? {
    if (pwd.isNullOrBlank()) return null
    val path = if (pwd.startsWith("file://")) {
        pwd.removePrefix("file://").let { rest -> if (rest.startsWith("/")) rest else "/" + rest.substringAfter('/', "") }
    } else {
        pwd
    }
    val name = path.trimEnd('/').substringAfterLast('/')
    if (name.isEmpty()) return "/"
    return runCatching { java.net.URLDecoder.decode(name.replace("+", "%2B"), "UTF-8") }.getOrDefault(name)
}

/** An action a person can run from the command palette. */
data class RexAction(
    val name: String,
    val title: String,
    val description: String?,
    val category: String?,
    val keywords: String?,
    val isBlockAction: Boolean,
    val needsArguments: Boolean,
)

/** Keys bound to an action. [mode] is the key mode it belongs to, or null for one that applies everywhere. */
data class RexBinding(val keys: List<String>, val action: String, val args: JsonElement?, val mode: String? = null)

/**
 * What a server says its keys do. [bindings] are the ones that apply everywhere, which the
 * command palette lists beside its actions; [keys] is every binding, those inside modes too,
 * for a keyboard to act on.
 */
data class RexKeymap(val actions: List<RexAction>, val bindings: List<RexBinding>, val keys: List<RexBinding> = bindings) {
    /** Whether an action is one the server's Lua runs, and so the server's to carry out whatever its name. */
    fun isLua(action: String): Boolean = actions.any { it.name == action && !it.isBlockAction }
}

internal fun parseKeymap(e: JsonElement?): RexKeymap {
    val o = e.obj()
    val actions = o?.get("actions").arr().orEmpty().mapNotNull { a ->
        val action = a.obj() ?: return@mapNotNull null
        val kind = action["kind"].str()
        // Client actions belong to one specific app, such as Rex on a Mac, so Compy can't run them.
        if (kind != "lua" && kind != "block") return@mapNotNull null
        val name = action["name"].str() ?: return@mapNotNull null
        RexAction(
            name = name,
            title = action["title"].str() ?: name,
            description = action["description"].str(),
            category = action["category"].str(),
            keywords = action["keywords"].str(),
            isBlockAction = kind == "block",
            needsArguments = action["args"].obj()?.get("required").arr()?.isNotEmpty() == true,
        )
    }
    val keys = o?.get("bindings").arr().orEmpty().mapNotNull { b ->
        val binding = b.obj() ?: return@mapNotNull null
        RexBinding(
            keys = binding["keys"].arr().orEmpty().mapNotNull { it.str() },
            action = binding["action"].str() ?: return@mapNotNull null,
            args = binding["args"]?.takeIf { it !is JsonNull },
            mode = binding["mode"].str(),
        )
    }
    // A binding in a mode only applies inside that mode, so it isn't a general command.
    return RexKeymap(actions, keys.filter { it.mode == null }, keys)
}
