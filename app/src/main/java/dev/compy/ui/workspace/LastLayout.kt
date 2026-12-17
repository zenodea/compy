package dev.compy.ui.workspace

import android.content.Context
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import dev.compy.rex.FractionRect
import dev.compy.rex.LayoutNode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import dev.compy.ui.common.Motion

/**
 * The shape of the window last shown, kept so the next start can draw its panes at once in the
 * terminal's color instead of a blank page while Rex connects. Only the shape is kept: which way
 * each split goes and where its line is, nothing a pane showed. One session's, the last one, and
 * only ever drawn for that same session.
 */
internal object LastLayout {
    private const val PREFS = "last_layout"
    private const val MAX_SHAPE = 2_000
    private const val MAX_PANES = 32

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun key(serverId: String, sessionId: String) = "$serverId\n$sessionId"

    fun read(context: Context, serverId: String, sessionId: String): LayoutShape? = runCatching {
        val p = prefs(context)
        if (p.getString("key", null) != key(serverId, sessionId)) return null
        p.getString("shape", null)?.let(::parseShape)
    }.getOrNull()

    suspend fun save(context: Context, serverId: String, sessionId: String, shape: LayoutShape) = withContext(Dispatchers.IO) {
        val text = encodeShape(shape)
        if (text.length > MAX_SHAPE) return@withContext
        runCatching {
            val p = prefs(context)
            if (p.getString("key", null) == key(serverId, sessionId) && p.getString("shape", null) == text) return@runCatching
            p.edit().putString("key", key(serverId, sessionId)).putString("shape", text).apply()
        }
    }

    /** The shape of a split tree, leaving out which pane is which. Null when it's too big to bother. */
    fun shapeOf(node: LayoutNode): LayoutShape? {
        var panes = 0
        fun walk(n: LayoutNode): LayoutShape? = when (n) {
            is LayoutNode.Leaf -> if (++panes > MAX_PANES) null else LayoutShape.Pane
            is LayoutNode.Split -> {
                val before = walk(n.before)
                val after = walk(n.after)
                if (before == null || after == null) null else LayoutShape.Split(n.horizontal, n.ratio.coerceIn(0.05f, 0.95f), before, after)
            }
        }
        return walk(node)
    }
}

/** A window's panes as shapes only: [Pane] for each pane, [Split] for each line between them. */
internal sealed interface LayoutShape {
    data object Pane : LayoutShape
    data class Split(val horizontal: Boolean, val ratio: Float, val before: LayoutShape, val after: LayoutShape) : LayoutShape
}

/** Written as `p` for a pane and `h0.5(…,…)` or `v0.5(…,…)` for a split side by side or one above the other. */
internal fun encodeShape(shape: LayoutShape): String = when (shape) {
    LayoutShape.Pane -> "p"
    is LayoutShape.Split -> (if (shape.horizontal) "h" else "v") +
        ((shape.ratio * 1000).toInt() / 1000f) + "(" + encodeShape(shape.before) + "," + encodeShape(shape.after) + ")"
}

/** Reads what [encodeShape] wrote. Anything else, as from an older build, gives null. */
internal fun parseShape(text: String): LayoutShape? {
    var at = 0
    fun parse(depth: Int): LayoutShape? {
        if (depth > 40 || at >= text.length) return null
        val c = text[at++]
        if (c == 'p') return LayoutShape.Pane
        if (c != 'h' && c != 'v') return null
        val open = text.indexOf('(', at)
        if (open < 0) return null
        val ratio = text.substring(at, open).toFloatOrNull()?.takeIf { it > 0f && it < 1f } ?: return null
        at = open + 1
        val before = parse(depth + 1) ?: return null
        if (at >= text.length || text[at++] != ',') return null
        val after = parse(depth + 1) ?: return null
        if (at >= text.length || text[at++] != ')') return null
        return LayoutShape.Split(c == 'h', ratio, before, after)
    }
    return parse(0)?.takeIf { at == text.length }
}

internal fun placeShape(shape: LayoutShape, rect: FractionRect, out: MutableList<FractionRect>) {
    when (shape) {
        LayoutShape.Pane -> out += rect
        is LayoutShape.Split -> if (shape.horizontal) {
            val w = rect.w * shape.ratio
            placeShape(shape.before, FractionRect(rect.x, rect.y, w, rect.h), out)
            placeShape(shape.after, FractionRect(rect.x + w, rect.y, rect.w - w, rect.h), out)
        } else {
            val h = rect.h * shape.ratio
            placeShape(shape.before, FractionRect(rect.x, rect.y, rect.w, h), out)
            placeShape(shape.after, FractionRect(rect.x, rect.y + h, rect.w, rect.h - h), out)
        }
    }
}

/** Keeps the shape of the window on screen, for the next start. */
@Composable
internal fun RememberLastLayout(controller: WorkspaceController, layout: LayoutNode?, zoomed: Boolean) {
    val context = LocalContext.current.applicationContext
    LaunchedEffect(layout, zoomed) {
        val shape = if (zoomed) LayoutShape.Pane else layout?.let(LastLayout::shapeOf) ?: return@LaunchedEffect
        LastLayout.save(context, controller.connection.config.id, controller.sessionId, shape)
    }
}

/**
 * What shows while a session is on its way: its panes as they were last time, empty, in the
 * terminal's color, breathing gently so they read as waiting. One pane when nothing was kept.
 * The live panes then take their places, so the window doesn't jump when Rex answers.
 */
@Composable
fun PanePlaceholders(controller: WorkspaceController, modifier: Modifier = Modifier) {
    val context = LocalContext.current.applicationContext
    val shape = remember(controller) {
        LastLayout.read(context, controller.connection.config.id, controller.sessionId) ?: LayoutShape.Pane
    }
    val rects = remember(shape) { mutableListOf<FractionRect>().also { placeShape(shape, FractionRect(0f, 0f, 1f, 1f), it) } }
    val look = LocalPaneLook.current
    val inset = if (rects.size > 1) look.gap / 2 else 0.dp
    val color = Color(paneBackground(controller))
    val breath = rememberInfiniteTransition(label = "waiting")
    // Read only while drawing, so breathing never composes anything again.
    val glow = breath.animateFloat(0f, 1f, infiniteRepeatable(tween(1_200, easing = Motion.Standard), RepeatMode.Reverse), label = "glow")
    val sheen = if (color.luminance() > 0.5f) Color.Black else Color.White
    Box(modifier) {
        rects.forEach { rect ->
            Box(
                Modifier
                    .fractionalPane({ rect }, { inset })
                    .clip(look.shape)
                    .drawBehind {
                        drawRect(color)
                        drawRect(sheen.copy(alpha = 0.035f * glow.value))
                    },
            )
        }
    }
}
