package dev.compy.ui.palette

import dev.compy.rex.BlockInfo
import dev.compy.rex.ProgramStatus
import dev.compy.rex.SessionSummary
import dev.compy.rex.SessionView
import dev.compy.rex.WindowView
import dev.compy.rex.asWindow
import dev.compy.ui.common.ProgramNames

/** What a row in Go to Anything takes you to. */
internal enum class PlaceKind(val label: String) { Session("Session"), Tab("Window"), Pane("Pane"), Detached("Detached"), Folder("Folder") }

/** A text Go to Anything searches, and how much a match in it counts, in percent. */
internal data class SearchField(val text: String, val weight: Int)

/** One session, tab or pane on one server, as Go to Anything lists it. */
internal data class Place(
    val kind: PlaceKind,
    val serverId: String,
    val sessionId: String,
    val windowId: String?,
    val blockId: String?,
    val title: String,
    val detail: String,
    val fields: List<SearchField>,
    /** The panes whose state the row's dot shows. */
    val blockIds: List<String>,
    /** Names to find the row's program icon by, best first. */
    val icon: List<String>,
    /** How much it wants you: 4 needs you, 3 failed, 2 finished or rang, 1 working, 0 quiet. */
    val urgency: Int,
    /** Where it sits among the places used lately: 0 is the latest, -1 is not lately. */
    val recent: Int,
    /** It is what's on screen now, which is the one place you don't need to go. */
    val current: Boolean,
    /** A recent folder's whole path. */
    val path: String? = null,
) {
    val key: String get() = "${kind.name}|$serverId|${blockId ?: windowId ?: path ?: sessionId}"
}

/** Everything one server holds that Go to Anything lists, read from what Compy already knows. */
internal data class ServerPlaces(
    val serverId: String,
    val serverLabel: String,
    val sessions: List<SessionSummary>,
    val views: Map<String, SessionView>,
    val detached: Map<String, List<BlockInfo>>,
    val statuses: Map<String, ProgramStatus>,
    val attention: Set<String>,
    val titles: Map<String, String>,
    val programs: Map<String, String>,
    /** Each pane's folder name, such as `compy`. */
    val folders: Map<String, String>,
    /** Each pane's folder as a short path, such as `~/src/compy`. */
    val folderPaths: Map<String, String>,
)

/**
 * The places used lately, newest first. Kept in memory only: what was used before the app last
 * started is what each session's own focus already shows.
 */
internal class RecentPlaces(private val limit: Int = 60) {
    private val order = ArrayDeque<String>()

    @Synchronized
    fun visit(vararg keys: String?) {
        for (key in keys.filterNotNull()) {
            order.remove(key)
            order.addFirst(key)
        }
        while (order.size > limit) order.removeLast()
    }

    /** Where [key] sits among the places of its kind used lately, 0 for the latest, or -1. */
    @Synchronized
    fun rank(key: String): Int {
        val kind = key.substringBefore('|')
        var ahead = 0
        for (k in order) {
            if (k == key) return ahead
            if (k.substringBefore('|') == kind) ahead++
        }
        return -1
    }

    companion object {
        fun session(serverId: String, sessionId: String) = "s|$serverId|$sessionId"
        fun window(serverId: String, windowId: String) = "w|$serverId|$windowId"
        fun block(serverId: String, blockId: String) = "b|$serverId|$blockId"
    }
}

/** Finds and orders the places Go to Anything shows. Plain functions, so they can be tested. */
internal object GoToRanking {
    private const val EXACT = 100
    private const val PREFIX = 85
    private const val WORD_PREFIX = 70
    private const val INSIDE = 50
    private const val SCATTERED = 35

    /**
     * How well one typed word matches one text, from 0 for not at all to 100 for the whole text.
     * Letters typed in order but apart, such as `cc` for `claude code`, still count, for less,
     * and for more when they fall at the starts of words.
     */
    fun wordScore(word: String, text: String): Int {
        if (word.isEmpty() || text.isEmpty()) return 0
        val w = word.lowercase()
        val t = text.lowercase()
        if (t == w) return EXACT
        if (t.startsWith(w)) return PREFIX
        var at = t.indexOf(w)
        var inside = false
        while (at >= 0) {
            if (startsWord(t, at)) return WORD_PREFIX
            inside = true
            at = t.indexOf(w, at + 1)
        }
        if (inside) return INSIDE
        return scattered(w, t)
    }

    private fun startsWord(t: String, at: Int): Boolean = at == 0 || !t[at - 1].isLetterOrDigit()

    private fun scattered(w: String, t: String): Int {
        if (w.length < 2) return 0
        var from = 0
        var first = -1
        var last = -1
        var starts = 0
        for (c in w) {
            val at = t.indexOf(c, from)
            if (at < 0) return 0
            if (first < 0) first = at
            if (startsWord(t, at)) starts++
            last = at
            from = at + 1
        }
        val gap = last - first + 1 - w.length
        // Letters strewn across a long title are a weak sign; letters that start its words are strong.
        if (starts < w.length && gap > w.length * 2) return 0
        return (SCATTERED - 15 + starts * 6 - minOf(gap, 15)).coerceIn(1, SCATTERED)
    }

    /** How well a search matches a place, or null when one of its words matches nothing. */
    fun textScore(query: String, place: Place): Int? {
        val words = query.trim().split(WHITESPACE).filter { it.isNotEmpty() }
        if (words.isEmpty()) return 0
        var total = 0
        for (word in words) {
            val best = place.fields.maxOfOrNull { wordScore(word, it.text) * it.weight / 100 } ?: 0
            if (best <= 0) return null
            total += best
        }
        return total
    }

    /** What lifts a place above an equal match: needing you, and having been used lately. */
    fun boost(place: Place): Int {
        val urgency = when (place.urgency) {
            4 -> 30
            3 -> 24
            2 -> 14
            1 -> 6
            else -> 0
        }
        val recency = if (place.recent < 0) 0 else maxOf(0, 20 - place.recent * 3)
        return urgency + recency - if (place.current) 25 else 0
    }

    /**
     * The places that match [query], best first. Ties keep the order they came in, which is the
     * order of the sidebar, so a list doesn't reshuffle between equal rows as you type. Recent
     * folders only show for a search, and never ahead of a place that needs you.
     */
    fun rank(query: String, places: List<Place>): List<Place> {
        val ranked = places.mapIndexedNotNull { index, place ->
            if (place.kind == PlaceKind.Folder && query.isBlank()) return@mapIndexedNotNull null
            textScore(query, place)?.let { Triple(place, it + boost(place), index) }
        }
            .sortedWith(compareByDescending<Triple<Place, Int, Int>> { it.second }.thenBy { it.third })
            .map { it.first }
        val lastNeedy = ranked.indexOfLast { it.kind != PlaceKind.Folder && it.urgency >= 2 }
        if (lastNeedy < 0) return ranked
        val (folders, others) = ranked.subList(0, lastNeedy + 1).partition { it.kind == PlaceKind.Folder }
        return others + folders + ranked.subList(lastNeedy + 1, ranked.size)
    }

    /**
     * The folders gone to lately, as places that a search can find by their name or path. They
     * have no state and no recency of their own to lift them, so they sit among the places by
     * how well they match alone.
     */
    fun folderPlaces(folders: List<String>): List<Place> = folders.map { path ->
        val name = path.trimEnd('/').substringAfterLast('/').ifEmpty { "/" }
        val short = dev.compy.rex.shortFolder(path) ?: path
        Place(
            kind = PlaceKind.Folder,
            serverId = "",
            sessionId = "",
            windowId = null,
            blockId = null,
            title = name,
            detail = short,
            fields = listOf(SearchField(name, 100), SearchField(short, 60)),
            blockIds = emptyList(),
            icon = emptyList(),
            urgency = 0,
            recent = -1,
            current = false,
            path = path,
        )
    }

    fun urgency(blockIds: List<String>, statuses: Map<String, ProgramStatus>, attention: Set<String>): Int =
        blockIds.maxOfOrNull { id ->
            val s = statuses[id]
            when {
                s?.isBlocked == true -> 4
                s?.isError == true -> 3
                s?.isDone == true || id in attention -> 2
                s?.isWorking == true -> 1
                else -> 0
            }
        } ?: 0

    /**
     * Every session, tab and pane on [servers]. A tab with one pane is listed once, as a tab
     * that also answers to its pane's program and folder, so a phone's short list isn't full of pairs.
     */
    fun places(
        servers: List<ServerPlaces>,
        currentServer: String?,
        currentSession: String?,
        recent: RecentPlaces,
    ): List<Place> {
        val out = ArrayList<Place>()
        val manyServers = servers.size > 1
        for (s in servers) {
            fun paneFields(block: BlockInfo, weight: Int): List<SearchField> {
                val status = s.statuses[block.id]
                return listOfNotNull(
                    s.titles[block.id]?.let { SearchField(it, weight) },
                    block.label.takeIf { it.isNotBlank() }?.let { SearchField(it, weight * 8 / 10) },
                    status?.app?.let { SearchField(it, weight * 9 / 10) },
                    status?.task?.let { SearchField(it, weight * 7 / 10) },
                    s.programs[block.id]?.let { SearchField(it, weight * 9 / 10) },
                    s.folders[block.id]?.let { SearchField(it, weight * 8 / 10) },
                    s.folderPaths[block.id]?.let { SearchField(it, weight * 6 / 10) },
                    status?.message?.let { SearchField(it, weight * 4 / 10) },
                )
            }
            fun icon(block: String?) = if (block == null) emptyList() else ProgramNames.candidates(s.statuses[block]?.app, s.programs[block])
            fun busiest(blocks: List<String>) =
                blocks.firstOrNull { s.statuses[it]?.isBlocked == true } ?: blocks.firstOrNull { s.statuses[it]?.isWorking == true }

            for (session in s.sessions) {
                val view = s.views[session.id]
                val sessionName = session.label.ifBlank { view?.label?.ifBlank { null } ?: "Session" }
                val here = s.serverId == currentServer && session.id == currentSession
                val allBlocks = view?.windows.orEmpty().flatMap { w -> w.blocks.map { it.id } }
                val tabs = view?.windows?.size ?: 0
                out += Place(
                    kind = PlaceKind.Session,
                    serverId = s.serverId,
                    sessionId = session.id,
                    windowId = null,
                    blockId = null,
                    title = sessionName,
                    detail = listOfNotNull(
                        s.serverLabel.takeIf { manyServers },
                        if (tabs == 1) "1 window" else "$tabs windows",
                    ).joinToString(" · "),
                    fields = listOf(SearchField(sessionName, 100), SearchField(s.serverLabel, 40)),
                    blockIds = allBlocks,
                    icon = icon(busiest(allBlocks) ?: view?.activeWindow?.focusedBlockId),
                    urgency = urgency(allBlocks, s.statuses, s.attention),
                    recent = recent.rank(RecentPlaces.session(s.serverId, session.id)),
                    current = here,
                )
                for (window in view?.windows.orEmpty()) {
                    val blocks = window.blocks
                    val ids = blocks.map { it.id }
                    val title = window.displayTitle(s.titles)
                    val single = blocks.singleOrNull()
                    val main = window.focusedBlockId ?: ids.firstOrNull()
                    val where = single?.let { s.folderPaths[it.id] } ?: if (blocks.size > 1) "${blocks.size} panes" else null
                    out += Place(
                        kind = PlaceKind.Tab,
                        serverId = s.serverId,
                        sessionId = session.id,
                        windowId = window.id,
                        blockId = null,
                        title = title,
                        detail = listOfNotNull(sessionName, where).joinToString(" · "),
                        fields = listOf(SearchField(title, 100), SearchField(window.label, 90), SearchField(sessionName, 60)) +
                            (single?.let { paneFields(it, 90) } ?: emptyList()),
                        blockIds = ids,
                        icon = icon(busiest(ids) ?: main),
                        urgency = urgency(ids, s.statuses, s.attention),
                        recent = recent.rank(RecentPlaces.window(s.serverId, window.id)),
                        current = here && view?.activeWindow?.id == window.id,
                    )
                    if (blocks.size < 2) continue
                    for (block in blocks) {
                        out += pane(s, session.id, window, block, sessionName, title, paneFields(block, 100), icon(block.id), recent,
                            here && view?.activeWindow?.id == window.id && window.focusedBlockId == block.id)
                    }
                }
                val placed = allBlocks.toHashSet()
                for (block in s.detached[session.id].orEmpty()) {
                    // The list of detached panes is read after the layout, so one just placed is briefly in both.
                    if (block.id in placed) continue
                    out += pane(s, session.id, null, block, sessionName, "Detached", paneFields(block, 100), icon(block.id), recent, false)
                }
            }
        }
        return out
    }

    private fun pane(
        s: ServerPlaces,
        sessionId: String,
        window: WindowView?,
        block: BlockInfo,
        sessionName: String,
        tabTitle: String,
        fields: List<SearchField>,
        icon: List<String>,
        recent: RecentPlaces,
        current: Boolean,
    ): Place {
        val status = s.statuses[block.id]
        val title = status?.task?.takeIf { it.isNotBlank() }
            ?: s.titles[block.id]?.takeIf { it.isNotBlank() }
            ?: block.asWindow().displayTitle(s.titles).takeIf { it != "Window" }
            ?: s.programs[block.id]
            ?: "Pane"
        val folder = s.folders[block.id]
        return Place(
            kind = if (window == null) PlaceKind.Detached else PlaceKind.Pane,
            serverId = s.serverId,
            sessionId = sessionId,
            windowId = window?.id,
            blockId = block.id,
            title = title,
            detail = listOfNotNull(sessionName, tabTitle.takeIf { it != title }, folder?.takeIf { it != title }).joinToString(" · "),
            fields = fields + listOf(SearchField(sessionName, 60), SearchField(tabTitle, 60)),
            blockIds = listOf(block.id),
            icon = icon,
            urgency = urgency(listOf(block.id), s.statuses, s.attention),
            recent = recent.rank(RecentPlaces.block(s.serverId, block.id)),
            current = current,
        )
    }

    private val WHITESPACE = Regex("\\s+")
}
