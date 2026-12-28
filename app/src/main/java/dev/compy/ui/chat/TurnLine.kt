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
import androidx.compose.ui.unit.Density
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import dev.compy.rex.agent.ChatEntry

internal enum class TurnPart { None, Start, Through, Reply, ActivityEnd }

/** Work with displayed rows, not tool count. Search can unfold an entire group into single rows. */
internal fun turnParts(rows: List<List<ChatEntry>>): List<TurnPart> {
    var linked = false
    return rows.mapIndexed { i, row ->
        val entry = row.first()
        val next = rows.getOrNull(i + 1)?.first()
        val continues = next != null && next !is ChatEntry.User && next !is ChatEntry.Notice
        when {
            entry is ChatEntry.User -> {
                linked = continues
                if (linked) TurnPart.Start else TurnPart.None
            }
            entry is ChatEntry.Notice -> { linked = false; TurnPart.None }
            !linked -> TurnPart.None
            continues -> TurnPart.Through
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
internal fun Modifier.turnLine(part: TurnPart, anchors: TurnAnchors): Modifier {
    val accent = MaterialTheme.colorScheme.primary
    val gap = 8.dp
    return drawWithCache {
        val x = axis()
        val y = anchors.labelHeight.intValue.toFloat()
        val r = 10.dp.toPx()
        val stroke = Stroke(1.dp.toPx().coerceAtLeast(1f))
        val path = Path()
        var dot: Offset? = null
        when (part) {
            TurnPart.Start -> {
                val mid = (size.height - gap.roundToPx() + y) / 2
                val end = size.width - anchors.bubbleWidth.intValue - 6.dp.toPx()
                if (end > x + r && anchors.bubbleWidth.intValue > 0) {
                    dot = Offset(end, mid)
                    path.moveTo(end, mid)
                    path.lineTo(x + r, mid)
                    path.quadraticTo(x, mid, x, mid + r)
                    path.lineTo(x, size.height)
                }
            }
            TurnPart.Through, TurnPart.ActivityEnd -> {
                path.moveTo(x, 0f)
                path.lineTo(x, if (part == TurnPart.Through) size.height else size.height - gap.roundToPx())
            }
            TurnPart.Reply -> {
                path.moveTo(x, 0f)
                path.lineTo(x, y)
                path.quadraticTo(x, y + r, x + r, y + r)
            }
            TurnPart.None -> Unit
        }
        onDrawBehind {
            scale(if (layoutDirection == LayoutDirection.Rtl) -1f else 1f, 1f) {
                drawPath(path, accent.copy(alpha = .45f), style = stroke)
                dot?.let { drawCircle(accent, 2.dp.toPx(), it) }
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
