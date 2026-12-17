package dev.compy.ui

import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import dev.compy.AppState
import dev.compy.Selection
import dev.compy.rex.ServerConnection
import dev.compy.rex.UndoClose
import kotlinx.coroutines.withTimeoutOrNull

/** Long enough to read and reach for, short enough not to sit over the keys. */
private const val UNDO_SHOWN_MS = 8_000L

/**
 * Says what was just closed, with Undo, for a few seconds. A newer close takes its place rather
 * than waiting in line behind it. Undo close in the palette still works after it's gone.
 */
internal suspend fun offerUndo(
    app: AppState,
    connection: ServerConnection,
    closed: UndoClose.Closed,
    snackbars: SnackbarHostState,
    onMessage: (String) -> Unit,
) {
    snackbars.currentSnackbarData?.dismiss()
    val result = withTimeoutOrNull(UNDO_SHOWN_MS) {
        snackbars.showSnackbar(closed.text, actionLabel = "Undo", duration = SnackbarDuration.Indefinite)
    }
    if (result == SnackbarResult.ActionPerformed) undoClose(app, connection, onMessage)
}

/** Reopens what was closed last on [connection], and shows its session if it's another one. */
internal fun undoClose(app: AppState, connection: ServerConnection, onMessage: (String) -> Unit) {
    connection.undo.undo(onMessage) { reopened ->
        val selected = app.selection.value
        if (selected?.serverId != connection.config.id || selected.sessionId != reopened.sessionId) {
            app.requestOpen(Selection(connection.config.id, reopened.sessionId))
        }
    }
}
