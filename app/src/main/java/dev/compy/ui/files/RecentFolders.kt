package dev.compy.ui.files

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.History
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.compy.data.MAX_RECENT_FOLDERS
import dev.compy.rex.files.homeShort
import dev.compy.ui.common.Motion

/**
 * [recent] with [folder] put first, once, and only the newest [MAX_RECENT_FOLDERS] kept. Only a
 * whole path is kept: a relative one means nothing once the pane has moved on.
 */
internal fun withRecentFolder(recent: List<String>, folder: String): List<String> {
    val clean = if (folder.length > 1) folder.trimEnd('/').ifEmpty { "/" } else folder
    if (!clean.startsWith("/") || '\n' in clean || clean.length > 4096) return recent
    return (listOf(clean) + recent.filter { it != clean }).take(MAX_RECENT_FOLDERS)
}

/**
 * A short name for a recent folder on its chip: its own name, or with the folder above it when
 * another recent folder has the same name, as `app/src` and `web/src`. Home is `~`.
 */
internal fun recentLabel(path: String, recent: List<String>, home: String?): String {
    val short = homeShort(path, home)
    if (short == "~" || path == "/") return short
    val parts = short.trimEnd('/').split('/').filter { it.isNotEmpty() }
    val name = parts.lastOrNull() ?: return short
    val twins = recent.count { it != path && it.trimEnd('/').substringAfterLast('/') == name }
    return if (twins > 0 && parts.size > 1) parts.takeLast(2).joinToString("/") else name
}

/**
 * The folders gone to or typed lately, as a row of chips at the top of the folder browser. A tap
 * opens one there. The folder already shown stays in the row, quieter, so the row doesn't jump
 * about while moving between folders.
 */
@Composable
internal fun RecentFolderChips(recent: List<String>, here: String?, home: String?, onPick: (String) -> Unit) {
    if (recent.isEmpty()) return
    val scheme = MaterialTheme.colorScheme
    LazyRow(
        Modifier.fillMaxWidth().padding(bottom = 8.dp),
        contentPadding = PaddingValues(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        items(recent, key = { it }) { folder ->
            val current = folder == here
            val content = if (current) scheme.onSurfaceVariant else scheme.onSecondaryContainer
            Row(
                Modifier
                    .animateItem(fadeInSpec = Motion.enter(Motion.BRISK), placementSpec = Motion.spatialOffset(), fadeOutSpec = Motion.exit(Motion.QUICK))
                    .height(36.dp)
                    .clip(CircleShape)
                    .background(if (current) scheme.surfaceContainerHighest else scheme.secondaryContainer)
                    .clickable(enabled = !current) { onPick(folder) }
                    .padding(start = 10.dp, end = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Rounded.History, null, Modifier.size(16.dp), tint = content)
                Text(
                    recentLabel(folder, recent, home),
                    Modifier.padding(start = 6.dp).widthIn(max = 220.dp),
                    style = MaterialTheme.typography.labelLarge,
                    color = content,
                    maxLines = 1,
                    // The end of a long path says more than its start.
                    overflow = TextOverflow.StartEllipsis,
                )
            }
        }
    }
}
