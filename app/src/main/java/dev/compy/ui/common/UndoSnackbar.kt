package dev.compy.ui.common

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.key
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.IntOffset
import dev.compy.AppState
import dev.compy.Selection
import dev.compy.rex.ServerConnection
import dev.compy.rex.UndoClose
import kotlinx.coroutines.withTimeoutOrNull

/** A swipe dismisses just this message, never its action or the next message in the queue. */
@Composable
internal fun CompySnackbarHost(state: SnackbarHostState, modifier: Modifier = Modifier) {
    SnackbarHost(state, modifier) { data ->
        key(data) {
            SwipeToDismissBox(
                state = rememberSwipeToDismissBoxState(),
                backgroundContent = {},
                onDismiss = { data.dismiss() },
            ) {
                val scheme = MaterialTheme.colorScheme
                Snackbar(data, containerColor = scheme.surfaceContainerHighest, contentColor = scheme.onSurface,
                    actionColor = scheme.primary, actionContentColor = scheme.primary, dismissActionContentColor = scheme.onSurfaceVariant)
            }
        }
    }
}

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
    if (result == SnackbarResult.ActionPerformed) undoClose(app, connection, onMessage, closed)
}

/** Reopens what was closed last on [connection], and shows its session if it's another one. */
internal fun undoClose(app: AppState, connection: ServerConnection, onMessage: (String) -> Unit, closed: UndoClose.Closed? = null) {
    connection.undo.undo(onMessage, closed) { reopened ->
        val selected = app.selection.value
        if (selected?.serverId != connection.config.id || selected.sessionId != reopened.sessionId) {
            app.requestOpen(Selection(connection.config.id, reopened.sessionId))
        }
    }
}

/**
 * How far above the bottom of the screen snackbars sit. The workspace sets it to the top of its
 * keys and tabs while it is on screen, so Undo and every other message lands just above them and
 * never over a key. Zero puts snackbars in their usual place.
 */
internal class SnackbarLift {
    var px by mutableIntStateOf(0)
}

internal val LocalSnackbarLift = staticCompositionLocalOf { SnackbarLift() }

/** Lifts a snackbar host, already clear of the navigation bar, to sit above [lift]. */
@Composable
internal fun Modifier.aboveWorkspaceBars(lift: SnackbarLift): Modifier {
    val navigation = WindowInsets.navigationBars
    // Read while placing, so a keyboard sliding in moves the snackbar without recomposing it.
    return offset { IntOffset(0, -(lift.px - navigation.getBottom(this)).coerceAtLeast(0)) }
}
