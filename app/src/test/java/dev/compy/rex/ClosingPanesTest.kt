package dev.compy.rex

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

class ClosingPanesTest {
    private val whole = FractionRect(0f, 0f, 1f, 1f)
    private fun leaf(id: String) = LayoutNode.Leaf(whole, id)
    private fun split(id: String, before: LayoutNode, after: LayoutNode, horizontal: Boolean = true, ratio: Float = 0.5f) =
        LayoutNode.Split(whole, id, horizontal, ratio, before, after)

    // a | (b over c)
    private val tree = split("s1", leaf("a"), split("s2", leaf("b"), leaf("c"), horizontal = false, ratio = 0.3f), ratio = 0.6f)

    @Test
    fun nothingClosingKeepsTheSameTree() {
        assertSame(tree, tree.without(emptySet()))
        assertSame(tree, tree.without(setOf("elsewhere")))
    }

    @Test
    fun theNeighbourTakesTheRoomOfAClosedPane() {
        assertEquals(split("s1", leaf("a"), leaf("c"), ratio = 0.6f), tree.without(setOf("b")))
        assertEquals(split("s2", leaf("b"), leaf("c"), horizontal = false, ratio = 0.3f), tree.without(setOf("a")))
    }

    @Test
    fun closingSeveralLeavesWhatIsLeft() {
        assertEquals(leaf("a"), tree.without(setOf("b", "c")))
        assertEquals(leaf("c"), tree.without(setOf("a", "b")))
    }

    @Test
    fun closingEveryPaneLeavesNothing() {
        assertNull(tree.without(setOf("a", "b", "c")))
        assertNull(leaf("a").without(setOf("a")))
    }
}
