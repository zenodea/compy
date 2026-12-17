package dev.compy.ui

import android.content.Context
import android.net.Uri
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Upload
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.compy.rex.ConnectionState
import dev.compy.rex.RexError
import dev.compy.rex.ServerConnection
import dev.compy.system.uploadFiles
import dev.compy.rex.UploadFile
import dev.compy.system.mimeOf
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.io.FileNotFoundException
import java.util.Locale

/** A group of photos or files on its way to a pane, which Rex types the paths of once they've arrived. */
class UploadBatch internal constructor(
    val connection: ServerConnection,
    val sessionId: String,
    val blockId: String,
    internal val uris: List<Uri>,
    /** Compy's own copies, such as a photo just taken, deleted once the batch is over. */
    internal val temps: List<File>,
) {
    sealed interface State {
        data object Preparing : State
        data object Sending : State
        data object Sent : State
        data class Failed(val message: String) : State
    }

    val id = nextId++
    var label by mutableStateOf(if (uris.size == 1) "a file" else "${uris.size} files")
        internal set
    var sent by mutableLongStateOf(0L)
        internal set
    var total by mutableLongStateOf(0L)
        internal set
    var state by mutableStateOf<State>(State.Preparing)
        internal set
    internal var job: Job? = null

    private companion object {
        var nextId = 0L
    }
}

/**
 * Photos and files being sent straight to panes, kept here rather than on a screen so they carry
 * on while pickers come and go and the person moves around the app. Only touched on the main thread.
 */
object Uploads {
    val batches = mutableStateListOf<UploadBatch>()

    /** How long a finished batch stays on screen to say it arrived. */
    private const val SENT_SHOWN_MS = 2500L
    private const val CONNECT_WAIT_MS = 15_000L

    fun start(
        context: Context,
        scope: CoroutineScope,
        shrink: Boolean,
        connection: ServerConnection,
        sessionId: String,
        blockId: String,
        uris: List<Uri>,
        temps: List<File> = emptyList(),
    ) {
        if (uris.isEmpty()) return
        val batch = UploadBatch(connection, sessionId, blockId, uris, temps)
        batches += batch
        run(context.applicationContext, scope, shrink, batch)
    }

    private fun run(context: Context, scope: CoroutineScope, shrink: Boolean, batch: UploadBatch) {
        batch.state = UploadBatch.State.Preparing
        batch.sent = 0
        batch.job = scope.launch(Dispatchers.Main) {
            try {
                val files = uploadFiles(context, batch.uris, shrink)
                batch.label = batchLabel(context, batch.uris, files)
                batch.total = files.sumOf { it.size }
                batch.state = UploadBatch.State.Sending
                // A picker that answers after Android ended the app arrives before the app has
                // connected again, so give the connection a moment rather than failing at once.
                withTimeoutOrNull(CONNECT_WAIT_MS) { batch.connection.state.first { it == ConnectionState.Connected } }
                val progress = ProgressThrottle { sent -> batch.sent = sent }
                batch.connection.upload(batch.sessionId, batch.blockId, files) { sent, _ -> progress.offer(sent) }
                batch.sent = batch.total
                batch.state = UploadBatch.State.Sent
                deleteTemps(batch)
                delay(SENT_SHOWN_MS)
                batches.remove(batch)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                batch.state = UploadBatch.State.Failed(uploadProblem(e, batch.label))
            }
        }
    }

    fun cancel(batch: UploadBatch) {
        batch.job?.cancel()
        batches.remove(batch)
        deleteTemps(batch)
    }

    fun retry(context: Context, scope: CoroutineScope, shrink: Boolean, batch: UploadBatch) {
        if (batch.state !is UploadBatch.State.Failed) return
        run(context.applicationContext, scope, shrink, batch)
    }

    private fun deleteTemps(batch: UploadBatch) {
        batch.temps.forEach { runCatching { it.delete() } }
    }
}

/**
 * Passes on bytes sent no more than every tenth of a second, plus the last. The upload reports
 * every 64 KB, and redrawing that often would slow the phone while it sends.
 */
internal class ProgressThrottle(private val onUpdate: (Long) -> Unit) {
    @Volatile private var lastAt = 0L

    fun offer(sent: Long) {
        val now = System.nanoTime()
        if (now - lastAt < 100_000_000L) return
        lastAt = now
        onUpdate(sent)
    }
}

/** "photo.jpg", "3 photos" or "3 files". */
private fun batchLabel(context: Context, uris: List<Uri>, files: List<UploadFile>): String = when {
    files.size == 1 -> files[0].name
    files.zip(uris).all { (file, uri) -> mimeOf(context, uri, file.name)?.startsWith("image/") == true } -> "${files.size} photos"
    else -> "${files.size} files"
}

/** What went wrong with an upload, said for people. */
internal fun uploadProblem(e: Exception, label: String): String = when (e) {
    // What the phone's network said is no help, such as "Software caused connection abort".
    is RexError -> if (e.code == "closed") "The connection dropped while sending $label" else e.message ?: "The upload didn't finish"
    is FileNotFoundException, is SecurityException -> "Couldn't read $label. It may have been moved or deleted."
    else -> "Couldn't send $label" + (e.message?.takeIf { it.isNotBlank() }?.let { ": $it" } ?: "")
}

/** "4.8 MB", "320 KB" or "12 bytes". */
internal fun byteSize(bytes: Long): String = when {
    bytes >= 1_000_000_000 -> String.format(Locale.US, "%.1f GB", bytes / 1e9)
    bytes >= 1_000_000 -> String.format(Locale.US, "%.1f MB", bytes / 1e6)
    bytes >= 1_000 -> "${bytes / 1_000} KB"
    else -> "$bytes bytes"
}

/** "1.2 of 4.8 MB": sent of total, in the total's unit. */
internal fun progressText(sent: Long, total: Long): String {
    val whole = byteSize(total)
    val unit = whole.substringAfter(' ')
    val part = when (unit) {
        "GB" -> String.format(Locale.US, "%.1f", sent / 1e9)
        "MB" -> String.format(Locale.US, "%.1f", sent / 1e6)
        "KB" -> "${sent / 1_000}"
        else -> "$sent"
    }
    return "$part of $whole"
}

/**
 * The uploads going to this session's panes, as small cards above the key bar: how far along each
 * is, a cross to stop it, and what went wrong with a way to try again. Typing carries on meanwhile.
 */
@Composable
fun UploadStrip(controller: WorkspaceController, modifier: Modifier = Modifier) {
    val mine = Uploads.batches.filter { it.connection === controller.connection && it.sessionId == controller.sessionId }
    Column(modifier.fillMaxWidth().animateContentSize(motion())) {
        mine.forEach { batch ->
            key(batch.id) { UploadCard(controller, batch) }
        }
    }
}

@Composable
private fun UploadCard(controller: WorkspaceController, batch: UploadBatch) {
    val scheme = MaterialTheme.colorScheme
    val state = batch.state
    val failed = state as? UploadBatch.State.Failed
    val context = androidx.compose.ui.platform.LocalContext.current
    val visible = remember { androidx.compose.animation.core.MutableTransitionState(false) }.apply { targetState = true }
    AnimatedVisibility(
        visible,
        enter = expandVertically(motion()) + fadeIn(motion(MOTION_SHORT)),
        exit = shrinkVertically(motion()) + fadeOut(motion(MOTION_SHORT)),
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 3.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(if (failed != null) scheme.errorContainer else scheme.surfaceContainerHigh)
                .padding(start = 12.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            val tint = if (failed != null) scheme.onErrorContainer else scheme.onSurfaceVariant
            Icon(
                when (state) {
                    UploadBatch.State.Sent -> Icons.Rounded.CheckCircle
                    is UploadBatch.State.Failed -> Icons.Rounded.ErrorOutline
                    else -> Icons.Rounded.Upload
                },
                null,
                Modifier.size(18.dp),
                tint = if (state == UploadBatch.State.Sent) scheme.primary else tint,
            )
            Column(Modifier.weight(1f)) {
                Text(
                    when (state) {
                        UploadBatch.State.Preparing -> "Getting ${batch.label} ready…"
                        UploadBatch.State.Sending -> "Sending ${batch.label}"
                        UploadBatch.State.Sent -> "Sent ${batch.label}"
                        is UploadBatch.State.Failed -> state.message
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = if (failed != null) scheme.onErrorContainer else scheme.onSurface,
                    maxLines = if (failed != null) 3 else 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (state == UploadBatch.State.Sending || state == UploadBatch.State.Preparing) {
                    val total = batch.total
                    if (state == UploadBatch.State.Sending && total > 0) {
                        Text(
                            progressText(batch.sent, total),
                            style = MaterialTheme.typography.labelSmall,
                            color = scheme.onSurfaceVariant,
                        )
                        LinearProgressIndicator(
                            progress = { (batch.sent.toFloat() / total).coerceIn(0f, 1f) },
                            modifier = Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 2.dp),
                        )
                    } else {
                        LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 2.dp))
                    }
                }
            }
            if (failed != null) {
                TextButton(onClick = {
                    val app = controller.app
                    Uploads.retry(context, app.scope, app.settings.value.shrinkPhotos, batch)
                }) { Text("Try again", color = scheme.onErrorContainer) }
            }
            if (state != UploadBatch.State.Sent) {
                RoundButton(
                    Icons.Rounded.Close,
                    if (failed != null) "Dismiss" else "Stop sending",
                    size = 32.dp,
                    filled = false,
                    tint = tint,
                ) { Uploads.cancel(batch) }
            }
        }
    }
}
