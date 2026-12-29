package dev.compy.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.compy.Selection
import dev.compy.ui.common.BlockedColor
import dev.compy.ui.common.LocalHaptics

internal data class DeckEntry(
    val key: Selection,
    val name: String,
    val host: String,
    val windows: Int,
    val waiting: Boolean,
)

@Composable
internal fun SessionDeck(
    entries: List<DeckEntry>,
    selected: Selection,
    onSelect: (Selection) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (entries.isEmpty()) return
    val index = entries.indexOfFirst { it.key == selected }
    val target = (index - 1).coerceAtLeast(0)
    val state = rememberLazyListState(initialFirstVisibleItemIndex = target)
    val colors = MaterialTheme.colorScheme
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val gutter = 12.dp
        val gap = 8.dp
        val width = ((maxWidth - gutter * 2 - gap * 2) / 3).coerceIn(88.dp, 168.dp)
        LaunchedEffect(selected, index, maxWidth) {
            if (index < 0) return@LaunchedEffect
            val layout = state.layoutInfo
            val item = layout.visibleItemsInfo.firstOrNull { it.index == index }
            if (item == null || item.offset < layout.viewportStartOffset ||
                item.offset + item.size > layout.viewportEndOffset
            ) state.animateScrollToItem(target)
        }
        LazyRow(
            state = state,
            contentPadding = PaddingValues(horizontal = gutter),
            horizontalArrangement = Arrangement.spacedBy(gap),
        ) {
            items(entries, key = { "${it.key.serverId.length}:${it.key.serverId}${it.key.sessionId}" }) { entry ->
                val active = entry.key == selected
                val tint = if (active) colors.primary else colors.onSurfaceVariant
                Column(
                    Modifier.width(width).deckSurface(active)
                        .selectable(active, role = Role.Tab) { onSelect(entry.key) }
                        .padding(12.dp),
                ) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Outlined.Folder, null, Modifier.size(18.dp), tint = tint)
                        Text(
                            entry.windows.toString(), color = tint, style = MaterialTheme.typography.bodySmall,
                            textAlign = TextAlign.End, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f).semantics {
                                contentDescription = if (entry.windows == 1) "1 window" else "${entry.windows} windows"
                            },
                        )
                        if (entry.waiting) {
                            Box(Modifier.padding(start = 5.dp).size(8.dp).background(BlockedColor, CircleShape)
                                .semantics { contentDescription = "Needs you" })
                        }
                    }
                    Spacer(Modifier.height(9.dp))
                    Text(
                        entry.name, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold,
                        color = if (active) colors.primary else colors.onSurface,
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                    DeckCaption(entry.host)
                }
            }
        }
    }
}

@Composable
internal fun PinnedWindowCard(
    title: String,
    sessionName: String,
    selected: Boolean,
    compact: Boolean,
    tile: @Composable () -> Unit,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val haptics = LocalHaptics.current
    val card = modifier.minimumInteractiveComponentSize()
        .then(if (compact) Modifier.widthIn(max = 190.dp) else Modifier.width(116.dp))
        .deckSurface(selected)
        .semantics {
            this.selected = selected
            if (compact) contentDescription = "$title, $sessionName"
        }
        .combinedClickable(
            role = Role.Button, onClick = onClick, hapticFeedbackEnabled = false,
            onLongClickLabel = "Window options", onLongClick = { haptics.longPress(); onLongClick() },
        )
    if (compact) {
        Row(
            card.padding(start = 8.dp, end = 10.dp, top = 8.dp, bottom = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(7.dp), verticalAlignment = Alignment.CenterVertically,
        ) {
            tile()
            Text(title, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    } else {
        Column(card.padding(12.dp)) {
            tile()
            Spacer(Modifier.height(12.dp))
            Text(
                title, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold,
                lineHeight = 16.sp, minLines = 2, maxLines = 2, overflow = TextOverflow.Ellipsis,
            )
            DeckCaption(sessionName)
        }
    }
}

@Composable
private fun Modifier.deckSurface(active: Boolean): Modifier {
    val colors = MaterialTheme.colorScheme
    val shape = MaterialTheme.shapes.small
    val stroke = if (active) colors.primary.copy(alpha = 0.54f) else colors.outlineVariant.copy(alpha = 0.6f)
    return clip(shape).background(colors.surfaceContainerLow)
        .then(if (active) Modifier.background(colors.primary.copy(alpha = 0.14f)) else Modifier)
        .border(1.dp, stroke, shape)
}

@Composable
private fun DeckCaption(text: String) {
    Text(
        text, modifier = Modifier.padding(top = 4.dp), style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis,
    )
}
