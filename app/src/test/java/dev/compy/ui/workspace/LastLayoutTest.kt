package dev.compy.ui.workspace

import dev.compy.rex.FractionRect
import dev.compy.rex.LayoutNode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LastLayoutTest {
    private val whole = FractionRect(0f, 0f, 1f, 1f)
    private val shape = LayoutShape.Split(true, 0.6f, LayoutShape.Pane, LayoutShape.Split(false, 0.25f, LayoutShape.Pane, LayoutShape.Pane))

    @Test
    fun aShapeReadsBackAsItWasWritten() {
        assertEquals("h0.6(p,v0.25(p,p))", encodeShape(shape))
        assertEquals(shape, parseShape(encodeShape(shape)))
        assertEquals(LayoutShape.Pane, parseShape("p"))
    }

    @Test
    fun anythingElseIsNotAShape() {
        for (bad in listOf("", "x", "h0.5(p,p", "h0.5(p,p)p", "h2(p,p)", "hx(p,p)", "v0.5(p)", "h0.5(p;p)")) {
            assertNull(bad, parseShape(bad))
        }
        assertNull(parseShape("h0.5(".repeat(100)))
    }

    @Test
    fun theShapeLeavesOutWhichPaneIsWhich() {
        val tree = LayoutNode.Split(
            whole, "s", true, 0.6f, LayoutNode.Leaf(whole, "a"),
            LayoutNode.Split(whole, "t", false, 0.25f, LayoutNode.Leaf(whole, "b"), LayoutNode.Leaf(whole, "c")),
        )
        assertEquals(shape, LastLayout.shapeOf(tree))
    }

    @Test
    fun panesArePlacedLikeTheWindow() {
        val rects = mutableListOf<FractionRect>()
        placeShape(shape, whole, rects)
        assertEquals(3, rects.size)
        assertEquals(FractionRect(0f, 0f, 0.6f, 1f), rects[0])
        assertEquals(0.25f, rects[1].h, 1e-6f)
        assertEquals(0.25f, rects[2].y, 1e-6f)
    }
}
