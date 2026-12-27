package dev.compy.ui.workspace

import androidx.compose.animation.Crossfade
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.compy.rex.BlockLaunch
import dev.compy.rex.WindowType
import dev.compy.ui.common.Motion
import dev.compy.ui.common.ProgramTile
import dev.compy.ui.common.RoundButton
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

@Composable
internal fun NewWindowButton(controller: WorkspaceController, onMessage: (String) -> Unit) {
    var open by remember(controller) { mutableStateOf(false) }
    RoundButton(Icons.Rounded.Add, "New window, hold for block types", onLongClick = { open = true }) {
        controller.connection.newWindow(controller.sessionId, onMessage)
    }
    if (open) BlockPicker(controller, onMessage, windowsOnly = true) { open = false }
}

private enum class Placement(val label: String) { Window("Window"), Right("Right"), Down("Down") }

private val blockRowHeight = 56.dp
private const val visibleRows = 6

@Composable
private fun BlockPlaceholders() {
    val tint = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.10f)
    Column(Modifier.fillMaxSize().semantics { contentDescription = "Loading block types" }) {
        repeat(visibleRows) { index ->
            Row(
                Modifier.fillMaxWidth().height(blockRowHeight),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Spacer(Modifier.size(28.dp).background(tint, RoundedCornerShape(8.dp)))
                Spacer(Modifier.fillMaxWidth(if (index % 2 == 0) 0.48f else 0.34f).height(12.dp)
                    .background(tint, RoundedCornerShape(6.dp)))
            }
        }
    }
}

@Composable
internal fun BlockPicker(controller: WorkspaceController, onMessage: (String) -> Unit, windowsOnly: Boolean = false, close: () -> Unit) {
    val connection = controller.connection
    val anchor = remember(controller) { controller.focusedBlockId }
    var placement by remember { mutableStateOf(Placement.Window) }
    var choices by remember(controller) { mutableStateOf<List<BlockLaunch>?>(null) }
    LaunchedEffect(controller) {
        try {
            choices = connection.availableBlocks()
        } catch (e: Exception) {
            currentCoroutineContext().ensureActive()
            close()
            onMessage(e.message ?: "Couldn’t load block types")
        }
    }
    AlertDialog(
        onDismissRequest = close,
        title = { Text(if (windowsOnly) "New window" else "New block") },
        text = {
            Column(Modifier.fillMaxWidth()) {
                if (!windowsOnly && anchor != null) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Placement.entries.forEach { option ->
                            FilterChip(placement == option, { placement = option }, label = { Text(option.label) })
                        }
                    }
                }
                // Reserve the same viewport while loading, capped by the dialog's available height.
                Crossfade(
                    targetState = choices,
                    modifier = Modifier.fillMaxWidth().height(blockRowHeight * visibleRows),
                    animationSpec = Motion.move(Motion.SHORT),
                    label = "Block choices",
                ) { blocks ->
                    when {
                        blocks == null -> BlockPlaceholders()
                        blocks.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            Text("No block types available")
                        }
                        else -> BlockChoices(blocks) { choice ->
                            close()
                            if (placement == Placement.Window || anchor == null) {
                                connection.newWindow(controller.sessionId, onMessage, choice, near = anchor)
                            } else {
                                connection.newSplit(controller.sessionId, anchor, placement == Placement.Right, launch = choice, onError = onMessage)
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = close) { Text("Cancel") } },
    )
}

@Composable
private fun BlockChoices(blocks: List<BlockLaunch>, onChoose: (BlockLaunch) -> Unit) {
    LazyColumn(Modifier.fillMaxSize()) {
        items(blocks, key = { it.type.flavor }) { choice ->
            Row(
                Modifier.fillMaxWidth().clickable { onChoose(choice) }
                    .heightIn(min = blockRowHeight).padding(vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                ProgramTile(emptyList(), type = choice.type)
                Column {
                    Text(choice.type.title, style = MaterialTheme.typography.titleSmall)
                    val note = when {
                        choice.viaTerminal -> "Launch in terminal"
                        choice.type == WindowType.Web -> "Requires Renux on the host"
                        else -> null
                    }
                    if (note != null) Text(note, style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}
