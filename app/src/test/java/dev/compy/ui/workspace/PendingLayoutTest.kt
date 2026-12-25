package dev.compy.ui.workspace

import dev.compy.rex.BlockInfo
import dev.compy.rex.FractionRect
import dev.compy.rex.LayerView
import dev.compy.rex.LayoutNode
import dev.compy.rex.SessionView
import dev.compy.rex.WindowView
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class PendingLayoutTest {
    private val whole = FractionRect(0f, 0f, 1f, 1f)

    private fun block(id: String) = BlockInfo(id, "", "com.superlogical.terminal", "", null)

    private fun layer(id: String, vararg blocks: String, floating: Boolean = false, minimized: Boolean = false) =
        LayerView(id, floating, minimized, whole, LayoutNode.Leaf(whole, blocks.first()), blocks.map(::block))

    private fun view(
        revision: Long,
        active: String = "w1",
        focus: String = "a",
        zoom: String? = null,
        floatMinimized: Boolean = false,
    ) = SessionView(
        revision, "s", "session", active,
        listOf(
            WindowView("w1", "one", focus, zoom, listOf(layer("t1", "a", "b"), layer("f1", "c", floating = true, minimized = floatMinimized))),
            WindowView("w2", "two", "d", null, listOf(layer("t2", "d"))),
        ),
    )

    @Test
    fun aTabShowsAtOnceAndStaysUntilTheServerAgrees() {
        val asked = PendingLayout().with(PendingLayout.Kind.Window("w2"), token = 1, since = 5)
        assertEquals("w2", asked.applyTo(view(5))?.activeWindowId)
        // A view still from before the tap changes nothing.
        assertSame(asked, asked.settledBy(view(5)))
        // A newer view that doesn't show it yet keeps it on screen.
        assertSame(asked, asked.settledBy(view(6)))
        assertEquals("w2", asked.applyTo(view(6))?.activeWindowId)
        // Once it does, the change is done with.
        assertTrue(asked.settledBy(view(7, active = "w2")).isEmpty())
    }

    @Test
    fun aTapWhileReconnectingOverridesAnEarlierWindowUntilSent() {
        val asked = PendingLayout().with(PendingLayout.Kind.Window("w1"), 1, since = 5)
        assertEquals("w2", asked.applyTo(view(5), requestedWindow = "w2")?.activeWindowId)
        assertEquals("w1", asked.applyTo(view(5), requestedWindow = "closed")?.activeWindowId)
        val sent = asked.with(PendingLayout.Kind.Window("w2"), 2, since = 6)
        assertEquals("w2", sent.applyTo(view(6))?.activeWindowId)
    }

    @Test
    fun anOldViewThatHappensToMatchDoesNotSettleIt() {
        // Tapped w2 then back to w1 before Rex answered: the view from before both says w1 already.
        val asked = PendingLayout()
            .with(PendingLayout.Kind.Window("w2"), 1, since = 5)
            .with(PendingLayout.Kind.Window("w1"), 2, since = 5)
        assertEquals(1, asked.changes.size)
        assertSame(asked, asked.settledBy(view(5, active = "w1")))
        // The view after the first tap shows w2, but the newest tap wins.
        assertEquals("w1", asked.applyTo(view(6, active = "w2"))?.activeWindowId)
        assertTrue(asked.settledBy(view(7, active = "w1")).isEmpty())
    }

    @Test
    fun focusZoomAndMinimizeAreKeptApart() {
        val asked = PendingLayout()
            .with(PendingLayout.Kind.Focus("w1", "b"), 1, 3)
            .with(PendingLayout.Kind.Zoom("w1", "b"), 2, 3)
            .with(PendingLayout.Kind.Minimize("w1", "f1", true), 3, 3)
        val shown = asked.applyTo(view(3))!!.windows.first()
        assertEquals("b", shown.focusedBlockId)
        assertEquals("b", shown.zoomedBlockId)
        assertTrue(shown.layers.first { it.id == "f1" }.minimized)
        // The server shows the focus and the zoom but not yet the minimize.
        val left = asked.settledBy(view(4, focus = "b", zoom = "b"))
        assertEquals(listOf(3L), left.changes.map { it.token })
    }

    @Test
    fun bringingBackAFloatingPaneGivesItTheKeyboard() {
        val asked = PendingLayout().with(PendingLayout.Kind.Minimize("w1", "f1", false), 1, 3)
        val shown = asked.applyTo(view(3, floatMinimized = true))!!.windows.first()
        assertFalse(shown.layers.first { it.id == "f1" }.minimized)
        assertEquals("c", shown.focusedBlockId)
    }

    @Test
    fun unzoomingIsAChangeToo() {
        val asked = PendingLayout().with(PendingLayout.Kind.Zoom("w1", null), 1, 3)
        assertNull(asked.applyTo(view(3, zoom = "a"))!!.windows.first().zoomedBlockId)
        assertTrue(asked.settledBy(view(4)).isEmpty())
    }

    @Test
    fun whatNoLongerExistsIsDropped() {
        val asked = PendingLayout()
            .with(PendingLayout.Kind.Window("w9"), 1, 3)
            .with(PendingLayout.Kind.Focus("w1", "zz"), 2, 3)
            .with(PendingLayout.Kind.Minimize("w1", "gone", true), 3, 3)
        // Nothing to show, and the same view comes back untouched.
        val base = view(3)
        assertEquals(base, asked.applyTo(base))
        assertTrue(asked.settledBy(base).isEmpty())
    }

    @Test
    fun answeredAndWithdrawnChanges() {
        val asked = PendingLayout().with(PendingLayout.Kind.Window("w2"), 7, 1)
        assertFalse(asked[7]!!.answered)
        assertTrue(asked.answered(7)[7]!!.answered)
        assertTrue(asked.without(7).isEmpty())
        // Unknown tokens leave it as it was.
        assertSame(asked, asked.without(8))
        assertSame(asked, asked.answered(8))
    }
}
