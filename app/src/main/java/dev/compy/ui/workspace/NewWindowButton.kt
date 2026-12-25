package dev.compy.ui.workspace

import androidx.compose.foundation.layout.Box
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import dev.compy.rex.WindowType
import dev.compy.ui.common.CompyDropdownMenu
import dev.compy.ui.common.RoundButton
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** A tap keeps the shell shortcut. Only ask for the host's supported types on a hold. */
@Composable
internal fun NewWindowButton(controller: WorkspaceController, onMessage: (String) -> Unit) {
    val connection = controller.connection
    var open by remember(controller) { mutableStateOf(false) }
    Box {
        RoundButton(
            Icons.Rounded.Add, "New window, hold for window types",
            onLongClick = { open = true },
        ) { connection.newWindow(controller.sessionId, onMessage) }
        if (open) {
            var types by remember { mutableStateOf<List<WindowType>?>(null) }
            LaunchedEffect(connection) {
                try {
                    types = connection.availableWindowTypes()
                } catch (e: Exception) {
                    currentCoroutineContext().ensureActive()
                    open = false
                    onMessage(e.message ?: "Couldn’t load window types")
                }
            }
            CompyDropdownMenu(true, onDismissRequest = { open = false }) {
                val available = types
                if (available.isNullOrEmpty()) {
                    DropdownMenuItem(enabled = false, onClick = {}, text = {
                        Text(if (available == null) "Loading window types…" else "No window types available")
                    })
                }
                available.orEmpty().forEach { type ->
                    DropdownMenuItem(text = { Text(type.title) }, onClick = {
                        open = false
                        connection.newWindow(controller.sessionId, onMessage, type)
                    })
                }
            }
        }
    }
}
