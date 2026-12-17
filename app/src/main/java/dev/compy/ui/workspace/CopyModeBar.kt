package dev.compy.ui.workspace

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.core.tween
import androidx.compose.animation.togetherWith
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.compy.term.CopyKey
import dev.compy.term.CopyKind
import dev.compy.term.CopyState
import dev.compy.ui.common.LocalHaptics
import dev.compy.ui.common.Motion
import dev.compy.ui.common.RoundButton

/**
 * Copy mode worked by touch, for a phone with no keyboard: a bar at the foot of the pane that
 * says copy mode is on and how to leave it, starts a selection of each kind, searches, and
 * copies. Each button is one of copy mode's own keys (`v`, `V`, Ctrl+V, `/`, `y`, Escape), so
 * a keyboard and the bar can be used together. A tap on the text moves the cursor, which grows
 * the selection once one is started.
 */
@Composable
internal fun CopyModeBar(state: CopyState, onKey: (CopyKey) -> Unit, onSearch: () -> Unit, onLeave: () -> Unit, modifier: Modifier = Modifier) {
    val scheme = MaterialTheme.colorScheme
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        // What to do next, or what the keys are waiting for.
        val note = copyNote(state)
        AnimatedContent(note, transitionSpec = { fadeIn(Motion.enter(Motion.BRISK)) togetherWith fadeOut(Motion.exit(Motion.QUICK)) }, label = "copy-note") { text ->
            Text(
                text,
                Modifier
                    .padding(bottom = 6.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(scheme.inverseSurface.copy(alpha = 0.88f))
                    .padding(horizontal = 10.dp, vertical = 4.dp),
                style = MaterialTheme.typography.labelMedium,
                color = scheme.inverseOnSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Surface(shape = CircleShape, color = scheme.surfaceContainerHigh, shadowElevation = 3.dp, tonalElevation = 2.dp) {
            Row(
                Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                RoundButton(Icons.Rounded.Close, "Leave copy mode", size = 40.dp, filled = false, tint = scheme.onSurfaceVariant, onClick = onLeave)
                KindButton("Select", state.selection == CopyKind.Character) { onKey(CopyKey.Typed('v'.code)) }
                KindButton("Lines", state.selection == CopyKind.Line) { onKey(CopyKey.Typed('V'.code)) }
                KindButton("Block", state.selection == CopyKind.Rectangle) { onKey(CopyKey.Ctrl('v')) }
                RoundButton(Icons.Rounded.Search, "Search", size = 40.dp, filled = false, tint = scheme.onSurfaceVariant, onClick = onSearch)
                val ready = state.selection != null
                val fill by animateColorAsState(if (ready) scheme.primary else scheme.surfaceContainerHighest, Motion.effects(), label = "copy-fill")
                val ink by animateColorAsState(if (ready) scheme.onPrimary else scheme.onSurfaceVariant.copy(alpha = 0.6f), Motion.effects(), label = "copy-ink")
                Row(
                    Modifier
                        .padding(start = 2.dp, end = 2.dp)
                        .heightIn(min = 48.dp)
                        .clip(CircleShape)
                        .clickable(enabled = ready, role = Role.Button, onClickLabel = "Copy the selection") {
                            // The copy itself confirms, with the clipboard's own note.
                            onKey(CopyKey.Typed('y'.code))
                        }
                        .padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        Modifier.height(40.dp).clip(CircleShape).background(fill).padding(horizontal = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.Rounded.ContentCopy, null, Modifier.size(18.dp), tint = ink)
                        Text("Copy", Modifier.padding(start = 6.dp), style = MaterialTheme.typography.labelLarge, color = ink)
                    }
                }
            }
        }
    }
}

/** The line over the bar: what the keys are waiting for, or what to do next. */
internal fun copyNote(state: CopyState): String {
    val status = state.status
    return when {
        state.searching -> status.drop(1).let { if (it.isEmpty()) "Type what to search for" else "Search: $it" }
        status == "not found" -> "Not found"
        status == "COPY find…" -> "Type the letter to go to"
        status.removePrefix("COPY ").toIntOrNull() != null -> "Times: ${status.removePrefix("COPY ")}"
        state.selection == null -> "Tap the text to move the cursor, then start a selection"
        else -> "Tap where the selection should end"
    }
}

/** One kind of selection: lit while the selection is of that kind. A second tap on the lit one drops the selection. */
@Composable
private fun KindButton(label: String, on: Boolean, onClick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val haptics = LocalHaptics.current
    val fill by animateColorAsState(if (on) scheme.secondaryContainer else scheme.surfaceContainerHigh, Motion.effects(), label = "kind-fill")
    val ink by animateColorAsState(if (on) scheme.onSecondaryContainer else scheme.onSurface, Motion.effects(), label = "kind-ink")
    Box(
        Modifier
            .heightIn(min = 48.dp)
            .widthIn(min = 48.dp)
            .clip(CircleShape)
            .clickable(role = Role.Tab) {
                haptics.toggle(!on)
                onClick()
            }
            .semantics {
                selected = on
                contentDescription = if (on) "$label, selecting. Tap to stop selecting" else "Start selecting: $label"
            }
            .padding(vertical = 4.dp),
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.height(40.dp).clip(CircleShape).background(fill).padding(horizontal = 14.dp), contentAlignment = Alignment.Center) {
            Text(label, style = MaterialTheme.typography.labelLarge, color = ink)
        }
    }
}

/** The copy mode bar of one pane, sliding up from its foot while the pane is in copy mode. */
@Composable
internal fun CopyModeOverlay(controller: WorkspaceController, blockId: String, state: CopyState?, modifier: Modifier = Modifier) {
    // Kept while the bar slides away, so it leaves as it was.
    val last = remember(blockId) { arrayOfNulls<CopyState>(1) }
    if (state != null) last[0] = state
    AnimatedVisibility(
        state != null,
        modifier,
        enter = slideInVertically(Motion.enter()) { it / 2 } + fadeIn(Motion.enter(Motion.BRISK)),
        exit = slideOutVertically(Motion.exit()) { it / 2 } + fadeOut(tween(90, easing = Motion.StandardAccelerate)),
    ) {
        val shown = state ?: last[0] ?: return@AnimatedVisibility
        CopyModeBar(
            shown,
            onKey = { controller.view(blockId)?.copyPress(it) },
            onSearch = {
                val view = controller.view(blockId)
                if (view?.copyPress(CopyKey.Typed('/'.code)) == true) view.showKeyboard()
            },
            onLeave = { controller.view(blockId)?.exitCopyMode(yank = false) },
        )
    }
}
