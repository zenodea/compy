package dev.compy.ui.chat

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.compy.ui.workspace.WorkspaceController
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/** A separate answer so a question can never consume the next message's draft or attachments. */
@Composable
internal fun ChatQuestion(controller: WorkspaceController, blockId: String, report: String, question: String, close: () -> Unit) {
    var answer by remember(report) { mutableStateOf("") }
    var sending by remember(report) { mutableStateOf(false) }
    var error by remember(report) { mutableStateOf<String?>(null) }
    AlertDialog(
        onDismissRequest = { if (!sending) close() },
        title = { Text("Answer in chat") },
        text = {
            Column {
                Text(question, Modifier.heightIn(max = 160.dp).verticalScroll(rememberScrollState()))
                TextField(answer, { answer = it }, Modifier.fillMaxWidth(), enabled = !sending,
                    label = { Text("Your answer") }, maxLines = 4)
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        },
        dismissButton = { TextButton(onClick = close, enabled = !sending) { Text("Cancel") } },
        confirmButton = {
            TextButton(enabled = !sending && answer.isNotBlank() && error == null, onClick = {
                sending = true
                // Leaving chat must not cancel Enter after the answer has been pasted.
                controller.app.scope.launch(Dispatchers.Main.immediate) {
                    try {
                        // As for notification replies, re-check the exact question on the live socket before typing.
                        controller.connection.sendNotificationReply(controller.sessionId, blockId, answer.trim(), report) {}
                        close()
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        error = e.message ?: "Check the terminal before trying again."
                    } finally {
                        sending = false
                    }
                }
            }) { Text(if (sending) "Sending…" else "Send") }
        },
    )
}
