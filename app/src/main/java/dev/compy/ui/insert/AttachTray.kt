package dev.compy.ui.insert

import android.content.Context
import android.graphics.ImageDecoder
import android.net.Uri
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.InsertDriveFile
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.compy.rex.files.HeldUpload
import dev.compy.rex.RexError
import dev.compy.rex.ServerConnection
import dev.compy.rex.SideControl
import dev.compy.system.RecentScreenshots
import dev.compy.system.mimeOf
import dev.compy.system.uploadFiles
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import dev.compy.ui.common.motion
import dev.compy.ui.workspace.WorkspaceController

/** A photo or file added to a message, on its way to the pane's machine while the message is written. */
class Attachment internal constructor(val uri: Uri, internal val temp: File?) {
    sealed interface State {
        /** Its bytes are on their way. */
        data object Sending : State

        /** Every byte is there, and its path is typed when the message is sent. */
        data object Ready : State

        /** It couldn't be sent ahead, and goes when the message is sent instead. */
        data object Later : State
        data class Failed(val message: String) : State
    }

    val key = nextKey++
    var name by mutableStateOf(uri.lastPathSegment?.substringAfterLast('/').orEmpty())
        internal set
    var thumbnail by mutableStateOf<ImageBitmap?>(null)
        internal set
    var sent by mutableLongStateOf(0L)
        internal set
    var total by mutableLongStateOf(0L)
        internal set
    var state by mutableStateOf<State>(State.Sending)
        internal set
    internal var held: HeldUpload? = null
    internal var job: Job? = null

    private companion object {
        var nextKey = 0L
    }
}

/**
 * The photos and files added to a pane's chat. Each is sent as soon as it's added,
 * all but the very end, so sending the message
 * doesn't wait on the bytes. Rex types a file's path when its end arrives, so the ends go when the
 * message is sent, one after another, and the message's words follow the paths: the agent gets
 * them as one message, just as if the files had been dropped on the terminal before typing.
 *
 * Held files belong to a second connection, which closes once the tray is empty again. A file that
 * couldn't be sent ahead, or whose connection dropped, is sent whole when the message goes.
 */
class AttachmentTray internal constructor(
    private val context: Context,
    private val scope: CoroutineScope,
    val connection: ServerConnection,
    val sessionId: String,
    val blockId: String,
    private val shrink: () -> Boolean,
) {
    val items = mutableStateListOf<Attachment>()

    /** True while finishing a message's files, when they can't be removed. */
    var delivering by mutableStateOf(false)
        private set

    private var side: SideControl? = null
    private val sideLock = Mutex()

    fun add(uris: List<Uri>, temps: Map<Uri, File> = emptyMap()) {
        // Delivery walks a snapshot. A picker or keyboard copy finishing now belongs to the next draft.
        uris.forEach { uri ->
            val item = Attachment(uri, temps[uri])
            items += item
            item.job = scope.launch(Dispatchers.Main) { prepare(item) }
        }
    }

    private suspend fun prepare(item: Attachment) {
        item.thumbnail = withContext(Dispatchers.IO) { thumbnailOf(context, item.uri) }
        val file = try {
            uploadFiles(context, listOf(item.uri), shrink()).single()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            item.state = Attachment.State.Failed(uploadProblem(e, "this file"))
            return
        }
        item.name = file.name
        item.total = file.size
        try {
            val progress = ProgressThrottle { item.sent = it }
            var sent = 0L
            val held = HeldUpload.begin(openSide(), sessionId, blockId, file) { n ->
                sent += n
                progress.offer(sent)
            }
            item.held = held
            item.sent = item.total
            item.state = Attachment.State.Ready
        } catch (e: CancellationException) {
            runCatching { file.discard() }
            throw e
        } catch (e: Exception) {
            // Opening the side connection or getting a ticket can fail before the stream owns the copy.
            runCatching { file.discard() }
            item.sent = 0
            item.state = Attachment.State.Later
        }
    }

    private suspend fun openSide(): SideControl = sideLock.withLock {
        side ?: connection.openSide(0, onClosed = { side = null }).also { side = it }
    }

    private fun closeSideIfIdle() {
        if (items.isNotEmpty()) return
        side?.close()
        side = null
    }

    fun remove(item: Attachment) {
        if (delivering) return
        item.job?.cancel()
        item.held?.cancel()
        item.temp?.delete()
        items.remove(item)
        closeSideIfIdle()
    }

    fun clear() = items.toList().forEach(::remove)

    /**
     * Sends what the tray holds into the pane, in order: Rex types each path when its file ends.
     * Returns once every path is typed, so the message can follow. Throws a [RexError] meant for
     * people when one couldn't be sent, leaving it and those after it in the tray.
     */
    suspend fun deliver(verifyConversation: suspend () -> Unit) {
        if (items.isEmpty()) return
        delivering = true
        try {
            for (item in items.toList()) {
                item.job?.join()
                (item.state as? Attachment.State.Failed)?.let { throw RexError("upload_failed", it.message, 0) }
                val held = item.held
                if (held != null && held.isAlive) {
                    verifyConversation()
                    try {
                        held.finish()
                    } catch (e: RexError) {
                        // Sent whole when the message is sent again.
                        item.held = null
                        item.state = Attachment.State.Later
                        throw RexError(e.code, uploadProblem(e, item.name.ifEmpty { "this file" }), e.status)
                    }
                } else {
                    held?.cancel()
                    sendWhole(item, verifyConversation)
                }
                item.temp?.delete()
                items.remove(item)
            }
        } finally {
            delivering = false
            closeSideIfIdle()
        }
    }

    private suspend fun sendWhole(item: Attachment, verifyConversation: suspend () -> Unit) {
        item.state = Attachment.State.Sending
        item.sent = 0
        try {
            val files = uploadFiles(context, listOf(item.uri), shrink())
            item.total = files.sumOf { it.size }
            val progress = ProgressThrottle { item.sent = it }
            connection.upload(sessionId, blockId, files, beforeFinish = verifyConversation) { sent, _ -> progress.offer(sent) }
        } catch (e: CancellationException) {
            item.state = Attachment.State.Later
            throw e
        } catch (e: Exception) {
            val message = uploadProblem(e, item.name.ifEmpty { "this file" })
            // A file that can't be read stays marked until it's taken out. Anything else is tried
            // again when the message is sent again.
            val unreadable = e is java.io.FileNotFoundException || e is SecurityException
            item.state = if (unreadable) Attachment.State.Failed(message) else Attachment.State.Later
            throw RexError("upload_failed", message, 0)
        }
    }
}

/** A moment for a program to take in typed paths, such as an agent turning one into a picture, before the words. */
internal const val PATHS_SETTLE_MS = 400L

/**
 * Sends a message with the files in [tray] to its pane: their paths are typed first, each once it
 * has arrived, then [text], then Enter when [enter]. When a file can't be sent, says so and sends
 * nothing more, so the message can be sent again.
 */
internal suspend fun sendComposedMessage(
    controller: WorkspaceController,
    blockId: String,
    tray: AttachmentTray?,
    text: String,
    enter: Boolean,
    verifyConversation: suspend () -> Unit,
): Boolean {
    val connection = controller.connection
    try {
        if (tray?.delivering == true) return false
        val attachments = tray?.items?.toList().orEmpty()
        if (text.isEmpty() && attachments.isEmpty()) return false
        // Keep the same connection and pane reservation from the first file through Enter.
        connection.sendMessage(controller.sessionId, blockId, text, enter, beforeEnter = verifyConversation) {
            // Attaching to the session can suspend. Never send a different set of files or a bare Enter.
            if (tray?.items?.toList().orEmpty() != attachments) {
                throw RexError("attachments_changed", "Attachments changed. Check your message and send again.", 0)
            }
            if (tray != null && attachments.isNotEmpty()) {
                tray.deliver(verifyConversation)
                delay(PATHS_SETTLE_MS)
            }
            if (text.isNotEmpty()) verifyConversation()
        }
    } catch (e: TimeoutCancellationException) {
        controller.showMessage("The server took too long to answer. Check the pane before trying again.")
        return false
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        controller.showMessage(e.message ?: "Couldn't send that")
        return false
    }
    return true
}

/** A small picture of what [uri] shows, or null when it isn't a picture Android can read. */
internal fun thumbnailOf(context: Context, uri: Uri, side: Int = 192): ImageBitmap? = runCatching {
    val name = uri.lastPathSegment.orEmpty()
    val mime = mimeOf(context, uri, name)
    if (mime != null && !mime.startsWith("image/")) return null
    val source = if (uri.scheme == "file") ImageDecoder.createSource(File(uri.path ?: return null)) else ImageDecoder.createSource(context.contentResolver, uri)
    ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
        val w = info.size.width
        val h = info.size.height
        val scale = side.toFloat() / maxOf(1, minOf(w, h))
        if (scale < 1f) decoder.setTargetSize(maxOf(1, (w * scale).toInt()), maxOf(1, (h * scale).toInt()))
        decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
    }.asImageBitmap()
}.getOrNull()

/**
 * The tray above a message box: a thumbnail for each photo or file, with a ring while it's on its
 * way and a cross to take it out, like a messaging app. A recent screenshot shows faded with a
 * plus, to add in one tap.
 */
@Composable
fun AttachmentRow(tray: AttachmentTray, inserter: Inserter?, modifier: Modifier = Modifier) {
    val suggestion = inserter?.let { rememberRecentScreenshot(it) }
    val shot = suggestion.takeIf { s -> s != null && tray.items.none { it.uri == s.uri } }
    if (tray.items.isEmpty() && shot == null) return
    val single = tray.items.size == 1 && shot == null
    LazyRow(
        modifier.fillMaxWidth().animateContentSize(motion()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        items(tray.items, key = { it.key }) { item ->
            // Leave the next chip in view so it's clear there's more to scroll to.
            AttachmentChip(item, !tray.delivering, Modifier.fillParentMaxWidth(if (single) 1f else 0.84f)) { tray.remove(item) }
        }
        if (shot != null && inserter != null) item {
            SuggestedShot(shot, onAdd = {
                inserter.forgetSuggestion(shot.uri)
                tray.add(listOf(shot.uri))
            }, onDismiss = { inserter.forgetSuggestion(shot.uri) })
        }
    }
}

@Composable
private fun AttachmentChip(item: Attachment, enabled: Boolean, modifier: Modifier, onRemove: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val state = item.state
    val failed = state as? Attachment.State.Failed
    val name = item.name.ifBlank { "Attachment" }
    val background = if (failed != null) scheme.errorContainer else
        scheme.primary.copy(alpha = 0.12f).compositeOver(scheme.surfaceContainer)
    val foreground = if (failed != null) scheme.onErrorContainer else scheme.onSurface
    Row(
        modifier.background(background, RoundedCornerShape(16.dp)).padding(start = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        val picture = item.thumbnail
        when {
            failed != null -> Icon(Icons.Rounded.ErrorOutline, failed.message, Modifier.size(22.dp), tint = foreground)
            picture != null -> Image(picture, null, Modifier.size(32.dp).clip(RoundedCornerShape(8.dp)), contentScale = ContentScale.Crop)
            else -> Icon(Icons.AutoMirrored.Rounded.InsertDriveFile, null, Modifier.size(20.dp), tint = scheme.onPrimaryContainer)
        }
        Text(name, Modifier.weight(1f), style = MaterialTheme.typography.labelLarge, maxLines = 1,
            overflow = TextOverflow.Ellipsis, color = foreground)
        val total = item.total
        if (state == Attachment.State.Sending) {
            val ring = Modifier.size(18.dp).semantics { contentDescription = "Uploading $name" }
            if (total > 0) {
                CircularProgressIndicator(
                    progress = { (item.sent.toFloat() / total).coerceIn(0f, 1f) },
                    modifier = ring, strokeWidth = 2.dp,
                )
            } else {
                CircularProgressIndicator(ring, strokeWidth = 2.dp)
            }
        } else if (failed == null) {
            Text(byteSize(total), style = MaterialTheme.typography.bodySmall, maxLines = 1, color = scheme.onSurfaceVariant)
        }
        IconButton(onClick = onRemove, enabled = enabled) {
            Icon(Icons.Rounded.Close, "Remove $name", Modifier.size(18.dp), tint = foreground)
        }
    }
}

@Composable
private fun SuggestedShot(shot: RecentScreenshots.Shot, onAdd: () -> Unit, onDismiss: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val context = androidx.compose.ui.platform.LocalContext.current
    var picture by androidx.compose.runtime.remember(shot.uri) { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(shot.uri) { picture = withContext(Dispatchers.IO) { thumbnailOf(context, shot.uri) } }
    Box(Modifier.size(64.dp)) {
        Box(
            Modifier
                .padding(top = 6.dp, end = 6.dp)
                .size(58.dp)
                .clip(RoundedCornerShape(12.dp))
                .border(1.5.dp, scheme.primary, RoundedCornerShape(12.dp))
                .clickable(onClick = onAdd)
                .semantics { contentDescription = "Add the screenshot from ${RecentScreenshots.age(shot.takenAt)}" },
            contentAlignment = Alignment.Center,
        ) {
            picture?.let { Image(it, null, Modifier.fillMaxSize().alpha(0.55f), contentScale = ContentScale.Crop) }
            Box(Modifier.size(26.dp).clip(CircleShape).background(scheme.primary), contentAlignment = Alignment.Center) {
                Icon(Icons.Rounded.Add, null, Modifier.size(18.dp), tint = scheme.onPrimary)
            }
        }
        Box(
            Modifier
                .align(Alignment.TopEnd)
                .size(22.dp)
                .clip(CircleShape)
                .background(scheme.surfaceContainerHighest)
                .border(1.5.dp, scheme.surface, CircleShape)
                .clickable(onClick = onDismiss)
                .semantics { contentDescription = "Don't suggest this screenshot" },
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.Rounded.Close, null, Modifier.size(14.dp), tint = scheme.onSurfaceVariant)
        }
    }
}
