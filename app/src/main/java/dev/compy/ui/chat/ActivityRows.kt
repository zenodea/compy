package dev.compy.ui.chat

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.compy.rex.agent.ChatEntry

/** Preserve the transcript's newest-first order, including inside each run of tool calls. */
internal fun groupActivity(entries: List<ChatEntry>): List<List<ChatEntry>> = buildList {
    var tools: MutableList<ChatEntry>? = null
    for (entry in entries) {
        if (entry is ChatEntry.Tool) {
            if (tools == null) {
                tools = mutableListOf()
                add(tools)
            }
            tools.add(entry)
        } else {
            tools = null
            add(listOf(entry))
        }
    }
}

/** Only shorten file arguments: slashes in commands, search patterns and URLs are meaningful. */
internal fun toolLabel(tool: ChatEntry.Tool): String = when (tool.name.lowercase()) {
    "read", "write", "edit", "multiedit", "read_file", "write_file", "edit_file", "view_image", "view image" ->
        tool.summary.trimEnd('/', '\\').substringAfterLast('/').substringAfterLast('\\').ifEmpty { tool.summary }
    else -> tool.summary
}

internal fun ChatEntry.canCollapse(): Boolean =
    this is ChatEntry.Tool && result != null && result.ok && result.images.isEmpty()

@Composable
internal fun ActivityGroup(entries: List<ChatEntry>, render: @Composable (ChatEntry) -> Unit) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    val latest = entries.firstOrNull { it.canCollapse() } as? ChatEntry.Tool
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (latest != null) DisableSelection {
            Row(
                Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(RoundedCornerShape(10.dp))
                    .semantics { stateDescription = if (expanded) "Expanded" else "Collapsed" }
                    .clickable(role = Role.Button, onClickLabel = if (expanded) "Collapse tools" else "Expand tools") {
                        expanded = !expanded
                    }
                    .padding(horizontal = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text("${entries.size} tool calls", style = MaterialTheme.typography.labelMedium, color = muted)
                Text(
                    if (expanded) "" else "${latest.name} ${toolLabel(latest)}".trimEnd(),
                    Modifier.weight(1f),
                    style = MaterialTheme.typography.labelMedium,
                    color = muted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Icon(if (expanded) Icons.Rounded.KeyboardArrowUp else Icons.Rounded.KeyboardArrowDown, null, Modifier.size(18.dp), tint = muted)
            }
        }
        // A normal Column, unlike the surrounding reverse-layout list, starts at the oldest call.
        for (entry in entries.asReversed()) {
            if (expanded || !entry.canCollapse()) key(entry.key) { render(entry) }
        }
    }
}
