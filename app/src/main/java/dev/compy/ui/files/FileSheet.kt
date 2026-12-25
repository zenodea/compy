package dev.compy.ui.files

import android.text.format.DateUtils
import android.text.format.Formatter
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.AudioFile
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.FolderZip
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.InsertDriveFile
import androidx.compose.material.icons.rounded.Keyboard
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.PictureAsPdf
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.compy.rex.files.FileKind
import dev.compy.rex.files.RemoteFile
import dev.compy.rex.files.extensionOf
import dev.compy.rex.files.joinPath
import dev.compy.rex.files.parentPath
import dev.compy.rex.shortFolder
import dev.compy.ui.common.LocalHaptics
import dev.compy.ui.common.Motion

/** The file and folder sheets of a session, shown over its panes. The file sheet stacks over the browser. */
@Composable
fun PaneFilesSheets(files: PaneFiles) {
    files.browser?.let { FolderBrowser(files, it) }
    files.sheet?.let { FileSheetView(files, it) }
}

private val CODE_EXTENSIONS = setOf(
    "kt", "kts", "java", "zig", "c", "h", "cc", "cpp", "hpp", "m", "mm", "swift", "rs", "go", "py", "rb", "js", "mjs", "cjs",
    "ts", "tsx", "jsx", "lua", "sh", "bash", "zsh", "fish", "nu", "json", "toml", "yaml", "yml", "xml", "html", "css",
    "scss", "sql", "gradle", "cmake", "mk", "ex", "exs", "erl", "hs", "ml", "scala", "clj", "dart", "php", "pl", "r", "vue", "svelte",
)

/** An icon for a file, from what it holds or its name. */
internal fun fileIcon(name: String, kind: FileKind?): ImageVector {
    val ext = extensionOf(name)
    return when {
        kind == FileKind.Image -> Icons.Rounded.Image
        ext == "pdf" -> Icons.Rounded.PictureAsPdf
        ext in setOf("zip", "gz", "tgz", "bz2", "xz", "zst", "7z", "rar", "tar", "jar") -> Icons.Rounded.FolderZip
        ext in setOf("mp4", "mov", "mkv", "avi", "webm", "m4v") -> Icons.Rounded.Movie
        ext in setOf("mp3", "m4a", "wav", "flac", "ogg", "opus", "aac") -> Icons.Rounded.AudioFile
        ext in CODE_EXTENSIONS -> Icons.Rounded.Code
        kind == FileKind.Text || isMarkdown(name) || ext in setOf("txt", "log", "csv") -> Icons.Rounded.Description
        else -> Icons.Rounded.InsertDriveFile
    }
}

/** A few words on what kind of file this is, for one with no preview. */
private fun typeText(name: String): String = when (val ext = extensionOf(name)) {
    "" -> "File"
    "pdf" -> "PDF document"
    "zip", "7z", "rar" -> "${ext.uppercase()} archive"
    "gz", "tgz", "bz2", "xz", "zst", "tar" -> "Compressed archive"
    "mp4", "mov", "mkv", "avi", "webm", "m4v" -> "Video"
    "mp3", "m4a", "wav", "flac", "ogg", "opus", "aac" -> "Audio"
    "apk", "aab" -> "Android app"
    "dmg", "iso", "img" -> "Disk image"
    else -> "${ext.uppercase()} file"
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FileSheetView(files: PaneFiles, sheet: FileSheet) {
    val scheme = MaterialTheme.colorScheme
    val context = LocalContext.current
    val haptics = LocalHaptics.current
    val file = sheet.file
    val name = file?.name ?: dev.compy.rex.files.baseName(sheet.ref.path)
    ModalBottomSheet(
        onDismissRequest = files::closeSheet,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = scheme.surfaceContainer,
    ) {
        Column(Modifier.navigationBarsPadding().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier.size(48.dp).clip(RoundedCornerShape(14.dp)).background(scheme.surfaceContainerHighest),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(fileIcon(name, sheet.kind), null, Modifier.size(26.dp), tint = scheme.primary)
                }
                Column(Modifier.padding(start = 14.dp).weight(1f)) {
                    Text(name, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(
                        details(context, file, sheet),
                        style = MaterialTheme.typography.bodySmall,
                        color = scheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Spacer(Modifier.height(16.dp))
            AnimatedContent(
                targetState = sheet.error ?: sheet.preview,
                transitionSpec = { Motion.fadeThrough() },
                label = "preview",
            ) { shown ->
                when (shown) {
                    is String -> Message(Icons.Rounded.ErrorOutline, shown)
                    FilePreview.Loading -> Loading(context, files.controller.connection.label.value, sheet.loaded, file?.size ?: 0L)
                    is FilePreview.Picture -> Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                        val ratio = shown.bitmap.width.toFloat() / shown.bitmap.height.coerceAtLeast(1)
                        Image(
                            remember(shown) { shown.bitmap.asImageBitmap() },
                            name,
                            // As wide as the sheet, unless that would make a tall picture taller than this.
                            Modifier.heightIn(max = 360.dp).aspectRatio(ratio.coerceIn(0.05f, 20f)).clip(RoundedCornerShape(14.dp)),
                            contentScale = ContentScale.Fit,
                        )
                    }
                    is FilePreview.Pdf -> PdfPreview(shown.pages, name)
                    is FilePreview.Text -> TextPreview(context, shown, file, sheet.heading) { destination ->
                        val relative = destination.substringBefore('#')
                        val path = parentPath(sheet.path)?.let { joinPath(it, relative) } ?: relative
                        files.open(sheet.blockId, path, destination.substringAfter('#', "").ifEmpty { null })
                    }
                    is FilePreview.Other -> Message(fileIcon(name, sheet.kind), shown.note ?: typeText(name))
                    else -> Unit
                }
            }
            val transfer = files.transfer?.takeIf { it.sheet === sheet }
            AnimatedVisibility(transfer != null, enter = expandVertically(Motion.spatial()) + fadeIn(Motion.enter()), exit = shrinkVertically(Motion.spatial()) + fadeOut(Motion.exit())) {
                if (transfer != null) TransferRow(context, transfer) { files.cancelTransfer() }
            }
            val notice = sheet.notice
            AnimatedVisibility(notice != null && transfer == null, enter = expandVertically(Motion.spatial()) + fadeIn(Motion.enter()), exit = shrinkVertically(Motion.spatial()) + fadeOut(Motion.exit())) {
                Text(
                    notice.orEmpty(),
                    Modifier.fillMaxWidth().padding(top = 12.dp).clip(RoundedCornerShape(12.dp))
                        .background(scheme.secondaryContainer).padding(horizontal = 14.dp, vertical = 10.dp),
                    style = MaterialTheme.typography.bodySmall,
                    color = scheme.onSecondaryContainer,
                )
            }
            Spacer(Modifier.height(16.dp))
            if (file != null) {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    val idle = files.transfer == null
                    ActionTile(Icons.Rounded.Download, "Save to phone", idle, Modifier.weight(1f)) { files.save(sheet) }
                    ActionTile(Icons.Rounded.Share, "Share", idle, Modifier.weight(1f)) { files.share(sheet) }
                    ActionTile(Icons.AutoMirrored.Rounded.OpenInNew, "Open with", idle, Modifier.weight(1f)) { files.openWith(sheet) }
                }
                Spacer(Modifier.height(8.dp))
            }
            ActionRow(Icons.Rounded.ContentCopy, "Copy path") {
                haptics.confirm()
                files.copyPath(sheet)
            }
            ActionRow(Icons.Rounded.Keyboard, "Type path into the terminal") {
                haptics.confirm()
                files.insertPath(sheet.blockId, sheet.path)
                files.closeSheet()
                files.browser = null
            }
            if (file != null) {
                // In a new pane to the right of the one that named it, in the same folder, so a
                // relative path still fits. The editor is the one set in Settings.
                ActionRow(Icons.Rounded.Edit, "Open in editor") {
                    haptics.confirm()
                    files.controller.openInEditor(sheet.blockId, sheet.path, sheet.ref.line)
                    files.closeSheet()
                    files.browser = null
                }
            }
        }
    }
}

/** Size, how long ago it changed, and the folder it is in. */
private fun details(context: android.content.Context, file: RemoteFile?, sheet: FileSheet): String {
    if (file == null) return parentPath(sheet.ref.path)?.let { shortFolder(it) } ?: "In the pane's folder"
    val changed = file.modifiedAt?.let { at ->
        runCatching { java.time.OffsetDateTime.parse(at).toInstant().toEpochMilli() }.getOrNull()
    }?.let { DateUtils.getRelativeTimeSpanString(it, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS).toString() }
    val folder = parentPath(file.path)?.let { shortFolder(it) }
    val line = sheet.ref.line?.let { "line $it" }
    return listOfNotNull(Formatter.formatShortFileSize(context, file.size), changed, line, folder).joinToString(" · ")
}

/** Waiting for the preview, with how much has come once a picture or PDF is on its way. */
@Composable
private fun Loading(context: android.content.Context, server: String, loaded: Long, total: Long) {
    Row(
        Modifier.fillMaxWidth().height(120.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (loaded > 0 && total > 0) {
            CircularProgressIndicator(progress = { (loaded.toFloat() / total).coerceIn(0f, 1f) }, Modifier.size(20.dp), strokeWidth = 2.dp)
        } else {
            CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
        }
        Text(
            when {
                loaded > 0 && total > 0 -> "Loading ${Formatter.formatShortFileSize(context, loaded)} of ${Formatter.formatShortFileSize(context, total)}…"
                server.isEmpty() -> "Loading…"
                else -> "Loading from $server…"
            },
            Modifier.padding(start = 12.dp),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun Message(icon: ImageVector, text: String) {
    val scheme = MaterialTheme.colorScheme
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(scheme.surfaceContainerHigh).padding(vertical = 28.dp, horizontal = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(icon, null, Modifier.size(40.dp), tint = scheme.onSurfaceVariant)
        Text(
            text,
            Modifier.padding(top = 10.dp),
            style = MaterialTheme.typography.bodyMedium,
            color = scheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
private fun TextPreview(
    context: android.content.Context,
    preview: FilePreview.Text,
    file: RemoteFile?,
    heading: String?,
    onOpenPath: (String) -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val markdown = file != null && isMarkdown(file.name)
    var rendered by rememberSaveable(preview) { mutableStateOf(markdown && preview.line == null) }
    val modes = rememberSaveableStateHolder()
    val list = rememberLazyListState()
    val target = preview.line?.takeIf { it in 1..preview.lines.size }
    LaunchedEffect(preview) {
        // A few lines of what comes before, so the line isn't pinned to the top edge.
        target?.let { list.scrollToItem((it - 4).coerceAtLeast(0)) }
    }
    val gutter = preview.lines.size.toString().length
    Column {
        if (markdown) {
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(bottom = 8.dp)) {
                SegmentedButton(rendered, { rendered = true }, SegmentedButtonDefaults.itemShape(0, 2), label = { Text("Preview") })
                SegmentedButton(!rendered, { rendered = false }, SegmentedButtonDefaults.itemShape(1, 2), label = { Text("Source") })
            }
        }
        val area = Modifier.fillMaxWidth().heightIn(max = 340.dp).clip(RoundedCornerShape(14.dp))
        if (rendered) {
            modes.SaveableStateProvider("preview") {
                MarkdownDocument(
                    remember(preview) { preview.lines.joinToString("\n") },
                    area.background(scheme.surface), heading, onOpenPath = onOpenPath,
                )
            }
        } else {
            LazyColumn(
                area.background(scheme.surfaceContainerHighest),
                state = list,
                contentPadding = PaddingValues(vertical = 10.dp),
            ) {
                itemsIndexed(preview.lines) { index, line ->
                    val focused = index + 1 == target
                    Row(
                        Modifier.fillMaxWidth()
                            .then(if (focused) Modifier.background(scheme.primary.copy(alpha = 0.16f)) else Modifier)
                            .padding(horizontal = 10.dp),
                    ) {
                        Text(
                            (index + 1).toString().padStart(gutter),
                            Modifier.widthIn(min = (gutter * 7 + 4).dp).padding(end = 10.dp),
                            fontFamily = FontFamily.Monospace,
                            fontSize = 11.sp,
                            lineHeight = 16.sp,
                            color = if (focused) scheme.primary else scheme.onSurfaceVariant.copy(alpha = 0.6f),
                        )
                        Text(line, fontFamily = FontFamily.Monospace, fontSize = 12.sp, lineHeight = 16.sp, color = scheme.onSurface)
                    }
                }
            }
        }
        val notes = buildList {
            if (preview.cut) {
                val total = file?.size?.let { " of ${Formatter.formatShortFileSize(context, it)}" }.orEmpty()
                add("Showing the first ${PaneFiles.TEXT_PREVIEW_BYTES / 1024} kB$total")
            }
            if (preview.line != null && target == null) add("Line ${preview.line} is past the part shown here")
        }
        if (notes.isNotEmpty()) {
            Text(
                notes.joinToString(". "),
                Modifier.padding(top = 8.dp, start = 4.dp),
                style = MaterialTheme.typography.labelMedium,
                color = scheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun TransferRow(context: android.content.Context, transfer: FileTransfer, onCancel: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth().padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            val total = transfer.total
            if (total > 0) {
                LinearProgressIndicator(
                    progress = { (transfer.received.toFloat() / total).coerceIn(0f, 1f) },
                    Modifier.fillMaxWidth(),
                )
            } else {
                LinearProgressIndicator(Modifier.fillMaxWidth())
            }
            Text(
                "${transfer.verb} ${Formatter.formatShortFileSize(context, transfer.received)} of ${Formatter.formatShortFileSize(context, total)}",
                Modifier.padding(top = 6.dp),
                style = MaterialTheme.typography.labelMedium,
                color = scheme.onSurfaceVariant,
            )
        }
        TextButton(onClick = onCancel, Modifier.padding(start = 8.dp)) { Text("Cancel") }
    }
}

@Composable
private fun ActionTile(icon: ImageVector, label: String, enabled: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    Column(
        modifier
            .clip(RoundedCornerShape(16.dp))
            .background(scheme.surfaceContainerHigh)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(vertical = 14.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        val tint = if (enabled) scheme.onSurface else scheme.onSurface.copy(alpha = 0.38f)
        Icon(icon, null, Modifier.size(22.dp), tint = tint)
        Text(label, Modifier.padding(top = 6.dp), style = MaterialTheme.typography.labelMedium, color = tint, maxLines = 1)
    }
}

@Composable
internal fun ActionRow(icon: ImageVector, label: String, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .heightIn(min = 56.dp)
            .padding(horizontal = 6.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.width(14.dp))
        Text(label, style = MaterialTheme.typography.bodyMedium)
    }
}
