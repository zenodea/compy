package dev.compy.rex

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PaneNeighborsTest {
    private val whole = FractionRect(0f, 0f, 1f, 1f)
    private fun leaf(id: String) = LayoutNode.Leaf(whole, id)
    private fun split(horizontal: Boolean, ratio: Float, before: LayoutNode, after: LayoutNode) =
        LayoutNode.Split(whole, "s", horizontal, ratio, before, after)

    private fun window(layout: LayoutNode): WindowView {
        val blocks = paneRects(layout).map { BlockInfo(it.first, "", "", "", null) }
        return WindowView("w", "", null, null, listOf(LayerView("l", floating = false, minimized = false, whole, layout, blocks)))
    }

    // a | b
    //   | c
    private val three = window(split(true, 0.5f, leaf("a"), split(false, 0.5f, leaf("b"), leaf("c"))))

    @Test fun findsThePaneOnEachSide() {
        assertEquals("a", three.neighbor("b", Side.Left))
        assertEquals("c", three.neighbor("b", Side.Down))
        assertEquals("b", three.neighbor("c", Side.Up))
        assertEquals("a", three.neighbor("c", Side.Left))
    }

    @Test fun nothingPastTheWindowsEdge() {
        assertNull(three.neighbor("a", Side.Left))
        assertNull(three.neighbor("a", Side.Up))
        assertNull(three.neighbor("b", Side.Right))
        assertNull(three.neighbor("nowhere", Side.Right))
    }

    @Test fun takesThePaneSharingMoreOfTheEdge() {
        // a is beside both b and c; b takes the top 70% of the right half.
        val uneven = window(split(true, 0.5f, leaf("a"), split(false, 0.7f, leaf("b"), leaf("c"))))
        assertEquals("b", uneven.neighbor("a", Side.Right))
    }

    @Test fun takesTheNearestPaneNotOneBeyondIt() {
        val row = window(split(true, 0.33f, leaf("a"), split(true, 0.5f, leaf("b"), leaf("c"))))
        assertEquals("b", row.neighbor("a", Side.Right))
        assertEquals("b", row.neighbor("c", Side.Left))
    }

    @Test fun findsThePaneAtAPoint() {
        assertEquals("a", three.paneAt(0.2f, 0.9f))
        assertEquals("b", three.paneAt(0.75f, 0.25f))
        assertEquals("c", three.paneAt(0.75f, 0.75f))
        assertNull(three.paneAt(1.2f, 0.5f))
    }

    @Test fun aFloatingPaneIsOverTheLayout() {
        val float = LayerView("f", floating = true, minimized = false, FractionRect(0.1f, 0.1f, 0.5f, 0.5f), leaf("x"), listOf(BlockInfo("x", "", "", "", null)))
        val hidden = float.copy(id = "g", minimized = true, blocks = listOf(BlockInfo("y", "", "", "", null)))
        val window = three.copy(layers = three.layers + float + hidden)
        assertEquals("x", window.paneUnder(0.3f, 0.3f))
        // Past the floating pane, and under a minimized one, the layout's pane is what is there.
        assertEquals("c", window.paneUnder(0.75f, 0.75f))
        assertEquals(listOf("a", "b", "c", "x"), dev.compy.ui.workspace.mapPanes(window).map { it.blockId })
        assertEquals(listOf(false, false, false, true), dev.compy.ui.workspace.mapPanes(window).map { it.floating })
    }

    private val tabs = SessionView(1, "s", "", "w2", listOf("w1", "w2", "w3").map { WindowView(it, "", null, null, emptyList()) })

    @Test fun movesATabOnePlace() {
        assertEquals(TabMove("w1"), tabs.tabMoveTarget("w2", forward = false))
        // Forward past w3 is the end, which has no window to go before.
        assertEquals(TabMove(null), tabs.tabMoveTarget("w2", forward = true))
        assertEquals(TabMove("w3"), tabs.tabMoveTarget("w1", forward = true))
    }

    @Test fun doesNotMoveATabPastEitherEnd() {
        assertNull(tabs.tabMoveTarget("w1", forward = false))
        assertNull(tabs.tabMoveTarget("w3", forward = true))
        assertNull(tabs.tabMoveTarget("gone", forward = true))
    }

    // The same three panes with the part of the window each node fills, as a server sends them.
    private val placed = LayoutNode.Split(
        whole, "outer", true, 0.5f,
        LayoutNode.Leaf(FractionRect(0f, 0f, 0.5f, 1f), "a"),
        LayoutNode.Split(
            FractionRect(0.5f, 0f, 0.5f, 1f), "inner", false, 0.5f,
            LayoutNode.Leaf(FractionRect(0.5f, 0f, 0.5f, 0.5f), "b"),
            LayoutNode.Leaf(FractionRect(0.5f, 0.5f, 0.5f, 0.5f), "c"),
        ),
    )

    @Test fun findsTheBorderToMoveForAPane() {
        assertEquals("outer", nearestSplit(placed, "b", horizontal = true)?.splitId)
        assertEquals("inner", nearestSplit(placed, "b", horizontal = false)?.splitId)
        assertEquals("outer", nearestSplit(placed, "a", horizontal = true)?.splitId)
        // a fills the window's height, so it has no border above or below.
        assertNull(nearestSplit(placed, "a", horizontal = false))
        assertNull(nearestSplit(placed, "nowhere", horizontal = true))
    }

    @Test fun resizesByCellsOfThePane() {
        // a is half the window and 40 columns wide, so the window is 80: 4 columns are a twentieth.
        val right = resizeMove(placed, "a", Side.Right, 4, across = 40)!!
        assertEquals(BorderMove("outer", true, "a", "b", 0.55f), right)
        assertEquals(0.45f, resizeMove(placed, "a", Side.Left, 4, across = 40)!!.ratio, 0.0001f)
        // b is half of the inner split and 12 rows tall, so 3 rows are an eighth of that split.
        val down = resizeMove(placed, "b", Side.Down, 3, across = 12)!!
        assertEquals("inner", down.splitId)
        assertEquals(listOf("b", "c"), listOf(down.beforeId, down.afterId))
        assertEquals(0.625f, down.ratio, 0.0001f)
        // A key held down goes on from where the last move left the border.
        assertEquals(0.75f, resizeMove(placed, "b", Side.Down, 3, across = 12) { 0.625f }!!.ratio, 0.0001f)
        // Never to nothing.
        assertEquals(0.95f, resizeMove(placed, "a", Side.Right, 400, across = 40)!!.ratio, 0.0001f)
        assertNull(resizeMove(placed, "a", Side.Down, 3, across = 24))
        assertNull(resizeMove(placed, "a", Side.Right, 3, across = 0))
    }

    @Test fun balancesByHowManyPanesAreOnEachSide() {
        // One pane on the left and two on the right: the left gets a third.
        val moves = balanceMoves(placed)
        assertEquals(2, moves.size)
        assertEquals("outer", moves[0].splitId)
        assertEquals(1f / 3f, moves[0].ratio, 0.0001f)
        assertEquals(BorderMove("inner", false, "b", "c", 0.5f), moves[1])
        assertEquals(emptyList<BorderMove>(), balanceMoves(leaf("a")))
        assertEquals(emptyList<BorderMove>(), balanceMoves(null))
    }
}
