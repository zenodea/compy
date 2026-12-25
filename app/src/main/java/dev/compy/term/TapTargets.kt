package dev.compy.term

import dev.compy.term.TerminalLinks.Segment
import kotlin.math.hypot
import kotlin.math.max

/** Something on screen that a tap opens: a web link, or a path to a file on the pane's machine. */
data class TapTarget(
    val kind: Kind,
    /** The web address, or the path as written, without a line number after it. */
    val target: String,
    val segments: List<Segment>,
    /** True when it is drawn as a link: one a program marked, or a web address. Paths in plain text aren't. */
    val marked: Boolean,
    /** The line a path names, as in `main.zig:42`. */
    val line: Int? = null,
) {
    enum class Kind { Link, Path }

    /** What to open: a path keeps its line, so the file is shown at it. */
    val opens: String get() = if (kind == Kind.Path && line != null) "$target:$line" else target

    fun covers(col: Int, row: Int) = segments.any { it.row == row && col in it.start..it.end }
}

object TapTargets {
    /**
     * The target closest to a touch at [col], [row], counted in cells with their fractions, and
     * no further from it than [reach] pixels. A finger is far less exact than a mouse: a cell is
     * about 3 mm wide, so a tap that just misses a link is meant for it. Distance is measured to
     * the nearest edge of each target's cells, so a long link is as easy to hit at its end as in
     * its middle, and when two are close the nearer one wins.
     */
    fun nearest(targets: List<TapTarget>, col: Float, row: Float, cellW: Float, cellH: Float, reach: Float): TapTarget? {
        var best: TapTarget? = null
        var bestDistance = Float.MAX_VALUE
        for (target in targets) {
            for (s in target.segments) {
                val dx = max(0f, max(s.start - col, col - (s.end + 1))) * cellW
                val dy = max(0f, max(s.row - row, row - (s.row + 1))) * cellH
                val d = hypot(dx, dy)
                if (d <= reach && d < bestDistance) {
                    best = target
                    bestDistance = d
                }
            }
        }
        return best
    }

    /**
     * Links a program marked with OSC 8, as targets. [linkAt] gives the address of a marked
     * cell, or null for a cell that isn't one. Cells side by side with one address are one
     * link, and so is a link that reaches the end of a row and carries on at the start of the
     * next, which is how a long link wraps. [rows] is the screen's text, for the line number a
     * program often writes after a link to a file: in `src/main.zig:42` only the path may be the link.
     */
    fun marked(rows: List<String>, cols: Int, linkAt: (Int, Int) -> String?): List<TapTarget> {
        data class Run(val url: String, val row: Int, val start: Int, val end: Int)
        val runs = mutableListOf<Run>()
        for (y in rows.indices) {
            var x = 0
            while (x < cols) {
                val url = linkAt(x, y)
                if (url == null) {
                    x++
                    continue
                }
                val start = x
                while (x + 1 < cols && linkAt(x + 1, y) == url) x++
                runs += Run(url, y, start, x)
                x++
            }
        }
        val out = mutableListOf<TapTarget>()
        var i = 0
        while (i < runs.size) {
            val segments = mutableListOf(Segment(runs[i].row, runs[i].start, runs[i].end))
            var j = i
            while (j + 1 < runs.size && runs[j + 1].url == runs[i].url && runs[j].end == cols - 1 &&
                runs[j + 1].row == runs[j].row + 1 && runs[j + 1].start == 0
            ) {
                j++
                segments += Segment(runs[j].row, runs[j].start, runs[j].end)
            }
            target(runs[i].url, segments, rows.getOrNull(runs[j].row), runs[j].end)?.let { out += it }
            i = j + 1
        }
        return out
    }

    /** What a program's link opens: a web link, a file, or nothing a phone can open, such as mailto:. */
    private fun target(url: String, segments: List<Segment>, lastRow: String?, lastCol: Int): TapTarget? {
        if (isWeb(url)) return TapTarget(TapTarget.Kind.Link, url, segments, marked = true)
        val file = TerminalPaths.fromHref(url) ?: return null
        val line = file.line ?: lastRow?.let { lineAfter(it, lastCol + 1) }
        return TapTarget(TapTarget.Kind.Path, file.path, segments, marked = true, line = line)
    }

    /** The line number written at [at] in [row] as `:42`, or null. */
    private fun lineAfter(row: String, at: Int): Int? {
        if (at >= row.length || row[at] != ':') return null
        return row.substring(at + 1).takeWhile { it.isDigit() }.take(7).toIntOrNull()?.takeIf { it > 0 }
    }

    /** A program can print any link target, so only ever hand web links to other apps. */
    fun isWeb(url: String) = url.startsWith("http://", ignoreCase = true) || url.startsWith("https://", ignoreCase = true)

    /**
     * Everything a tap can open on screen, in reading order: links a program marked first, then
     * web addresses and paths written as text where nothing marked already covers them.
     */
    fun combine(marked: List<TapTarget>, web: List<TerminalLinks.Link>, paths: List<TerminalPaths.Found>): List<TapTarget> {
        val out = marked.toMutableList()
        fun taken(segments: List<Segment>) = out.any { t -> segments.any { s -> t.segments.any { it.row == s.row && it.start <= s.end && s.start <= it.end } } }
        for (link in web) {
            if (!isWeb(link.url) || taken(link.segments)) continue
            out += TapTarget(TapTarget.Kind.Link, link.url, link.segments, marked = true)
        }
        for (path in paths) {
            if (taken(path.segments)) continue
            out += TapTarget(TapTarget.Kind.Path, path.path, path.segments, marked = false, line = path.line)
        }
        return out.sortedWith(compareBy({ it.segments.first().row }, { it.segments.first().start }))
    }
}
