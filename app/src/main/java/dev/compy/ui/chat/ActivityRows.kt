package dev.compy.ui.chat

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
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
import androidx.compose.ui.graphics.graphicsLayer
import dev.compy.ui.common.Motion
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.compy.rex.agent.ChatEntry

/** Group consecutive expandable activity in transcript order. Messages and notices break a run. */
internal fun groupActivity(entries: List<ChatEntry>): List<List<ChatEntry>> = buildList {
    var activity: MutableList<ChatEntry>? = null
    for (entry in entries) {
        if (entry is ChatEntry.Tool || entry is ChatEntry.Thinking) {
            if (activity == null) {
                activity = mutableListOf()
                add(activity)
            }
            activity.add(entry)
        } else {
            activity = null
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

@Composable
internal fun ActivityGroup(entries: List<ChatEntry>, render: @Composable (ChatEntry) -> Unit) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    val latest = entries.last()
    val tools = entries.filterIsInstance<ChatEntry.Tool>()
    val failures = tools.count { it.result?.ok == false }
    val running = tools.lastOrNull { it.result == null }
    val summary = when {
        running != null -> "${running.name} running"
        latest is ChatEntry.Tool -> "${latest.name} ${toolLabel(latest)}".trimEnd()
        else -> "Thinking"
    }
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Column(Modifier.fillMaxWidth()) {
        DisableSelection {
            Row(
                Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(RoundedCornerShape(10.dp))
                    .semantics { stateDescription = if (expanded) "Expanded" else "Collapsed" }
                    .clickable(role = Role.Button, onClickLabel = if (expanded) "Collapse activity" else "Expand activity") {
                        expanded = !expanded
                    }
                    .padding(horizontal = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    if (tools.size == entries.size) "${entries.size} tool calls" else "${entries.size} steps",
                    style = MaterialTheme.typography.labelMedium, color = muted,
                )
                if (failures > 0) Text("$failures failed", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.error)
                Text(
                    summary,
                    Modifier.weight(1f),
                    style = MaterialTheme.typography.labelMedium,
                    color = muted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                ActivityChevron(expanded)
            }
        }
        ActivityDetails(expanded) {
            Column(Modifier.fillMaxWidth().padding(start = 8.dp, top = 4.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                for (entry in entries) key(entry.key) { render(entry) }
            }
        }
    }
}

@Composable
internal fun ActivityChevron(expanded: Boolean) {
    val angle = animateFloatAsState(if (expanded) 180f else 0f, Motion.move(Motion.BRISK), label = "Activity arrow")
    Icon(Icons.Rounded.KeyboardArrowDown, null, Modifier.size(18.dp).graphicsLayer { rotationZ = angle.value },
        tint = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
internal fun ActivityDetails(expanded: Boolean, content: @Composable () -> Unit) {
    AnimatedVisibility(
        visible = expanded,
        enter = expandVertically(Motion.move(Motion.BRISK), expandFrom = Alignment.Top) + fadeIn(Motion.enter(Motion.SHORT)),
        exit = shrinkVertically(Motion.move(Motion.SHORT), shrinkTowards = Alignment.Top) + fadeOut(Motion.exit(Motion.QUICK)),
    ) { content() }
}
