package dev.compy.term

import dev.compy.term.TapTarget.Kind
import dev.compy.term.TerminalLinks.Segment
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TapTargetsTest {
    private fun link(url: String, vararg segments: Segment) = TapTarget(Kind.Link, url, segments.toList(), marked = true)

    // Cells 10 px wide and 20 px tall.
    private fun near(targets: List<TapTarget>, col: Float, row: Float, reach: Float = 15f) =
        TapTargets.nearest(targets, col, row, 10f, 20f, reach)?.target

    @Test fun aTapOnALinkOpensIt() {
        val a = link("a", Segment(2, 5, 9))
        assertEquals("a", near(listOf(a), 7.5f, 2.5f, reach = 0f))
    }

    @Test fun aNearMissStillOpensIt() {
        val a = link("a", Segment(2, 5, 9))
        // One cell past its end, and half a row below it.
        assertEquals("a", near(listOf(a), 11f, 2.5f))
        assertEquals("a", near(listOf(a), 7f, 3.5f))
        // Too far either way.
        assertNull(near(listOf(a), 13f, 2.5f))
        assertNull(near(listOf(a), 7f, 4.5f))
    }

    @Test fun theNearestWins() {
        val above = link("above", Segment(1, 0, 20))
        val below = link("below", Segment(3, 0, 20))
        assertEquals("above", near(listOf(above, below), 5f, 2.3f))
        assertEquals("below", near(listOf(above, below), 5f, 2.7f))
        val left = link("left", Segment(0, 0, 3))
        val right = link("right", Segment(0, 6, 9))
        assertEquals("right", near(listOf(left, right), 5.6f, 0.5f))
    }

    @Test fun aWrappedLinkIsNearOnEitherRow() {
        val wrapped = link("w", Segment(4, 30, 39), Segment(5, 0, 8))
        assertEquals("w", near(listOf(wrapped), 2f, 5.5f, reach = 0f))
        assertEquals("w", near(listOf(wrapped), 35f, 4.5f, reach = 0f))
    }

    @Test fun groupsMarkedCellsIntoLinks() {
        val rows = listOf(
            "go docs here then a long one ",
            "x ab                         ",
        )
        val cols = rows[0].length
        // "docs" links to one place, "here" to another right after it, and the long one wraps.
        fun at(x: Int, y: Int): String? = when {
            y == 0 && x in 3..6 -> "https://docs.example"
            y == 0 && x in 8..11 -> "https://here.example"
            y == 0 && x in 20 until cols -> "https://long.example"
            y == 1 && x == 0 -> "https://long.example"
            y == 1 && x in 2..3 -> "mailto:me@example.com"
            else -> null
        }
        val found = TapTargets.marked(rows, cols, ::at)
        assertEquals(listOf("https://docs.example", "https://here.example", "https://long.example"), found.map { it.target })
        assertEquals(listOf(Segment(0, 20, cols - 1), Segment(1, 0, 0)), found[2].segments)
    }

    @Test fun aProgramsLinkToAFileIsAPathWithTheLineAfterIt() {
        val rows = listOf("read src/main.zig:410-420 ")
        val found = TapTargets.marked(rows, rows[0].length) { x, _ -> if (x in 5..16) "src/main.zig" else null }.single()
        assertEquals(Kind.Path, found.kind)
        assertEquals("src/main.zig", found.target)
        assertEquals(410, found.line)
    }

    @Test fun textLinksUnderMarkedOnesAreNotCountedTwice() {
        val marked = listOf(link("https://a.example", Segment(0, 0, 16)))
        val web = listOf(TerminalLinks.Link("https://a.example", listOf(Segment(0, 0, 16))), TerminalLinks.Link("https://b.example", listOf(Segment(1, 0, 16))))
        val paths = listOf(TerminalPaths.Found("/tmp/a.txt", 3, null, listOf(Segment(2, 4, 13))))
        val all = TapTargets.combine(marked, web, paths)
        assertEquals(listOf("https://a.example", "https://b.example", "/tmp/a.txt"), all.map { it.target })
        assertEquals(listOf(true, true, false), all.map { it.marked })
    }
}
