package dev.compy.ui.workspace

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.Dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.compy.rex.FractionRect
import dev.compy.rex.LayerView
import kotlinx.coroutines.delay
import dev.compy.ui.common.Motion
import dev.compy.ui.common.TerminalThemes

/**
 * The panes of one window on their way out. A pane that goes is still drawn where it last was,
 * fading, until its exit has played, instead of vanishing in one frame. Kept outside of state, so
 * that working it out while composing never asks for another composition; only an exit ending does.
 */
internal class PaneExits {
    private val last = HashMap<String, FractionRect>()
    private val leaving = LinkedHashMap<String, FractionRect>()
    private val lastLayers = HashMap<String, Pair<LayerView, Int>>()
    private val leavingLayers = LinkedHashMap<String, Pair<LayerView, Int>>()
    /** Every pane and floating pane this window has shown, so Rex's answer about one can be told apart. */
    private val seen = HashSet<String>()
    private var ended by mutableIntStateOf(0)

    operator fun contains(id: String) = id in leaving || id in leavingLayers

    fun wasShown(id: String) = id in seen

    /**
     * Takes the tiled panes shown now, and gives back those that just left and should play their
     * way out. [gone] says whether a pane that is no longer shown has really gone, rather than
     * moved somewhere else in the window, such as into a floating pane.
     */
    fun update(shown: List<Pair<String, FractionRect>>, gone: (String) -> Boolean): List<Pair<String, FractionRect>> {
        ended // Read, so an exit ending composes the area again without it.
        val now = shown.mapTo(HashSet()) { it.first }
        for ((id, rect) in last) if (id !in now && id !in leaving && gone(id)) leaving[id] = rect
        // One that came back, as when Rex refused to close it, is shown as it is again.
        leaving.keys.removeAll(now)
        last.clear()
        for ((id, rect) in shown) {
            last[id] = rect
            seen += id
        }
        return leaving.map { it.key to it.value }
    }

    /** The same for floating panes, each with its place in the stack. */
    fun updateLayers(layers: List<LayerView>, gone: (LayerView) -> Boolean): List<Pair<LayerView, Int>> {
        ended
        val now = layers.mapTo(HashSet()) { it.id }
        for ((id, entry) in lastLayers) if (id !in now && id !in leavingLayers && gone(entry.first)) leavingLayers[id] = entry
        leavingLayers.keys.removeAll(now)
        lastLayers.clear()
        layers.forEachIndexed { index, layer ->
            lastLayers[layer.id] = layer to index
            seen += layer.id
        }
        return leavingLayers.values.toList()
    }

    /** The exit of [id] has played: it goes for good. */
    fun done(id: String) {
        if (leaving.remove(id) != null || leavingLayers.remove(id) != null) ended++
    }
}

/**
 * Where a pane left, the terminal's own color, until the panes beside it have grown over the room.
 * Without it the page shows through for a moment, a white hole between dark terminals.
 */
@Composable
internal fun LeavingBackdrop(rect: FractionRect, inset: State<Dp>, color: Color, onGone: () -> Unit) {
    val alpha = remember { Animatable(1f) }
    val latest = rememberUpdated(onGone)
    LaunchedEffect(Unit) {
        // The pane fades out over it while its neighbours spring into the room.
        delay((Motion.SHORT + Motion.LONG).toLong())
        alpha.animateTo(0f, Motion.exit())
        latest.value()
    }
    Box(
        Modifier
            .fractionalPane({ rect }, { inset.value })
            .graphicsLayer { this.alpha = alpha.value }
            .clip(LocalPaneLook.current.shape)
            .background(color),
    )
}

/**
 * The color a pane's terminal has before it has drawn anything: the chosen theme's, or the host's
 * as last seen, or black, which is what a terminal shows when nothing says otherwise. Never the
 * page's own color, which would flash white in light mode before the terminal paints.
 */
@Composable
internal fun paneBackground(controller: WorkspaceController): Int {
    val settings by controller.app.settings.collectAsStateWithLifecycle()
    val hostColors by controller.connection.hostTheme.collectAsStateWithLifecycle()
    val systemDark by controller.app.systemDark.collectAsStateWithLifecycle()
    val scheme = MaterialTheme.colorScheme
    return (TerminalThemes.colors(settings, systemDark, scheme)?.background ?: hostColors?.background)
        ?.takeIf { it != 0 } ?: Color.Black.toArgb()
}
