package dev.compy.ui.workspace

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import androidx.compose.ui.draw.shadow
import androidx.compose.foundation.layout.imeAnimationTarget
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.slideInVertically
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.first
import androidx.compose.runtime.snapshotFlow
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.border
import androidx.compose.material.icons.rounded.BookmarkAdded
import androidx.compose.material.icons.rounded.BookmarkAdd
import androidx.compose.material.icons.rounded.BookmarkBorder
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Mic
import android.speech.RecognizerIntent
import android.content.Intent
import androidx.compose.animation.AnimatedVisibility
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.updateTransition
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.runtime.key
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.material.icons.rounded.GridView
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material.icons.rounded.ViewSidebar
import androidx.compose.material.icons.rounded.UnfoldMore
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.unit.offset
import androidx.compose.ui.unit.IntOffset
import androidx.compose.foundation.layout.offset
import androidx.compose.ui.zIndex
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import android.content.res.Configuration
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.compy.AppState
import dev.compy.data.SizeMode
import dev.compy.rex.BlockInfo
import dev.compy.rex.ConnectionState
import dev.compy.rex.LayerView
import dev.compy.rex.ServerConnection
import dev.compy.rex.SessionView
import dev.compy.rex.WindowView
import dev.compy.rex.asWindow
import dev.compy.rex.paneUnder
import dev.compy.rex.tabMoveTarget
import dev.compy.ui.BoardRules
import dev.compy.ui.PortsSheet
import dev.compy.ui.chat.CHAT_AGENTS
import dev.compy.ui.common.LocalBlockProgress
import dev.compy.ui.common.LocalHaptics
import dev.compy.ui.common.LocalSnackbarLift
import dev.compy.ui.common.Motion
import dev.compy.ui.common.ProgramNames
import dev.compy.ui.common.RenameDialog
import dev.compy.ui.common.RoundButton
import dev.compy.ui.common.WindowTile
import dev.compy.ui.common.ReadMenuItem
import dev.compy.ui.files.PaneFilesSheets
import dev.compy.ui.files.QuickLookSheet
import dev.compy.ui.files.openQuickLook
import dev.compy.ui.insert.AttachButton
import dev.compy.ui.insert.AttachmentRow
import dev.compy.ui.insert.InsertTarget
import dev.compy.ui.insert.UploadStrip
import dev.compy.ui.insert.rememberInserter
import dev.compy.ui.insert.sendComposedMessage
import dev.compy.ui.keybar.KeyBar
import dev.compy.ui.palette.CommandPalette
import dev.compy.ui.palette.FindBar
import dev.compy.ui.palette.GoToAnything
import dev.compy.ui.palette.WindowPicker
import dev.compy.ui.palette.visitPlace

/** How long a drop target must stay under the finger before it ticks. */
private const val SPAWN_TICK_SETTLE_MS = 40L

/** How long after a session opens a keyboard still leaving holds back its terminals' sizes. */
private const val ARRIVING_MS = 1_200L

/** At most this long is waited for the keyboard to leave before the overview opens. */
private const val KEYBOARD_LEAVES_MS = 400L

/** The right-hand side of the app: one session's panes, tabs, keys and actions. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun Workspace(
    app: AppState,
    connection: ServerConnection,
    sessionId: String,
    compact: Boolean,
    visible: Boolean = true,
    sidebarHidden: Boolean = false,
    /** True while the surrounding layout animates, when terminals shouldn't be resized yet. */
    layoutMoving: Boolean = false,
    onShowSidebar: () -> Unit,
    /** Opens the panes kept on the phone to read offline. */
    onOpenSaved: () -> Unit = {},
    /** Shows the session list, or hides it again where it sits beside the panes. */
    onToggleSidebar: () -> Unit = onShowSidebar,
    onOpenSettings: () -> Unit = {},
    onOpenBoard: () -> Unit = {},
    onAddServer: () -> Unit = {},
    onMessage: (String) -> Unit,
) {
    val context = LocalContext.current
    val controller = remember(connection, sessionId) { WorkspaceController(app, connection, sessionId, context.applicationContext) }
    val views by connection.views.collectAsStateWithLifecycle()
    val state by connection.state.collectAsStateWithLifecycle()
    val warning by connection.versionWarning.collectAsStateWithLifecycle()
    val foreground by app.foreground.collectAsStateWithLifecycle()
    val settings by app.settings.collectAsStateWithLifecycle()
    val titles by connection.titles.collectAsStateWithLifecycle()
    val serverView = views[sessionId]
    val pending by app.pendingFocus.collectAsStateWithLifecycle()
    val request = pending?.takeIf { it.selection == controller.selection }
    LaunchedEffect(controller, request, state, visible) {
        if (!visible || request == null || request !== app.pendingFocus.value || state != ConnectionState.Connected) return@LaunchedEffect
        request.windowId?.let(controller::switchWindow)
        request.blockId?.let { app.revealPane(connection, sessionId, it) }
        if (connection.state.value == ConnectionState.Connected) app.pendingFocus.compareAndSet(request, null)
    }
    // Show the chosen tab even while reconnecting, before PendingLayout can take over.
    LaunchedEffect(serverView) { controller.settle(serverView) }
    val view = remember(serverView, controller.pending, request) { controller.shown(serverView) }
    // The window as the phone shows it: zoomed here, one pane fills it, whatever the server's layout says.
    val window = view?.activeWindow?.let { controller.shown(it) }
    val detachedPanes by connection.detached.collectAsStateWithLifecycle()
    LaunchedEffect(view, detachedPanes) {
        // Not before the layout has loaded, when every pane would look closed.
        val known = view ?: return@LaunchedEffect
        val open = known.windows.flatMap { w -> w.blocks.map { it.id } } + detachedPanes[sessionId].orEmpty().map { it.id }
        controller.keepFeeds(open.toSet())
    }

    var overview by rememberSaveable(sessionId) { mutableStateOf(false) }
    // 0 shows the window and 1 the overview, with the window shrinking into its card between them.
    val overviewProgress = remember { Animatable(if (overview) 1f else 0f) }
    // The workspace's own bars and the overview's header, which take turns rather than cross.
    val chrome = remember { Animatable(if (overview) 0f else 1f) }
    val overviewHeader = remember { Animatable(if (overview) 1f else 0f) }
    var areaBounds by remember { mutableStateOf<Rect?>(null) }
    var cardBounds by remember { mutableStateOf<Rect?>(null) }
    var arranging by rememberSaveable(sessionId) { mutableStateOf(false) }
    var composerTarget by controller::composerTarget
    fun composeMessage() {
        val block = controller.focusedBlockId
        if (block == null) onMessage("Select a pane first") else composerTarget = block
    }
    var palette by rememberSaveable(sessionId) { mutableStateOf(false) }
    var finding by rememberSaveable(sessionId) { mutableStateOf(false) }
    var showDetached by rememberSaveable(sessionId) { mutableStateOf(false) }
    var goTo by rememberSaveable(sessionId) { mutableStateOf(false) }
    var paletteRename by remember { mutableStateOf<RenameWhat?>(null) }
    val detachedRequest by app.detachedRequest.collectAsStateWithLifecycle()
    LaunchedEffect(detachedRequest, sessionId) {
        if (detachedRequest == sessionId) {
            showDetached = true
            app.showDetached(null)
        }
    }
    // What a key bound on the host, or one of its Lua actions, asks this app to do with the session shown.
    val ui = rememberUpdated(
        WorkspaceUi(
            palette = { palette = true },
            find = { finding = true },
            overview = { overview = !overview },
            sidebar = onToggleSidebar,
            board = onOpenBoard,
            settings = onOpenSettings,
            addHost = onAddServer,
        ),
    )
    DisposableEffect(connection, controller) {
        val performer = { session: String?, command: dev.compy.rex.ClientCommand ->
            (session == null || session == sessionId) && perform(command, controller, ui.value)
        }
        connection.performer = performer
        onDispose { if (connection.performer === performer) connection.performer = null }
    }
    // What the host's keys do, for a keyboard to act on, kept current as the host's config changes.
    LaunchedEffect(connection, controller) { connection.keys.collect { map -> map?.let(controller::loadKeymap) } }
    // Find borrows input focus until it closes, even if the server changes the active pane.
    LaunchedEffect(controller, finding) { controller.finding = finding }
    val shownBlocks = window?.shownBlocks?.map { it.id }.orEmpty()
    val minimized = window?.minimizedLayers.orEmpty()
    val tray = remember { MutableTransitionState(minimized.isNotEmpty()) }
    tray.targetState = minimized.isNotEmpty()
    // The last pane brought back stays in the tray while it slides away, rather than leaving it empty.
    var shownMinimized by remember { mutableStateOf(minimized) }
    if (minimized.isNotEmpty()) shownMinimized = minimized
    val progress by connection.progress.collectAsStateWithLifecycle()
    controller.showMessage = onMessage
    controller.insert = rememberInserter(controller)
    val rootView = LocalView.current
    val haptics = LocalHaptics.current
    // Snackbars sit just above the keys and tabs under the panes, never over them.
    val snackbarLift = LocalSnackbarLift.current
    val areaBottom = areaBounds?.bottom
    LaunchedEffect(areaBottom) { if (areaBottom != null) snackbarLift.px = (rootView.height - areaBottom).toInt().coerceAtLeast(0) }
    DisposableEffect(snackbarLift) { onDispose { snackbarLift.px = 0 } }
    // A terminal bell is easy to miss on a phone, so feel it when it's from a pane on screen.
    LaunchedEffect(connection, sessionId) {
        connection.bells.collect { block ->
            // Read when the bell rings: the window from when this started may be gone or changed.
            if (connection.views.value[sessionId]?.activeWindow?.blocks?.any { it.id == block } == true) {
                haptics.confirm()
            }
        }
    }

    LaunchedEffect(window?.focusedBlockId, window?.id, shownBlocks, visible, request) {
        // Typing shouldn't go to a pane that's minimized out of sight.
        controller.focusedBlockId = window?.focusedBlockId?.takeIf { it in shownBlocks } ?: shownBlocks.firstOrNull()
        // Neither the workspace sliding out to the phone list nor a previous window is a visit.
        if (!visible || app.selection.value != controller.selection) return@LaunchedEffect
        if (request != null && request.windowId != window?.id) return@LaunchedEffect
        window?.let { app.unreadWindows.visit(controller.keyFor(it.id)) }
        visitPlace(connection.config.id, sessionId, window?.id, controller.focusedBlockId)
        controller.focusedBlockId?.let {
            connection.clearAttention(it)
            app.notifier.cancel(it)
        }
    }
    LaunchedEffect(foreground, state) {
        if (foreground && state == ConnectionState.Connected) controller.reapplySizes()
    }
    // A phone that dims in the middle of a long task hides the moment it finishes.
    val statuses by connection.statuses.collectAsStateWithLifecycle()
    val watching = settings.keepScreenOn && shownBlocks.any { statuses[it]?.isWorking == true }
    DisposableEffect(watching) {
        rootView.keepScreenOn = watching
        onDispose { rootView.keepScreenOn = false }
    }

    val imeVisible = WindowInsets.isImeVisible
    val ime = WindowInsets.ime
    val density = LocalDensity.current
    fun toggleKeyboard() {
        val target = controller.focusedView() ?: return
        if (imeVisible) target.hideKeyboard() else target.showKeyboard()
    }
    val arrangeInset = animateDpAsState(if (arranging) 28.dp else 0.dp, Motion.spatial(), label = "arrange")
    // A new session opens while its dialog's keyboard is still leaving. Its terminals wait for the
    // keyboard to be gone, so programs are resized once, not twice.
    val imeTarget = WindowInsets.imeAnimationTarget
    val imeSliding by remember { derivedStateOf { ime.getBottom(density) != imeTarget.getBottom(density) } }
    var arriving by remember { mutableStateOf(true) }
    LaunchedEffect(Unit) {
        delay(ARRIVING_MS)
        arriving = false
    }
    val sizesHeld = layoutMoving || (arriving && imeSliding)
    LaunchedEffect(sizesHeld) { controller.holdSizes(sizesHeld) }
    // The sidebar already lists every window, so the tab strip only shows without it.
    val showTabs = compact || sidebarHidden

    // One thing at a time: the keyboard goes and the bars fade, then the window shrinks into its
    // card while the overview's header fades in. Closing runs the other way round.
    LaunchedEffect(overview) {
        if (overview) {
            controller.focusedView()?.hideKeyboard()
            chrome.animateTo(0f, Motion.exit(Motion.QUICK))
            // Shrinking while the keyboard still slides would aim at a card that is still moving.
            withTimeoutOrNull(KEYBOARD_LEAVES_MS) { snapshotFlow { ime.getBottom(density) == 0 }.first { it } }
            launch { overviewHeader.animateTo(1f, Motion.enter(Motion.BRISK, delay = Motion.QUICK)) }
            overviewProgress.animateTo(1f, Motion.enter(Motion.LONG))
        } else {
            launch { overviewHeader.animateTo(0f, Motion.exit(Motion.QUICK)) }
            overviewProgress.animateTo(0f, Motion.move(Motion.LONG))
            chrome.animateTo(1f, Motion.enter(Motion.BRISK))
        }
    }
    // These only change at the ends, so the animation itself never recomposes this screen.
    val overviewShown by remember { derivedStateOf { overviewProgress.value > 0f } }
    val overviewSettled by remember { derivedStateOf { overviewProgress.value >= 1f } }
    val overviewClosed by remember { derivedStateOf { overviewProgress.value == 0f } }
    // Back at a terminal, from another pane, the overview, a sheet or another app, the keyboard
    // comes back for whoever asked to keep it open. It waits for the screen to settle first.
    val keyboardBack = settings.keepKeyboardOpen && foreground && state == ConnectionState.Connected && overviewClosed &&
        !palette && !controller.editing && !finding && !showDetached && controller.quickLook == null
    LaunchedEffect(keyboardBack, controller.focusedBlockId) {
        if (!keyboardBack) return@LaunchedEffect
        delay(250)
        controller.focusedView()?.showKeyboard()
    }

    val spawn = remember(sessionId) { PaneSpawn() }
    var origin by remember { mutableStateOf(Offset.Zero) }
    val localArea = areaBounds?.translate(-origin)
    val latestWindow = rememberUpdated(window)
    val latestArea = rememberUpdated(localArea)
    val latestDensity = rememberUpdated(LocalDensity.current)
    fun dropAt(point: Offset?): SpawnDrop? {
        val shown = latestWindow.value ?: return null
        val area = latestArea.value ?: return null
        if (point == null || area.width <= 0f || area.height <= 0f) return null
        val fx = (point.x - area.left) / area.width
        val fy = (point.y - area.top) / area.height
        val moving = spawn.moving
        if (moving != null && overTrash(area, latestDensity.value, point)) return null
        return if (moving != null) moveDrop(shown, fx, fy, moving) else spawnDrop(shown, fx, fy)
    }
    fun pointOverTrash(point: Offset?): Boolean {
        val area = latestArea.value ?: return false
        return point != null && overTrash(area, latestDensity.value, point)
    }
    val latestConnection = rememberUpdated(connection)
    LaunchedEffect(spawn.overTrash) {
        if (spawn.overTrash) haptics.tick()
    }
    val latestMessage = rememberUpdated(onMessage)
    val paneLift = remember(spawn) {
        object : PaneLift {
            override fun lift(blockId: String, at: Offset) {
                spawn.moving = blockId
                spawn.armed = false
                spawn.overTrash = false
                spawn.dropped = false
                spawn.pointer = at - origin
            }

            override fun move(at: Offset, armed: Boolean) {
                spawn.armed = armed
                spawn.pointer = at - origin
                spawn.overTrash = armed && pointOverTrash(spawn.pointer)
            }

            override fun release(place: Boolean) {
                val moving = spawn.moving
                val placing = place && spawn.armed
                val intoTrash = placing && moving != null && pointOverTrash(spawn.pointer)
                val drop = if (placing && !intoTrash) dropAt(spawn.pointer) else null
                // Set before the card disappears, so it falls into the trash instead of fading.
                if (intoTrash) {
                    spawn.dropped = true
                    spawn.swallowed++
                }
                spawn.overTrash = false
                spawn.pointer = null
                spawn.armed = false
                spawn.moving = null
                val c = latestConnection.value
                val error = latestMessage.value
                if (intoTrash && moving != null) {
                    // No confirmation: dragging into the trash is the deliberate gesture, and the
                    // snackbar's Undo brings the pane back, as for every other way to close one.
                    c.closeBlock(sessionId, moving, error)
                    haptics.reject()
                    return
                }
                val target = drop?.anchor ?: return
                if (moving == null) return
                when (drop.zone) {
                    DropZone.Swap -> c.swapBlocks(sessionId, moving, target, error)
                    DropZone.Left -> c.moveBlock(sessionId, moving, target, horizontal = true, before = true, onError = error)
                    DropZone.Right -> c.moveBlock(sessionId, moving, target, horizontal = true, before = false, onError = error)
                    DropZone.Top -> c.moveBlock(sessionId, moving, target, horizontal = false, before = true, onError = error)
                    DropZone.Bottom -> c.moveBlock(sessionId, moving, target, horizontal = false, before = false, onError = error)
                }
                haptics.drop()
            }
        }
    }
    val spawnTarget by remember { derivedStateOf { if (spawn.armed) dropAt(spawn.pointer) else null } }
    LaunchedEffect(spawnTarget?.anchor, spawnTarget?.zone) {
        // One tick per target the finger rests on, not one for each it brushes past on the way.
        if (spawnTarget == null) return@LaunchedEffect
        delay(SPAWN_TICK_SETTLE_MS)
        haptics.fineTick()
    }

    val paneLook = if (settings.paneLayout == "tight") TightPanes else RelaxedPanes
    CompositionLocalProvider(LocalBlockProgress provides progress, LocalPaneLook provides paneLook) {
    Box(
        Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .onGloballyPositioned { origin = it.boundsInRoot().topLeft },
    ) {
        // Sits under everything, so it only gets touches on empty space between the controls.
        Box(
            Modifier
                .fillMaxSize()
                .pointerInput(arranging, overviewClosed, window != null) {
                    if (arranging || !overviewClosed || window == null) return@pointerInput
                    awaitEachGesture {
                        val down = awaitFirstDown()
                        spawn.pointer = down.position
                        spawn.armed = false
                        // Left over from a pane dropped in the trash, which would draw this one there.
                        spawn.moving = null
                        spawn.dropped = false
                        spawn.overTrash = false
                        // Nothing to feel yet: a finger that only lands may be a stray tap.
                        try {
                            while (true) {
                                val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                                if (!change.pressed) {
                                    // A cancelled touch ends consumed, and shouldn't place anything.
                                    val drop = if (spawn.armed && !change.isConsumed) dropAt(change.position) else null
                                    when {
                                        drop == null -> Unit
                                        // Rex can't split an empty layout, so this pane floats.
                                        drop.anchor == null -> latestWindow.value?.let { connection.newFloatingPane(sessionId, it.id, nextFloatBounds(it), onMessage) }
                                        else -> connection.newSplit(
                                            sessionId, drop.anchor,
                                            horizontal = drop.zone == DropZone.Left || drop.zone == DropZone.Right,
                                            before = drop.zone == DropZone.Left || drop.zone == DropZone.Top,
                                            onError = onMessage,
                                        )
                                    }
                                    if (drop != null) haptics.drop()
                                    break
                                }
                                // A press that doesn't move is a stray tap, not a pane being placed.
                                if (!spawn.armed && (change.position - down.position).getDistance() > viewConfiguration.touchSlop) {
                                    spawn.armed = true
                                    haptics.lift()
                                }
                                spawn.pointer = change.position
                                change.consume()
                            }
                        } finally {
                            spawn.pointer = null
                            spawn.armed = false
                        }
                    }
                },
        )
        if (overviewShown && view != null) {
            WindowOverview(
                controller, view, progress = { overviewProgress.value }, header = { overviewHeader.value },
                onClose = { overview = false },
                onMessage = onMessage,
                onActiveCard = { cardBounds = it },
                // Once settled, the overview is on top and takes all touches.
                modifier = Modifier.zIndex(if (overviewSettled) 2f else 0f),
            )
        }
        Column(
            Modifier
                .fillMaxSize()
                .zIndex(1f)
                .statusBarsPadding()
                .imePadding()
                .then(if (imeVisible) Modifier else Modifier.navigationBarsPadding()),
        ) {
            if (compact) {
                Box(Modifier.graphicsLayer { alpha = chrome.value }) {
                    CompactTopBar(controller, view, window, onShowSidebar, onOverview = { overview = true }, onArrange = { arranging = true }, onMessage = onMessage, onOpenPalette = { palette = true }, onOpenDetached = { showDetached = true }, onOpenSaved = onOpenSaved, onGoTo = { goTo = true })
                }
            }
            warning?.let { Notice(it) }
            Row(Modifier.weight(1f).fillMaxWidth()) {
                Column(Modifier.weight(1f)) {
                    Box(
                        Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            // Tight panes fill the screen edge to edge, as tmux does.
                            .padding(horizontal = if (paneLook.tight) 0.dp else 6.dp, vertical = if (paneLook.tight) 0.dp else 2.dp)
                            .layout { measurable, constraints ->
                                val inset = arrangeInset.value.roundToPx()
                                val placeable = measurable.measure(constraints.offset(-inset * 2, -inset * 2))
                                layout(placeable.width + inset * 2, placeable.height + inset * 2) { placeable.place(inset, inset) }
                            }
                            .twoFingerGestures(
                                enabled = window != null && overviewClosed && !arranging,
                                onSwipe = { side ->
                                    val shown = controller.shown(connection.views.value[sessionId])?.activeWindow
                                    val went = shown != null && controller.goToward(shown, side)
                                    // A tick for a pane reached, and a duller one at the window's edge.
                                    if (went) haptics.tick() else haptics.reject()
                                },
                                onTap = { at ->
                                    val shown = controller.shown(connection.views.value[sessionId])?.activeWindow
                                    when {
                                        shown == null -> Unit
                                        shown.zoomedBlockId != null || controller.zoomedPane(shown) != null -> {
                                            controller.toggleZoom(shown)
                                            haptics.confirm()
                                        }
                                        shown.shownBlocks.size > 1 -> {
                                            // The pane under the fingers is the one that fills the screen.
                                            shown.paneUnder(at.x, at.y)?.let { controller.focus(it) }
                                            controller.zoom(true)
                                            haptics.confirm()
                                        }
                                        else -> latestMessage.value("This window has one pane, so there is nothing to zoom")
                                    }
                                },
                            )
                            .onGloballyPositioned { areaBounds = it.boundsInRoot() }
                            .graphicsLayer {
                                val p = overviewProgress.value
                                val area = areaBounds
                                val card = cardBounds
                                if (p > 0f && area != null && card != null && area.width > 0f) {
                                    // Fit the window inside its card, keeping its proportions.
                                    val scale = minOf(card.width / area.width, card.height / area.height)
                                    val zoom = 1f + (scale - 1f) * p
                                    scaleX = zoom
                                    scaleY = zoom
                                    translationX = (card.center.x - area.center.x) * p
                                    translationY = (card.center.y - area.center.y) * p
                                    // The live thumbnail takes over for the last part of the move.
                                    alpha = if (p > 0.85f) (1f - p) / 0.15f else 1f
                                }
                            },
                    ) {
                        // While the phone shows one pane at a time: where it is among the others.
                        val layout = view?.activeWindow?.takeIf { it.zoomedBlockId == null }
                        val filling = layout?.let { controller.zoomedPane(it) }
                        if (layout != null && filling != null && overviewClosed && !arranging) {
                            val programs by connection.programs.collectAsStateWithLifecycle()
                            // An agent's pane has its chat button in this corner.
                            val agent = ProgramNames.candidates(statuses[filling]?.app, programs[filling]).any { it in CHAT_AGENTS }
                            PaneMap(
                                layout, filling,
                                titles = layout.blocks.associate { it.id to BoardRules.title(statuses[it.id], programs[it.id], titles[it.id]) },
                                onPick = { controller.focus(it) },
                                modifier = Modifier.align(Alignment.TopEnd).zIndex(2f).padding(top = 8.dp, end = if (agent) 50.dp else 8.dp),
                            )
                        }
                        if (window == null) {
                            if (view == null) {
                                // The session's last layout, as empty panes, until Rex says what it is now.
                                PanePlaceholders(controller, Modifier.fillMaxSize())
                            } else {
                                NoWindows(onNewWindow = { connection.newWindow(sessionId, onMessage) }, Modifier.align(Alignment.Center))
                            }
                        } else {
                            val order = view.windows.map { it.id }
                            val switching = updateTransition(window.id, label = "window")
                            switching.AnimatedContent(
                                // The old window fades out before the new one fades in; between them
                                // shows the terminals' own color, never the page around the panes.
                                Modifier.fillMaxSize().windowSwitchBackdrop(switching, terminalBackdrop(controller)) { overviewProgress.value == 0f },
                                transitionSpec = {
                                    if (overviewProgress.value > 0f) {
                                        EnterTransition.None togetherWith ExitTransition.None
                                    } else {
                                        // Tabs slide in the direction they sit in the tab strip.
                                        Motion.windowSwitch(if (order.indexOf(targetState) >= order.indexOf(initialState)) 1 else -1)
                                    }
                                },
                            ) { id ->
                                // Zoomed here, it shows the one pane that fills the phone.
                                val shownWindow = view.windows.firstOrNull { it.id == id }?.let { controller.shown(it) } ?: return@AnimatedContent
                                PaneArea(
                                    controller, shownWindow, Modifier.fillMaxSize(),
                                    onPaneTapped = { block ->
                                        // Only an explicit terminal tap can take input away from a chat editor.
                                        if (controller.view(block)?.interactive == true) controller.chatInput = null
                                        if (block != controller.focusedBlockId) {
                                            controller.focusPane(block)
                                        } else if (!controller.editing) {
                                            controller.view(block)?.takeIf { it.interactive }?.let { view ->
                                                view.paneFocused = true
                                                if (settings.openKeyboardManually) view.requestFocus() else view.showKeyboard()
                                            }
                                        }
                                        connection.clearAttention(block)
                                        app.notifier.cancel(block)
                                    },
                                    arranging = arranging,
                                    enabled = overviewClosed && id == window.id,
                                    onDrop = { dragged, target, zone ->
                                        when (zone) {
                                            DropZone.Swap -> connection.swapBlocks(sessionId, dragged, target, onMessage)
                                            DropZone.Left -> connection.moveBlock(sessionId, dragged, target, true, true, onMessage)
                                            DropZone.Right -> connection.moveBlock(sessionId, dragged, target, true, false, onMessage)
                                            DropZone.Top -> connection.moveBlock(sessionId, dragged, target, false, true, onMessage)
                                            DropZone.Bottom -> connection.moveBlock(sessionId, dragged, target, false, false, onMessage)
                                        }
                                    },
                                    onMessage = onMessage,
                                    lift = paneLift,
                                    lifted = spawn.moving?.takeIf { spawn.armed && id == window.id },
                                )
                            }
                        }
                        // Over the bottom corner of the panes, so putting a pane away resizes no other.
                        androidx.compose.animation.AnimatedVisibility(
                            tray,
                            Modifier.align(Alignment.BottomEnd).zIndex(1f),
                            enter = slideInVertically(Motion.enter(Motion.MEDIUM)) { it } + fadeIn(Motion.enter(Motion.BRISK)),
                            exit = slideOutVertically(Motion.exit(Motion.BRISK)) { it } + fadeOut(Motion.exit()),
                        ) {
                            MinimizedTray(controller, shownMinimized, onMessage)
                        }
                    }
                    AnimatedVisibility(
                        finding,
                        enter = expandVertically(Motion.enter()) + fadeIn(Motion.enter(Motion.BRISK)),
                        exit = shrinkVertically(Motion.exit(Motion.BRISK)) + fadeOut(Motion.exit()),
                    ) {
                        FindBar(controller, onClose = { finding = false })
                    }
                    AnimatedContent(
                        arranging,
                        Modifier.graphicsLayer { alpha = chrome.value },
                        transitionSpec = {
                            (fadeIn(Motion.enter(210, 90)) togetherWith fadeOut(Motion.exit(90))) using SizeTransform(clip = false)
                        },
                        label = "bottom",
                    ) { arrange ->
                        if (arrange) {
                            Column(
                                Modifier.fillMaxWidth().padding(16.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                Text(
                                    window?.displayTitle(titles).orEmpty(),
                                    style = MaterialTheme.typography.titleSmall,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    "Drag a pane onto another's edge to split, or its center to swap",
                                    Modifier.padding(top = 2.dp, bottom = 10.dp),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                Button(onClick = { arranging = false }) { Text("Done") }
                            }
                        } else if (view != null) {
                            Column {
                                AnimatedVisibility(
                                    showTabs,
                                    enter = expandVertically(Motion.enter()) + fadeIn(Motion.enter()),
                                    exit = shrinkVertically(Motion.exit(Motion.MEDIUM)) + fadeOut(Motion.exit()),
                                ) {
                                    WindowTabs(controller, view, onMessage, onOpenComposer = ::composeMessage)
                                }
                                UploadStrip(controller)
                                KeyBar(
                                    controller,
                                    keyboardVisible = imeVisible,
                                    onToggleKeyboard = ::toggleKeyboard,
                                    onOpenComposer = ::composeMessage,
                                    onOpenPalette = { palette = true },
                                )
                            }
                        }
                    }
                }
                AnimatedVisibility(
                    !compact && !arranging,
                    Modifier.graphicsLayer { alpha = chrome.value },
                    enter = expandHorizontally(Motion.enter()) + fadeIn(Motion.enter(Motion.BRISK)),
                    exit = shrinkHorizontally(Motion.exit(Motion.MEDIUM)) + fadeOut(Motion.exit()),
                ) {
                    SideRail(
                        controller, view, window, sidebarHidden,
                        onOverview = { overview = true },
                        onArrange = { arranging = true },
                        onShowSidebar = onShowSidebar,
                        onOpenComposer = ::composeMessage,
                        onOpenPalette = { palette = true },
                        onOpenDetached = { showDetached = true },
                        onOpenSaved = onOpenSaved,
                        onMessage = onMessage,
                    )
                }
            }
        }
        // Over the top of the panes rather than above them, so going offline resizes no terminal.
        ConnectionBanner(
            connection,
            Modifier
                .zIndex(1.5f)
                .offset { areaBounds?.translate(-origin)?.let { IntOffset(it.left.toInt(), it.top.toInt()) } ?: IntOffset.Zero }
                .layout { measurable, constraints ->
                    val width = areaBounds?.width?.toInt()?.coerceIn(0, constraints.maxWidth) ?: constraints.maxWidth
                    val placeable = measurable.measure(constraints.copy(minWidth = width, maxWidth = width, minHeight = 0))
                    layout(placeable.width, placeable.height) { placeable.place(0, 0) }
                }
                // It slides down from under the pane area's top edge, not over the bar above.
                .clipToBounds(),
        )
        PaneSpawnOverlay(spawn, spawnTarget, localArea, Modifier.zIndex(3f))
        composerTarget?.let { id ->
            val pane = window?.shownBlocks?.firstOrNull { it.id == id }
            if (pane != null) {
                val label = if (shownBlocks.size == 1) window.displayTitle(titles) else
                    pane.label.ifBlank { titles[id]?.takeIf { it.isNotBlank() } ?: window.displayTitle(titles) }
                key(id) {
                    val keyboardWasOpen = remember { imeVisible }
                    val keyboard = androidx.compose.ui.platform.LocalSoftwareKeyboardController.current
                    PaneComposer(controller, pane, label, settings.composerSendsEnter) {
                        if (composerTarget == id) {
                            if (!keyboardWasOpen && !settings.keepKeyboardOpen) keyboard?.hide()
                            composerTarget = null
                        }
                    }
                }
            } else if (view != null) {
                LaunchedEffect(id) { composerTarget = null }
            }
        }
    }

    }

    if (showDetached) {
        DetachedSheet(controller, window, onClose = { showDetached = false }, onMessage = onMessage)
    }
    if (controller.portsShown) PortsSheet(controller, onClose = { controller.portsShown = false })

    controller.pendingPaste?.let { paste ->
        AlertDialog(
            onDismissRequest = { controller.pendingPaste = null },
            title = { Text("Paste ${paste.lines} lines?") },
            text = { Text("This program takes each line as it arrives. In a shell, every line but the last would run as a command.") },
            confirmButton = { TextButton(onClick = { controller.confirmPaste() }) { Text("Paste") } },
            dismissButton = { TextButton(onClick = { controller.pendingPaste = null }) { Text("Cancel") } },
        )
    }
    controller.quickLook?.let { QuickLookSheet(controller, it) }
    when (val sheet = controller.sheet) {
        null -> Unit
        // The same Go to Anything the window title and the search button open.
        WorkspaceController.Sheet.GoTo -> GoToAnything(app, onFolder = controller.files::browseRecent, onClose = { controller.sheet = null })
        is WorkspaceController.Sheet.MoveToWindow -> view?.let { shown ->
            WindowPicker(
                shown, sheet.blockId, titles,
                onPick = {
                    controller.sheet = null
                    controller.moveToWindow(sheet.blockId, it)
                },
                onClose = { controller.sheet = null },
            )
        }
        is WorkspaceController.Sheet.RenamePane -> RenameDialog(
            "Rename pane",
            view?.windows?.firstNotNullOfOrNull { w -> w.blocks.firstOrNull { it.id == sheet.blockId } }?.label.orEmpty(),
            onDismiss = { controller.sheet = null },
        ) { label ->
            controller.sheet = null
            connection.renameBlock(sessionId, sheet.blockId, label, onMessage)
        }
        // The palette's own rename dialogs, whichever asked.
        WorkspaceController.Sheet.RenameWindow ->
            PaletteRenameDialog(controller, view, window, RenameWhat.Window, onDone = { controller.sheet = null }, onMessage = onMessage)
        WorkspaceController.Sheet.RenameSession ->
            PaletteRenameDialog(controller, view, window, RenameWhat.Session, onDone = { controller.sheet = null }, onMessage = onMessage)
        WorkspaceController.Sheet.EndSession -> AlertDialog(
            onDismissRequest = { controller.sheet = null },
            title = { Text("End this session?") },
            text = { Text("This closes every window in \"${view?.label.orEmpty()}\" and stops the programs running in them.") },
            confirmButton = {
                TextButton(onClick = {
                    controller.sheet = null
                    connection.destroySession(sessionId, onMessage)
                }) { Text("End session") }
            },
            dismissButton = { TextButton(onClick = { controller.sheet = null }) { Text("Cancel") } },
        )
    }
    if (palette) {
        CommandPalette(
            controller, window,
            onClose = { palette = false },
            onFind = { finding = true },
            onDetached = { showDetached = true },
            onOverview = { overview = true },
            onArrange = { arranging = true },
            onCompose = ::composeMessage,
            onMessage = onMessage,
            onGoTo = { goTo = true },
            onRename = { paletteRename = it },
        )
    }
    PaneFilesSheets(controller.files)
    if (goTo) GoToAnything(app, onFolder = controller.files::browseRecent, onClose = { goTo = false })
    paletteRename?.let { PaletteRenameDialog(controller, view, window, it, onDone = { paletteRename = null }, onMessage = onMessage) }
}

@Composable
private fun Notice(text: String) {
    Text(
        text,
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp, vertical = 3.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.errorContainer)
            .padding(horizontal = 12.dp, vertical = 7.dp),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onErrorContainer,
    )
}

@Composable
private fun CompactTopBar(
    controller: WorkspaceController,
    view: SessionView?,
    window: WindowView?,
    onBack: () -> Unit,
    onOverview: () -> Unit,
    onArrange: () -> Unit,
    onMessage: (String) -> Unit,
    onOpenPalette: () -> Unit,
    onOpenDetached: () -> Unit,
    onOpenSaved: () -> Unit,
    onGoTo: () -> Unit = {},
) {
    val connection = controller.connection
    val folders by connection.folders.collectAsStateWithLifecycle()
    val titles by connection.titles.collectAsStateWithLifecycle()
    val sessions by connection.sessions.collectAsStateWithLifecycle()
    val statuses by connection.statuses.collectAsStateWithLifecycle()
    val programs by connection.programs.collectAsStateWithLifecycle()
    val attention by connection.attention.collectAsStateWithLifecycle()
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(start = 4.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RoundButton(Icons.AutoMirrored.Rounded.ArrowBack, "Sessions", filled = false, onClick = onBack)
        if (window != null) WindowTile(window, statuses, programs, attention, size = 24.dp, unread = controller.keyFor(window.id) in controller.app.unreadWindows)
        // The title is where to go somewhere else: a tap opens Go to Anything.
        Column(
            Modifier
                .padding(start = 4.dp)
                .weight(1f)
                .clip(RoundedCornerShape(12.dp))
                .clickable(onClickLabel = "Go to anything", onClick = onGoTo)
                .padding(horizontal = 6.dp, vertical = 4.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    window?.displayTitle(titles) ?: view?.label ?: sessions.firstOrNull { it.id == controller.sessionId }?.label.orEmpty(),
                    Modifier.weight(1f, fill = false),
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Icon(Icons.Rounded.UnfoldMore, null, Modifier.padding(start = 2.dp).size(16.dp), tint = muted)
            }
            Text(
                listOfNotNull(view?.label, folders[window?.focusedBlockId]).joinToString(" · "),
                style = MaterialTheme.typography.labelSmall,
                color = muted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        val zoomed = window?.zoomedBlockId
        AnimatedVisibility(
            zoomed != null,
            enter = fadeIn(Motion.enter(Motion.BRISK)) + scaleIn(Motion.enter(Motion.BRISK), initialScale = 0.8f),
            exit = fadeOut(Motion.exit()) + scaleOut(Motion.exit(), targetScale = 0.8f),
        ) {
            // Remembered, so it keeps its count while it fades out.
            val hidden = remember(window?.id, zoomed) { (window?.shownBlocks?.size ?: 1) - 1 }
            ZoomedChip(hidden.coerceAtLeast(1), onShowAll = { if (zoomed != null) controller.toggleZoom(window) })
        }
        SaveButton(controller, onOpenSaved, filled = false)
        RoundButton(Icons.Rounded.GridView, "All windows", filled = false, tint = muted, onClick = onOverview)
        ActionsMenu(controller, view, window, onArrange, onMessage, filled = false, onOpenPalette = onOpenPalette, onOpenDetached = onOpenDetached)
    }
}

/**
 * Keeps the pane that has the keyboard on the phone to read offline: an agent's as its
 * conversation, any other as its terminal. Held, it opens the panes saved so far. It shows a
 * tick for a moment once the pane is saved.
 */
@Composable
private fun SaveButton(controller: WorkspaceController, onOpenSaved: () -> Unit, filled: Boolean) {
    val scheme = MaterialTheme.colorScheme
    val haptics = LocalHaptics.current
    var saved by remember { mutableStateOf(false) }
    LaunchedEffect(saved) {
        if (saved) {
            delay(1800)
            saved = false
        }
    }
    RoundButton(
        if (saved) Icons.Rounded.BookmarkAdded else Icons.Rounded.BookmarkAdd,
        if (saved) "Saved" else "Save this pane to read offline. Hold to open saved panes.",
        filled = filled,
        tint = if (saved) scheme.primary else if (filled) scheme.onSurface else scheme.onSurfaceVariant,
        // The long press makes its own vibration.
        onLongClick = onOpenSaved,
    ) {
        val block = controller.focusedBlockId ?: return@RoundButton
        controller.savePane(block) {
            saved = true
            haptics.confirm()
        }
    }
}

/** The floating buttons beside the terminal on wide screens, like the iOS app's right edge. */
@Composable
private fun SideRail(
    controller: WorkspaceController,
    view: SessionView?,
    window: WindowView?,
    sidebarHidden: Boolean,
    onOverview: () -> Unit,
    onArrange: () -> Unit,
    onShowSidebar: () -> Unit,
    onOpenComposer: () -> Unit,
    onOpenPalette: () -> Unit,
    onOpenDetached: () -> Unit,
    onOpenSaved: () -> Unit,
    onMessage: (String) -> Unit,
) {
    Column(
        Modifier.width(54.dp).padding(top = 8.dp, end = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        val scale = fadeIn(Motion.enter()) + scaleIn(Motion.enter(), initialScale = 0.7f)
        val shrink = fadeOut(Motion.exit()) + scaleOut(Motion.exit(), targetScale = 0.7f)
        AnimatedVisibility(sidebarHidden, enter = scale, exit = shrink) {
            RoundButton(Icons.Rounded.ViewSidebar, "Show sessions", onClick = onShowSidebar)
        }
        RoundButton(Icons.Rounded.GridView, "All windows", onClick = onOverview)
        SaveButton(controller, onOpenSaved, filled = true)
        ActionsMenu(controller, view, window, onArrange, onMessage, filled = true, onOpenPalette = onOpenPalette, onOpenDetached = onOpenDetached)
        // With the tab strip hidden, Compose lives here instead.
        AnimatedVisibility(!sidebarHidden, enter = scale, exit = shrink) {
            ComposeButton(controller, onOpenComposer)
        }
    }
}

@Composable
private fun ActionsMenu(
    controller: WorkspaceController,
    view: SessionView?,
    window: WindowView?,
    onArrange: () -> Unit,
    onMessage: (String) -> Unit,
    filled: Boolean,
    onOpenPalette: () -> Unit,
    onOpenDetached: () -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    val detached by controller.connection.detached.collectAsStateWithLifecycle()
    val detachedCount = detached[controller.sessionId]?.size ?: 0
    val portrait = LocalConfiguration.current.orientation != Configuration.ORIENTATION_LANDSCAPE
    var rename by remember { mutableStateOf<RenameTarget?>(null) }
    var confirmEnd by remember { mutableStateOf(false) }
    val connection = controller.connection
    val sessionId = controller.sessionId
    val focused = controller.focusedBlockId
    val paneCount = window?.blocks?.size ?: 0
    val canUpload = window?.isShell(focused) == true
    val zoomed = window?.zoomedBlockId != null
    val settings by controller.app.settings.collectAsStateWithLifecycle()
    val keepSize = (settings.sizeModes[sessionId] ?: SizeMode.TakeOver) == SizeMode.Keep

    Box {
        RoundButton(
            Icons.Rounded.MoreHoriz, "More", filled = filled,
            tint = if (filled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
        ) { open = true }
        DropdownMenu(open, onDismissRequest = { open = false }) {
            DropdownMenuItem(
                text = { Text("Commands…") },
                onClick = {
                    open = false
                    onOpenPalette()
                },
            )
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            DropdownMenuItem(
                text = { Text("Split right") },
                enabled = focused != null,
                onClick = {
                    open = false
                    focused?.let { connection.newSplit(sessionId, it, horizontal = true, onError = onMessage) }
                },
            )
            DropdownMenuItem(
                text = { Text("Split down") },
                enabled = focused != null,
                onClick = {
                    open = false
                    focused?.let { connection.newSplit(sessionId, it, horizontal = false, onError = onMessage) }
                },
            )
            DropdownMenuItem(
                text = { Text(if (zoomed) "Show all panes" else "Zoom pane") },
                enabled = focused != null && paneCount > 1,
                onClick = {
                    open = false
                    controller.toggleZoom(window)
                },
            )
            DropdownMenuItem(
                text = { Text("Arrange panes") },
                // Arranging only moves panes in the layout, not floating ones.
                enabled = (window?.tiledLayer?.blocks?.size ?: 0) > 1,
                onClick = {
                    open = false
                    onArrange()
                },
            )
            DropdownMenuItem(
                text = { Text("Close pane", color = if (focused != null) MaterialTheme.colorScheme.error else Color.Unspecified) },
                enabled = focused != null,
                onClick = {
                    open = false
                    focused?.let { connection.closeBlock(sessionId, it, onMessage) }
                },
            )
            DropdownMenuItem(
                text = { Text("Insert photo…") },
                enabled = canUpload,
                onClick = {
                    open = false
                    focused?.let { controller.insert?.photos(InsertTarget(it)) }
                },
            )
            DropdownMenuItem(
                text = { Text("Insert file…") },
                enabled = canUpload,
                onClick = {
                    open = false
                    focused?.let { controller.insert?.files(InsertTarget(it)) }
                },
            )
            DropdownMenuItem(
                text = { Text("Links and files on screen…") },
                enabled = focused != null,
                onClick = {
                    open = false
                    controller.openQuickLook()
                },
            )
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            val focusedLayer = focused?.let { window?.layerOf(it) }
            val dockAnchor = window?.tiledLayer?.blocks?.firstOrNull()?.id
            DropdownMenuItem(
                text = { Text("New floating pane") },
                enabled = window != null,
                onClick = {
                    open = false
                    window?.let { connection.newFloatingPane(sessionId, it.id, nextFloatBounds(it), onMessage) }
                },
            )
            if (focusedLayer?.floating == true) {
                DropdownMenuItem(
                    text = { Text("Dock pane") },
                    enabled = dockAnchor != null,
                    onClick = {
                        open = false
                        if (focused != null && dockAnchor != null) {
                            connection.moveBlock(sessionId, focused, dockAnchor, horizontal = !portrait, before = false, onError = onMessage)
                        }
                    },
                )
                DropdownMenuItem(
                    text = { Text("Minimize pane") },
                    onClick = {
                        open = false
                        controller.minimizeLayer(focusedLayer.id, true)
                    },
                )
            } else {
                DropdownMenuItem(
                    text = { Text("Float pane") },
                    // With no pane left in the layout, a floating one would have nowhere to dock.
                    enabled = focused != null && (window?.tiledLayer?.blocks?.size ?: 0) > 1,
                    onClick = {
                        open = false
                        if (focused != null && window != null) connection.floatBlock(sessionId, focused, nextFloatBounds(window), onMessage)
                    },
                )
            }
            DropdownMenuItem(
                text = { Text("Move to window…") },
                enabled = focused != null,
                onClick = {
                    open = false
                    focused?.let { controller.sheet = WorkspaceController.Sheet.MoveToWindow(it) }
                },
            )
            DropdownMenuItem(
                text = { Text("Detach pane") },
                enabled = focused != null,
                onClick = {
                    open = false
                    focused?.let { connection.detachBlock(sessionId, it, onMessage) }
                },
            )
            if (detachedCount > 0) {
                DropdownMenuItem(
                    text = { Text("Detached panes ($detachedCount)") },
                    onClick = {
                        open = false
                        onOpenDetached()
                    },
                )
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            DropdownMenuItem(
                text = { Text("Keep other device's size") },
                trailingIcon = { Switch(checked = keepSize, onCheckedChange = null) },
                // A switch stays in sight, so its change can be seen; the menu stays open.
                onClick = {
                    controller.setSizeMode(if (keepSize) SizeMode.TakeOver else SizeMode.Keep)
                },
            )
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            DropdownMenuItem(
                text = { Text("Rename pane") },
                enabled = focused != null,
                onClick = {
                    open = false
                    focused?.let { controller.sheet = WorkspaceController.Sheet.RenamePane(it) }
                },
            )
            if (window != null) ReadMenuItem(controller.app.unreadWindows, controller.keyFor(window.id)) { open = false }
            DropdownMenuItem(
                text = { Text("Rename window") },
                enabled = window != null,
                onClick = {
                    open = false
                    rename = RenameTarget.Window
                },
            )
            DropdownMenuItem(
                text = { Text("Rename session") },
                onClick = {
                    open = false
                    rename = RenameTarget.Session
                },
            )
            DropdownMenuItem(
                text = { Text("End session", color = MaterialTheme.colorScheme.error) },
                onClick = {
                    open = false
                    confirmEnd = true
                },
            )
        }
    }
    rename?.let { target ->
        RenameDialog(
            title = if (target == RenameTarget.Window) "Rename window" else "Rename session",
            initial = if (target == RenameTarget.Window) window?.label.orEmpty() else view?.label.orEmpty(),
            onDismiss = { rename = null },
            onConfirm = { label ->
                rename = null
                if (target == RenameTarget.Window) {
                    window?.let { connection.renameWindow(sessionId, it.id, label, onMessage) }
                } else {
                    connection.renameSession(sessionId, label, onMessage)
                }
            },
        )
    }
    if (confirmEnd) {
        AlertDialog(
            onDismissRequest = { confirmEnd = false },
            title = { Text("End this session?") },
            text = { Text("This closes every window in \"${view?.label.orEmpty()}\" and stops the programs running in them.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmEnd = false
                    connection.destroySession(sessionId, onMessage)
                }) { Text("End session", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { confirmEnd = false }) { Text("Cancel") } },
        )
    }
}

private enum class RenameTarget { Window, Session }

/** Floating panes that are minimized. Tap one to bring it back, or hold it for more. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun MinimizedTray(controller: WorkspaceController, layers: List<LayerView>, onMessage: (String) -> Unit) {
    val connection = controller.connection
    val sessionId = controller.sessionId
    val statuses by connection.statuses.collectAsStateWithLifecycle()
    val attention by connection.attention.collectAsStateWithLifecycle()
    val titles by connection.titles.collectAsStateWithLifecycle()
    val programs by connection.programs.collectAsStateWithLifecycle()
    val scheme = MaterialTheme.colorScheme
    var menuFor by remember { mutableStateOf<String?>(null) }
    var closing by remember { mutableStateOf<String?>(null) }
    LazyRow(
        Modifier.padding(bottom = 8.dp),
        contentPadding = PaddingValues(horizontal = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        items(layers, key = { it.id }) { layer ->
            val shown = layer.asWindow()
            Box(Modifier.animateItem()) {
                Row(
                    Modifier
                        // It floats over a terminal, which is often black, so it needs its own edge.
                        .shadow(4.dp, CircleShape)
                        .clip(CircleShape)
                        .background(scheme.surfaceContainerHigh)
                        .combinedClickable(
                            onClick = { controller.minimizeLayer(layer.id, false) },
                            onLongClick = { menuFor = layer.id },
                        )
                        .padding(horizontal = 8.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    WindowTile(shown, statuses, programs, attention, size = 20.dp)
                    Text(
                        shown.displayTitle(titles),
                        Modifier.padding(start = 7.dp, end = 4.dp).widthIn(max = 140.dp),
                        style = MaterialTheme.typography.labelMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                DropdownMenu(menuFor == layer.id, onDismissRequest = { menuFor = null }) {
                    DropdownMenuItem(text = { Text("Restore") }, onClick = {
                        menuFor = null
                        controller.minimizeLayer(layer.id, false)
                    })
                    DropdownMenuItem(text = { Text("Close", color = scheme.error) }, onClick = {
                        menuFor = null
                        // One pane closes with Undo, as every other pane does. Rex can't bring back
                        // a whole floating layer of several at once, so that still asks first.
                        val only = layer.blocks.singleOrNull()
                        if (only != null) connection.closeBlock(sessionId, only.id, onMessage) else closing = layer.id
                    })
                }
            }
        }
    }
    closing?.let { layer ->
        AlertDialog(
            onDismissRequest = { closing = null },
            title = { Text("Close this floating pane?") },
            text = { Text("This stops the program running in it.") },
            confirmButton = {
                TextButton(onClick = {
                    closing = null
                    connection.closeLayer(sessionId, layer, onMessage)
                }) { Text("Close", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { closing = null }) { Text("Cancel") } },
        )
    }
}

/** Panes still running outside every window, with live previews and ways to bring them back. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DetachedSheet(controller: WorkspaceController, window: WindowView?, onClose: () -> Unit, onMessage: (String) -> Unit) {
    val connection = controller.connection
    val sessionId = controller.sessionId
    val detached by connection.detached.collectAsStateWithLifecycle()
    val statuses by connection.statuses.collectAsStateWithLifecycle()
    val attention by connection.attention.collectAsStateWithLifecycle()
    val titles by connection.titles.collectAsStateWithLifecycle()
    val programs by connection.programs.collectAsStateWithLifecycle()
    val blocks = detached[sessionId].orEmpty()
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    var closing by remember { mutableStateOf<BlockInfo?>(null) }
    val anchor = controller.focusedBlockId ?: window?.shownBlocks?.firstOrNull()?.id
    val portrait = LocalConfiguration.current.orientation != Configuration.ORIENTATION_LANDSCAPE
    LaunchedEffect(Unit) { connection.refreshDetached(sessionId) }
    ModalBottomSheet(onDismissRequest = onClose) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 16.dp)) {
            Text("Detached panes", style = MaterialTheme.typography.titleMedium)
            Text(
                "These keep running, but aren't in any window.",
                Modifier.padding(top = 2.dp, bottom = 12.dp),
                style = MaterialTheme.typography.bodySmall,
                color = muted,
            )
            if (blocks.isEmpty()) {
                Text(
                    "Nothing is detached in this session.",
                    Modifier.padding(vertical = 24.dp).align(Alignment.CenterHorizontally),
                    style = MaterialTheme.typography.bodyMedium,
                    color = muted,
                )
            }
            LazyColumn(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                items(blocks, key = { it.id }) { block ->
                    val shown = block.asWindow()
                    Column(Modifier.animateItem()) {
                        TerminalPreview(
                            controller, block,
                            Modifier.fillMaxWidth().aspectRatio(2f).clip(RoundedCornerShape(14.dp)),
                        )
                        Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                            WindowTile(shown, statuses, programs, attention, size = 22.dp)
                            Text(
                                statuses[block.id]?.message ?: shown.displayTitle(titles),
                                Modifier.padding(start = 8.dp).weight(1f),
                                style = MaterialTheme.typography.labelLarge,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                            TextButton(onClick = { closing = block }) {
                                Text("Close", color = MaterialTheme.colorScheme.error)
                            }
                            TextButton(enabled = anchor != null, onClick = {
                                if (anchor != null) connection.moveBlock(sessionId, block.id, anchor, horizontal = !portrait, before = false, onError = onMessage)
                                onClose()
                            }) { Text("Split here") }
                            TextButton(onClick = {
                                connection.placeInNewWindow(sessionId, block.id, onMessage)
                                onClose()
                            }) { Text("New window") }
                        }
                    }
                }
            }
        }
    }
    closing?.let { block ->
        AlertDialog(
            onDismissRequest = { closing = null },
            title = { Text("Close this pane?") },
            text = { Text("This stops the program running in it.") },
            confirmButton = {
                TextButton(onClick = {
                    closing = null
                    connection.closeBlock(sessionId, block.id, onMessage)
                }) { Text("Close", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { closing = null }) { Text("Cancel") } },
        )
    }
}

/** Pin both files and text to the pane that opened the editor, even if remote focus changes. */
@Composable
private fun PaneComposer(controller: WorkspaceController, pane: BlockInfo, title: String, sendsEnter: Boolean, onClose: () -> Unit) {
    val connection = controller.connection
    val server = connection.config.id
    val drafts = controller.app.drafts
    val field = drafts.field(server, pane.id)
    val text = field.text.toString()
    val sending = drafts.sending(server, pane.id)
    val focus = remember { FocusRequester() }
    val settings by controller.app.settings.collectAsStateWithLifecycle()
    var recentOpen by remember { mutableStateOf(false) }
    var savedOpen by remember { mutableStateOf(false) }
    val scheme = MaterialTheme.colorScheme
    // Photos and files added here go with the message, to the pane it was opened for.
    val tray = if (pane.isShell) controller.insert?.tray(pane.id) else null
    // Speaking a message: Android's own voice typing listens and hands back the words.
    val voice = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val heard = result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()
        if (!heard.isNullOrBlank()) field.setTextAndPlaceCursorAtEnd(Composer.appended(field.text.toString(), heard))
    }
    LaunchedEffect(Unit) { focus.requestFocus() }
    MessageBubble(controller, pane.id, title, sendsEnter, onClose) {
            tray?.let { AttachmentRow(it, controller.insert) }
            BasicTextField(
                state = field,
                lineLimits = TextFieldLineLimits.MultiLine(minHeightInLines = 2, maxHeightInLines = 7),
                modifier = Modifier.fillMaxWidth().weight(1f, fill = false).focusRequester(focus)
                    .background(scheme.surface, RoundedCornerShape(18.dp)).padding(14.dp),
                textStyle = MaterialTheme.typography.bodyLarge.copy(color = scheme.onSurface),
                cursorBrush = SolidColor(scheme.primary),
                decorator = { inner ->
                    Box {
                        if (text.isEmpty()) Text("Message this pane…", color = scheme.onSurfaceVariant)
                        inner()
                    }
                },
            )
            Row(Modifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                if (tray != null) AttachButton(controller.insert, InsertTarget(pane.id, toMessage = true), enabled = !sending)
                RoundButton(Icons.Rounded.Mic, "Speak a message", size = 40.dp, filled = false, tint = scheme.onSurfaceVariant) {
                    val listen = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                        .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                    runCatching { voice.launch(listen) }.onFailure { controller.showMessage("This phone has no voice typing to use") }
                }
                Box {
                    RoundButton(Icons.Rounded.History, "Messages you sent", size = 40.dp, filled = false, tint = scheme.onSurfaceVariant) {
                        recentOpen = true
                    }
                    DropdownMenu(recentOpen, onDismissRequest = { recentOpen = false }) {
                        if (settings.composerHistory.isEmpty()) {
                            DropdownMenuItem(text = { Text("Messages you send show here") }, enabled = false, onClick = {})
                        }
                        settings.composerHistory.forEach { message ->
                            DropdownMenuItem(
                                text = { Text(Composer.preview(message), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                onClick = {
                                    recentOpen = false
                                    field.setTextAndPlaceCursorAtEnd(message)
                                },
                            )
                        }
                        if (settings.composerHistory.isNotEmpty()) {
                            DropdownMenuItem(
                                text = { Text("Forget these", color = scheme.error) },
                                onClick = {
                                    recentOpen = false
                                    controller.app.updateSettings { it.copy(composerHistory = emptyList()) }
                                },
                            )
                        }
                    }
                }
                Box {
                    RoundButton(Icons.Rounded.BookmarkBorder, "Saved messages", size = 40.dp, filled = false, tint = scheme.onSurfaceVariant) {
                        savedOpen = true
                    }
                    DropdownMenu(savedOpen, onDismissRequest = { savedOpen = false }) {
                        val saved = text.isNotBlank() && text in settings.snippets
                        DropdownMenuItem(
                            text = { Text(if (saved) "Saved" else "Save this message") },
                            enabled = text.isNotBlank() && !saved,
                            leadingIcon = { Icon(Icons.Rounded.Add, null) },
                            onClick = {
                                val kept = text
                                savedOpen = false
                                controller.app.updateSettings { it.copy(snippets = Composer.remembered(it.snippets, kept, Composer.MAX_SAVED)) }
                            },
                        )
                        settings.snippets.forEach { snippet ->
                            DropdownMenuItem(
                                text = { Text(Composer.preview(snippet), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                trailingIcon = {
                                    RoundButton(Icons.Rounded.Close, "Remove", size = 32.dp, filled = false, tint = scheme.onSurfaceVariant) {
                                        controller.app.updateSettings { it.copy(snippets = it.snippets - snippet) }
                                    }
                                },
                                onClick = {
                                    savedOpen = false
                                    field.setTextAndPlaceCursorAtEnd(Composer.appended(text, snippet))
                                },
                            )
                        }
                    }
                }
                Spacer(Modifier.weight(1f))
                val attached = tray?.items?.isNotEmpty() == true
                FilledIconButton(
                    enabled = (text.isNotEmpty() || attached) && !sending && tray?.delivering != true,
                    onClick = {
                        controller.app.scope.launch(Dispatchers.Main.immediate) {
                            val sent = field.text.toString()
                            val delivered = drafts.sendDraft(server, pane.id, chat = false, attached = attached) { message ->
                                sendComposedMessage(controller, pane.id, tray, message, sendsEnter)
                            }
                            if (delivered) {
                                controller.app.updateSettings { it.copy(composerHistory = Composer.remembered(it.composerHistory, sent, Composer.MAX_RECENT)) }
                                if (field.text.isEmpty()) onClose()
                            }
                        }
                    },
                ) {
                    if (sending) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                    else Icon(Icons.Rounded.ArrowUpward, if (sendsEnter) "Send message" else "Paste into pane")
                }
            }
    }
}

/** How the composer keeps and shows the messages it remembers. */
internal object Composer {
    const val MAX_RECENT = 30
    const val MAX_SAVED = 50

    /** [list] with [message] first, once, and no more than [limit] long. Blank messages aren't kept. */
    fun remembered(list: List<String>, message: String, limit: Int): List<String> {
        if (message.isBlank()) return list
        return (listOf(message) + list.filter { it != message }).take(limit)
    }

    /** One line that stands for a message in a menu. */
    fun preview(message: String): String {
        val line = message.trim().lineSequence().firstOrNull().orEmpty()
        val more = message.trim().contains('\n')
        return if (line.length > 60) line.take(59) + "…" else if (more) "$line …" else line
    }

    /** [text] with [more] added after it, on the same line and a space apart. */
    fun appended(text: String, more: String): String = when {
        text.isEmpty() -> more
        text.last().isWhitespace() -> text + more
        else -> "$text $more"
    }
}

/** Every window in a session as a live thumbnail on the bare canvas. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun WindowOverview(
    controller: WorkspaceController,
    view: SessionView,
    progress: () -> Float,
    header: () -> Float,
    onClose: () -> Unit,
    onMessage: (String) -> Unit,
    onActiveCard: (Rect) -> Unit,
    modifier: Modifier = Modifier,
) {
    val connection = controller.connection
    val titles by connection.titles.collectAsStateWithLifecycle()
    val statuses by connection.statuses.collectAsStateWithLifecycle()
    val programs by connection.programs.collectAsStateWithLifecycle()
    val attention by connection.attention.collectAsStateWithLifecycle()
    val scheme = MaterialTheme.colorScheme
    androidx.activity.compose.BackHandler(onBack = onClose)
    Box(
        modifier
            .fillMaxSize()
            .background(scheme.background)
            // Keep touches away from the terminal underneath.
            .pointerInput(Unit) { detectTapGestures { } },
    ) {
        Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(horizontal = 16.dp, vertical = 8.dp)) {
            Row(Modifier.graphicsLayer { alpha = header() }, verticalAlignment = Alignment.CenterVertically) {
                Text(view.label, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                NewWindowButton(controller, onMessage)
                Spacer(Modifier.width(8.dp))
                RoundButton(Icons.Rounded.Close, "Close", onClick = onClose)
            }
            // Opens where the current window's card is, so the window has a card in sight to shrink into.
            val grid = rememberLazyGridState(initialFirstVisibleItemIndex = view.windows.indexOfFirst { it.id == view.activeWindow?.id }.coerceAtLeast(0))
            LazyVerticalGrid(
                state = grid,
                columns = GridCells.Adaptive(220.dp),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
                verticalArrangement = Arrangement.spacedBy(20.dp),
                modifier = Modifier.padding(top = 16.dp),
            ) {
                items(view.windows, key = { it.id }) { window ->
                    val active = window.id == view.activeWindow?.id
                    Column(
                        Modifier
                            .animateItem()
                            .clip(RoundedCornerShape(14.dp))
                            .clickable {
                                controller.showWindow(window.id)
                                onClose()
                            },
                    ) {
                        WindowThumbnail(
                            controller, window,
                            Modifier
                                .fillMaxWidth()
                                .aspectRatio(1.35f)
                                .graphicsLayer {
                                    // The real window flies into the active card; others fade in around it.
                                    alpha = if (active) ((progress() - 0.85f) / 0.15f).coerceIn(0f, 1f) else progress()
                                    if (!active) {
                                        val scale = 0.94f + 0.06f * progress()
                                        scaleX = scale
                                        scaleY = scale
                                    }
                                }
                                // A ring marks the window that was showing.
                                .border(2.dp, if (active) scheme.primary else Color.Transparent, RoundedCornerShape(14.dp))
                                .padding(4.dp)
                                .then(if (active) Modifier.onGloballyPositioned { onActiveCard(it.boundsInRoot()) } else Modifier),
                        )
                        Row(Modifier.padding(top = 8.dp).graphicsLayer { alpha = progress() }, verticalAlignment = Alignment.CenterVertically) {
                            WindowTile(window, statuses, programs, attention, size = 22.dp, unread = controller.keyFor(window.id) in controller.app.unreadWindows)
                            Text(
                                window.displayTitle(titles),
                                Modifier.padding(start = 8.dp).weight(1f),
                                style = MaterialTheme.typography.labelLarge,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (active) Text("Current", style = MaterialTheme.typography.labelMedium, color = scheme.primary)
                        }
                    }
                }
            }
        }
    }
}
