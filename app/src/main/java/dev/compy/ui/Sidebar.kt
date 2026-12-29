package dev.compy.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.RadioButtonUnchecked
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material.icons.rounded.SelectAll
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.ViewList
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material.icons.rounded.Laptop
import androidx.compose.material.icons.rounded.LinkOff
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material.icons.rounded.NotificationsOff
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.ViewSidebar
import androidx.compose.material.icons.rounded.Bookmarks
import androidx.compose.material.icons.rounded.ViewKanban
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.contentDescription
import dev.compy.rex.UndoClose
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.text.font.FontFamily
import dev.compy.AppState
import dev.compy.BuildConfig
import dev.compy.Selection
import dev.compy.WindowKey
import dev.compy.ui.common.ReadMenuItem
import dev.compy.rex.BlockInfo
import dev.compy.data.HostIcon
import dev.compy.rex.ConnectionState
import dev.compy.rex.HostEntry
import dev.compy.rex.ProgramStatus
import dev.compy.rex.ServerConnection
import dev.compy.rex.asWindow
import dev.compy.rex.SessionSummary
import dev.compy.rex.SessionView
import dev.compy.rex.tabMoveTarget
import dev.compy.rex.WindowView
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import dev.compy.ui.common.BlockedColor
import dev.compy.ui.common.CompyDropdownMenu
import dev.compy.ui.common.EmptyState
import dev.compy.ui.common.HostDialog
import dev.compy.ui.common.LocalBlockProgress
import dev.compy.ui.common.LocalHaptics
import dev.compy.ui.common.Motion
import dev.compy.ui.common.ProgramNames
import dev.compy.ui.common.ProgramTile
import dev.compy.ui.common.RenameDialog
import dev.compy.ui.common.RoundButton
import dev.compy.ui.common.StatusDot
import dev.compy.ui.common.WindowTile
import dev.compy.ui.common.image
import dev.compy.ui.palette.GoToAnything

private const val TAILSCALE_PACKAGE = "com.tailscale.ipn"

private enum class Priority(val title: String) {
    Blocked("Needs you"), Error("Errors"), Working("Working"), Done("Finished"), Quiet("Quiet")
}

private data class PaneRow(
    val connection: ServerConnection,
    val session: SessionSummary,
    val window: WindowView,
    val block: BlockInfo,
    val status: ProgramStatus?,
    val priority: Priority,
)

/** The list of servers, sessions and windows, or panes by priority when Activity is on. */
@Composable
fun Sidebar(
    app: AppState,
    modifier: Modifier = Modifier,
    onOpenSettings: () -> Unit,
    onOpenBoard: () -> Unit,
    onOpenSaved: () -> Unit,
    onAddServer: () -> Unit,
    onOpened: () -> Unit,
    onMessage: (String) -> Unit,
    onHideSidebar: (() -> Unit)? = null,
) {
    val savedPanes by app.saved.list.collectAsState()
    val settings by app.settings.collectAsStateWithLifecycle()
    val connections by app.connections.collectAsStateWithLifecycle()
    val selection by app.selection.collectAsStateWithLifecycle()
    var query by rememberSaveable { mutableStateOf("") }
    var searching by rememberSaveable { mutableStateOf(false) }
    var creating by rememberSaveable { mutableStateOf(false) }
    var goTo by rememberSaveable { mutableStateOf(false) }
    var picking by remember { mutableStateOf<WindowKey?>(null) }
    // Browsing a folder must not change the workspace or send a focus request to Rex.
    var browsed by remember(selection) { mutableStateOf<Selection?>(null) }
    var pinsExpanded by rememberSaveable { mutableStateOf(false) }
    val list = rememberLazyListState()
    val mode = Triple(settings.folderMode, searching, settings.activityMode)
    var previousMode by remember { mutableStateOf(mode) }
    SideEffect {
        if (mode != previousMode) {
            previousMode = mode
            list.requestScrollToItem(0)
        }
    }
    val scheme = MaterialTheme.colorScheme
    if (goTo) GoToAnything(app, onClose = { goTo = false })
    BackHandler(enabled = searching) {
        searching = false
        query = ""
    }

    Column(
        modifier
            .fillMaxHeight()
            .background(scheme.background)
            .statusBarsPadding()
            .imePadding()
            .navigationBarsPadding(),
    ) {
        val start = picking
        if (start != null) {
            val connection = connections[start.serverId]
            if (connection == null) LaunchedEffect(start) { picking = null }
            else WindowSelection(app, connection, start, query, onMessage) { picking = null }
            return@Column
        }
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp).padding(top = 8.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            BoxWithConstraints(Modifier.weight(1f), contentAlignment = Alignment.CenterEnd) {
                // Four buttons, each taking touches across 48 dp.
                val pillWidth by animateDpAsState(if (searching) maxWidth else 192.dp, Motion.spatial(), label = "search")
                val titleShown by animateFloatAsState(if (searching) 0f else 1f, Motion.effects(), label = "title")
                Row(verticalAlignment = Alignment.CenterVertically) {
                // Says where you are; it gives way to the search field, and to the buttons when narrow.
                Text(
                    "Sessions",
                    Modifier.weight(1f).padding(start = 6.dp).graphicsLayer { alpha = titleShown },
                    style = MaterialTheme.typography.titleLarge,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Clip,
                )
                AnimatedVisibility(
                    !searching,
                    enter = expandHorizontally(Motion.spatial()) + fadeIn(Motion.enter()),
                    exit = shrinkHorizontally(Motion.spatial()) + fadeOut(Motion.exit()),
                ) {
                    RoundButton(Icons.Rounded.Add, "New session", modifier = Modifier.padding(end = 8.dp)) { creating = true }
                }
                ToolPill(
                    activityOn = settings.activityMode,
                    onToggleActivity = { app.updateSettings { it.copy(activityMode = !it.activityMode) } },
                    searching = searching,
                    query = query,
                    onQuery = { query = it },
                    onStartSearch = { searching = true },
                    onStopSearch = {
                        searching = false
                        query = ""
                    },
                    onOpenSettings = onOpenSettings,
                    onOpenBoard = onOpenBoard,
                    onGoTo = { goTo = true },
                    modifier = Modifier.width(pillWidth),
                )
                }
            }
            if (onHideSidebar != null) {
                Spacer(Modifier.width(8.dp))
                RoundButton(Icons.Rounded.ViewSidebar, "Hide sessions", tint = scheme.onSurfaceVariant, onClick = onHideSidebar)
            }
        }
        val servers = connections.values.toList()
        val activity = if (settings.activityMode) activityData(servers, query) else null
        val tree = if (activity == null) sessionTree(servers, query, onMessage) else emptyList()
        val browsing = activity == null && !searching
        val folderMode = browsing && settings.folderMode
        val deck = if (folderMode) tree.flatMap { it.shown.map { session -> Selection(it.connection.config.id, session.id) } } else emptyList()
        val folder = chooseFolder(deck, browsed, selection)
        if (creating) {
            NewSessionDialog(
                servers = servers,
                preferred = folder?.serverId ?: selection?.serverId,
                onDismiss = { creating = false },
                onCreated = { connection, id ->
                    creating = false
                    app.select(Selection(connection.config.id, id))
                    onOpened()
                },
                onMessage = onMessage,
            )
        }
        val pins = if (browsing) tree.pinnedRows(settings.pinnedWindows) else emptyList()
        // LazyColumn otherwise follows the first host past a shelf or deck inserted on reconnect.
        val topRows = (if (pins.isEmpty()) 0 else 1) + (if (folder == null) 0 else 1)
        var previousTopRows by remember { mutableStateOf(topRows) }
        SideEffect {
            if (topRows > previousTopRows && list.firstVisibleItemIndex == 0) list.requestScrollToItem(0)
            previousTopRows = topRows
            if (settings.pinnedWindows.isEmpty()) pinsExpanded = false
        }
        val haptics = LocalHaptics.current
        if (browsing && tree.any { it.sessions.isNotEmpty() }) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                if (pins.isNotEmpty()) {
                    TextButton(onClick = { pinsExpanded = !pinsExpanded; list.requestScrollToItem(0) }) {
                        Icon(Icons.Rounded.PushPin, null, Modifier.size(16.dp))
                        Text("Pinned · ${pins.size}", Modifier.padding(horizontal = 6.dp))
                        Icon(Icons.Rounded.ExpandLess, if (pinsExpanded) "Show pin shelf" else "Show pinned rows",
                            Modifier.size(16.dp).rotate(if (pinsExpanded) 0f else 180f))
                    }
                } else {
                    val count = tree.sumOf { it.sessions.size }
                    Text(if (count == 1) "1 session" else "$count sessions", Modifier.padding(start = 6.dp),
                        style = MaterialTheme.typography.labelMedium, color = scheme.onSurfaceVariant)
                }
                Spacer(Modifier.weight(1f))
                TextButton(onClick = {
                    haptics.toggle(!folderMode)
                    app.updateSettings { it.copy(folderMode = !it.folderMode) }
                }) {
                    Icon(if (folderMode) Icons.Rounded.ViewList else Icons.Rounded.Folder, null, Modifier.size(18.dp))
                    Text(if (folderMode) "All sessions" else "Folder view", Modifier.padding(start = 6.dp))
                }
            }
        }
        val openWindow = { browsed = null; onOpened() }
        LazyColumn(Modifier.weight(1f), state = list, contentPadding = PaddingValues(bottom = 8.dp)) {
            if (activity != null) {
                // Rows keep their identity across groups, so they glide when their status changes.
                Priority.entries.forEach { priority ->
                    val group = activity.rows.filter { it.priority == priority }
                    if (group.isNotEmpty()) {
                        item(key = "group-${priority.name}") {
                            Text(
                                priority.title,
                                rowMotion()
                                    .padding(start = 18.dp, top = 12.dp, bottom = 4.dp),
                                style = MaterialTheme.typography.labelLarge,
                                color = scheme.onSurfaceVariant,
                            )
                        }
                        items(group, key = { "pane-${it.connection.config.id}-${it.block.id}" }) { row ->
                            WindowRow(
                                title = activity.titles[row.block.id] ?: row.window.displayTitle(activity.titles),
                                subtitle = row.status?.message ?: row.session.label,
                                selected = false,
                                modifier = rowMotion(),
                                tile = {
                                    Box(contentAlignment = Alignment.TopEnd) {
                                        ProgramTile(ProgramNames.candidates(row.status?.app, activity.programs[row.block.id]), type = row.block.windowType)
                                        StatusDot(listOf(row.block.id), activity.statuses, activity.attention)
                                    }
                                },
                                onClick = {
                                    app.select(Selection(row.connection.config.id, row.session.id), blockId = row.block.id)
                                    onOpened()
                                },
                            )
                        }
                    }
                }
            } else {
                if (pins.isNotEmpty()) {
                    if (pinsExpanded) {
                        items(pins, key = { "pin-" + it.key.pinId }) { pin ->
                            SessionWindowRow(pin.connection, pin.session, pin.view, pin.window, selection, app, openWindow, onMessage,
                                onSelect = { picking = it }, modifier = rowMotion(), pinnedLabel = pin.label(servers.size > 1))
                        }
                    } else item(key = "pin-shelf") {
                        LazyRow(rowMotion(), contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(pins, key = { it.key.pinId }) { pin ->
                                SessionWindowRow(pin.connection, pin.session, pin.view, pin.window, selection, app, openWindow, onMessage,
                                    onSelect = { picking = it }, modifier = rowMotion(), shelfCompact = folderMode,
                                    pinnedLabel = pin.label(servers.size > 1))
                            }
                        }
                    }
                }
                if (folder != null) item(key = "folders") {
                    FolderDeck(tree, folder, onSelect = {
                        browsed = it
                        if (pinsExpanded) list.requestScrollToItem(pins.size)
                    },
                        modifier = rowMotion().padding(vertical = 8.dp))
                }
                tree.forEach { server ->
                    val serverId = server.connection.config.id
                    // Keep offline hosts, key checks and the empty-host setup actions reachable.
                    if (folder != null && serverId != folder.serverId && server.state == ConnectionState.Connected && server.sessions.isNotEmpty()) return@forEach
                    item(key = rowKey("server", serverId)) {
                        ServerHeader(server.connection, app, onOpened, onMessage, rowMotion())
                    }
                    if (server.sessions.isEmpty() && server.state == ConnectionState.Connected && query.isBlank()) {
                        item(key = rowKey("empty", serverId)) {
                            NoSessions(server.connection, app, onOpened, onMessage, rowMotion())
                        }
                    }
                    val reorder = server.reorder
                    val slots = { sessionSlots(list, serverId) }
                    val laidOutTop = { id: String -> laidOutTop(list, serverId, id) }
                    server.shown.forEach sessionLoop@{ session ->
                        if (folder != null && folder != Selection(serverId, session.id)) return@sessionLoop
                        val view = server.views[session.id]
                        val held = reorder.dragging == session.id
                        // Placed by hand while dragged or gliding home, so the list mustn't also animate it.
                        val moving = held || reorder.settling == session.id
                        val collapsed = browsing && !folderMode && session.id in settings.collapsedSessions
                        val windows = view?.windows.orEmpty().filter { window ->
                            if (browsing) WindowKey(serverId, session.id, window.id).pinId !in settings.pinnedWindows
                            else query.isBlank() || session.label.contains(query, true) || window.displayTitle(server.titles).contains(query, true)
                        }
                        val loose = server.detached[session.id].orEmpty()
                        val showLoose = loose.isNotEmpty() && (query.isBlank() || session.label.contains(query, true))
                        item(key = rowKey("session", serverId, session.id)) {
                            SessionHeader(
                                session = session,
                                collapsed = collapsed,
                                foldable = browsing && !folderMode,
                                count = if (browsing) view?.windows?.size else windows.size,
                                last = collapsed || held || (windows.isEmpty() && !showLoose),
                                reorder = reorder,
                                modifier = rowMotion(moving).sessionSlot(reorder, session.id) { laidOutTop(session.id) },
                                handle = Modifier.sessionHandle(
                                    reorder, session.id, server.sessions,
                                    enabled = browsing && !folderMode && server.sessions.size > 1,
                                    list = list, slots = slots, laidOutTop = laidOutTop,
                                ),
                                onNewWindow = { server.connection.newWindow(session.id, onMessage) },
                                onToggle = {
                                    app.updateSettings {
                                        it.copy(collapsedSessions = if (collapsed) it.collapsedSessions - session.id else it.collapsedSessions + session.id)
                                    }
                                },
                            )
                        }
                        // A session being dragged is only its name, so it is small and easy to place.
                        if (collapsed || held || view == null) return@sessionLoop
                        windows.forEachIndexed { index, window ->
                            item(key = rowKey("window", serverId, session.id, window.id)) {
                                SessionWindowRow(
                                    server.connection, session, view, window, selection, app, openWindow, onMessage,
                                    onSelect = { picking = it }, modifier = rowMotion(moving).sessionSlot(reorder, session.id) { laidOutTop(session.id) }
                                        .sessionGroup(last = index == windows.lastIndex && !showLoose),
                                )
                            }
                        }
                        if (showLoose) {
                            item(key = rowKey("detached", serverId, session.id)) {
                                WindowRow(
                                    title = if (loose.size == 1) "1 detached pane" else "${loose.size} detached panes",
                                    subtitle = "Running outside any window",
                                    selected = false,
                                    modifier = rowMotion(moving).sessionSlot(reorder, session.id) { laidOutTop(session.id) }.sessionGroup(last = true),
                                    tile = {
                                        Icon(Icons.Rounded.LinkOff, null, Modifier.size(22.dp), tint = scheme.onSurfaceVariant)
                                    },
                                    onClick = {
                                        app.select(Selection(serverId, session.id))
                                        app.showDetached(session.id)
                                        onOpened()
                                    },
                                )
                            }
                        }
                    }
                }
            }
            // Reachable with no server connected, since reading offline is what they are for.
            if (savedPanes.isNotEmpty()) {
                item(key = "saved-panes") {
                    Row(
                        Modifier
                            .animateItem(fadeInSpec = Motion.enter(), placementSpec = Motion.spatialOffset(), fadeOutSpec = Motion.exit())
                            .padding(horizontal = 8.dp)
                            .padding(top = 10.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .clickable(onClick = onOpenSaved)
                            .padding(horizontal = 8.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.Rounded.Bookmarks, null, Modifier.size(18.dp), tint = scheme.onSurfaceVariant)
                        Text(
                            if (savedPanes.size == 1) "1 saved pane" else "${savedPanes.size} saved panes",
                            Modifier.padding(start = 8.dp),
                            style = MaterialTheme.typography.labelLarge,
                            color = scheme.onSurfaceVariant,
                        )
                    }
                }
            }
            item(key = "add-server") {
                Row(
                    Modifier
                        .animateItem(fadeInSpec = Motion.enter(), placementSpec = Motion.spatialOffset(), fadeOutSpec = Motion.exit())
                        .padding(horizontal = 8.dp, vertical = 10.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .clickable(onClick = onAddServer)
                        .padding(horizontal = 8.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Rounded.Add, null, Modifier.size(18.dp), tint = scheme.onSurfaceVariant)
                    Text("Add server", Modifier.padding(start = 8.dp), style = MaterialTheme.typography.labelLarge, color = scheme.onSurfaceVariant)
                }
            }
        }
    }
}

/** Activity, search and settings in one pill. Search is an icon until it's tapped, then a field. */
@Composable
private fun ToolPill(
    activityOn: Boolean,
    onToggleActivity: () -> Unit,
    searching: Boolean,
    query: String,
    onQuery: (String) -> Unit,
    onStartSearch: () -> Unit,
    onStopSearch: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenBoard: () -> Unit,
    onGoTo: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    Row(
        modifier
            .clip(CircleShape)
            .background(scheme.surfaceContainerHigh),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RoundButton(
            Icons.Rounded.Visibility, "Activity", filled = false,
            tint = if (activityOn) scheme.primary else scheme.onSurfaceVariant,
            onClick = onToggleActivity,
        )
        if (searching) {
            val focus = remember { FocusRequester() }
            LaunchedEffect(Unit) { focus.requestFocus() }
            Icon(Icons.Rounded.Search, null, Modifier.size(18.dp), tint = scheme.primary)
            Box(Modifier.padding(start = 8.dp).weight(1f), contentAlignment = Alignment.CenterStart) {
                if (query.isEmpty()) Text("Search", style = MaterialTheme.typography.bodyMedium, color = scheme.onSurfaceVariant)
                BasicTextField(
                    query, onQuery,
                    singleLine = true,
                    textStyle = MaterialTheme.typography.bodyMedium.copy(color = scheme.onSurface),
                    cursorBrush = SolidColor(scheme.primary),
                    modifier = Modifier.fillMaxWidth().focusRequester(focus),
                )
            }
            RoundButton(Icons.Rounded.Close, "Close search", size = 36.dp, filled = false, tint = scheme.onSurfaceVariant, onClick = onStopSearch)
        } else {
            RoundButton(Icons.Rounded.ViewKanban, "Agent board", filled = false, tint = scheme.onSurfaceVariant, onClick = onOpenBoard)
            // Held, it searches every session, window and pane instead, and goes to the one picked.
            RoundButton(Icons.Rounded.Search, "Search. Hold to go to anything.", filled = false, tint = scheme.onSurfaceVariant, onLongClick = onGoTo, onClick = onStartSearch)
        }
        if (!searching) Spacer(Modifier.weight(1f))
        RoundButton(Icons.Rounded.Settings, "Settings", filled = false, tint = scheme.onSurfaceVariant, onClick = onOpenSettings)
    }
}

/** A server's name, how it's connected, and its menu. Its sessions are the rows under it. */
@Composable
private fun ServerHeader(
    connection: ServerConnection,
    app: AppState,
    onOpened: () -> Unit,
    onMessage: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val state by connection.state.collectAsStateWithLifecycle()
    val serverLabel by connection.label.collectAsStateWithLifecycle()
    val serverIcon by connection.icon.collectAsStateWithLifecycle()
    var menu by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf(false) }
    var removing by remember { mutableStateOf(false) }
    var creating by remember { mutableStateOf(false) }
    var importing by remember { mutableStateOf<List<HostEntry>?>(null) }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val saved by app.servers.collectAsStateWithLifecycle()
    val scheme = MaterialTheme.colorScheme
    // For a server reached over SSH: the key its host showed and was refused for, to look at and accept.
    val tunnel = remember(connection, state) { app.sshTunnel(connection.config.id) }
    val untrusted = tunnel?.untrusted?.collectAsStateWithLifecycle()?.value
    var trusting by remember { mutableStateOf(false) }
    var showingKey by remember { mutableStateOf(false) }

    Column(modifier) {
        Row(
            Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(HostIcon.of(serverIcon).image, null, Modifier.size(20.dp), tint = scheme.onSurface)
            Column(Modifier.padding(start = 10.dp).weight(1f)) {
                Text(serverLabel, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                val forwards by connection.forwards.forwards.collectAsStateWithLifecycle()
                val detail = when (val s = state) {
                    ConnectionState.Connected -> forwardSummary(forwards)
                    ConnectionState.Connecting -> "Connecting…"
                    is ConnectionState.Offline -> s.reason
                }
                if (detail != null) {
                    Text(detail, style = MaterialTheme.typography.labelSmall, color = scheme.onSurfaceVariant, maxLines = 2)
                }
                if (state is ConnectionState.Offline && untrusted != null) {
                    TextButton(onClick = { trusting = true }) { Text("Check its key") }
                }
                if (state is ConnectionState.Offline && ".ts.net" in connection.config.url && !isVpnOn(context)) {
                    val launch = remember { context.packageManager.getLaunchIntentForPackage(TAILSCALE_PACKAGE) }
                    Text("Tailscale looks off on this phone.", style = MaterialTheme.typography.labelSmall, color = scheme.error)
                    if (launch != null) {
                        TextButton(onClick = { context.startActivity(launch) }) { Text("Open Tailscale") }
                    }
                }
            }
            Box {
                RoundButton(Icons.Rounded.MoreHoriz, "Server options", size = 48.dp, filled = false, tint = scheme.onSurfaceVariant) { menu = true }
                CompyDropdownMenu(menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem(text = { Text("New session") }, onClick = {
                        menu = false
                        creating = true
                    })
                    DropdownMenuItem(text = { Text("Name and icon") }, onClick = {
                        menu = false
                        renaming = true
                    })
                    // The order here is the order everywhere: the agent board and Go to anything too.
                    val place = saved.indexOfFirst { it.id == connection.config.id }
                    if (saved.size > 1) {
                        DropdownMenuItem(text = { Text("Move up") }, enabled = place > 0, onClick = {
                            menu = false
                            app.moveServer(connection.config.id, down = false)
                        })
                        DropdownMenuItem(text = { Text("Move down") }, enabled = place in 0 until saved.lastIndex, onClick = {
                            menu = false
                            app.moveServer(connection.config.id, down = true)
                        })
                    }
                    DropdownMenuItem(text = { Text("Add its other hosts") }, onClick = {
                        menu = false
                        scope.launch {
                            try {
                                val hosts = connection.listHosts()
                                val known = saved.map { it.url }
                                importing = hosts.filter { host ->
                                    normalizeServerUrl(host.endpoint, BuildConfig.ALLOW_CLEARTEXT).getOrNull()?.let { it !in known } == true
                                }
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                onMessage(e.message ?: "Couldn't read this server's hosts")
                            }
                        }
                    })
                    if (tunnel != null) {
                        DropdownMenuItem(text = { Text("Compy's SSH key") }, onClick = {
                            menu = false
                            showingKey = true
                        })
                    }
                    DropdownMenuItem(text = { Text("Connect again") }, onClick = {
                        menu = false
                        connection.retryNow()
                    })
                    DropdownMenuItem(text = { Text("Remove from Compy") }, onClick = {
                        menu = false
                        removing = true
                    })
                }
            }
        }
    }
    if (trusting && untrusted != null && tunnel != null) {
        AlertDialog(
            onDismissRequest = { trusting = false },
            title = { Text(if (untrusted.changed) "This host's key has changed" else "Trust this host?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        if (untrusted.changed) {
                            "${tunnel.address.host} shows a different key from the one you trusted. That happens when the host was set up again. It also happens when something between you and the host is pretending to be it. Trust it only if you know why it changed."
                        } else {
                            "Compy hasn't connected to ${tunnel.address.host} before. Its ${untrusted.key.type} key has this fingerprint:"
                        },
                    )
                    Text(untrusted.key.fingerprint, style = MaterialTheme.typography.bodyMedium, fontFamily = FontFamily.Monospace)
                    Text(
                        "To be sure it is your host, compare it with what this prints there:\nssh-keygen -lf /etc/ssh/ssh_host_ed25519_key.pub",
                        style = MaterialTheme.typography.bodySmall,
                        color = scheme.onSurfaceVariant,
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    trusting = false
                    app.trustSshHost(connection.config.id)
                }) { Text("Trust") }
            },
            dismissButton = { TextButton(onClick = { trusting = false }) { Text("Cancel") } },
        )
    }
    if (showingKey) {
        AlertDialog(
            onDismissRequest = { showingKey = false },
            title = { Text("Compy's SSH key") },
            text = { SshKeyCard(app) },
            confirmButton = { TextButton(onClick = { showingKey = false }) { Text("Done") } },
        )
    }
    importing?.let { hosts ->
        AlertDialog(
            onDismissRequest = { importing = null },
            title = { Text("Add hosts from ${serverLabel}") },
            text = {
                if (hosts.isEmpty()) {
                    Text("This server has no other hosts to add.")
                } else {
                    Column {
                        hosts.forEach { host ->
                            ListItem(
                                headlineContent = { Text(host.label) },
                                supportingContent = { Text(host.endpoint) },
                                colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                                modifier = Modifier.clickable {
                                    normalizeServerUrl(host.endpoint, BuildConfig.ALLOW_CLEARTEXT).getOrNull()?.let { app.addServer(host.label, it) }
                                    importing = hosts - host
                                },
                            )
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { importing = null }) { Text("Done") } },
        )
    }
    if (renaming) {
        HostDialog(serverLabel, HostIcon.of(serverIcon), onDismiss = { renaming = false }) { name, icon ->
            renaming = false
            app.renameServer(connection.config.id, name, icon)
        }
    }
    if (creating) {
        NewSessionDialog(
            servers = listOf(connection),
            preferred = connection.config.id,
            onDismiss = { creating = false },
            onCreated = { _, id ->
                creating = false
                app.select(Selection(connection.config.id, id))
                onOpened()
            },
            onMessage = onMessage,
        )
    }
    if (removing) {
        AlertDialog(
            onDismissRequest = { removing = false },
            title = { Text("Remove ${serverLabel}?") },
            text = { Text("Compy forgets this server. Its sessions keep running.") },
            confirmButton = {
                TextButton(onClick = {
                    removing = false
                    app.removeServer(connection.config.id)
                }) { Text("Remove") }
            },
            dismissButton = { TextButton(onClick = { removing = false }) { Text("Cancel") } },
        )
    }
}

/** Starts a session. It's ready to confirm straight away, because naming one is optional. */
@Composable
private fun NewSessionDialog(
    servers: List<ServerConnection>,
    preferred: String?,
    onDismiss: () -> Unit,
    onCreated: (ServerConnection, String) -> Unit,
    onMessage: (String) -> Unit,
) {
    var name by remember { mutableStateOf("") }
    var serverId by remember {
        val connected = servers.filter { it.state.value == ConnectionState.Connected }
        mutableStateOf((connected.firstOrNull { it.config.id == preferred } ?: connected.firstOrNull() ?: servers.firstOrNull())?.config?.id)
    }
    var starting by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    fun start() {
        val connection = servers.firstOrNull { it.config.id == serverId } ?: return
        if (starting) return
        starting = true
        scope.launch {
            try {
                val id = connection.createSession(name.ifBlank { null })
                if (id != null) onCreated(connection, id) else onDismiss()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                onMessage(e.message ?: "Couldn't start a session")
                onDismiss()
            }
        }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("New session") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    name, { name = it },
                    label = { Text("Name (optional)") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
                    keyboardActions = KeyboardActions(onGo = { start() }),
                    modifier = Modifier.fillMaxWidth(),
                )
                if (servers.size > 1) {
                    Text("On", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    servers.forEach { server ->
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .clickable { serverId = server.config.id }
                                .padding(vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(serverId == server.config.id, null, Modifier.padding(8.dp))
                            Text(server.label.collectAsStateWithLifecycle().value, style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = ::start, enabled = serverId != null && !starting) { Text("Start") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/** A server's sessions as the list shows them. */
private class ServerTree(
    val connection: ServerConnection,
    val state: ConnectionState,
    /** All its sessions, in the server's order. */
    val sessions: List<SessionSummary>,
    /** The ones on show: in the order being dragged into, and only those a search finds. */
    val shown: List<SessionSummary>,
    val views: Map<String, SessionView>,
    /** Window titles, read only while searching. */
    val titles: Map<String, String>,
    val detached: Map<String, List<BlockInfo>>,
    val reorder: SessionReorder,
)

internal fun chooseFolder(available: List<Selection>, browsed: Selection?, active: Selection?): Selection? =
    browsed?.takeIf { it in available } ?: active?.takeIf { it in available } ?: available.firstOrNull()

private class ShelfWindow(
    val connection: ServerConnection, val session: SessionSummary, val view: SessionView, val window: WindowView,
) {
    val key = WindowKey(connection.config.id, session.id, window.id)

    @Composable fun label(includeHost: Boolean): String = if (includeHost) {
        "${connection.label.collectAsStateWithLifecycle().value} · ${session.label}"
    } else session.label
}

private fun List<ServerTree>.pinnedRows(pins: Set<String>): List<ShelfWindow> {
    if (pins.isEmpty()) return emptyList()
    return buildList {
        for (server in this@pinnedRows) for (session in server.sessions) {
            val view = server.views[session.id] ?: continue
            for (window in view.windows) {
                if (WindowKey(server.connection.config.id, session.id, window.id).pinId in pins) {
                    add(ShelfWindow(server.connection, session, view, window))
                }
            }
        }
    }
}

@Composable
private fun FolderDeck(tree: List<ServerTree>, selected: Selection, onSelect: (Selection) -> Unit, modifier: Modifier) {
    val entries = tree.flatMap { server ->
        key(server.connection.config.id) {
            val host by server.connection.label.collectAsStateWithLifecycle()
            val statuses by server.connection.statuses.collectAsStateWithLifecycle()
            server.shown.map { session ->
                val windows = server.views[session.id]?.windows.orEmpty()
                DeckEntry(Selection(server.connection.config.id, session.id), session.label, host, windows.size,
                    waiting = windows.any { window -> window.blocks.any { statuses[it.id]?.isBlocked == true } })
            }
        }
    }
    SessionDeck(entries, selected, onSelect, modifier)
}

/** What the session list needs to know of each server to lay out its rows. */
@Composable
private fun sessionTree(servers: List<ServerConnection>, query: String, onMessage: (String) -> Unit): List<ServerTree> =
    servers.map { connection ->
        key(connection.config.id) {
            val state by connection.state.collectAsStateWithLifecycle()
            val sessions by connection.sessions.collectAsStateWithLifecycle()
            val views by connection.views.collectAsStateWithLifecycle()
            val detached by connection.detached.collectAsStateWithLifecycle()
            // Programs retitle their windows often; the list only needs titles here to search them.
            // Each row reads its own.
            val titles = if (query.isBlank()) emptyMap() else connection.titles.collectAsStateWithLifecycle().value
            val reorder = rememberSessionReorder(connection, sessions, onMessage)
            val shown = reorder.ordered(sessions).filter { session ->
                query.isBlank() || session.label.contains(query, ignoreCase = true) ||
                    views[session.id]?.windows?.any { it.displayTitle(titles).contains(query, ignoreCase = true) } == true
            }
            ServerTree(connection, state, sessions, shown, views, titles, detached, reorder)
        }
    }

/** Rows of the session list are keyed by what they show, so each keeps its place and state as others come and go. */
private const val ROW_KEY_SEPARATOR = "\u001F"

private fun rowKey(vararg parts: String) = parts.joinToString(ROW_KEY_SEPARATOR)

internal val WindowKey.pinId get() = rowKey(serverId, sessionId, windowId)

internal fun List<WindowView>.pinnedFirst(server: String, session: String, pins: Set<String>) =
    if (pins.isEmpty()) this else sortedByDescending { WindowKey(server, session, it.id).pinId in pins }

/** The kinds of row that belong to a session, whose keys carry the session's id third. */
private val SESSION_ROWS = setOf("session", "window", "detached")

/** How a row of the session list arrives, leaves and moves. A row placed by hand doesn't also glide. */
private fun LazyItemScope.rowMotion(placedByHand: Boolean = false): Modifier = Modifier.animateItem(
    // Fades in once the rows below have mostly made room, so the two are never drawn over each other.
    fadeInSpec = Motion.enter(Motion.BRISK, delay = Motion.QUICK),
    placementSpec = if (placedByHand) null else Motion.spatialOffset(),
    // Gone quickly, for the same reason, as the rows below close the gap.
    fadeOutSpec = Motion.exit(Motion.QUICK),
)

/** Where each of a server's sessions on screen is, from its name to its last row, top to bottom. */
private fun sessionSlots(list: LazyListState, serverId: String): List<SessionSlot> {
    val slots = ArrayList<SessionSlot>()
    for (item in list.layoutInfo.visibleItemsInfo) {
        val parts = (item.key as? String)?.split(ROW_KEY_SEPARATOR) ?: continue
        if (parts.size < 3 || parts[0] !in SESSION_ROWS || parts[1] != serverId) continue
        val top = item.offset.toFloat()
        val bottom = (item.offset + item.size).toFloat()
        val last = slots.lastOrNull()
        if (last != null && last.id == parts[2]) slots[slots.lastIndex] = last.copy(bottom = bottom) else slots += SessionSlot(parts[2], top, bottom)
    }
    return slots
}

/** Where the list has put a session's name, or null when it's off screen. */
private fun laidOutTop(list: LazyListState, serverId: String, sessionId: String): Float? {
    val key = rowKey("session", serverId, sessionId)
    return list.layoutInfo.visibleItemsInfo.firstOrNull { it.key == key }?.offset?.toFloat()
}

/** A server with nothing running yet, and the one thing to do about it. */
@Composable
private fun NoSessions(connection: ServerConnection, app: AppState, onOpened: () -> Unit, onMessage: (String) -> Unit, modifier: Modifier) {
    var creating by remember { mutableStateOf(false) }
    EmptyState(
        Icons.Rounded.Terminal,
        "No sessions here yet",
        "A session holds your terminals and keeps them running on the server when you leave.",
        modifier.fillMaxWidth(),
        action = "Start a session",
        onAction = { creating = true },
    )
    if (creating) {
        NewSessionDialog(
            servers = listOf(connection),
            preferred = connection.config.id,
            onDismiss = { creating = false },
            onCreated = { _, id ->
                creating = false
                app.select(Selection(connection.config.id, id))
                onOpened()
            },
            onMessage = onMessage,
        )
    }
}

/**
 * A session's name. A tap anywhere on it folds its windows away or brings them back; holding it
 * and dragging moves the session up or down the list.
 */
@Composable
private fun SessionHeader(
    session: SessionSummary,
    collapsed: Boolean,
    foldable: Boolean,
    count: Int?,
    last: Boolean,
    reorder: SessionReorder,
    modifier: Modifier,
    /** Held and dragged, it moves the session up or down the list. */
    handle: Modifier,
    onNewWindow: () -> Unit,
    onToggle: () -> Unit,
) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val haptics = LocalHaptics.current
    val turn by animateFloatAsState(if (collapsed) 180f else 0f, Motion.spatial(), label = "fold")
    Row(
        modifier
            .fillMaxWidth()
            .sessionGroup(first = true, last = last)
            .then(handle)
            .clickable(enabled = foldable, onClickLabel = if (collapsed) "Show windows" else "Hide windows", role = Role.Button) {
                // Letting go of a hold that lifted the session, without moving it, isn't a tap.
                if (reorder.dragging == null && System.currentTimeMillis() - reorder.droppedAt > 400) {
                    haptics.toggle(collapsed)
                    onToggle()
                }
            }
            .heightIn(min = 48.dp)
            .padding(start = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            session.label,
            Modifier.weight(1f),
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (count != null) Text(count.toString(), color = muted, style = MaterialTheme.typography.labelMedium)
        RoundButton(Icons.Rounded.Add, "New window in ${session.label}", size = 48.dp, filled = false, tint = muted, onClick = onNewWindow)
        if (foldable) Icon(Icons.Rounded.ExpandLess, null, Modifier.padding(start = 2.dp, end = 12.dp).size(20.dp).rotate(turn), tint = muted)
    }
}

/** Draw one continuous surface across independently lazy, swipeable window rows. */
@Composable
private fun Modifier.sessionGroup(first: Boolean = false, last: Boolean): Modifier {
    val top = if (first) 18.dp else 0.dp
    val bottom = if (last) 18.dp else 0.dp
    return padding(horizontal = 10.dp).padding(bottom = if (last) 10.dp else 0.dp)
        .clip(RoundedCornerShape(top, top, bottom, bottom))
        .background(MaterialTheme.colorScheme.surfaceContainerLow)
        .padding(bottom = if (last) 5.dp else 0.dp)
}

/** Stay within one session and search filter. Never add newly arrived windows to a selection. */
@Composable
private fun WindowSelection(
    app: AppState, connection: ServerConnection, start: WindowKey, query: String, onMessage: (String) -> Unit, exit: () -> Unit,
) {
    BackHandler(onBack = exit)
    val views by connection.views.collectAsStateWithLifecycle()
    val state by connection.state.collectAsStateWithLifecycle()
    val titles by connection.titles.collectAsStateWithLifecycle()
    val statuses by connection.statuses.collectAsStateWithLifecycle()
    val folders by connection.folders.collectAsStateWithLifecycle()
    val sessions by connection.sessions.collectAsStateWithLifecycle()
    val session = sessions.firstOrNull { it.id == start.sessionId }
    val settings by app.settings.collectAsStateWithLifecycle()
    val programs by connection.programs.collectAsStateWithLifecycle()
    val attention by connection.attention.collectAsStateWithLifecycle()
    val progress by connection.progress.collectAsStateWithLifecycle()
    val windows = views[start.sessionId]?.windows.orEmpty().pinnedFirst(start.serverId, start.sessionId, settings.pinnedWindows).filter {
        query.isBlank() || session?.label?.contains(query, true) == true || it.displayTitle(titles).contains(query, true)
    }
    var picked by remember(connection, start) { mutableStateOf(setOf(start.windowId)) }
    val ids = windows.map { it.id }
    val selected = picked.intersect(ids)
    LaunchedEffect(ids, state, session == null) {
        if (state != ConnectionState.Connected || session == null || selected.isEmpty()) exit()
        else picked = selected
    }
    if (state != ConnectionState.Connected || session == null || selected.isEmpty()) return
    val scheme = MaterialTheme.colorScheme
    val haptics = LocalHaptics.current
    Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        RoundButton(Icons.Rounded.Close, "Cancel selection", filled = false, size = 48.dp, onClick = exit)
        Column(Modifier.weight(1f).padding(horizontal = 6.dp)) {
            Text("${selected.size} selected", style = MaterialTheme.typography.titleMedium)
            Text(session.label, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelSmall, color = scheme.onSurfaceVariant)
        }
        if (ids.size <= UndoClose.MAX_BATCH && selected.size < ids.size) {
            RoundButton(Icons.Rounded.SelectAll, "Select all listed windows", filled = false, size = 48.dp) { picked = ids.toSet() }
        }
        val closeLabel = if (selected.size == 1) "Close selected window" else "Close ${selected.size} selected windows"
        RoundButton(Icons.Rounded.DeleteOutline, closeLabel, size = 48.dp,
            tint = scheme.error, containerColor = scheme.errorContainer) {
            exit()
            haptics.reject()
            connection.closeWindows(start.sessionId, selected.toList(), onMessage)
        }
    }
    val list = rememberLazyListState((ids.indexOf(start.windowId) - 3).coerceAtLeast(0))
    LazyColumn(state = list, contentPadding = PaddingValues(bottom = 8.dp)) {
        items(windows, key = { it.id }) { window ->
            val checked = window.id in selected
            val key = start.copy(windowId = window.id)
            val activity = window.blocks.mapNotNull { paneState(statuses[it.id], false) }.minByOrNull { it.ordinal }
            val subtitle = windowSubtitle(window, statuses, folders)
            WindowRow(
                title = window.displayTitle(titles),
                subtitle = listOfNotNull(activity?.word, subtitle).distinct().joinToString(" · ").ifBlank { null },
                selected = checked, modifier = Modifier.windowGestures().semantics { this.selected = checked },
                checked = checked, pinned = key.pinId in settings.pinnedWindows,
                muted = window.id in settings.mutedTabs,
                tile = {
                    CompositionLocalProvider(LocalBlockProgress provides progress) {
                        WindowTile(window, statuses, programs, attention, unread = key in app.unreadWindows)
                    }
                },
                onClick = {
                    when {
                        checked && selected.size == 1 -> exit()
                        checked -> picked = selected - window.id
                        selected.size >= UndoClose.MAX_BATCH -> onMessage("Select up to ${UndoClose.MAX_BATCH} windows at a time")
                        else -> picked = selected + window.id
                    }
                },
            )
        }
    }
}

/** Tap the icon to select, the title to open, or hold either for the window and pane menu. */
@Composable
private fun SessionWindowRow(
    connection: ServerConnection,
    session: SessionSummary,
    view: SessionView,
    window: WindowView,
    selection: Selection?,
    app: AppState,
    onOpened: () -> Unit,
    onMessage: (String) -> Unit,
    onSelect: (WindowKey) -> Unit,
    modifier: Modifier,
    shelfCompact: Boolean? = null,
    pinnedLabel: String? = null,
) {
    // Read here rather than for the whole list, so a busy agent redraws its own row and nothing else.
    val statuses by connection.statuses.collectAsStateWithLifecycle()
    val attention by connection.attention.collectAsStateWithLifecycle()
    val titles by connection.titles.collectAsStateWithLifecycle()
    val programs by connection.programs.collectAsStateWithLifecycle()
    val folders by connection.folders.collectAsStateWithLifecycle()
    val progress by connection.progress.collectAsStateWithLifecycle()
    val haptics = LocalHaptics.current
    val scheme = MaterialTheme.colorScheme
    val title = window.displayTitle(titles)
    val selected = selection?.serverId == connection.config.id && selection.sessionId == session.id && view.activeWindow?.id == window.id
    val settings by app.settings.collectAsStateWithLifecycle()
    val muted = window.id in settings.mutedTabs
    val key = WindowKey(connection.config.id, session.id, window.id)
    val pinId = key.pinId
    val pinned = pinId in settings.pinnedWindows
    fun togglePin() {
        // A swipe callback can outlive the row moving to the pinned section.
        app.updateSettings { current ->
            val pins = current.pinnedWindows
            current.copy(pinnedWindows = if (pinId in pins) pins - pinId else pins + pinId)
        }
    }
    fun close() {
        haptics.reject()
        connection.closeWindow(session.id, window.id, onMessage)
    }
    var menu by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf(false) }
    fun open() {
        app.select(Selection(connection.config.id, session.id), windowId = window.id)
        app.recordRecent(connection.config.id, session.id, title)
        onOpened()
    }
    val tile: @Composable () -> Unit = {
        Box(Modifier.semantics { contentDescription = "Select $title" }
            .combinedClickable(onLongClick = { menu = true }, onClick = { onSelect(key) })) {
            CompositionLocalProvider(LocalBlockProgress provides progress) {
                WindowTile(window, statuses, programs, attention, size = if (shelfCompact == true) 22.dp else 28.dp,
                    unread = key in app.unreadWindows)
            }
        }
    }
    Box(modifier) {
        // A horizontal drag on the shelf scrolls it, never closes a window. Expanded pins are swipeable rows.
        if (shelfCompact != null) {
            PinnedWindowCard(title, pinnedLabel ?: session.label, selected, shelfCompact, tile, ::open, { menu = true })
        } else WindowSwipe(pinned, ::togglePin, onClose = {
            haptics.reject()
            // A gesture must not fall back to an irreversible close on older servers.
            connection.closeWindows(session.id, listOf(window.id), onMessage)
        }) {
            WindowRow(
                title = title,
                subtitle = pinnedLabel ?: windowSubtitle(window, statuses, folders),
                selected = selected,
                pinned = pinned, muted = muted,
                tile = tile,
                onLongClick = { menu = true },
                onClick = ::open,
            )
        }
        CompyDropdownMenu(menu, onDismissRequest = { menu = false }, offset = DpOffset(56.dp, 0.dp)) {
            if (pinnedLabel != null) Text(pinnedLabel, Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                style = MaterialTheme.typography.labelMedium, color = scheme.onSurfaceVariant)
            WindowPanes(title, window, statuses, attention, titles, programs, folders) { block ->
                menu = false
                app.select(Selection(connection.config.id, session.id), blockId = block)
                app.recordRecent(connection.config.id, session.id, title)
                onOpened()
            }
            HorizontalDivider(Modifier.padding(vertical = 4.dp))
            DropdownMenuItem(
                text = { Text("Select windows") },
                leadingIcon = { Icon(Icons.Rounded.SelectAll, null) },
                onClick = { menu = false; onSelect(key) },
            )
            DropdownMenuItem(
                text = { Text(if (pinned) "Unpin window" else "Pin window") },
                leadingIcon = { Icon(Icons.Rounded.PushPin, null) },
                onClick = { menu = false; togglePin() },
            )
            ReadMenuItem(app.unreadWindows, key) { menu = false }
            // Kept with the settings: no attention mark, alert, notification or bell from this window.
            DropdownMenuItem(
                text = { Text(if (muted) "Unmute alerts" else "Mute alerts") },
                leadingIcon = { Icon(Icons.Rounded.NotificationsOff, null) },
                onClick = {
                    menu = false
                    app.setTabMuted(connection, window, !muted)
                },
            )
            listOf(false to "Move up", true to "Move down").forEach { (forward, name) ->
                val move = view.tabMoveTarget(window.id, forward)
                DropdownMenuItem(text = { Text(name) }, enabled = move != null, onClick = {
                    menu = false
                    move?.let { connection.moveWindow(session.id, window.id, it.beforeWindowId, onMessage) }
                })
            }
            DropdownMenuItem(
                text = { Text("Rename") },
                leadingIcon = { Icon(Icons.Rounded.Edit, null) },
                onClick = {
                    menu = false
                    renaming = true
                },
            )
            // Undoable: the snackbar that follows brings it back.
            DropdownMenuItem(
                text = { Text("Close window", color = scheme.error) },
                leadingIcon = { Icon(Icons.Rounded.Close, null, tint = scheme.error) },
                onClick = { menu = false; close() },
            )
        }
    }
    if (renaming) {
        RenameDialog("Rename window", window.label.ifBlank { title }, onDismiss = { renaming = false }) {
            renaming = false
            connection.renameWindow(session.id, window.id, it, onMessage)
        }
    }
}

/**
 * What is in a window, to read before going there: its name, how many panes it has, and each
 * pane with what runs in it, where it is or what it says, and its state in a word. A tap on a
 * pane goes to that pane. This is the card Renux shows when the pointer rests on a window.
 */
@Composable
private fun WindowPanes(
    title: String,
    window: WindowView,
    statuses: Map<String, ProgramStatus>,
    attention: Set<String>,
    titles: Map<String, String>,
    programs: Map<String, String>,
    folders: Map<String, String>,
    onPane: (String) -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val blocks = window.blocks
    Column(Modifier.width(280.dp)) {
        Row(Modifier.padding(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                if (blocks.size == 1) "1 pane" else "${blocks.size} panes",
                Modifier.padding(start = 8.dp),
                style = MaterialTheme.typography.labelMedium,
                color = scheme.onSurfaceVariant,
            )
        }
        blocks.take(MAX_PANES_LISTED).forEach { block ->
            val status = statuses[block.id]
            val program = programs[block.id]
            Row(
                Modifier.fillMaxWidth().clickable { onPane(block.id) }.padding(horizontal = 16.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ProgramTile(ProgramNames.candidates(status?.app, program), size = 24.dp, type = block.windowType)
                Column(Modifier.padding(start = 10.dp).weight(1f)) {
                    Text(
                        titles[block.id]?.ifEmpty { null } ?: program ?: block.label.ifEmpty { block.windowType?.title ?: "Pane" },
                        style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                    (status?.message?.ifEmpty { null } ?: folders[block.id])?.let {
                        Text(it, style = MaterialTheme.typography.labelSmall, color = scheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                paneState(status, block.id in attention)?.let { state ->
                    Text(
                        state.word,
                        Modifier.padding(start = 8.dp),
                        style = MaterialTheme.typography.labelMedium,
                        color = when (state) {
                            PaneState.Blocked -> BlockedColor
                            PaneState.Failed -> scheme.error
                            PaneState.Working, PaneState.Done -> scheme.primary
                            PaneState.Unread -> scheme.onSurfaceVariant
                        },
                    )
                }
            }
        }
        if (blocks.size > MAX_PANES_LISTED) {
            Text(
                "and ${blocks.size - MAX_PANES_LISTED} more",
                Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                style = MaterialTheme.typography.labelSmall,
                color = scheme.onSurfaceVariant,
            )
        }
    }
}

/** The most panes a window's card lists, as in Renux. */
private const val MAX_PANES_LISTED = 8

/** A pane's state in a word, the same five Renux uses. */
internal enum class PaneState(val word: String) {
    Blocked("Blocked"),
    Failed("Failed"),
    Working("Working"),
    Done("Done"),
    Unread("Unread"),
}

/** The state to name beside a pane, or null for one that reports nothing and has nothing new. */
internal fun paneState(status: ProgramStatus?, unseen: Boolean): PaneState? = when {
    status?.isBlocked == true -> PaneState.Blocked
    status?.isError == true -> PaneState.Failed
    status?.isWorking == true -> PaneState.Working
    status?.isDone == true -> PaneState.Done
    unseen -> PaneState.Unread
    else -> null
}

/** What's most useful under a window's name: what it needs, what it's doing, or where it is. */
private fun windowSubtitle(window: WindowView, statuses: Map<String, ProgramStatus>, folders: Map<String, String>): String? {
    val blocks = window.blocks
    return blocks.firstNotNullOfOrNull { statuses[it.id]?.takeIf { s -> s.isBlocked }?.message }
        ?: blocks.firstNotNullOfOrNull { statuses[it.id]?.takeIf { s -> s.isWorking }?.message }
        ?: folders[window.focusedBlockId ?: blocks.firstOrNull()?.id]
}

@Composable
private fun WindowRow(
    title: String,
    subtitle: String?,
    selected: Boolean,
    modifier: Modifier = Modifier,
    muted: Boolean = false,
    pinned: Boolean = false,
    checked: Boolean? = null,
    tile: @Composable () -> Unit,
    onLongClick: (() -> Unit)? = null,
    onClick: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val background by animateColorAsState(
        if (selected) scheme.primaryContainer else scheme.background.copy(alpha = 0f),
        Motion.effects(),
        label = "row",
    )
    Row(
        modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp, vertical = 1.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(background)
            .combinedClickable(onLongClick = onLongClick, onClick = onClick)
            .heightIn(min = 48.dp)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        tile()
        Column(Modifier.padding(start = 12.dp).weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            AnimatedVisibility(
                subtitle != null,
                enter = expandVertically(Motion.enter()) + fadeIn(Motion.enter()),
                exit = shrinkVertically(Motion.exit()) + fadeOut(Motion.exit()),
            ) {
                Text(subtitle.orEmpty(), style = MaterialTheme.typography.labelSmall, color = scheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        if (pinned) Icon(Icons.Rounded.PushPin, "Pinned", Modifier.padding(start = 8.dp).size(16.dp), tint = scheme.primary)
        if (muted) Icon(Icons.Rounded.NotificationsOff, "Muted", Modifier.padding(start = 8.dp).size(16.dp), tint = scheme.onSurfaceVariant)
        if (checked != null) Icon(if (checked) Icons.Rounded.CheckCircle else Icons.Rounded.RadioButtonUnchecked,
            null, Modifier.padding(start = 10.dp).size(24.dp), tint = if (checked) scheme.primary else scheme.onSurfaceVariant)
    }
}

private class ActivityData(
    val rows: List<PaneRow>,
    val statuses: Map<String, ProgramStatus>,
    val attention: Set<String>,
    val titles: Map<String, String>,
    val programs: Map<String, String>,
)

private fun priorityOf(status: ProgramStatus?, attention: Boolean) = when {
    status?.isBlocked == true -> Priority.Blocked
    status?.isError == true -> Priority.Error
    status?.isWorking == true -> Priority.Working
    status?.isDone == true || attention -> Priority.Done
    else -> Priority.Quiet
}

/** Gathers panes from every server, each with how much it needs attention. */
@Composable
private fun activityData(servers: List<ServerConnection>, query: String): ActivityData {
    val rows = mutableListOf<PaneRow>()
    val attentionAll = mutableSetOf<String>()
    val statusAll = mutableMapOf<String, ProgramStatus>()
    val titlesAll = mutableMapOf<String, String>()
    val programsAll = mutableMapOf<String, String>()
    for (connection in servers) {
        key(connection.config.id) {
            val sessions by connection.sessions.collectAsState()
            val views by connection.views.collectAsState()
            val statuses by connection.statuses.collectAsState()
            val attention by connection.attention.collectAsState()
            val titles by connection.titles.collectAsState()
            val programs by connection.programs.collectAsState()
            val detached by connection.detached.collectAsState()
            titlesAll += titles
            attentionAll += attention
            statusAll += statuses
            programsAll += programs
            // Rows are keyed by block, and a duplicate key crashes the list. The detached list is
            // read after the layout, so a pane just placed in a window is briefly in both.
            val listed = HashSet<String>()
            for (session in sessions) {
                val view = views[session.id] ?: continue
                for (window in view.windows) for (block in window.blocks) {
                    if (!listed.add(block.id)) continue
                    val status = statuses[block.id]
                    rows += PaneRow(connection, session, window, block, status, priorityOf(status, block.id in attention))
                }
                for (block in detached[session.id].orEmpty()) {
                    if (!listed.add(block.id)) continue
                    val status = statuses[block.id]
                    rows += PaneRow(connection, session, block.asWindow(), block, status, priorityOf(status, block.id in attention))
                }
            }
        }
    }
    val filtered = rows.filter {
        // The same title the row shows.
        query.isBlank() || (titlesAll[it.block.id] ?: it.window.displayTitle(titlesAll)).contains(query, true) || it.session.label.contains(query, true) ||
            it.status?.message?.contains(query, true) == true
    }
    return ActivityData(filtered, statusAll, attentionAll, titlesAll, programsAll)
}
