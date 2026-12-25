package dev.compy.ui.workspace

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import dev.compy.rex.ConnectionState
import dev.compy.rex.MarkdownPage
import dev.compy.rex.readMarkdown
import dev.compy.ui.common.RoundButton
import dev.compy.ui.files.MarkdownDocument
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

@Composable
internal fun MarkdownPane(
    controller: WorkspaceController, blockId: String, interactive: Boolean, focused: Boolean,
    onTapped: () -> Unit, modifier: Modifier,
) {
    val connection = controller.connection
    val state by connection.state.collectAsStateWithLifecycle()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val scope = rememberCoroutineScope()
    val lock = remember(blockId) { Mutex() }
    var page by remember(blockId) { mutableStateOf<MarkdownPage?>(null) }
    var failed by remember(blockId) { mutableStateOf(false) }
    var choosing by remember(blockId) { mutableStateOf(false) }
    var opening by remember(blockId) { mutableStateOf(false) }
    val active = interactive && state == ConnectionState.Connected
    val keyboard = LocalSoftwareKeyboardController.current
    LaunchedEffect(focused, interactive) {
        if (focused && interactive && !choosing) keyboard?.hide()
    }
    // Serialize open and revision checks so a slow reply can't restore the previous file.
    suspend fun refresh(path: String? = null, fragment: String? = null) = lock.withLock {
        val next = connection.readMarkdown(controller.sessionId, blockId, page, path)
        page = if (fragment != null) next.copy(heading = fragment) else next
        failed = false
    }
    LaunchedEffect(blockId, active, lifecycle) {
        if (!active) return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                try {
                    refresh()
                } catch (_: Exception) {
                    currentCoroutineContext().ensureActive()
                    failed = true
                }
                delay(if (failed) 5000L else 1000L)
            }
        }
    }
    fun open(path: String, fragment: String? = null) {
        if (!active || opening) return
        opening = true
        scope.launch {
            try {
                refresh(path, fragment)
                choosing = false
            } catch (e: Exception) {
                currentCoroutineContext().ensureActive()
                controller.showMessage(e.message ?: "Couldn’t open Markdown file")
            } finally {
                opening = false
            }
        }
    }
    val colors = MaterialTheme.colorScheme
    val current = page
    Column(modifier.background(colors.surface).pointerInput(focused, interactive) {
        if (!focused && interactive) awaitEachGesture {
            awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            onTapped()
        }
    }) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Row(
                Modifier.weight(1f).clickable(enabled = active && !opening) { choosing = true }.padding(8.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(Icons.Rounded.FolderOpen, "Open Markdown file", Modifier.size(18.dp), tint = colors.primary)
                Text(current?.path?.substringAfterLast('/') ?: "Markdown", style = MaterialTheme.typography.titleSmall,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (opening) CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
            RoundButton(Icons.Rounded.Terminal, "Show terminal", filled = false) { controller.markdownTerminals[blockId] = Unit }
        }
        HorizontalDivider(color = colors.outlineVariant)
        if (failed) Text("Preview unavailable. Retrying…", Modifier.padding(12.dp), color = colors.error, style = MaterialTheme.typography.bodySmall)
        if (current != null) key(current.path) {
            if (current.source.isBlank()) Text("This document is empty.", Modifier.padding(16.dp))
            else MarkdownDocument(current.source, Modifier.fillMaxSize(), heading = current.heading, navigationRevision = current.revision) { link ->
                val path = runCatching { current.sibling(link) }.getOrNull()
                if (path != null) open(path, link.substringAfter('#', "").ifEmpty { null })
            }
        } else if (!failed && active) Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            CircularProgressIndicator(Modifier.size(24.dp))
        }
    }
    if (choosing && interactive) {
        var path by remember { mutableStateOf(current?.path.orEmpty()) }
        AlertDialog(
            onDismissRequest = { choosing = false }, title = { Text("Open Markdown") },
            text = { OutlinedTextField(path, { path = it }, singleLine = true, label = { Text("Path on host") }, placeholder = { Text("docs/guide.md") }) },
            dismissButton = { TextButton(onClick = { choosing = false }) { Text("Cancel") } },
            confirmButton = { TextButton(enabled = active && !opening && path.isNotBlank(), onClick = { open(path.trim()) }) { Text("Open") } },
        )
    }
}
