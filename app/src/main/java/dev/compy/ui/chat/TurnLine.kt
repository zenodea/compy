package dev.compy.ui.chat

import androidx.compose.foundation.layout.padding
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
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import dev.compy.rex.agent.ChatEntry

internal enum class TurnPart { None, Start, Through, Compaction, Steer, SteerEnd, Reply, ActivityEnd }

private fun ChatEntry?.isActivity() = this is ChatEntry.Tool || this is ChatEntry.Thinking

private fun ChatEntry.breaksTurn() = this is ChatEntry.User ||
    (this is ChatEntry.Notice && text != ChatEntry.Notice.COMPACTED)

/** Work with displayed rows, not tool count. Search can unfold an entire group into single rows. */
internal fun turnParts(rows: List<List<ChatEntry>>, partial: Boolean = false): List<TurnPart> {
    // A page can start inside a turn. Its prompt replaces the open end when history arrives.
    var linked = partial
    return rows.mapIndexed { i, row ->
        val entry = row.first()
        val next = rows.getOrNull(i + 1)?.first()
        val continues = next != null && !next.breaksTurn()
        when {
            entry is ChatEntry.User -> {
                // Rip records steering as a normal prompt between tool rounds, not a distinct role.
                val steering = linked && rows.getOrNull(i - 1)?.last().isActivity()
                linked = continues
                when {
                    steering -> if (continues) TurnPart.Steer else TurnPart.SteerEnd
                    linked -> TurnPart.Start
                    else -> TurnPart.None
                }
            }
            entry.breaksTurn() -> { linked = false; TurnPart.None }
            !linked -> TurnPart.None
            entry is ChatEntry.Notice -> TurnPart.Compaction
            continues || (entry.isActivity() && next is ChatEntry.User) -> TurnPart.Through
            entry is ChatEntry.Assistant -> TurnPart.Reply
            else -> TurnPart.ActivityEnd
        }
    }
}

internal val TurnInset = 19.dp
private val Axis = 5.dp

/** Read only in drawing, so reflowing a quote or image never triggers another layout. */
internal class TurnAnchors {
    val bubbleWidth = mutableIntStateOf(0)
    val labelHeight = mutableIntStateOf(0)
}

private fun Density.axis() = Axis.roundToPx().toFloat()

/** Each lazy item owns the half-open strip [top, bottom), INCLUDING its following gap.
 * A group owns its whole animated height. Children paint markers only, never another rail. */
@Composable
internal fun Modifier.turnLine(part: TurnPart, anchors: TurnAnchors, leadIn: Dp): Modifier {
    val accent = MaterialTheme.colorScheme.primary
    val gap = 8.dp
    return drawWithCache {
        val x = axis()
        val y = anchors.labelHeight.intValue.toFloat()
        val r = 10.dp.toPx()
        val stroke = Stroke(1.dp.toPx().coerceAtLeast(1f), join = StrokeJoin.Round)
        val path = Path()
        var dot: Offset? = null
        val top = -leadIn.roundToPx().toFloat()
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
            TurnPart.Compaction -> {
                // Bend the rail itself; a separate icon would leave a line through the middle.
                val mid = size.height / 2
                val step = 3.dp.toPx()
                val width = 3.5.dp.toPx()
                path.lineTo(x, mid - 3 * step)
                repeat(6) { i ->
                    path.lineTo(x + if (i % 2 == 0) width else -width, mid + (i - 2.5f) * step)
                }
                path.lineTo(x, mid + 3 * step)
                path.lineTo(x, size.height)
            }
            TurnPart.Through, TurnPart.ActivityEnd -> {
                path.lineTo(x, if (part == TurnPart.Through) size.height else size.height - gap.roundToPx())
            }
            TurnPart.Reply -> {
                path.lineTo(x, y)
                path.quadraticTo(x, y + r, x + r, y + r)
            }
            TurnPart.None -> Unit
        }
        onDrawBehind {
            scale(if (layoutDirection == LayoutDirection.Rtl) -1f else 1f, 1f) {
                drawPath(path, accent.copy(alpha = .45f), style = stroke)
                dot?.let { drawCircle(accent, if (part == TurnPart.Start) 2.dp.toPx() else 3.dp.toPx(), it) }
            }
        }
    }.padding(bottom = gap)
}

/** Use the actual header height, not the combined height of the header and its open details. */
@Composable
internal fun Modifier.activityMarker(): Modifier {
    val scheme = MaterialTheme.colorScheme
    return drawBehind {
        val center = Offset(if (layoutDirection == LayoutDirection.Rtl) size.width - axis() else axis(), size.height / 2)
        drawCircle(scheme.surface, 5.dp.toPx(), center)
        drawCircle(scheme.primary, 3.dp.toPx(), center, style = Stroke(1.dp.toPx()))
    }.padding(start = TurnInset)
}
