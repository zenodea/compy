package dev.compy.ui.workspace

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.compy.rex.FractionRect
import dev.compy.rex.WindowView
import dev.compy.rex.paneRects
import dev.compy.ui.common.LocalHaptics
import dev.compy.ui.common.Motion

/** One pane on the map: where it is in the window, and whether it floats over the layout. */
internal data class MapPane(val blockId: String, val rect: FractionRect, val floating: Boolean)

/** Every pane of a window that can be gone to, as the map draws them: the layout's first, then the floating ones on top. */
internal fun mapPanes(window: WindowView): List<MapPane> =
    paneRects(window.tiledLayer?.layout).map { MapPane(it.first, it.second, floating = false) } +
        window.floatingLayers.filterNot { it.minimized }.flatMap { layer -> layer.blocks.map { MapPane(it.id, layer.bounds, floating = true) } }

/**
 * The name each pane is shown by on the map. Panes running the same program would all read the
 * same, so those are numbered in the order they appear, as in "nu 1" and "nu 2".
 */
internal fun mapLabels(panes: List<MapPane>, titles: Map<String, String>): Map<String, String> {
    val names = panes.associate { it.blockId to (titles[it.blockId]?.takeIf { t -> t.isNotBlank() } ?: "Pane") }
    val counts = names.values.groupingBy { it }.eachCount()
    val seen = HashMap<String, Int>()
    return names.mapValues { (_, name) ->
        if ((counts[name] ?: 0) < 2) name else "$name ${seen.merge(name, 1, Int::plus)}"
    }
}

/**
 * A small picture of a window's layout, shown while one pane fills the screen, with that pane
 * lit. It says where you are among the panes and which way the others lie. Tapped, it grows
 * large enough to pick a pane from, each with its name.
 */
@Composable
fun PaneMap(window: WindowView, shown: String, titles: Map<String, String>, onPick: (String) -> Unit, modifier: Modifier = Modifier) {
    val scheme = MaterialTheme.colorScheme
    var open by remember(window.id) { mutableStateOf(false) }
    val panes = remember(window) { mapPanes(window) }
    val labels = remember(panes, titles) { mapLabels(panes, titles) }
    val haptics = LocalHaptics.current
    // Grows out of its corner when one pane starts filling the screen.
    val appear = remember { Animatable(0f) }
    LaunchedEffect(Unit) { appear.animateTo(1f, Motion.enter()) }
    val width by animateDpAsState(if (open) 232.dp else 44.dp, Motion.spatial(), label = "map-width")
    val height by animateDpAsState(if (open) 168.dp else 32.dp, Motion.spatial(), label = "map-height")
    val gap = if (open) 2.dp else 1.dp
    Box(
        modifier
            .graphicsLayer {
                alpha = appear.value
                val scale = 0.6f + 0.4f * appear.value
                scaleX = scale
                scaleY = scale
                transformOrigin = TransformOrigin(1f, 0f)
            }
            // Closed it is smaller than a fingertip; the room around it takes the tap too.
            .minimumInteractiveComponentSize()
            .size(width, height)
            .clip(RoundedCornerShape(if (open) 16.dp else 9.dp))
            .background(scheme.surfaceContainerHighest.copy(alpha = 0.94f))
            .clickable(onClickLabel = if (open) "Close the map of panes" else "Choose a pane") {
                open = !open
                haptics.toggle(open)
            }
            .semantics { contentDescription = "Map of this window's ${panes.size} panes" }
            .padding(if (open) 6.dp else 3.dp),
    ) {
        BoxWithConstraints {
            val w = maxWidth
            val h = maxHeight
            panes.forEach { pane ->
                val lit = pane.blockId == shown
                val shape = RoundedCornerShape(if (open) 8.dp else 3.dp)
                Box(
                    Modifier
                        .offset(w * pane.rect.x + gap, h * pane.rect.y + gap)
                        .size((w * pane.rect.w - gap * 2).coerceAtLeast(2.dp), (h * pane.rect.h - gap * 2).coerceAtLeast(2.dp))
                        .clip(shape)
                        .background(if (lit) scheme.primary else scheme.onSurfaceVariant.copy(alpha = if (pane.floating) 0.5f else 0.28f))
                        // A floating pane lies over the layout, so it is outlined to stand apart from it.
                        .then(if (pane.floating) Modifier.border(1.dp, scheme.surfaceContainerHighest, shape) else Modifier)
                        .then(
                            if (open) {
                                Modifier.clickable(onClickLabel = "Go to ${labels[pane.blockId]}") {
                                    open = false
                                    if (!lit) haptics.tick()
                                    onPick(pane.blockId)
                                }
                            } else {
                                Modifier
                            },
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    if (open) {
                        Text(
                            labels[pane.blockId] ?: "Pane",
                            Modifier.padding(horizontal = 4.dp),
                            style = MaterialTheme.typography.labelSmall,
                            color = if (lit) scheme.onPrimary else scheme.onSurface,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}
