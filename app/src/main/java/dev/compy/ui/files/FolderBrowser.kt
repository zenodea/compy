package dev.compy.ui.files

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.FolderOff
import androidx.compose.material.icons.rounded.SearchOff
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.compy.rex.files.RemoteEntry
import dev.compy.rex.files.RemoteListing
import dev.compy.rex.files.homeShort
import dev.compy.rex.files.joinPath
import dev.compy.rex.files.kindFromName
import dev.compy.rex.files.parentPath
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import dev.compy.ui.common.EmptyState
import dev.compy.ui.common.LocalHaptics
import dev.compy.ui.common.Motion
import dev.compy.ui.common.RoundButton

/**
 * Browses folders on the machine a pane runs on, starting where the pane is. What choosing
 * something does depends on how it was opened: open a file, type a path, or change directory.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun FolderBrowser(files: PaneFiles, request: BrowseRequest) {
    val scheme = MaterialTheme.colorScheme
    val haptics = LocalHaptics.current
    val wantFiles = request.mode != BrowseMode.GoTo
    var path by remember(request) { mutableStateOf(request.start) }
    var listing by remember(request) { mutableStateOf<RemoteListing?>(null) }
    var narrowed by remember(request) { mutableStateOf<RemoteListing?>(null) }
    var error by remember(request) { mutableStateOf<String?>(null) }
    var loading by remember(request) { mutableStateOf(true) }
    var filter by remember(request) { mutableStateOf("") }
    val close = { files.browser = null }
    val controller = files.controller
    val settings by controller.app.settings.collectAsStateWithLifecycle()

    LaunchedEffect(request, path) {
        loading = true
        try {
            var result = files.list(request.blockId, path, wantFiles)
            // A pane whose working directory Rex doesn't know yet starts at home instead.
            if (result.status != "ok" && path.isEmpty()) result = files.list(request.blockId, "~", wantFiles)
            listing = result
            narrowed = null
            filter = ""
            error = null
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            error = e.message ?: "Couldn't list that folder"
        }
        loading = false
    }
    // Rex stops at 2000 entries. When it did, the filter asks it again for names that start with it.
    LaunchedEffect(filter, listing) {
        val shown = listing ?: return@LaunchedEffect
        if (!shown.truncated || filter.isBlank()) {
            narrowed = null
            return@LaunchedEffect
        }
        delay(300)
        narrowed = runCatching { files.list(request.blockId, shown.path, wantFiles, prefix = filter.trim()) }.getOrNull()
    }

    fun choose(entry: RemoteEntry) {
        val here = listing ?: return
        val full = joinPath(here.path, entry.name)
        when {
            !entry.isFile -> path = full
            request.mode == BrowseMode.Insert -> {
                haptics.confirm()
                files.insertPath(request.blockId, full)
                close()
            }
            else -> files.open(request.blockId, full)
        }
    }

    ModalBottomSheet(
        onDismissRequest = close,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = scheme.surfaceContainer,
    ) {
        Column(Modifier.imePadding()) {
            Text(
                when (request.mode) {
                    BrowseMode.Open -> "Open file"
                    BrowseMode.Insert -> "Insert path"
                    BrowseMode.GoTo -> "Go to directory"
                },
                Modifier.padding(horizontal = 24.dp),
                style = MaterialTheme.typography.titleMedium,
            )
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val here = listing
                RoundButton(Icons.Rounded.ArrowUpward, "Up one folder", size = 48.dp, filled = false) {
                    here?.path?.let(::parentPath)?.let { path = it }
                }
                Text(
                    // The end of a long path says more than its start.
                    here?.let { homeShort(it.path, it.home) } ?: "",
                    Modifier.padding(horizontal = 12.dp).weight(1f),
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace,
                    color = scheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.StartEllipsis,
                )
                RoundButton(Icons.Rounded.Home, "Home folder", size = 48.dp, filled = false) { path = here?.home ?: "~" }
                // The folder shown and all that is in it, to the phone's Downloads. It carries on
                // with its progress over the app once the browser is closed.
                val readable = here?.status == "ok" && !loading
                RoundButton(
                    Icons.Rounded.Download,
                    "Download this folder",
                    size = 48.dp,
                    filled = false,
                    tint = if (readable) scheme.onSurface else scheme.onSurface.copy(alpha = 0.38f),
                ) {
                    if (!readable) return@RoundButton
                    val folder = here?.takeIf { it.status == "ok" }?.path ?: return@RoundButton
                    haptics.confirm()
                    controller.app.download(controller.connection, controller.sessionId, request.blockId, folder)
                    close()
                }
            }
            RecentFolderChips(settings.recentFolders, listing?.path, listing?.home) {
                haptics.tick()
                path = it
            }
            FilterField(filter) { filter = it }
            // Gives up height to the keyboard, so the button under it stays on the sheet.
            Box(Modifier.fillMaxWidth().weight(1f, fill = false).height(400.dp)) {
                AnimatedContent(
                    targetState = listing,
                    transitionSpec = {
                        val deeper = (targetState?.path?.length ?: 0) >= (initialState?.path?.length ?: 0)
                        val shift = if (deeper) 1 else -1
                        (slideInHorizontally(Motion.spatialOffset()) { shift * it / 5 } + fadeIn(Motion.enter())) togetherWith
                            (slideOutHorizontally(Motion.spatialOffset()) { -shift * it / 5 } + fadeOut(Motion.exit()))
                    },
                    contentKey = { it?.path },
                    label = "folder",
                ) { shown ->
                    val source = narrowed?.takeIf { it.path == shown?.path } ?: shown
                    val entries = source?.entries.orEmpty().filter { filter.isBlank() || it.name.contains(filter.trim(), ignoreCase = true) }
                    when {
                        shown == null -> Unit
                        shown.status != "ok" -> EmptyState(Icons.Rounded.FolderOff, statusText(shown.status))
                        entries.isEmpty() && !loading ->
                            if (filter.isBlank()) EmptyState(Icons.Rounded.Folder, "This folder is empty")
                            else EmptyState(Icons.Rounded.SearchOff, "Nothing here matches")
                        else -> LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(vertical = 4.dp)) {
                            items(entries, key = { it.name }) { entry -> EntryRow(entry, Modifier.animateItem(fadeInSpec = Motion.enter(Motion.BRISK), placementSpec = Motion.spatialOffset(), fadeOutSpec = Motion.exit(Motion.QUICK))) { choose(entry) } }
                            if (source?.truncated == true) {
                                item(key = "\u0000more") { Note("Not everything here is shown. Type to narrow the list.") }
                            }
                        }
                    }
                }
                // Over what was shown before, which is no longer where the pane is looking.
                error?.let {
                    Box(Modifier.fillMaxSize().background(scheme.surfaceContainer)) {
                        EmptyState(Icons.Rounded.ErrorOutline, "Couldn't list this folder", it)
                    }
                }
                if (loading) CircularProgressIndicator(Modifier.align(Alignment.Center).size(24.dp), strokeWidth = 2.dp)
            }
            if (request.mode != BrowseMode.Open) {
                val here = listing?.takeIf { it.status == "ok" }
                Button(
                    onClick = {
                        val folder = here?.path ?: return@Button
                        haptics.confirm()
                        if (request.mode == BrowseMode.GoTo) files.goTo(request.blockId, folder) else files.insertPath(request.blockId, folder, folder = folder)
                        close()
                    },
                    enabled = here != null,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp).height(48.dp),
                ) {
                    Text(if (request.mode == BrowseMode.GoTo) "Go to this folder" else "Insert this folder")
                }
            } else {
                Box(Modifier.height(16.dp))
            }
        }
    }
}

private fun statusText(status: String) = when (status) {
    "missing" -> "This folder doesn't exist"
    "denied" -> "Rex isn't allowed to read this folder"
    "not_dir" -> "That isn't a folder"
    else -> "This folder can't be read"
}

@Composable
private fun FilterField(value: String, onChange: (String) -> Unit) {
    val scheme = MaterialTheme.colorScheme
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
            if (value.isEmpty()) Text("Filter", style = MaterialTheme.typography.bodyMedium, color = scheme.onSurfaceVariant)
            BasicTextField(
                value, onChange,
                singleLine = true,
                textStyle = MaterialTheme.typography.bodyMedium.copy(color = scheme.onSurface),
                cursorBrush = SolidColor(scheme.primary),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done, autoCorrectEnabled = false),
                modifier = Modifier.fillMaxWidth(),
            )
        }
        if (value.isNotEmpty()) RoundButton(Icons.Rounded.Close, "Clear filter", size = 40.dp, filled = false, tint = scheme.onSurfaceVariant) { onChange("") }
    }
}

@Composable
private fun EntryRow(entry: RemoteEntry, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    Row(
        modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp)
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .heightIn(min = 56.dp)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            if (entry.isFile) fileIcon(entry.name, kindFromName(entry.name)) else Icons.Rounded.Folder,
            null,
            Modifier.size(20.dp),
            tint = if (entry.isFile) scheme.onSurfaceVariant else scheme.primary,
        )
        Text(
            entry.name,
            Modifier.padding(start = 14.dp).weight(1f),
            style = MaterialTheme.typography.bodyMedium,
            color = if (entry.name.startsWith('.')) scheme.onSurfaceVariant else scheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (entry.isLink) Icon(Icons.Rounded.Link, "Link", Modifier.size(16.dp), tint = scheme.onSurfaceVariant)
    }
}

@Composable
private fun Note(text: String) {
    Text(
        text,
        Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 16.dp),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}
