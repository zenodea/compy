package dev.compy.ui.palette

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.compy.rex.SessionView
import dev.compy.rex.WindowView

@Composable
private fun PlaceRow(title: String, subtitle: String?, onClick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp)
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 10.dp),
    ) {
        Text(title, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        subtitle?.let {
            Text(it, style = MaterialTheme.typography.labelSmall, color = scheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** Asks which of a session's other windows a pane should move into. */
@Composable
fun WindowPicker(view: SessionView, blockId: String, titles: Map<String, String>, onPick: (WindowView) -> Unit, onClose: () -> Unit) {
    val others = view.windows.filter { window -> window.blocks.none { it.id == blockId } }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Move pane to window") },
        text = {
            if (others.isEmpty()) {
                Text("This session has no other window. Move the pane to a new window instead.")
            } else {
                Column {
                    others.forEach { window ->
                        PlaceRow(window.displayTitle(titles), "${window.blocks.size} ${if (window.blocks.size == 1) "pane" else "panes"}") { onPick(window) }
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onClose) { Text("Cancel") } },
    )
}
