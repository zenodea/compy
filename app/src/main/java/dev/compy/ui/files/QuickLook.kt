package dev.compy.ui.files

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.InsertDriveFile
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.animation.AnimatedContent
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import kotlinx.coroutines.delay
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.compy.term.TapTarget
import dev.compy.ui.common.LocalHaptics
import dev.compy.ui.common.Motion
import dev.compy.ui.workspace.WorkspaceController

/** The links and paths a pane showed when Quick Look was asked for, to open one too small to tap. */
data class QuickLookList(val blockId: String, val targets: List<TapTarget>)

/** Lists every link and path on the focused pane's screen, or says there are none. */
fun WorkspaceController.openQuickLook() {
    val block = focusedBlockId ?: return showMessage("No pane is open")
    val targets = view(block)?.screenTargets().orEmpty()
    if (targets.isEmpty()) return showMessage("No links or file paths on this pane's screen")
    quickLook = QuickLookList(block, targets)
}

/** How a target reads in a list: a file by its name, a link by where it goes. */
internal fun quickLookTitle(target: TapTarget): String = when (target.kind) {
    TapTarget.Kind.Path -> target.target.trimEnd('/').substringAfterLast('/').ifEmpty { target.target } +
        (target.line?.let { ":$it" } ?: "")
    TapTarget.Kind.Link -> target.target.substringAfter("://").removePrefix("www.").trimEnd('/')
}

/** Quick Look: large rows for every link and path on screen. A tap opens one; holding copies it. */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun QuickLookSheet(controller: WorkspaceController, list: QuickLookList) {
    val haptics = LocalHaptics.current
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    // The row just copied, which says so for a moment.
    var copied by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(copied) {
        if (copied != null) {
            delay(1_500)
            copied = null
        }
    }
    fun close() {
        controller.quickLook = null
    }
    ModalBottomSheet(
        onDismissRequest = ::close,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
    ) {
        Column(Modifier.fillMaxWidth().padding(bottom = 16.dp)) {
            Text("Quick look", Modifier.padding(horizontal = 24.dp), style = MaterialTheme.typography.titleMedium)
            Text(
                "Links and files on this pane's screen. Hold one to copy it.",
                Modifier.padding(start = 24.dp, end = 24.dp, top = 2.dp, bottom = 8.dp),
                style = MaterialTheme.typography.bodySmall,
                color = muted,
            )
            LazyColumn(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                items(list.targets, key = { "${it.kind}|${it.target}" }) { target ->
                    val written = if (target.line != null) "${target.target}:${target.line}" else target.target
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .heightIn(min = 64.dp)
                            .combinedClickable(
                                onClick = {
                                    close()
                                    when (target.kind) {
                                        TapTarget.Kind.Link -> controller.openLink(list.blockId, target.target)
                                        TapTarget.Kind.Path -> controller.openPath(list.blockId, target.opens)
                                    }
                                },
                                onLongClickLabel = "Copy",
                                onLongClick = {
                                    haptics.confirm()
                                    controller.copy(written)
                                    copied = written
                                },
                            )
                            .padding(horizontal = 20.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            Modifier.size(40.dp).clip(CircleShape).background(MaterialTheme.colorScheme.secondaryContainer),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                when {
                                    target.kind == TapTarget.Kind.Link -> Icons.Rounded.Link
                                    target.target.endsWith("/") -> Icons.Rounded.Folder
                                    else -> Icons.AutoMirrored.Rounded.InsertDriveFile
                                },
                                null,
                                Modifier.size(22.dp),
                                tint = MaterialTheme.colorScheme.onSecondaryContainer,
                            )
                        }
                        Column(Modifier.padding(start = 16.dp).weight(1f)) {
                            Text(quickLookTitle(target), style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            AnimatedContent(copied == written, transitionSpec = { Motion.fadeThrough() }, label = "copied") { done ->
                                if (done) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Icon(Icons.Rounded.Check, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.primary)
                                        Text("Copied", Modifier.padding(start = 4.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                                    }
                                } else {
                                    Text(
                                        if (target.kind == TapTarget.Kind.Link) target.target else written,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = muted,
                                        maxLines = 2,
                                        overflow = TextOverflow.MiddleEllipsis,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
