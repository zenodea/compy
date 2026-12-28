package dev.compy.ui.chat

import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.material.icons.automirrored.rounded.Reply
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.rememberUpdatedState
import dev.compy.rex.ProgramStatus
import dev.compy.rex.replyIdentity
import kotlinx.coroutines.delay
import dev.compy.rex.agent.chatMatches
import dev.compy.rex.RexKey
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.KeyboardDoubleArrowDown
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.animation.scaleOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.fadeIn
import androidx.activity.compose.BackHandler
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Brush
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.text.selection.rememberSelectionState
import androidx.compose.foundation.text.contextmenu.builder.item
import androidx.compose.foundation.text.contextmenu.modifier.appendTextContextMenuComponents
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.Build
import androidx.compose.material.icons.rounded.ChatBubbleOutline
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Psychology
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.IconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import dev.compy.rex.agent.ChatEntry
import dev.compy.rex.agent.ChatImage
import dev.compy.rex.HostInstall
import dev.compy.rex.agent.ResultEntry
import dev.compy.rex.agent.TranscriptFeed
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import androidx.compose.foundation.content.MediaType
import androidx.compose.foundation.content.consume
import androidx.compose.foundation.content.contentReceiver
import androidx.compose.foundation.content.hasMediaType
import androidx.compose.foundation.text.input.TextFieldLineLimits
import dev.compy.ui.common.MOTION_SHORT
import dev.compy.ui.common.Motion
import dev.compy.ui.common.ProgramNames
import dev.compy.ui.common.RoundButton
import dev.compy.ui.common.image
import dev.compy.ui.common.motion
import dev.compy.ui.insert.AttachButton
import dev.compy.ui.insert.AttachmentRow
import dev.compy.ui.insert.InsertTarget
import dev.compy.ui.insert.sendComposedMessage
import dev.compy.ui.workspace.WorkspaceController

/** Agents whose conversations Compy can read, by icon name (see [ProgramNames]). */
internal val CHAT_AGENTS = dev.compy.rex.agent.CHAT_AGENT_NAMES

/**
 * An agent's conversation as a chat, read from its transcript on the host, with a box to send it
 * a message. It covers the pane's terminal, which keeps running and keeps its size underneath.
 */
@Composable
fun AgentChat(
    controller: WorkspaceController,
    blockId: String,
    onShowTerminal: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val feed = remember(controller, blockId) { controller.feed(blockId) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    // Only while the app is visible: alerts keep the connection open in the background, and the
    // feed would go on asking the host for new lines every second and a half.
    var checked by remember(feed, lifecycle) { mutableStateOf(false) }
    LaunchedEffect(feed, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            try { feed.run { checked = true } } finally { checked = false }
        }
    }
    val state = key(feed) { feed.state.collectAsState().value }
    val visible = if (checked) state else TranscriptFeed.State()
    key(feed, visible.conversation) {
        androidx.compose.runtime.CompositionLocalProvider(LocalConversation provides visible.conversation) {
            AgentConversation(controller, blockId, feed, visible, onShowTerminal, modifier)
        }
    }
}

@Composable
private fun AgentConversation(
    controller: WorkspaceController, blockId: String, feed: TranscriptFeed, state: TranscriptFeed.State,
    onShowTerminal: () -> Unit, modifier: Modifier,
) {
    val statuses by controller.connection.statuses.collectAsStateWithLifecycle()
    val status = statuses[blockId]
    val scheme = MaterialTheme.colorScheme

    val composerFocus = remember(feed) { FocusRequester() }
    var viewing by remember(blockId) { mutableStateOf<ChatImage?>(null) }
    var gallery by rememberSaveable(blockId) { mutableStateOf(false) }
    var searching by rememberSaveable(blockId) { mutableStateOf(false) }
    val live = state.conversation != null
    Box(
        modifier
            .background(scheme.surface)
            // Touches stay here rather than reaching the terminal underneath.
            .pointerInput(Unit) { awaitPointerEventScope { while (true) awaitPointerEvent() } },
    ) {
    Column(Modifier.fillMaxSize()) {
        when (val s = state.status) {
            TranscriptFeed.Status.Loading -> Centered(Modifier.weight(1f)) { CircularProgressIndicator(Modifier.size(28.dp)) }
            TranscriptFeed.Status.NotInstalled -> SetupNeeded(controller, blockId, update = false, Modifier.weight(1f))
            TranscriptFeed.Status.Outdated -> SetupNeeded(controller, blockId, update = true, Modifier.weight(1f))
            TranscriptFeed.Status.NoAgent -> Centered(Modifier.weight(1f)) {
                Explain("No agent Compy can read is running in this pane.", onShowTerminal)
            }
            TranscriptFeed.Status.Unverified -> Centered(Modifier.weight(1f)) {
                Explain("Can't match a conversation to this pane yet. Compy will keep checking.", onShowTerminal)
            }
            is TranscriptFeed.Status.Unsupported -> Centered(Modifier.weight(1f)) {
                Explain("Compy can't read ${s.agent} conversations yet.", onShowTerminal)
            }
            TranscriptFeed.Status.Live, is TranscriptFeed.Status.Failed -> {
                val conversation = state.conversation
                if (conversation == null) {
                    Centered(Modifier.weight(1f)) {
                        Explain((s as? TranscriptFeed.Status.Failed)?.message ?: "Waiting for this conversation", onShowTerminal)
                    }
                    return@Column
                }
                if (s is TranscriptFeed.Status.Failed) Banner(s.message)
                ChatBody(
                    entries = state.entries,
                    feed = feed,
                    hasOlder = state.hasOlder,
                    loadingOlder = state.loadingOlder,
                    trimmed = state.trimmed,
                    working = status?.isWorking == true || status?.isBlocked == true,
                    onOpenImage = { viewing = it },
                    searching = searching,
                    onCloseSearch = { searching = false },
                    onSearch = { searching = true },
                    onGallery = { gallery = true },
                    reading = controller.chatReading(blockId, conversation),
                    onQuote = if (status?.isBlocked == true) null else { quote ->
                        controller.app.drafts.setReply(controller.connection.config.id, blockId, quote, conversation)
                        composerFocus.requestFocus()
                    },
                    modifier = Modifier.weight(1f),
                ) {
                    if (state.canUpdateHost && !controller.chatUpdateDismissed) UpdateLine(controller, blockId)
                    when {
                        status?.isBlocked == true -> AskingBar(controller, blockId, status, onShowTerminal)
                        // Escape interrupts the running agent.
                        status?.isWorking == true -> WorkingLine(status.message) { controller.sendKey(RexKey("escape"), blockId) }
                    }
                    if (status?.isBlocked != true) Composer(controller, blockId, feed, conversation, composerFocus, state.entries)
                }
            }
        }
    }
        if (live && gallery) ChatImageGallery(feed, onOpen = { viewing = it }, onClose = { gallery = false }, modifier = Modifier.fillMaxSize())
    }
    viewing?.let { image -> ChatImageViewer(feed, image) { viewing = null } }
}

/** A round button in a corner of the chat, like the one that swaps to the terminal. */
@Composable
internal fun CornerButton(icon: ImageVector, description: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val scheme = MaterialTheme.colorScheme
    Surface(onClick = onClick, shape = CircleShape, color = scheme.secondaryContainer.copy(alpha = 0.92f), modifier = modifier.size(36.dp)) {
        Box(contentAlignment = Alignment.Center) {
            Icon(icon, description, Modifier.size(18.dp), tint = scheme.onSecondaryContainer)
        }
    }
}

/**
 * A conversation, live or saved: the messages, a button back to the newest one while reading
 * further up, and a search bar that takes the place of [footer] while it is open. [feed] is the
 * live conversation's, for reading further back and for its pictures; a saved one has none.
 */
@Composable
internal fun ChatBody(
    entries: List<ChatEntry>,
    feed: TranscriptFeed?,
    hasOlder: Boolean,
    loadingOlder: Boolean,
    trimmed: Boolean,
    onOpenImage: (ChatImage) -> Unit,
    searching: Boolean,
    onCloseSearch: () -> Unit,
    modifier: Modifier = Modifier,
    topPadding: Dp = 52.dp,
    working: Boolean = false,
    onSearch: (() -> Unit)? = null,
    onGallery: (() -> Unit)? = null,
    reading: ChatReading? = null,
    onQuote: ((String) -> Unit)? = null,
    footer: @Composable ColumnScope.() -> Unit,
) {
    var showAll by rememberSaveable(reading) { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    val rows = remember(entries, showAll) {
        if (showAll) entries.map { listOf(it) } else groupActivity(entries)
    }
    // A tool visible during search or Show all can be inside a folded group on return.
    val start = remember(reading) {
        reading?.anchor?.let { key -> rows.indexOfFirst { row -> row.any { it.key == key } } } ?: -1
    }
    // The trailing spacer is a stable end target even when the last message is taller than the screen.
    val list = rememberLazyListState(if (start < 0) rows.size else start, if (start >= 0) reading?.offset ?: 0 else 0)
    val scope = rememberCoroutineScope()
    // Search and unread counts still walk backwards from the newest message.
    val shown = entries.asReversed()
    var query by rememberSaveable { mutableStateOf("") }
    val finding = searching && query.isNotBlank()
    // Older pages can add several thousand long entries. Don't scan them on the UI thread.
    var results by remember(query, searching) { mutableStateOf<List<Int>?>(null) }
    LaunchedEffect(entries, query, searching) {
        if (finding) results = withContext(Dispatchers.Default) { chatMatches(shown, query) }
    }
    val matches = results.orEmpty()
    var at by remember(query) { mutableIntStateOf(0) }
    val current = matches.getOrNull(at.coerceIn(0, maxOf(0, matches.size - 1)))
    // Keep search indices one-to-one with the transcript, even inside folded tool runs.
    val visibleRows = remember(rows, finding) { if (finding) entries.map { listOf(it) } else rows }
    LaunchedEffect(current, query, entries.size) {
        if (current != null && current in entries.indices) list.animateScrollToItem(entries.lastIndex - current)
    }
    val away by remember(list) { derivedStateOf { list.canScrollForward } }
    var seen by rememberSaveable(reading) { mutableStateOf(reading?.seen ?: entries.lastOrNull()?.key) }
    val newest = entries.lastOrNull()?.key
    LaunchedEffect(away, newest, searching) { if (!away && !searching) seen = newest }
    val unread = remember(entries, seen) { unreadMessages(shown, seen) }
    val firstUnread = remember(entries, seen, unread) {
        if (unread == 0) null else shown.asSequence().takeWhile { it.key != seen }
            .lastOrNull { it is ChatEntry.Assistant || it is ChatEntry.User }?.key
    }
    val latestSeen by rememberUpdatedState(seen)
    DisposableEffect(reading, list) {
        onDispose {
            reading?.seen = latestSeen
            reading?.anchor = if (list.canScrollForward) list.layoutInfo.visibleItemsInfo.firstOrNull()?.key as? String else null
            reading?.offset = list.firstVisibleItemScrollOffset
        }
    }
    // Near the bottom several prompts can share the same final scroll position. Track the
    // actual message, not just the list offset, until the reader scrolls by hand.
    var prompt by remember(list, searching) { mutableStateOf<String?>(null) }
    LaunchedEffect(list, searching) {
        list.interactionSource.interactions.collect { if (it is DragInteraction.Start) prompt = null }
    }
    val prompts = remember(rows) { rows.indices.filter { rows[it].first() is ChatEntry.User } }
    val selectedPrompt = remember(rows, prompt) { prompts.firstOrNull { rows[it].first().key == prompt } }
    fun jumpPrompt(index: Int) {
        prompt = rows[index].first().key
        scope.launch { list.animateScrollToItem(index) }
    }
    Column(modifier) {
        Box(Modifier.weight(1f).fillMaxWidth()) {
            Conversation(visibleRows, feed, hasOlder && !finding, list,
                current?.let { shown.getOrNull(it)?.key } ?: prompt, topPadding, onOpenImage, Modifier.fillMaxSize(),
                onQuote = onQuote.takeUnless { searching }, query = query, follow = !away && !searching,
                firstUnread = firstUnread.takeUnless { searching }, partial = hasOlder || trimmed, working = working)
            if (loadingOlder) CircularProgressIndicator(Modifier.align(Alignment.TopCenter).padding(top = 10.dp).size(20.dp), strokeWidth = 2.dp)
            if (!searching && onSearch != null && onGallery != null) {
                Box(Modifier.align(Alignment.TopEnd).padding(top = 6.dp, end = 48.dp)) {
                    CornerButton(Icons.Rounded.MoreVert, "Conversation options", { menu = true })
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        @Composable fun option(label: String, icon: ImageVector, action: () -> Unit) {
                            DropdownMenuItem(text = { Text(label) }, leadingIcon = { Icon(icon, null) },
                                onClick = { menu = false; action() })
                        }
                        option("Search conversation", Icons.Rounded.Search, onSearch)
                        option("Conversation images", Icons.Rounded.PhotoLibrary, onGallery)
                        option(if (showAll) "Group activity" else "Show all activity", Icons.Rounded.Build) { showAll = !showAll }
                    }
                }
            }
            if (!searching && prompts.isNotEmpty()) {
                PromptButtons(list, prompts, selectedPrompt, ::jumpPrompt, Modifier.align(Alignment.BottomEnd).padding(6.dp))
            }
            androidx.compose.animation.AnimatedVisibility(
                away && !searching,
                Modifier.align(Alignment.BottomCenter).padding(10.dp),
                enter = fadeIn(motion(MOTION_SHORT)) + scaleIn(motion(MOTION_SHORT), initialScale = 0.7f),
                exit = fadeOut(motion(MOTION_SHORT)) + scaleOut(motion(MOTION_SHORT), targetScale = 0.7f),
            ) {
                val jump = { prompt = null; scope.launch { list.animateScrollToItem(rows.size) }; Unit }
                if (unread > 0) {
                    Surface(onClick = jump, shape = CircleShape, color = MaterialTheme.colorScheme.primaryContainer) {
                        Row(Modifier.padding(horizontal = 12.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Rounded.KeyboardDoubleArrowDown, "Go to the newest message", Modifier.size(18.dp))
                            Text("$unread new", style = MaterialTheme.typography.labelLarge)
                        }
                    }
                } else RoundButton(Icons.Rounded.KeyboardDoubleArrowDown, "Go to the newest message", size = 40.dp, onClick = jump)
            }
        }
        if (trimmed && (feed == null || finding)) {
            Text(
                if (feed == null) "Only recent messages were saved." else "Search covers only recent messages.",
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (searching) {
            if (finding && hasOlder && feed != null) SearchOlder(feed)
            SearchBar(
                hint = "Search this conversation",
                query = query,
                onQuery = { query = it },
                place = if (matches.isEmpty()) null else at.coerceIn(0, matches.size - 1) + 1,
                total = matches.size,
                pending = results == null,
                partial = trimmed || hasOlder,
                onOlder = { if (matches.isNotEmpty()) at = (at + 1).coerceAtMost(matches.size - 1) },
                onNewer = { if (matches.isNotEmpty()) at = (at - 1).coerceAtLeast(0) },
                onClose = {
                    query = ""
                    onCloseSearch()
                },
            )
        } else {
            footer()
        }
    }
}

/** Read one bounded batch per search, not per keystroke. Leaving search cancels the read. */
@Composable
private fun SearchOlder(feed: TranscriptFeed) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var batch by remember(feed) { mutableIntStateOf(0) }
    var reading by remember(feed, batch) { mutableStateOf(true) }
    LaunchedEffect(feed, lifecycle, batch) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            if (!reading) return@repeatOnLifecycle
            if (batch == 0) delay(300)
            feed.readAll(maxReads = OLDER_READS)
            reading = false
        }
    }
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(
            if (reading) "Searching older messages…" else "Recent messages only",
            Modifier.weight(1f),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (!reading) TextButton(onClick = { batch++ }) { Text("Search older") }
    }
}

/** A search bar with its count of matches. The arrows go to older and newer ones. */
@Composable
internal fun SearchBar(
    hint: String,
    query: String,
    onQuery: (String) -> Unit,
    place: Int?,
    total: Int,
    onOlder: () -> Unit,
    onNewer: () -> Unit,
    onClose: () -> Unit,
    pending: Boolean = false,
    partial: Boolean = false,
) {
    val scheme = MaterialTheme.colorScheme
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    BackHandler(onBack = onClose)
    Row(
        Modifier
            .fillMaxWidth()
            .padding(8.dp)
            .height(48.dp)
            .clip(CircleShape)
            .background(scheme.surfaceContainerHigh)
            .padding(start = 14.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Rounded.Search, null, Modifier.size(18.dp), tint = scheme.primary)
        Box(Modifier.padding(start = 10.dp).weight(1f), contentAlignment = Alignment.CenterStart) {
            if (query.isEmpty()) Text(hint, style = MaterialTheme.typography.bodyMedium, color = scheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            BasicTextField(
                query, onQuery,
                singleLine = true,
                textStyle = MaterialTheme.typography.bodyMedium.copy(color = scheme.onSurface),
                cursorBrush = SolidColor(scheme.primary),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { onOlder() }),
                modifier = Modifier.fillMaxWidth().focusRequester(focus).semantics { contentDescription = hint },
            )
        }
        if (query.isNotBlank()) {
            Text(
                when {
                    pending -> "…"
                    place != null -> "$place/$total"
                    partial -> "0"
                    else -> "None"
                },
                Modifier.padding(horizontal = 8.dp),
                style = MaterialTheme.typography.labelMedium,
                color = scheme.onSurfaceVariant,
            )
        }
        RoundButton(Icons.Rounded.KeyboardArrowUp, "Older match", size = 36.dp, filled = false, onClick = onOlder)
        RoundButton(Icons.Rounded.KeyboardArrowDown, "Newer match", size = 36.dp, filled = false, onClick = onNewer)
        RoundButton(Icons.Rounded.Close, "Close search", size = 36.dp, filled = false, tint = scheme.onSurfaceVariant, onClick = onClose)
    }
}

@Composable
private fun PromptButtons(
    list: LazyListState, prompts: List<Int>, selected: Int?, onJump: (Int) -> Unit, modifier: Modifier,
) {
    val targets by remember(list, prompts, selected) {
        derivedStateOf {
            val from = selected ?: if (list.canScrollForward) list.firstVisibleItemIndex else Int.MAX_VALUE
            promptNeighbors(prompts, from)
        }
    }
    val scheme = MaterialTheme.colorScheme
    @Composable fun arrow(icon: ImageVector, label: String, target: Int?) {
        if (target == null) {
            Box(Modifier.size(36.dp).background(scheme.secondaryContainer.copy(alpha = 0.7f), CircleShape),
                contentAlignment = Alignment.Center) {
                Icon(icon, null, Modifier.size(18.dp), tint = scheme.onSecondaryContainer.copy(alpha = 0.38f))
            }
        } else {
            CornerButton(icon, label, { onJump(target) })
        }
    }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        arrow(Icons.Rounded.ArrowUpward, "Previous prompt", targets.first)
        arrow(Icons.Rounded.ArrowDownward, "Next prompt", targets.second)
    }
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun Conversation(
    rows: List<List<ChatEntry>>,
    feed: TranscriptFeed?,
    hasOlder: Boolean,
    list: LazyListState,
    current: String?,
    topPadding: Dp,
    onOpenImage: (ChatImage) -> Unit,
    modifier: Modifier,
    onQuote: ((String) -> Unit)?,
    query: String,
    follow: Boolean,
    firstUnread: String?,
    partial: Boolean,
    working: Boolean,
) {
    // Read further back as the first few messages come into view.
    LaunchedEffect(list, hasOlder, feed) {
        if (!hasOlder || feed == null) return@LaunchedEffect
        snapshotFlow { list.firstVisibleItemIndex }
            .distinctUntilChanged()
            .collect { first ->
                if (first >= 4) return@collect
                // A read can add nothing to show, such as a chunk holding only tool results, and
                // the list then never moves to ask again. So keep reading, a few times at most.
                repeat(OLDER_READS) {
                    val before = feed.state.value.entries.size
                    feed.loadOlder()
                    val now = feed.state.value
                    if (now.entries.size != before || !now.hasOlder || now.status != TranscriptFeed.Status.Live) return@collect
                }
            }
    }
    // Follow new messages while reading the newest ones, but not while reading back.
    val newest = rows.lastOrNull()?.last()
    var previous by remember(list) { mutableStateOf(newest) }
    LaunchedEffect(newest) {
        val changed = previous != newest
        previous = newest
        if (changed && newest != null && follow) list.animateScrollToItem(rows.size)
    }
    // Follow a shrinking viewport (keyboard, reply preview), never a row growing under a tap.
    LaunchedEffect(list) {
        var height = 0
        var atEnd = false
        snapshotFlow { list.layoutInfo.viewportSize.height to !list.canScrollForward }.collect { (next, end) ->
            val pinned = next < height && atEnd && !list.isScrollInProgress
            height = next
            atEnd = end || pinned
            if (pinned) list.scrollToItem((list.layoutInfo.totalItemsCount - 1).coerceAtLeast(0))
        }
    }
    if (rows.isEmpty()) {
        Centered(modifier) {
            Text("Nothing said yet.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        return
    }
    val scheme = MaterialTheme.colorScheme
    val parts = remember(rows, partial, working) { turnParts(rows, partial, working) }
    val selection = rememberSelectionState()
    SelectionContainer(selection, modifier.appendTextContextMenuComponents {
        if (onQuote != null) item(key = "quote", label = "Quote and reply") {
            val text = selection.selectedTexts.joinToString("\n") { it.text }
            close()
            selection.clear()
            if (text.isNotBlank()) onQuote(text)
        }
    }) {
        LazyColumn(
            state = list,
            // Top anchoring keeps the tapped header still as its contents grow below it.
            // Room at the top for the buttons in the pane's corner.
            contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = topPadding, bottom = 10.dp),
            modifier = Modifier.fillMaxSize().drawWithCache {
                val edge = minOf(18.dp.toPx(), size.height / 2)
                val clear = scheme.surface.copy(alpha = 0f)
                val top = Brush.verticalGradient(listOf(scheme.surface, clear), endY = edge)
                val bottom = Brush.verticalGradient(listOf(clear, scheme.surface), startY = size.height - edge)
                onDrawWithContent {
                    drawContent()
                    if (list.canScrollBackward) drawRect(top)
                    if (list.canScrollForward) drawRect(bottom)
                }
            },
        ) {
            itemsIndexed(rows, key = { _, group -> group.first().key }) { index, group ->
                val entry = group.first()
                val part = parts[index]
                val unread = entry.key == firstUnread
                val anchors = remember(unread) { TurnAnchors() }
                val found = entry.key == current
                Column(
                    // The disclosure itself animates height. A placement spring would chase it each frame.
                    Modifier.animateItem(
                        fadeInSpec = Motion.enter(Motion.SHORT),
                        placementSpec = null,
                        // Regrouping replaces rows in place. Don't draw retired rails over the new ones.
                        fadeOutSpec = null,
                    ).turnLine(part, anchors, if (index == 0 && partial) topPadding else 0.dp).then(
                        if (found) Modifier.background(scheme.primary.copy(alpha = 0.12f), RoundedCornerShape(12.dp))
                        else Modifier,
                    ),
                ) {
                    if (unread) DisableSelection {
                        Text("New messages", Modifier.fillMaxWidth().onSizeChanged { anchors.labelHeight.intValue = it.height }.padding(vertical = 6.dp),
                            style = MaterialTheme.typography.labelMedium, color = scheme.primary, textAlign = TextAlign.Center)
                    }
                    when {
                        entry is ChatEntry.Notice && (part == TurnPart.Stop || part == TurnPart.Gap) -> Text(
                            entry.text, Modifier.fillMaxWidth().padding(start = TurnInset, top = 4.dp, bottom = 4.dp),
                            style = MaterialTheme.typography.labelSmall, color = scheme.onSurfaceVariant,
                        )
                        part == TurnPart.Compaction && !found -> Spacer(
                            Modifier.fillMaxWidth().height(18.dp).semantics { contentDescription = ChatEntry.Notice.COMPACTED },
                        )
                        group.size > 1 -> ActivityGroup(group) { Entry(feed, it, onOpenImage) }
                        else -> Entry(feed, entry, onOpenImage, onQuote, if (found) query else "", part, anchors)
                    }
                }
            }
            item { Spacer(Modifier.height(1.dp)) }
        }
    }
}

/** Pictures aren't kept with a saved conversation, which says so where they were. */
@Composable
private fun PicturesNote(count: Int, modifier: Modifier = Modifier) {
    Text(
        if (count == 1) "1 picture, not saved" else "$count pictures, not saved",
        modifier,
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

/** A small button that copies [text], for a message, a block of code or a tool's output. */
@Composable
internal fun CopyButton(text: String, modifier: Modifier = Modifier) {
    val clipboard = LocalClipboardManager.current
    val scheme = MaterialTheme.colorScheme
    var copied by remember { mutableStateOf(false) }
    LaunchedEffect(copied) {
        if (copied) {
            delay(1200)
            copied = false
        }
    }
    Box(
        modifier
            .size(28.dp)
            .clip(CircleShape)
            .clickable {
                clipboard.setText(AnnotatedString(text))
                copied = true
            },
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            if (copied) Icons.Rounded.Check else Icons.Rounded.ContentCopy,
            if (copied) "Copied" else "Copy",
            Modifier.size(14.dp),
            tint = if (copied) scheme.primary else scheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun Entry(feed: TranscriptFeed?, entry: ChatEntry, onOpenImage: (ChatImage) -> Unit,
                  onQuote: ((String) -> Unit)? = null, highlight: String = "",
                  part: TurnPart = TurnPart.None, anchors: TurnAnchors? = null) {
    val scheme = MaterialTheme.colorScheme
    when (entry) {
        is ChatEntry.User -> Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
            Surface(
                shape = RoundedCornerShape(16.dp, 16.dp, 4.dp, 16.dp),
                color = scheme.primaryContainer,
                modifier = Modifier.widthIn(max = 520.dp).padding(start = 40.dp)
                    .onSizeChanged { anchors?.bubbleWidth?.intValue = it.width },
            ) {
                Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (entry.text.isNotEmpty()) {
                        SentReplyText(entry.text, highlight)
                    }
                    if (entry.images.isNotEmpty()) {
                        if (feed != null) ChatImageRow(feed, entry.images, onOpenImage) else PicturesNote(entry.images.size)
                    }
                }
            }
        }
        is ChatEntry.Assistant -> Column(Modifier.padding(start = if (part == TurnPart.None) 0.dp else TurnInset)) {
            MarkdownText(entry.text, scheme.onSurface, Modifier.fillMaxWidth().padding(end = 8.dp), highlight)
            // Not part of what a finger selects, or it would be picked up with the message's text.
            DisableSelection {
                Row(Modifier.padding(top = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                    CopyButton(entry.text)
                    if (onQuote != null) RoundButton(Icons.AutoMirrored.Rounded.Reply, "Quote and reply", size = 36.dp, filled = false) {
                        onQuote(entry.text)
                    }
                }
            }
        }
        is ChatEntry.Thinking -> Expandable(Icons.Rounded.Psychology, "Thinking", null, entry.text, mono = false)
        is ChatEntry.Tool -> Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            ToolRow(entry)
            // What the agent looked at, shown without opening the row.
            entry.result?.images?.takeIf { it.isNotEmpty() }?.let {
                if (feed != null) ChatImageRow(feed, it, onOpenImage, Modifier.padding(start = TurnInset + 28.dp)) else PicturesNote(it.size, Modifier.padding(start = TurnInset + 28.dp))
            }
        }
        is ChatEntry.Notice -> Text(
            entry.text,
            Modifier.fillMaxWidth().padding(vertical = 4.dp),
            style = MaterialTheme.typography.labelSmall,
            color = scheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        is ResultEntry -> Unit
    }
}

@Composable
private fun ToolRow(tool: ChatEntry.Tool) {
    val detail = buildString {
        (tool.input ?: tool.summary.takeIf { it != toolLabel(tool) })?.let { append(it) }
        tool.result?.output?.takeIf { it.isNotBlank() }?.let {
            if (isNotEmpty()) append("\n\n")
            append(it)
        }
    }.ifEmpty { null }
    val mark = when (tool.result?.ok) {
        true -> Icons.Rounded.Check
        false -> Icons.Rounded.Close
        null -> null
    }
    Expandable(Icons.Rounded.Build, tool.name, toolLabel(tool), detail, mono = true, mark = mark, failed = tool.result?.ok == false)
}

/** A one-line row that opens to show more, for tool calls and thinking. */
@Composable
private fun Expandable(
    icon: ImageVector,
    title: String,
    summary: String?,
    detail: String?,
    mono: Boolean,
    mark: ImageVector? = null,
    failed: Boolean = false,
) {
    val scheme = MaterialTheme.colorScheme
    var open by rememberSaveable { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().activityMarker().heightIn(min = 42.dp)
                .clip(RoundedCornerShape(10.dp)).background(scheme.surfaceContainer)
                .clickable(enabled = detail != null) { open = !open }.padding(horizontal = 6.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(icon, null, Modifier.size(16.dp), tint = scheme.onSurfaceVariant)
            Text(title, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold, color = scheme.onSurface)
            Text(
                summary.orEmpty(),
                Modifier.weight(1f),
                style = MaterialTheme.typography.labelMedium,
                fontFamily = if (mono) FontFamily.Monospace else null,
                fontStyle = if (mono) null else FontStyle.Italic,
                color = scheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (mark != null) Icon(mark, if (failed) "Failed" else "Completed", Modifier.size(14.dp), tint = if (failed) scheme.error else scheme.onSurfaceVariant)
            if (detail != null) ActivityChevron(open)
        }
        if (detail != null) ActivityDetails(open) {
            Row(Modifier.fillMaxWidth().padding(start = TurnInset + 6.dp, end = 6.dp, bottom = 10.dp)) {
                Text(
                    detail,
                    Modifier.weight(1f).heightIn(max = 420.dp)
                        .verticalScroll(rememberScrollState())
                        .then(if (mono) Modifier.horizontalScroll(rememberScrollState()) else Modifier),
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = if (mono) FontFamily.Monospace else null,
                    color = scheme.onSurfaceVariant,
                    softWrap = !mono,
                )
                DisableSelection { CopyButton(detail) }
            }
        }
    }
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun Composer(controller: WorkspaceController, blockId: String, feed: TranscriptFeed,
                     conversation: TranscriptFeed.Conversation, focus: FocusRequester, entries: List<ChatEntry>) {
    val drafts = controller.app.drafts
    androidx.compose.runtime.DisposableEffect(controller, blockId) {
        onDispose { if (controller.chatInput == blockId) controller.chatInput = null }
    }
    val serverId = controller.connection.config.id
    val text = drafts.field(serverId, blockId, conversation)
    val sending = drafts.sending(serverId, blockId)
    val scheme = MaterialTheme.colorScheme
    val inserter = controller.insert
    // Photos and files wait here, already on their way, until the message goes. They stay when
    // the chat closes, since the person may still be writing.
    val target = InsertTarget(blockId, conversation)
    val tray = remember(inserter, target) { inserter?.tray(target) }
    val attached = tray?.items?.isNotEmpty() == true
    val canSend = (text.text.isNotBlank() || attached) && !sending
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(29.dp)
    val fieldColor = scheme.primary.copy(alpha = 0.06f).compositeOver(scheme.surfaceContainerLow)
    val inputStyle = MaterialTheme.typography.bodyLarge.copy(fontSize = 16.sp, lineHeight = 22.sp, color = scheme.onSurface)
    Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp)) {
        val reply = drafts.reply(serverId, blockId, conversation)
        reply?.let {
            ReplyPreview(it, Modifier.padding(start = 6.dp, end = 6.dp, bottom = 6.dp)) { drafts.setReply(serverId, blockId, null, conversation) }
        }
        val prefix = if (reply == null && text.text.startsWith('/')) text.text.toString() else ""
        val commands = remember(entries, prefix) { recentCommands(entries, prefix) }
        if (commands.isNotEmpty()) Row(Modifier.horizontalScroll(rememberScrollState())) {
            for (name in commands) TextButton(onClick = { text.setTextAndPlaceCursorAtEnd("$name ") }) { Text(name) }
        }
        tray?.let { AttachmentRow(it, inserter, Modifier.padding(start = 6.dp, end = 6.dp, bottom = 6.dp)) }
        Row(
            Modifier.fillMaxWidth()
                .background(fieldColor, shape)
                .border(1.dp, if (focused) scheme.primary else scheme.outlineVariant, shape)
                .padding(4.dp),
            verticalAlignment = Alignment.Bottom,
        ) {
            AttachButton(inserter, target, enabled = !sending)
            BasicTextField(
                state = text,
                modifier = Modifier
                    .focusRequester(focus)
                    .onFocusChanged {
                        focused = it.isFocused
                        if (it.isFocused) controller.chatInput = blockId
                        else if (controller.chatInput == blockId) controller.chatInput = null
                    }
                    .weight(1f)
                    // A picture pasted, or sent by the keyboard, is added like a picked photo.
                    .contentReceiver { content ->
                        if (inserter == null || !content.hasMediaType(MediaType.Image)) {
                            content
                        } else {
                            val uris = mutableListOf<android.net.Uri>()
                            val rest = content.consume { item -> item.uri?.let { uris += it } != null }
                            inserter.receive(target, uris, content)
                            rest
                        }
                    },
                textStyle = inputStyle,
                cursorBrush = SolidColor(scheme.primary),
                lineLimits = TextFieldLineLimits.MultiLine(maxHeightInLines = 6),
                decorator = { inner ->
                    Box(
                        Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = 9.dp, vertical = 11.dp),
                        contentAlignment = Alignment.CenterStart,
                    ) {
                        if (text.text.isEmpty()) Text(
                            if (attached) "Add a message" else "Message the agent",
                            style = inputStyle, color = scheme.onSurfaceVariant,
                            maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                        inner()
                    }
                },
            )
            IconButton(
                onClick = {
                    // Searching, locking or leaving the pane must not cancel a paste halfway through.
                    controller.app.scope.launch(Dispatchers.Main.immediate) {
                        val sent = drafts.sendChat(serverId, blockId, attached = !tray?.items.isNullOrEmpty(), conversation = conversation) { message ->
                            sendComposedMessage(controller, blockId, tray, message, enter = true) { feed.verify(conversation) }
                        }
                        if (sent) feed.nudge()
                    }
                },
                enabled = canSend,
                modifier = Modifier.size(48.dp),
            ) {
                Box(
                    Modifier.size(44.dp).background(if (canSend) scheme.primary else scheme.surfaceContainerHighest, CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    if (sending) {
                        CircularProgressIndicator(Modifier.size(20.dp).semantics { contentDescription = "Sending" }, strokeWidth = 2.dp)
                    } else {
                        // A host's accent may be too bright for its default white foreground.
                        val tint = when {
                            !canSend -> scheme.onSurfaceVariant.copy(alpha = 0.8f)
                            scheme.primary.luminance() > 0.18f -> Color.Black
                            else -> Color.White
                        }
                        Icon(Icons.AutoMirrored.Rounded.Send, "Send", Modifier.padding(start = 3.dp).size(22.dp), tint = tint)
                    }
                }
            }
        }
    }
}

/** The agent is waiting on a choice it shows in the terminal, such as a permission prompt. */
@Composable
private fun AskingBar(controller: WorkspaceController, blockId: String, status: ProgramStatus, onShowTerminal: () -> Unit) {
    val message = status.message
    val report = remember(status) { if (status.kind == "question" && !message.isNullOrBlank()) status.replyIdentity() else null }
    var answering by remember(blockId, report) { mutableStateOf(false) }
    if (answering && report != null && message != null) {
        ChatQuestion(controller, blockId, report, message) { answering = false }
    }
    val scheme = MaterialTheme.colorScheme
    Surface(color = scheme.tertiaryContainer, modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.padding(start = 14.dp, end = 6.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                message?.takeIf { it.isNotBlank() } ?: "The agent is waiting for you",
                Modifier.weight(1f),
                style = MaterialTheme.typography.labelMedium,
                color = scheme.onTertiaryContainer,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (report != null) TextButton(onClick = { answering = true }) { Text("Answer") }
            TextButton(onClick = onShowTerminal) { Text(if (report == null) "Answer in terminal" else "Terminal") }
        }
    }
}

@Composable
private fun WorkingLine(message: String?, onStop: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(start = 16.dp, end = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        CircularProgressIndicator(Modifier.size(12.dp), strokeWidth = 1.5.dp)
        Text(
            message?.takeIf { it.isNotBlank() } ?: "Working…",
            Modifier.weight(1f),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        // Stops the agent where it is, as pressing Escape in its terminal does.
        TextButton(onClick = onStop, contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp), modifier = Modifier.height(32.dp)) {
            Icon(Icons.Rounded.Stop, null, Modifier.size(16.dp))
            Text("Stop", Modifier.padding(start = 4.dp), style = MaterialTheme.typography.labelMedium)
        }
    }
}

@Composable
private fun Banner(message: String) {
    Surface(color = MaterialTheme.colorScheme.errorContainer, modifier = Modifier.fillMaxWidth()) {
        Text(
            message,
            Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onErrorContainer,
        )
    }
}

/** What to do on a host whose Rex config doesn't load compy.lua yet, or loads one too old for this pane. */
@Composable
private fun SetupNeeded(controller: WorkspaceController, blockId: String, update: Boolean, modifier: Modifier) {
    val scheme = MaterialTheme.colorScheme
    val install by controller.hostInstall.state.collectAsState()
    Column(
        // It scrolls, so the button stays in reach in a short pane or above the keyboard.
        modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
    ) {
        Text(if (update) "Update chat on this host" else "Set up chat on this host", style = MaterialTheme.typography.titleMedium, color = scheme.onSurface)
        Text(
            if (update) {
                "Update the Rex helper so Compy can verify which conversation belongs to this pane. Older versions can show another chat from the same folder."
            } else {
                "Compy reads an agent's conversation through a small Rex action, which the computer running Rex has to load."
            },
            style = MaterialTheme.typography.bodyMedium,
            color = scheme.onSurfaceVariant,
        )
        // Changing a config on another computer with one tap must not come as a surprise.
        Text(
            "This saves one file, compy.lua, in ~/.config/rex on that computer and adds one line to Rex's config there.",
            style = MaterialTheme.typography.bodySmall,
            color = scheme.onSurfaceVariant,
        )
        SetupButton(install, update) { controller.setUpChat(blockId) }
        (install as? HostInstall.State.Failed)?.let { failed ->
            Text(failed.message, style = MaterialTheme.typography.bodySmall, color = scheme.error)
        }
        OutlinedButton(onClick = { controller.copyHostSetup() }) {
            Icon(Icons.Rounded.ContentCopy, null, Modifier.size(16.dp))
            Spacer(Modifier.size(8.dp))
            Text("Copy command")
        }
        Text(
            "Or do it by hand: paste the command into a shell on that computer. The chat shows up by itself.",
            style = MaterialTheme.typography.bodySmall,
            color = scheme.onSurfaceVariant,
        )
    }
}

/** Runs the setup, and says so while it runs. */
@Composable
private fun SetupButton(install: HostInstall.State, update: Boolean, onClick: () -> Unit) {
    val running = install == HostInstall.State.Running
    Button(onClick = onClick, enabled = !running) {
        if (running) {
            CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else {
            Icon(Icons.Rounded.Build, null, Modifier.size(16.dp))
        }
        Spacer(Modifier.size(8.dp))
        Text(
            when {
                running && update -> "Updating…"
                running -> "Setting up…"
                install is HostInstall.State.Failed -> "Try again"
                update -> "Update"
                else -> "Set up"
            },
        )
    }
}

/**
 * A quiet line under a chat whose host has an older compy.lua that still reads it, offering the
 * newer one. Closing it hides it while the session stays open.
 */
@Composable
private fun UpdateLine(controller: WorkspaceController, blockId: String) {
    val install by controller.hostInstall.state.collectAsState()
    val scheme = MaterialTheme.colorScheme
    val failed = install as? HostInstall.State.Failed
    Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(
            failed?.message ?: "A newer compy.lua is ready for this host",
            Modifier.weight(1f),
            style = MaterialTheme.typography.labelSmall,
            color = if (failed != null) scheme.error else scheme.onSurfaceVariant,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        val running = install == HostInstall.State.Running
        TextButton(
            onClick = { controller.setUpChat(blockId) },
            enabled = !running,
            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
            modifier = Modifier.height(32.dp),
        ) {
            Text(if (running) "Updating…" else "Update", style = MaterialTheme.typography.labelMedium)
        }
        TextButton(
            onClick = { controller.chatUpdateDismissed = true },
            contentPadding = PaddingValues(0.dp),
            modifier = Modifier.size(32.dp),
        ) {
            Icon(Icons.Rounded.Close, "Not now", Modifier.size(16.dp))
        }
    }
}

@Composable
private fun Explain(text: String, onShowTerminal: () -> Unit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
        OutlinedButton(onClick = onShowTerminal) { Text("Show terminal") }
    }
}

@Composable
private fun Centered(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Box(modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) { content() }
}

/** The button in an agent pane's corner that swaps between its chat and its terminal. */
@Composable
fun ChatToggle(chat: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val scheme = MaterialTheme.colorScheme
    Surface(
        onClick = onClick,
        shape = CircleShape,
        color = scheme.secondaryContainer.copy(alpha = 0.92f),
        modifier = modifier.size(36.dp),
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(
                if (chat) Icons.Rounded.Terminal else Icons.Rounded.ChatBubbleOutline,
                if (chat) "Show terminal" else "Show chat",
                Modifier.size(18.dp),
                tint = scheme.onSecondaryContainer,
            )
        }
    }
}

/** How many reads back in a row may add nothing to show before the chat stops asking. */
private const val OLDER_READS = 8
