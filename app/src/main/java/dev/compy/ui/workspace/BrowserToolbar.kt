package dev.compy.ui.workspace

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.compy.rex.BrowserCommand
import dev.compy.rex.ConnectionState
import dev.compy.rex.browserAddress
import dev.compy.rex.browserInput
import dev.compy.rex.browserReady
import dev.compy.rex.isBrowserTarget
import dev.compy.rex.stream.TerminalSession
import dev.compy.term.GhosttyTerminal
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun BrowserToolbar(controller: WorkspaceController, blockId: String, modifier: Modifier = Modifier) {
    val connection = controller.connection
    val sessionId = controller.sessionId
    val stream = rememberTerminal(controller, blockId)
    val state by stream.liveState.collectAsStateWithLifecycle()
    val online by connection.state.collectAsStateWithLifecycle()
    val scope = key(controller, blockId, state, online) { rememberCoroutineScope() }
    var dialog by remember(scope) { mutableStateOf<GhosttyTerminal?>(null) }
    var sending by remember(scope) { mutableStateOf(false) }

    fun current(terminal: GhosttyTerminal): Boolean {
        val view = controller.view(blockId) ?: return false
        return scope.isActive && controller.app.foreground.value && controller.app.selection.value == controller.selection &&
            controller.app.connections.value[connection.config.id] === connection && connection.state.value == ConnectionState.Connected &&
            controller.focusedBlockId == blockId && view.paneFocused && view.interactive && !view.inCopyMode &&
            connection.views.value[sessionId].isBrowserTarget(sessionId, blockId) && stream.sessionId == sessionId &&
            stream.state == TerminalSession.State.Live && !stream.childExited && stream.terminal === terminal
    }

    fun run(command: BrowserCommand, address: String? = null) {
        if (sending) return
        val terminal = if (address == null) stream.terminal else dialog
        if (terminal == null || !current(terminal) || !terminal.browserReady(command)) {
            dialog = null
            controller.showMessage("Waiting for the browser. Keep Renux open and the pane wide enough for its URL prompt.")
            return
        }
        if (command == BrowserCommand.Open && address == null) {
            dialog = terminal
            return
        }
        sending = true
        connection.act(onError = {
            scope.launch {
                dialog = null
                sending = false
                controller.showMessage("Browser input wasn't confirmed. Check the pane before trying again.")
            }
        }) { control ->
            withContext(Dispatchers.Main) {
                control.browserInput(sessionId, blockId, terminal, command, address.orEmpty()) { current(terminal) }
                dialog = null
                sending = false
            }
        }
    }

    Row(
        modifier.fillMaxWidth().height(40.dp).background(MaterialTheme.colorScheme.surfaceContainer)
            .horizontalScroll(rememberScrollState()),
    ) {
        BarButton(Icons.AutoMirrored.Rounded.ArrowBack, "Back") { run(BrowserCommand.Back) }
        BarButton(Icons.AutoMirrored.Rounded.ArrowForward, "Forward") { run(BrowserCommand.Forward) }
        BarButton(Icons.Rounded.Refresh, "Reload") { run(BrowserCommand.Reload) }
        BarButton(Icons.Rounded.Link, "Open address") { run(BrowserCommand.Open) }
    }
    if (dialog != null) {
        var address by remember(dialog) { mutableStateOf("") }
        val valid = browserAddress(address)
        val submit = { if (valid) run(BrowserCommand.Open, address) }
        AlertDialog(
            onDismissRequest = { if (!sending) dialog = null },
            title = { Text("Open address in Renux") },
            text = {
                OutlinedTextField(
                    value = address,
                    onValueChange = { address = it },
                    label = { Text("HTTP or HTTPS address") },
                    placeholder = { Text("https://example.com") },
                    singleLine = true,
                    enabled = !sending,
                    isError = address.isNotEmpty() && !valid,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go),
                    keyboardActions = KeyboardActions(onGo = { submit() }),
                )
            },
            confirmButton = { TextButton(onClick = submit, enabled = valid && !sending) { Text("Open") } },
            dismissButton = { TextButton(onClick = { dialog = null }, enabled = !sending) { Text("Cancel") } },
        )
    }
}
