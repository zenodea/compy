package dev.compy.ui.insert

import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AttachFile
import androidx.compose.material.icons.automirrored.rounded.InsertDriveFile
import androidx.compose.material.icons.rounded.PhotoCamera
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.compy.rex.ServerConnection
import dev.compy.rex.agent.TranscriptFeed.Conversation
import dev.compy.system.InsertFiles
import dev.compy.system.isSharedContent
import dev.compy.system.RecentScreenshots
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import dev.compy.ui.common.CompyDropdownMenu
import dev.compy.ui.common.RoundButton
import dev.compy.ui.workspace.WorkspaceController

/**
 * Where photos and files go: straight into the pane [blockId], whose program gets their paths
 * typed as soon as they arrive, or onto the message being written in [conversation].
 */
data class InsertTarget(val blockId: String, val conversation: Conversation? = null) {
    /** InsertPickers saves this as one line, even if an identifier contains a newline. */
    fun encode() = if (conversation == null) "p:$blockId" else
        "c:" + Json.encodeToString(listOf(blockId, conversation.agent, conversation.id))

    companion object {
        fun decode(text: String?): InsertTarget? {
            if (text == null || text.length < 3) return null
            if (text.startsWith("p:")) return InsertTarget(text.substring(2))
            // Old m: picks have no conversation. Never redirect them to the terminal or a new chat.
            if (!text.startsWith("c:")) return null
            val parts = runCatching { Json.decodeFromString<List<String>>(text.substring(2)) }.getOrNull() ?: return null
            if (parts.size != 3 || parts.any { it.isBlank() }) return null
            return InsertTarget(parts[0], Conversation(parts[1], parts[2]))
        }
    }
}

/**
 * Gets photos and files from the phone into a session's panes, the same way from every place that
 * offers it: the menu, the command palette, the key bar, the agent chat, pasting
 * and the keyboard. The pickers themselves belong to the activity, see [InsertPickers].
 */
class Inserter internal constructor(private val controller: WorkspaceController, private val context: Context) {
    /** The screen's activity, which opens the pickers. Set while the screen is shown. */
    internal var activity: ComponentActivity? = null

    private val app get() = controller.app
    private val shrink get() = app.settings.value.shrinkPhotos

    fun canUpload(blockId: String) = controller.connection.views.value[controller.sessionId]?.isShell(blockId) == true

    private fun open(pick: InsertPickers.Pick, target: InsertTarget) {
        InsertPickers.launch(activity, pick, controller.connection.config.id, controller.sessionId, target)?.let(controller.showMessage)
    }

    /** Opens Android's photo picker, which needs no permission. */
    fun photos(target: InsertTarget) = open(InsertPickers.Pick.Photos, target)

    fun files(target: InsertTarget) = open(InsertPickers.Pick.Files, target)

    fun camera(target: InsertTarget) = open(InsertPickers.Pick.Camera, target)

    fun tray(target: InsertTarget): AttachmentTray = Trays.of(context, app.scope, controller.connection, controller.sessionId, target) { shrink }

    /** Sends [uris] to [target]. [temps] are Compy's own copies, by uri, deleted once sent. */
    fun deliver(target: InsertTarget, uris: List<Uri>, temps: Map<Uri, File> = emptyMap()) =
        insertInto(context, app.scope, { shrink }, controller.connection, controller.sessionId, target, uris, temps)

    /**
     * Pictures handed over by the keyboard, or pasted. The app they come from may stop letting
     * Compy read them at any moment, so they're copied first, while [keep] holds that right.
     */
    fun receive(target: InsertTarget, uris: List<Uri>, keep: Any? = null) {
        if (uris.isEmpty()) return
        if (uris.any { !it.isSharedContent() }) {
            controller.showMessage("Couldn't read that attachment")
            return
        }
        if (!canUpload(target.blockId)) {
            controller.showMessage("Files can only be uploaded to a shell pane")
            return
        }
        app.scope.launch(Dispatchers.Main) {
            val copies = LinkedHashMap<Uri, File>()
            try {
                withContext(Dispatchers.IO) {
                    uris.forEach { uri ->
                        val copy = InsertFiles.copyIn(context, uri, null)
                        copies[Uri.fromFile(copy)] = copy
                    }
                }
            } catch (e: CancellationException) {
                copies.values.forEach { it.delete() }
                throw e
            } catch (e: Exception) {
                copies.values.forEach { it.delete() }
                controller.showMessage("Couldn't read that")
                return@launch
            }
            // Held until the copy is made, since letting go of it can end the right to read it.
            java.lang.ref.Reference.reachabilityFence(keep)
            deliver(target, copies.keys.toList(), copies)
        }
    }

    /**
     * When the clipboard holds a picture or a file rather than text, such as a screenshot copied
     * from its preview or a file copied in a file manager, sends it to [target] like a picked one
     * and returns true.
     */
    fun pasteClipboardImage(target: InsertTarget): Boolean {
        val clip = runCatching { context.getSystemService(ClipboardManager::class.java).primaryClip }.getOrNull() ?: return false
        val files = (0 until clip.itemCount).mapNotNull { i ->
            val item = clip.getItemAt(i)
            // An item with text in it is pasted as text, as it always was.
            item.uri?.takeIf { item.text.isNullOrEmpty() && item.htmlText.isNullOrEmpty() }
        }.filter { uri ->
            // Only what is a file on the phone. A copied web address can arrive as a link too, and is text.
            uri.isSharedContent()
        }
        if (files.isEmpty()) return false
        receive(target, files, clip)
        return true
    }

    /** A screenshot that was used or turned down isn't offered again. */
    fun forgetSuggestion(uri: Uri) {
        if (uri !in Trays.forgotten) Trays.forgotten += uri
    }

    internal val suggestsScreenshots get() = app.settings
}

/**
 * Sends [uris] to [target] in [sessionId]: straight into the pane, or onto the message being
 * written to it. [temps] are Compy's own copies, by uri, deleted once sent.
 */
internal fun insertInto(
    context: Context,
    scope: CoroutineScope,
    shrink: () -> Boolean,
    connection: ServerConnection,
    sessionId: String,
    target: InsertTarget,
    uris: List<Uri>,
    temps: Map<Uri, File>,
) {
    if (uris.isEmpty()) return
    if (target.conversation != null) {
        Trays.of(context, scope, connection, sessionId, target, shrink).add(uris, temps)
    } else {
        Uploads.start(context, scope, shrink(), connection, sessionId, target.blockId, uris, uris.mapNotNull { temps[it] })
    }
}

/** A conversation's attachments outlast its screen, but never follow a pane into another chat. */
internal object Trays {
    private data class Key(val connection: ServerConnection, val sessionId: String, val target: InsertTarget)
    private val trays = HashMap<Key, AttachmentTray>()

    /** Screenshots not to suggest again. */
    val forgotten = mutableStateListOf<Uri>()

    fun of(context: Context, scope: CoroutineScope, connection: ServerConnection, sessionId: String, target: InsertTarget, shrink: () -> Boolean): AttachmentTray {
        requireNotNull(target.conversation)
        return trays.getOrPut(Key(connection, sessionId, target)) {
            AttachmentTray(context.applicationContext, scope, connection, sessionId, target.blockId, shrink)
        }
    }
}

/** The session screen's way to get photos and files into its panes. */
@Composable
fun rememberInserter(controller: WorkspaceController): Inserter {
    val context = LocalContext.current
    val activity = LocalActivity.current as? ComponentActivity
    val inserter = remember(controller) { Inserter(controller, context.applicationContext) }
    DisposableEffect(inserter, activity) {
        inserter.activity = activity
        onDispose { if (inserter.activity === activity) inserter.activity = null }
    }
    return inserter
}

/** The newest screenshot from the last few minutes, when suggesting them is on and Compy may look. */
@Composable
internal fun rememberRecentScreenshot(inserter: Inserter): RecentScreenshots.Shot? {
    val context = LocalContext.current
    val settings by inserter.suggestsScreenshots.collectAsStateWithLifecycle()
    val on = settings.suggestScreenshots
    var shot by remember { mutableStateOf<RecentScreenshots.Shot?>(null) }
    LaunchedEffect(on) {
        if (on) RecentScreenshots.updates(context).collect { shot = it } else shot = null
    }
    return shot?.takeIf { it.uri !in Trays.forgotten }
}

/**
 * The choices for adding a photo or file to [target]: a recent screenshot when there is one, the
 * photo picker, the camera, and any file.
 */
@Composable
fun AttachMenu(expanded: Boolean, onDismiss: () -> Unit, inserter: Inserter?, target: InsertTarget?) {
    CompyDropdownMenu(expanded, onDismissRequest = onDismiss) {
        val shot = if (expanded && inserter != null) rememberRecentScreenshot(inserter) else null
        if (shot != null && inserter != null && target != null) {
            val context = LocalContext.current
            var picture by remember(shot.uri) { mutableStateOf<ImageBitmap?>(null) }
            LaunchedEffect(shot.uri) { picture = withContext(Dispatchers.IO) { thumbnailOf(context, shot.uri, 96) } }
            DropdownMenuItem(
                text = { Text("Screenshot from ${RecentScreenshots.age(shot.takenAt)}") },
                leadingIcon = {
                    picture?.let { Image(it, null, Modifier.size(32.dp).clip(RoundedCornerShape(6.dp)), contentScale = ContentScale.Crop) }
                        ?: Icon(Icons.Rounded.PhotoLibrary, null)
                },
                onClick = {
                    onDismiss()
                    inserter.forgetSuggestion(shot.uri)
                    inserter.deliver(target, listOf(shot.uri))
                },
            )
        }
        DropdownMenuItem(
            text = { Text("Photo…") },
            leadingIcon = { Icon(Icons.Rounded.PhotoLibrary, null) },
            enabled = inserter != null && target != null,
            onClick = {
                onDismiss()
                if (inserter != null && target != null) inserter.photos(target)
            },
        )
        DropdownMenuItem(
            text = { Text("Take photo…") },
            leadingIcon = { Icon(Icons.Rounded.PhotoCamera, null) },
            enabled = inserter != null && target != null,
            onClick = {
                onDismiss()
                if (inserter != null && target != null) inserter.camera(target)
            },
        )
        DropdownMenuItem(
            text = { Text("File…") },
            leadingIcon = { Icon(Icons.AutoMirrored.Rounded.InsertDriveFile, null) },
            enabled = inserter != null && target != null,
            onClick = {
                onDismiss()
                if (inserter != null && target != null) inserter.files(target)
            },
        )
    }
}

/** A paperclip that opens [AttachMenu], for the agent chat. */
@Composable
fun AttachButton(inserter: Inserter?, target: InsertTarget?, modifier: Modifier = Modifier, enabled: Boolean = true) {
    var open by remember { mutableStateOf(false) }
    val scheme = MaterialTheme.colorScheme
    val available = enabled && inserter != null && target != null
    androidx.compose.foundation.layout.Box(modifier) {
        RoundButton(
            Icons.Rounded.AttachFile, "Add a photo or file", size = 44.dp, iconRotation = 38f,
            containerColor = scheme.primary.copy(alpha = 0.14f).compositeOver(scheme.surfaceContainerHigh),
            tint = if (available) scheme.onPrimaryContainer else scheme.onSurfaceVariant,
        ) { if (available) open = true }
        AttachMenu(open, { open = false }, inserter, target)
    }
}
