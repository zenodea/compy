package dev.compy.ui.workspace

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Transition
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.FullscreenExit
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.compy.rex.ConnectionState
import dev.compy.rex.ServerConnection
import kotlinx.coroutines.delay
import dev.compy.ui.common.Motion

/** The color behind a terminal's text, as the panes of this session draw it. */
@Composable
internal fun terminalBackdrop(controller: WorkspaceController): Color = Color(paneBackground(controller))

/**
 * Fills the gaps between panes with [color] while [switching] moves from one window to another,
 * so the light page never shows through a terminal that is fading. It fades away once the new
 * window is in place, which only the thin gaps between panes still show by then. [enabled] is read
 * when a switch starts.
 */
@Composable
internal fun Modifier.windowSwitchBackdrop(switching: Transition<String>, color: Color, enabled: () -> Boolean): Modifier {
    val alpha = remember { Animatable(0f) }
    val shownColor by rememberUpdatedState(color)
    val on by rememberUpdatedState(enabled)
    LaunchedEffect(switching) {
        snapshotFlow { switching.currentState != switching.targetState }.collect { moving ->
            if (moving && on()) alpha.snapTo(1f) else if (!moving) alpha.animateTo(0f, Motion.exit())
        }
    }
    // Read while drawing, so the fade never recomposes the panes.
    return drawBehind { if (alpha.value > 0f) drawRect(shownColor, alpha = alpha.value) }
}

/** How long the connection may be down before saying so; a quick reconnect shows nothing. */
private const val OFFLINE_GRACE_MS = 700L
private const val BACK_ONLINE_MS = 1_500L

/**
 * Says the server can't be reached, lying over the top of the panes so no terminal changes size,
 * with Retry to try at once. When the connection comes back it says so for a moment, then slides
 * away.
 */
@Composable
internal fun ConnectionBanner(connection: ServerConnection, modifier: Modifier = Modifier) {
    val state by connection.state.collectAsStateWithLifecycle()
    val connected = state == ConnectionState.Connected
    var reason by remember { mutableStateOf("") }
    (state as? ConnectionState.Offline)?.let { reason = it.reason }
    var offline by remember { mutableStateOf(false) }
    var backOnline by remember { mutableStateOf(false) }
    LaunchedEffect(connected) {
        if (!connected) {
            backOnline = false
            delay(OFFLINE_GRACE_MS)
            offline = true
        } else if (offline) {
            offline = false
            backOnline = true
            delay(BACK_ONLINE_MS)
            backOnline = false
        }
    }
    val scheme = MaterialTheme.colorScheme
    val container by animateColorAsState(if (offline) scheme.errorContainer else scheme.secondaryContainer, Motion.effects(), label = "banner")
    val content by animateColorAsState(if (offline) scheme.onErrorContainer else scheme.onSecondaryContainer, Motion.effects(), label = "banner-text")
    AnimatedVisibility(offline || backOnline, modifier, enter = Motion.bannerIn, exit = Motion.bannerOut) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 6.dp)
                .shadow(3.dp, RoundedCornerShape(12.dp))
                .clip(RoundedCornerShape(12.dp))
                .background(container)
                .heightIn(min = 40.dp)
                .padding(start = 12.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                when {
                    !offline -> "Back online"
                    // Coming back from the background isn't being offline, only connecting again.
                    reason == PAUSED || reason.isEmpty() -> "Connecting…"
                    else -> "Offline: $reason. Trying again…"
                },
                Modifier.weight(1f).padding(vertical = 8.dp),
                style = MaterialTheme.typography.bodySmall,
                color = content,
            )
            if (offline) {
                TextButton(onClick = { connection.retryNow() }) { Text("Retry", color = content) }
            }
        }
    }
}

private const val PAUSED = "Paused"

/**
 * Stands in for a session's panes until its layout arrives: one pane in the terminals' own color
 * that breathes slowly. It shows after a moment, so a quick load never flashes it.
 */
@Composable
internal fun SessionLoading(color: Color, modifier: Modifier = Modifier) {
    val shape = LocalPaneLook.current.shape
    val shown = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        delay(LOADING_SHOWS_AFTER_MS)
        shown.animateTo(1f, Motion.enter())
    }
    val breathing = rememberInfiniteTransition(label = "loading")
    val pulse = breathing.animateFloat(0.8f, 1f, infiniteRepeatable(tween(1_100, easing = Motion.Standard), RepeatMode.Reverse), label = "pulse")
    // Both read while drawing, so the breathing never recomposes anything.
    Box(
        modifier.semantics { contentDescription = "Loading the session" }.drawBehind {
            drawOutline(shape.createOutline(size, layoutDirection, this), color, alpha = shown.value * pulse.value)
        },
    )
}

/** A session whose last window was closed, with the way to start another. */
@Composable
internal fun NoWindows(onNewWindow: () -> Unit, modifier: Modifier = Modifier) {
    Column(modifier.padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text("This session has no windows", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        FilledTonalButton(onClick = onNewWindow, Modifier.padding(top = 12.dp)) {
            Icon(Icons.Rounded.Add, null, Modifier.size(18.dp))
            Text("New window", Modifier.padding(start = 8.dp))
        }
    }
}

private const val LOADING_SHOWS_AFTER_MS = 150L

/**
 * Says, in the top bar, that one pane fills the window and [hidden] others are out of sight.
 * Tapping it shows them all again.
 */
@Composable
internal fun ZoomedChip(hidden: Int, onShowAll: () -> Unit, modifier: Modifier = Modifier) {
    val scheme = MaterialTheme.colorScheme
    val text = "$hidden hidden"
    Row(
        modifier
            .minimumInteractiveComponentSize()
            .clip(CircleShape)
            .background(scheme.secondaryContainer)
            .clickable(onClickLabel = "Show all panes", onClick = onShowAll)
            .semantics(mergeDescendants = true) { contentDescription = "Zoomed, $text. Show all panes." }
            .padding(start = 8.dp, end = 10.dp, top = 5.dp, bottom = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Rounded.FullscreenExit, null, Modifier.size(16.dp), tint = scheme.onSecondaryContainer)
        Text(text, Modifier.padding(start = 4.dp), style = MaterialTheme.typography.labelMedium, color = scheme.onSecondaryContainer, maxLines = 1)
    }
}
