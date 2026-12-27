package dev.compy.ui.palette

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.LinkOff
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.SearchOff
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.compy.AppState
import dev.compy.Selection
import dev.compy.ui.common.EmptyState
import dev.compy.ui.common.LocalHaptics
import dev.compy.ui.common.Motion
import dev.compy.ui.common.ProgramTile
import dev.compy.ui.common.RoundButton
import dev.compy.ui.common.StatusDot

// At the last result, don't fling the already expanded sheet past its top anchor.
// Downward gestures at the first result still reach the sheet for dismissal.
private object ResultsEdge : NestedScrollConnection {
    override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource) =
        Offset(0f, available.y.coerceAtMost(0f))

    override suspend fun onPostFling(consumed: Velocity, available: Velocity) =
        Velocity(0f, available.y.coerceAtMost(0f))
}

/** The places used lately in this run of the app, which Go to Anything puts first. */
internal val recentPlaces = RecentPlaces()

/** Notes that a session, window and pane are in use, for Go to Anything's order. */
internal fun visitPlace(serverId: String, sessionId: String, windowId: String?, blockId: String?) {
    recentPlaces.visit(
        RecentPlaces.session(serverId, sessionId),
        windowId?.let { RecentPlaces.window(serverId, it) },
        blockId?.let { RecentPlaces.block(serverId, it) },
    )
}

/**
 * One search over every session, window and pane on every connected server. It reads only what
 * Compy already holds, so the list follows each letter typed without asking the servers anything.
 * What needs you and what you used lately come first; tapping a row goes there. With [onFolder],
 * a search also finds the folders gone to lately, and picking one hands it there.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GoToAnything(app: AppState, onFolder: ((String) -> Unit)? = null, onClose: () -> Unit) {
    val connections by app.connections.collectAsStateWithLifecycle()
    val selection by app.selection.collectAsStateWithLifecycle()
    val servers = connections.values.toList()
    val gathered = ArrayList<ServerPlaces>()
    val statusAll = HashMap<String, dev.compy.rex.ProgramStatus>()
    val attentionAll = HashSet<String>()
    for (c in servers) {
        key(c.config.id) {
            val label by c.label.collectAsState()
            val sessions by c.sessions.collectAsState()
            val views by c.views.collectAsState()
            val detached by c.detached.collectAsState()
            val statuses by c.statuses.collectAsState()
            val attention by c.attention.collectAsState()
            val titles by c.titles.collectAsState()
            val programs by c.programs.collectAsState()
            val folders by c.folders.collectAsState()
            val folderPaths by c.folderPaths.collectAsState()
            gathered += ServerPlaces(c.config.id, label, sessions, views, detached, statuses, attention, titles, programs, folders, folderPaths)
            statusAll += statuses
            attentionAll += attention
        }
    }
    val settings by app.settings.collectAsStateWithLifecycle()
    val folders = if (onFolder != null) settings.recentFolders else emptyList()
    val places = remember(gathered.toList(), selection, folders) {
        GoToRanking.places(gathered, selection?.serverId, selection?.sessionId, recentPlaces) + GoToRanking.folderPlaces(folders)
    }
    var query by remember { mutableStateOf("") }
    val shown = remember(query, places) { GoToRanking.rank(query, places) }
    val list = rememberLazyListState()
    // The best match stays in sight at the top as the search narrows.
    LaunchedEffect(query) { list.scrollToItem(0) }
    val haptics = LocalHaptics.current
    val scheme = MaterialTheme.colorScheme
    fun pick(place: Place) {
        haptics.confirm()
        onClose()
        if (place.kind == PlaceKind.Folder) place.path?.let { onFolder?.invoke(it) } else go(app, place)
    }

    ModalBottomSheet(
        onDismissRequest = onClose,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = scheme.surfaceContainer,
    ) {
        // A fixed height, so the search field stays put while the matches change under it.
        Column(Modifier.fillMaxHeight(0.88f).imePadding()) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
                    .height(48.dp)
                    .clip(CircleShape)
                    .background(scheme.surfaceContainerHighest)
                    .padding(start = 14.dp, end = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Rounded.Search, null, Modifier.size(18.dp), tint = scheme.onSurfaceVariant)
                Box(Modifier.padding(start = 10.dp).weight(1f), contentAlignment = Alignment.CenterStart) {
                    if (query.isEmpty()) {
                        Text("Go to a session, window or pane", style = MaterialTheme.typography.bodyMedium, color = scheme.onSurfaceVariant, maxLines = 1)
                    }
                    BasicTextField(
                        query, { query = it },
                        singleLine = true,
                        textStyle = MaterialTheme.typography.bodyMedium.copy(color = scheme.onSurface),
                        cursorBrush = SolidColor(scheme.primary),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go, autoCorrectEnabled = false),
                        keyboardActions = KeyboardActions(onGo = { shown.firstOrNull()?.let(::pick) }),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                if (query.isNotEmpty()) {
                    RoundButton(Icons.Rounded.Close, "Clear", size = 40.dp, filled = false, tint = scheme.onSurfaceVariant) { query = "" }
                }
            }
            LazyColumn(
                Modifier.weight(1f).nestedScroll(ResultsEdge), state = list,
                contentPadding = PaddingValues(top = 6.dp, bottom = 20.dp),
                overscrollEffect = null,
            ) {
                items(shown, key = { it.key }) { place ->
                    PlaceRow(place, statusAll, attentionAll, Modifier.animateItem(fadeInSpec = Motion.enter(Motion.BRISK), placementSpec = Motion.spatialOffset(), fadeOutSpec = Motion.exit(Motion.QUICK))) { pick(place) }
                }
                if (shown.isEmpty()) {
                    item(key = "empty") {
                        if (places.none { it.kind != PlaceKind.Folder }) {
                            EmptyState(Icons.Rounded.LinkOff, "Nothing to go to yet", "Connect to a server first", Modifier.fillMaxWidth().animateItem())
                        } else {
                            EmptyState(Icons.Rounded.SearchOff, "Nothing matches \u201c${query.trim()}\u201d", "Try fewer letters, or part of a folder or program name", Modifier.fillMaxWidth().animateItem())
                        }
                    }
                }
            }
        }
    }
}

/** Goes to a place: opens its session, then shows its window or pane however it's tucked away. */
private fun go(app: AppState, place: Place) {
    if (place.serverId !in app.connections.value) return
    // Selects the session, and on a phone leaves the session list for it.
    app.requestOpen(
        Selection(place.serverId, place.sessionId),
        windowId = place.windowId.takeIf { place.kind == PlaceKind.Tab },
        blockId = place.blockId.takeIf { place.kind == PlaceKind.Pane },
    )
    if (place.kind == PlaceKind.Tab) app.recordRecent(place.serverId, place.sessionId, place.title)
    if (place.kind == PlaceKind.Detached) app.showDetached(place.sessionId)
    visitPlace(place.serverId, place.sessionId, place.windowId, place.blockId)
}

@Composable
private fun PlaceRow(
    place: Place,
    statuses: Map<String, dev.compy.rex.ProgramStatus>,
    attention: Set<String>,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    Row(
        modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp)
            .clip(RoundedCornerShape(16.dp))
            .clickable(onClick = onClick)
            .heightIn(min = 56.dp)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(contentAlignment = Alignment.TopEnd) {
            if (place.kind == PlaceKind.Folder) {
                Box(Modifier.size(30.dp), contentAlignment = Alignment.Center) {
                    Icon(Icons.Rounded.Folder, null, Modifier.size(22.dp), tint = scheme.primary)
                }
            } else if (place.kind == PlaceKind.Detached && place.icon.isEmpty()) {
                Box(Modifier.size(30.dp), contentAlignment = Alignment.Center) {
                    Icon(Icons.Rounded.LinkOff, null, Modifier.size(22.dp), tint = scheme.onSurfaceVariant)
                }
            } else {
                ProgramTile(place.icon, size = 30.dp, stacked = place.kind != PlaceKind.Pane && place.kind != PlaceKind.Detached && place.blockIds.size > 1)
            }
            StatusDot(place.blockIds, statuses, attention)
        }
        Column(Modifier.padding(start = 14.dp).weight(1f)) {
            Text(place.title, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (place.detail.isNotEmpty()) {
                Text(place.detail, style = MaterialTheme.typography.labelMedium, color = scheme.onSurfaceVariant, maxLines = 1, overflow = if (place.kind == PlaceKind.Folder) TextOverflow.StartEllipsis else TextOverflow.Ellipsis)
            }
        }
        Text(
            if (place.current) "Here" else place.kind.label,
            Modifier
                .padding(start = 10.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(if (place.current) scheme.primaryContainer else scheme.surfaceContainerHighest)
                .padding(horizontal = 8.dp, vertical = 3.dp),
            style = MaterialTheme.typography.labelSmall,
            color = if (place.current) scheme.onPrimaryContainer else scheme.onSurfaceVariant,
        )
    }
}
