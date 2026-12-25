package dev.compy.ui.palette

import dev.compy.rex.BlockInfo
import dev.compy.rex.FractionRect
import dev.compy.rex.LayerView
import dev.compy.rex.LayoutNode
import dev.compy.rex.ProgramStatus
import dev.compy.rex.SessionSummary
import dev.compy.rex.SessionView
import dev.compy.rex.WindowView
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import dev.compy.ui.workspace.PaneMoves

class GoToRankingTest {
    private val full = FractionRect(0f, 0f, 1f, 1f)

    private fun block(id: String, label: String = "shell") = BlockInfo(id, label, "com.superlogical.terminal", "com.superlogical.terminal.shell", null)

    private fun window(id: String, label: String, vararg blocks: String) =
        WindowView(id, label, blocks.firstOrNull(), null, listOf(LayerView("layer-$id", false, false, full, null, blocks.map { block(it) })))

    private fun place(title: String, vararg more: String, urgency: Int = 0, recent: Int = -1, current: Boolean = false) = Place(
        kind = PlaceKind.Tab, serverId = "s", sessionId = "session", windowId = title, blockId = null,
        title = title, detail = "",
        fields = listOf(SearchField(title, 100)) + more.map { SearchField(it, 80) },
        blockIds = emptyList(), icon = emptyList(), urgency = urgency, recent = recent, current = current,
    )

    @Test
    fun wholeWordsBeatPrefixesBeatInsidesBeatScatteredLetters() {
        val exact = GoToRanking.wordScore("api", "api")
        val prefix = GoToRanking.wordScore("api", "api-server")
        val wordStart = GoToRanking.wordScore("api", "ga-api")
        val inside = GoToRanking.wordScore("api", "rapid")
        val scattered = GoToRanking.wordScore("cc", "claude code")
        assertTrue(exact > prefix)
        assertTrue(prefix > wordStart)
        assertTrue(wordStart > inside)
        assertTrue(inside > scattered)
        assertTrue(scattered > 0)
    }

    @Test
    fun ignoresCaseAndMissesWhatIsntThere() {
        assertEquals(GoToRanking.wordScore("API", "api"), GoToRanking.wordScore("api", "API"))
        assertEquals(0, GoToRanking.wordScore("xyz", "claude code"))
        assertEquals(0, GoToRanking.wordScore("ab", ""))
        // One letter has to appear as it is; strewn single letters would match nearly anything.
        assertEquals(0, GoToRanking.wordScore("q", "claude"))
    }

    @Test
    fun lettersStrewnAcrossALongTextDontCount() {
        assertEquals(0, GoToRanking.wordScore("ae", "a long title with nothing else"))
    }

    @Test
    fun everyWordHasToMatchSomething() {
        val p = place("server", "ga-web")
        assertTrue((GoToRanking.textScore("serv web", p) ?: 0) > 0)
        assertNull(GoToRanking.textScore("serv api", p))
        assertEquals(0, GoToRanking.textScore("   ", p))
    }

    @Test
    fun needingYouAndRecentUseComeFirstAmongEqualMatches() {
        val quiet = place("logs")
        val blocked = place("logs", urgency = 4)
        val recent = place("logs", recent = 0)
        val ranked = GoToRanking.rank("logs", listOf(quiet, recent, blocked))
        assertEquals(listOf(blocked, recent, quiet), ranked)
    }

    @Test
    fun whereYouAreGoesBelowTheRest() {
        val here = place("editor", current = true, recent = 0)
        val other = place("editor")
        assertEquals(listOf(other, here), GoToRanking.rank("", listOf(here, other)))
    }

    @Test
    fun aMuchBetterMatchBeatsRecency() {
        val exact = place("api")
        val loose = place("rapid", recent = 0)
        assertEquals(listOf(exact, loose), GoToRanking.rank("api", listOf(loose, exact)))
    }

    @Test
    fun equalRowsKeepTheirOrder() {
        val rows = (1..5).map { place("shell") }
        assertEquals(rows, GoToRanking.rank("sh", rows))
    }

    @Test
    fun recentPlacesCountWithinTheirKind() {
        val recent = RecentPlaces(limit = 10)
        recent.visit(RecentPlaces.session("s", "a"), RecentPlaces.window("s", "w1"), RecentPlaces.block("s", "b1"))
        recent.visit(RecentPlaces.session("s", "a"), RecentPlaces.window("s", "w2"), RecentPlaces.block("s", "b2"))
        assertEquals(0, recent.rank(RecentPlaces.session("s", "a")))
        assertEquals(0, recent.rank(RecentPlaces.window("s", "w2")))
        assertEquals(1, recent.rank(RecentPlaces.window("s", "w1")))
        assertEquals(-1, recent.rank(RecentPlaces.window("s", "w3")))
    }

    @Test
    fun recentPlacesForgetTheOldest() {
        val recent = RecentPlaces(limit = 2)
        recent.visit("b|s|1")
        recent.visit("b|s|2")
        recent.visit("b|s|3")
        assertEquals(-1, recent.rank("b|s|1"))
        assertEquals(0, recent.rank("b|s|3"))
    }

    private fun server(views: Map<String, SessionView>, sessions: List<SessionSummary>, statuses: Map<String, ProgramStatus> = emptyMap(), programs: Map<String, String> = emptyMap()) =
        ServerPlaces(
            serverId = "s", serverLabel = "Mac", sessions = sessions, views = views,
            detached = mapOf("one" to listOf(block("loose"), block("b2"))),
            statuses = statuses, attention = emptySet(), titles = emptyMap(), programs = programs,
            folders = mapOf("b1" to "compy"), folderPaths = mapOf("b1" to "~/src/compy"),
        )

    @Test
    fun listsSessionsWindowsAndPanesButNotLonePanesTwice() {
        val view = SessionView(1, "one", "api", "w1", listOf(window("w1", "editor", "b1"), window("w2", "Window 0000abcd", "b2", "b3")))
        val places = GoToRanking.places(
            listOf(server(mapOf("one" to view), listOf(SessionSummary("one", "api")), programs = mapOf("b1" to "nvim"))),
            currentServer = "s", currentSession = "one", recent = RecentPlaces(),
        )
        assertEquals(
            listOf(PlaceKind.Session, PlaceKind.Tab, PlaceKind.Tab, PlaceKind.Pane, PlaceKind.Pane, PlaceKind.Detached),
            places.map { it.kind },
        )
        // The window with one pane answers to that pane's program and folder.
        val editor = places[1]
        assertTrue((GoToRanking.textScore("nvim", editor) ?: 0) > 0)
        assertTrue((GoToRanking.textScore("compy", editor) ?: 0) > 0)
        assertTrue(editor.current)
        // A pane listed as detached and placed at once, as happens for a moment, shows once.
        assertEquals(listOf("loose"), places.filter { it.kind == PlaceKind.Detached }.map { it.blockId })
        assertEquals("2 windows", places[0].detail)
    }

    @Test
    fun aPaneThatNeedsYouIsFoundFirst() {
        val view = SessionView(1, "one", "api", "w1", listOf(window("w1", "a", "b1", "b2"), window("w2", "b", "b3", "b4")))
        val statuses = mapOf("b4" to ProgramStatus("blocked", "permission", "claude", "Allow edit?"))
        val places = GoToRanking.places(
            listOf(server(mapOf("one" to view), listOf(SessionSummary("one", "api")), statuses = statuses)),
            currentServer = null, currentSession = null, recent = RecentPlaces(),
        )
        val ranked = GoToRanking.rank("claude", places)
        assertEquals("b4", ranked.first().blockId)
        assertEquals(4, ranked.first().urgency)
    }

    @Test
    fun recentFoldersOnlyShowForASearch() {
        val places = listOf(place("compy")) + GoToRanking.folderPlaces(listOf("/Users/a/Github/compy", "/tmp/notes"))
        assertEquals(listOf("compy"), GoToRanking.rank("", places).map { it.title })
        assertEquals(listOf("notes"), GoToRanking.rank("notes", places).map { it.title })
        assertEquals("~/Github/compy", GoToRanking.rank("github", places).single().detail)
    }

    @Test
    fun aRecentFolderNeverComesAheadOfAPlaceThatNeedsYou() {
        val waiting = place("compy agent", urgency = 4)
        val quiet = place("compy shell")
        val folder = GoToRanking.folderPlaces(listOf("/Users/a/compy"))
        val ranked = GoToRanking.rank("compy", listOf(waiting, quiet) + folder)
        // The folder's name is a whole match, which beats the quiet window, but not the one waiting.
        assertEquals(listOf("compy agent", "compy", "compy shell"), ranked.map { it.title })
    }

    @Test
    fun eachRecentFolderIsItsOwnRow() {
        val folders = GoToRanking.folderPlaces(listOf("/a/src", "/b/src", "/"))
        assertEquals(3, folders.map { it.key }.toSet().size)
        assertEquals("/", folders.last().title)
    }
}

class PaneMovesTest {
    private val r = FractionRect(0f, 0f, 1f, 1f)
    private fun leaf(id: String) = LayoutNode.Leaf(r, id)
    private fun split(horizontal: Boolean, ratio: Float, before: LayoutNode, after: LayoutNode) =
        LayoutNode.Split(r, "split", horizontal, ratio, before, after)

    @Test
    fun threePanesInARowGetAThirdEach() {
        // a | (b | c): the outer border goes to a third, the inner one stays at half.
        val layout = split(true, 0.5f, leaf("a"), split(true, 0.5f, leaf("b"), leaf("c")))
        val borders = PaneMoves.balance(layout)
        assertEquals(1, borders.size)
        assertEquals("a", borders[0].beforeId)
        assertEquals("b", borders[0].afterId)
        assertEquals(1f / 3f, borders[0].ratio, 0.001f)
    }

    @Test
    fun panesStackedBesideOneCountAsOneColumn() {
        // a | (b / c): side by side there are two columns, so the outer border goes to half.
        val layout = split(true, 0.7f, leaf("a"), split(false, 0.2f, leaf("b"), leaf("c")))
        val borders = PaneMoves.balance(layout)
        assertEquals(2, borders.size)
        assertEquals(0.5f, borders[0].ratio, 0.001f)
        assertEquals(false, borders[1].horizontal)
        assertEquals("b", borders[1].beforeId)
        assertEquals(0.5f, borders[1].ratio, 0.001f)
    }

    @Test
    fun balancedLayoutsAndSinglePanesNeedNothing() {
        assertTrue(PaneMoves.balance(leaf("a")).isEmpty())
        assertTrue(PaneMoves.balance(null).isEmpty())
        assertTrue(PaneMoves.balance(split(false, 0.5f, leaf("a"), leaf("b"))).isEmpty())
    }

    @Test
    fun bestFitSplitsTheLongerSide() {
        assertTrue(PaneMoves.bestFitSideBySide(1600, 900))
        assertTrue(!PaneMoves.bestFitSideBySide(900, 1600))
    }
}
