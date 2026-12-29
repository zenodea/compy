package dev.compy.ui.chat

import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.layout.HorizontalAlignmentLine
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import dev.compy.rex.agent.ChatEntry

internal enum class TurnPart { None, Start, Through, Compaction, CompactionEnd, Gap, GapEnd, Stop, Steer, SteerEnd, Reply, ActivityEnd }

private fun ChatEntry.Notice.marker() = when (text) {
    ChatEntry.Notice.COMPACTED -> TurnPart.Compaction
    ChatEntry.Notice.OMITTED -> TurnPart.Gap
    ChatEntry.Notice.INTERRUPTED, ChatEntry.Notice.FAILED -> TurnPart.Stop
    else -> TurnPart.None
}

/** Decide each join once: the outgoing line is exactly the next row's incoming line. */
internal fun turnParts(rows: List<List<ChatEntry>>, partial: Boolean = false): List<TurnPart> {
    val first = rows.firstOrNull()?.first()
    var incoming = partial && (first !is ChatEntry.User || first.steering)
    return rows.mapIndexed { i, row ->
        val entry = row.first()
        val marker = (entry as? ChatEntry.Notice)?.marker()
        val linked = incoming
        // A failed tool is still activity. Only an explicit stop or unrelated notice ends the turn.
        val continues = (linked || entry is ChatEntry.User) && marker != TurnPart.Stop && marker != TurnPart.None &&
            when (val next = rows.getOrNull(i + 1)?.first()) {
                null -> false
                // Without explicit steering metadata, an assistant reply is the safest boundary.
                is ChatEntry.User -> next.steering || entry !is ChatEntry.Assistant || entry.commentary
                is ChatEntry.Notice -> next.marker() != TurnPart.None
                else -> true
            }
        incoming = continues
        when {
            entry is ChatEntry.User && linked -> if (continues) TurnPart.Steer else TurnPart.SteerEnd
            entry is ChatEntry.User -> if (continues) TurnPart.Start else TurnPart.None
            !linked -> TurnPart.None
            !continues && marker == TurnPart.Compaction -> TurnPart.CompactionEnd
            !continues && marker == TurnPart.Gap -> TurnPart.GapEnd
            marker != null -> marker
            continues -> TurnPart.Through
            entry is ChatEntry.Assistant -> TurnPart.Reply
            else -> TurnPart.ActivityEnd
        }
    }
}

internal val TurnInset = 19.dp
private val Axis = 5.dp
// Compose propagates each header's center through its parents, including expanded groups.
private val LastMarker = HorizontalAlignmentLine { a, b -> maxOf(a, b) }

/** Read only in drawing, so reflowing a quote or image never triggers another layout. */
internal class TurnAnchors {
    val bubbleWidth = mutableIntStateOf(0)
    val labelHeight = mutableIntStateOf(0)
    val lastMarker = mutableIntStateOf(0)
}

private fun Density.axis() = Axis.roundToPx().toFloat()

/** Each lazy item owns the half-open strip [top, bottom), INCLUDING its following gap.
 * A group owns its whole animated height. Children paint markers only, never another rail. */
@Composable
internal fun Modifier.turnLine(part: TurnPart, anchors: TurnAnchors, partialList: LazyListState?): Modifier {
    val accent = MaterialTheme.colorScheme.primary
    val error = MaterialTheme.colorScheme.error
    val gap = 8.dp
    return drawWithCache {
        val x = axis()
        val y = anchors.labelHeight.intValue.toFloat()
        val r = 10.dp.toPx()
        val stroke = Stroke(1.dp.toPx().coerceAtLeast(1f), join = StrokeJoin.Round)
        val path = Path()
        var dot: Offset? = null
        // A bottom-aligned first page can have more space above it than the toolbar padding.
        // The list clips the incoming line at its viewport edge.
        val top = -(partialList?.layoutInfo?.viewportSize?.height ?: 0).toFloat()
        path.moveTo(x, top)
        when (part) {
            TurnPart.Start, TurnPart.Steer, TurnPart.SteerEnd -> {
                val mid = (size.height - gap.roundToPx() + y) / 2
                val end = size.width - anchors.bubbleWidth.intValue - 6.dp.toPx()
                if (part != TurnPart.Start) {
                    // Stroke the spine once. The horizontal branch starts at the same filled node.
                    path.lineTo(x, if (part == TurnPart.Steer) size.height else mid)
                    dot = Offset(x, mid)
                    if (anchors.bubbleWidth.intValue > 0 && end > x) {
                        path.moveTo(x, mid)
                        path.lineTo(end, mid)
                    }
                } else if (end > x + r && anchors.bubbleWidth.intValue > 0) {
                    dot = Offset(end, mid)
                    path.moveTo(end, mid)
                    path.lineTo(x + r, mid)
                    path.quadraticTo(x, mid, x, mid + r)
                    path.lineTo(x, size.height)
                }
            }
            TurnPart.Compaction, TurnPart.CompactionEnd -> {
                // Bend the rail itself; a separate icon would leave a line through the middle.
                val mid = size.height / 2
                val step = 3.dp.toPx()
                val width = 3.5.dp.toPx()
                path.lineTo(x, mid - 3 * step)
                repeat(6) { i ->
                    path.lineTo(x + if (i % 2 == 0) width else -width, mid + (i - 2.5f) * step)
                }
                path.lineTo(x, mid + 3 * step)
                if (part == TurnPart.Compaction) path.lineTo(x, size.height)
            }
            TurnPart.Gap, TurnPart.GapEnd -> {
                // Only dash the omitted row. The lead-in from unloaded history stays solid.
                path.lineTo(x, 0f)
                val end = if (part == TurnPart.Gap) size.height else (size.height - gap.roundToPx()) / 2
                if (part == TurnPart.GapEnd) dot = Offset(x, end)
                val count = (end / 7.dp.toPx()).toInt().coerceAtLeast(2)
                val pitch = end / count
                repeat(count) { i ->
                    path.lineTo(x, (i + .25f) * pitch)
                    path.moveTo(x, (i + .75f) * pitch)
                }
                path.lineTo(x, end)
            }
            TurnPart.Stop -> path.lineTo(x, (size.height - gap.roundToPx()) / 2)
            TurnPart.Through -> path.lineTo(x, size.height)
            TurnPart.ActivityEnd -> path.lineTo(x, anchors.lastMarker.intValue.toFloat())
            TurnPart.Reply -> {
                path.lineTo(x, y)
                path.quadraticTo(x, y + r, x + r, y + r)
            }
            TurnPart.None -> Unit
        }
        onDrawBehind {
            scale(if (layoutDirection == LayoutDirection.Rtl) -1f else 1f, 1f) {
                drawPath(path, accent.copy(alpha = .45f), style = stroke)
                if (part == TurnPart.Stop) {
                    val half = 3.dp.toPx()
                    val mid = (size.height - gap.roundToPx()) / 2
                    drawLine(error, Offset(x - half, mid), Offset(x + half, mid), strokeWidth = 2 * half)
                }
                dot?.let { drawCircle(accent, if (part == TurnPart.Start) 2.dp.toPx() else 3.dp.toPx(), it) }
            }
        }
    }.padding(bottom = gap).then(if (part == TurnPart.ActivityEnd) {
        Modifier.layout { measurable, constraints ->
            val child = measurable.measure(constraints)
            anchors.lastMarker.intValue = child[LastMarker].coerceIn(0, child.height)
            layout(child.width, child.height) { child.place(0, 0) }
        }
    } else Modifier)
}

/** Use the actual header height, not the combined height of the header and its open details. */
@Composable
internal fun Modifier.activityMarker(): Modifier {
    val scheme = MaterialTheme.colorScheme
    return drawBehind {
        val center = Offset(if (layoutDirection == LayoutDirection.Rtl) size.width - axis() else axis(), size.height / 2)
        drawCircle(scheme.surface, 5.dp.toPx(), center)
        drawCircle(scheme.primary, 3.dp.toPx(), center, style = Stroke(1.dp.toPx()))
    }.layout { measurable, constraints ->
        val child = measurable.measure(constraints)
        layout(child.width, child.height, mapOf(LastMarker to child.height / 2)) { child.place(0, 0) }
    }.padding(start = TurnInset)
}
