package dev.compy.ui.workspace

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.compy.rex.SessionView
import dev.compy.rex.tabMoveTarget
import dev.compy.rex.WindowType
import dev.compy.rex.WindowView
import dev.compy.ui.common.LocalHaptics
import dev.compy.ui.common.Motion
import dev.compy.ui.common.ReadMenuItem
import dev.compy.ui.common.RenameDialog
import dev.compy.ui.common.RoundButton
import dev.compy.ui.common.WindowTile
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

private val TAB_HEIGHT = 48.dp
private val TAB_GAP = 2.dp
private val TAB_MIN = 72.dp
private val TAB_MAX = 128.dp
private val CAPSULE_INSET = 8.dp
private val BUTTON = 40.dp
private val ROW_GAP = 4.dp
private val SIDE_PAD = 8.dp

/**
 * A session's windows as a row of tabs that hold still. Every tab has the same width, worked out
 * from how many there are and never from which is chosen, so a second tap lands where the first
 * one saw it. The chosen tab is marked by a pill that slides behind the row. The row only scrolls,
 * by itself, when the chosen tab would be out of sight. Hold a tab to rename, mute or close it.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun WindowTabs(controller: WorkspaceController, view: SessionView, onMessage: (String) -> Unit, onOpenComposer: () -> Unit) {
    val connection = controller.connection
    val statuses by connection.statuses.collectAsStateWithLifecycle()
    val attention by connection.attention.collectAsStateWithLifecycle()
    val titles by connection.titles.collectAsStateWithLifecycle()
    val programs by connection.programs.collectAsStateWithLifecycle()
    val settings by controller.app.settings.collectAsStateWithLifecycle()
    val haptics = LocalHaptics.current
    val scheme = MaterialTheme.colorScheme
    var menuFor by remember { mutableStateOf<String?>(null) }
    var renaming by remember { mutableStateOf<WindowView?>(null) }
    val windows = view.windows
    val activeId = view.activeWindow?.id
    val activeIndex = windows.indexOfFirst { it.id == activeId }.coerceAtLeast(0)
    val scroll = rememberScrollState()
    val density = LocalDensity.current

    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val room = maxWidth - SIDE_PAD * 2 - (BUTTON + ROW_GAP) * 2 - CAPSULE_INSET * 2
        val count = windows.size.coerceAtLeast(1)
        val tabWidth = ((room - TAB_GAP * (count - 1)) / count).coerceIn(TAB_MIN, TAB_MAX)
        // Match Row's pixel rounding, or the scroll target drifts by pixels on long rows.
        val tabPx = with(density) { tabWidth.roundToPx() }
        val step = with(density) { tabPx + TAB_GAP.roundToPx() }

        // Where the marker sits, counted in tabs. It slides to a newly chosen tab, but jumps when
        // only the chosen tab's place changed, as when a window before it closed.
        val marker = remember { Animatable(activeIndex.toFloat()) }
        var markedId by remember { mutableStateOf(activeId) }
        LaunchedEffect(activeId, activeIndex) {
            val moved = markedId != activeId
            markedId = activeId
            if (moved) marker.animateTo(activeIndex.toFloat(), Motion.spatial()) else marker.snapTo(activeIndex.toFloat())
        }
        // Scroll only to bring the chosen tab into sight, never to center it.
        val viewport = scroll.viewportSize
        LaunchedEffect(activeId, activeIndex, viewport, step) {
            if (viewport <= 0) return@LaunchedEffect
            val margin = minOf((viewport - tabPx).coerceAtLeast(0) / 2, with(density) { 10.dp.roundToPx() })
            val left = (activeIndex * step - margin).coerceAtLeast(0)
            val right = (activeIndex * step + tabPx + margin - viewport).coerceAtMost(scroll.maxValue)
            when {
                left < scroll.value -> scroll.animateScrollTo(left, Motion.move())
                right > scroll.value -> scroll.animateScrollTo(right, Motion.move())
            }
        }

        Row(
            Modifier.fillMaxWidth().padding(horizontal = SIDE_PAD),
            horizontalArrangement = Arrangement.spacedBy(ROW_GAP, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val capsule = scheme.surfaceContainerHigh
            val chosen = scheme.secondaryContainer
            Row(
                Modifier
                    .weight(1f, fill = false)
                    .height(TAB_HEIGHT)
                    // The capsule is drawn smaller than the row, which keeps a 48 dp touch height.
                    .drawBehind {
                        val inset = 4.dp.toPx()
                        drawRoundRect(capsule, Offset(0f, inset), Size(size.width, size.height - inset * 2), CornerRadius(size.height / 2))
                    }
                    // Keep partial tabs inside the rounded ends and fade them into the capsule.
                    .padding(horizontal = CAPSULE_INSET)
                    .drawWithCache {
                        val rtl = layoutDirection == LayoutDirection.Rtl
                        val edge = minOf(14.dp.toPx(), size.width / 3)
                        val clear = capsule.copy(alpha = 0f)
                        val left = Brush.horizontalGradient(listOf(capsule, clear), endX = edge)
                        val right = Brush.horizontalGradient(listOf(clear, capsule), startX = size.width - edge)
                        val inset = 7.dp.toPx()
                        val bounds = Size(size.width, size.height - 2 * inset)
                        onDrawWithContent {
                            drawContent()
                            if (if (rtl) scroll.canScrollForward else scroll.canScrollBackward) drawRect(left, Offset(0f, inset), bounds)
                            if (if (rtl) scroll.canScrollBackward else scroll.canScrollForward) drawRect(right, Offset(0f, inset), bounds)
                        }
                    }
                    .horizontalScroll(scroll)
                    // Read while drawing, so the slide never recomposes the tabs.
                    .drawBehind {
                        val inset = 7.dp.toPx()
                        val h = size.height - inset * 2
                        val start = marker.value * step
                        val x = if (layoutDirection == LayoutDirection.Rtl) size.width - start - tabPx else start
                        drawRoundRect(chosen, Offset(x, inset), Size(tabPx.toFloat(), h), CornerRadius(h / 2))
                    },
                horizontalArrangement = Arrangement.spacedBy(TAB_GAP),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                windows.forEach { window ->
                    val active = window.id == activeId
                    val key = controller.keyFor(window.id)
                    val textColor by animateColorAsState(if (active) scheme.onSecondaryContainer else scheme.onSurfaceVariant, Motion.effects(), label = "tab")
                    Box {
                        Row(
                            Modifier
                                .width(tabWidth)
                                .height(TAB_HEIGHT)
                                .semantics { selected = active }
                                .combinedClickable(
                                    role = Role.Tab,
                                    // The pill is the press feedback; a ripple would spill over the 48 dp row.
                                    indication = null,
                                    interactionSource = null,
                                    onClick = {
                                        if (!active) {
                                            haptics.tick()
                                            controller.showWindow(window.id)
                                        }
                                    },
                                    onLongClick = { menuFor = window.id },
                                )
                                .padding(horizontal = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            WindowTile(window, statuses, programs, attention, size = 20.dp, unread = key in controller.app.unreadWindows)
                            Text(
                                window.displayTitle(titles),
                                Modifier.padding(start = 5.dp),
                                style = MaterialTheme.typography.labelMedium,
                                color = textColor,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        DropdownMenu(menuFor == window.id, onDismissRequest = { menuFor = null }) {
                            DropdownMenuItem(text = { Text("Rename") }, onClick = {
                                menuFor = null
                                renaming = window
                            })
                            // Windows keep their order on the server, so another device sees the move too.
                            listOf(false to "Move left", true to "Move right").forEach { (forward, name) ->
                                val move = view.tabMoveTarget(window.id, forward)
                                DropdownMenuItem(text = { Text(name) }, enabled = move != null, onClick = {
                                    menuFor = null
                                    move?.let { connection.moveWindow(controller.sessionId, window.id, it.beforeWindowId, onMessage) }
                                })
                            }
                            ReadMenuItem(controller.app.unreadWindows, key) { menuFor = null }
                            val muted = window.id in settings.mutedTabs
                            DropdownMenuItem(text = { Text(if (muted) "Unmute alerts" else "Mute alerts") }, onClick = {
                                menuFor = null
                                controller.app.setTabMuted(connection, window, !muted)
                            })
                            DropdownMenuItem(text = { Text("Close window", color = scheme.error) }, onClick = {
                                menuFor = null
                                connection.closeWindow(controller.sessionId, window.id, onMessage)
                            })
                        }
                    }
                }
            }
            NewWindowButton(controller, onMessage, inTabs = true)
            ComposeButton(controller, onOpenComposer)
        }
    }
    renaming?.let { window ->
        RenameDialog("Rename window", window.label, onDismiss = { renaming = null }) { label ->
            renaming = null
            connection.renameWindow(controller.sessionId, window.id, label, onMessage)
        }
    }
}

/** A tap keeps the shell shortcut. Only ask for the host's supported types on a hold. */
@Composable
internal fun NewWindowButton(controller: WorkspaceController, onMessage: (String) -> Unit, inTabs: Boolean = false) {
    val connection = controller.connection
    val scheme = MaterialTheme.colorScheme
    var open by remember(controller) { mutableStateOf(false) }
    Box {
        RoundButton(
            Icons.Rounded.Add, "New window, hold for window types",
            size = BUTTON,
            tint = if (inTabs) scheme.onSurfaceVariant else scheme.onSurface,
            onLongClick = { open = true },
        ) { connection.newWindow(controller.sessionId, onMessage) }
        if (open) {
            var types by remember { mutableStateOf<List<WindowType>?>(null) }
            LaunchedEffect(connection) {
                try {
                    types = connection.availableWindowTypes()
                } catch (e: Exception) {
                    currentCoroutineContext().ensureActive()
                    open = false
                    onMessage(e.message ?: "Couldn’t load window types")
                }
            }
            DropdownMenu(true, onDismissRequest = { open = false }) {
                val available = types
                if (available.isNullOrEmpty()) {
                    DropdownMenuItem(enabled = false, onClick = {}, text = {
                        Text(if (available == null) "Loading window types…" else "No window types available")
                    })
                }
                available.orEmpty().forEach { type ->
                    DropdownMenuItem(text = { Text(type.title) }, onClick = {
                        open = false
                        connection.newWindow(controller.sessionId, onMessage, type)
                    })
                }
            }
        }
    }
}
