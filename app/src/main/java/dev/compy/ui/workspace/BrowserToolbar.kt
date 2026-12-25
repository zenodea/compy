package dev.compy.ui.workspace

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.compy.rex.BrowserCommand
import dev.compy.rex.ConnectionState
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
    var sending by remember(scope) { mutableStateOf(false) }

    fun current(terminal: GhosttyTerminal): Boolean {
        val view = controller.view(blockId) ?: return false
        return scope.isActive && controller.app.foreground.value && controller.app.selection.value == controller.selection &&
            controller.app.connections.value[connection.config.id] === connection && connection.state.value == ConnectionState.Connected &&
            controller.focusedBlockId == blockId && view.paneFocused && view.interactive && !view.inCopyMode &&
            connection.views.value[sessionId].isBrowserTarget(sessionId, blockId) && stream.sessionId == sessionId &&
            stream.state == TerminalSession.State.Live && !stream.childExited && stream.terminal === terminal
    }

    fun run(command: BrowserCommand) {
        if (sending) return
        val terminal = stream.terminal
        if (terminal == null || !current(terminal) || !terminal.browserReady(command)) {
            controller.showMessage("Waiting for the browser. Keep Renux open and the pane wide enough for its URL prompt.")
            return
        }
        sending = true
        connection.act(onError = {
            scope.launch {
                sending = false
                controller.showMessage("Browser input wasn't confirmed. Check the pane before trying again.")
            }
        }) { control ->
            withContext(Dispatchers.Main) {
                control.browserInput(sessionId, blockId, command) { current(terminal) && terminal.browserReady(command) }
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
}
