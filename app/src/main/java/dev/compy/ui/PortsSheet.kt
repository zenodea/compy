package dev.compy.ui

import android.content.Context
import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.OpenInBrowser
import androidx.compose.material.icons.rounded.SettingsEthernet
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.compy.rex.ForwardInfo
import dev.compy.rex.ForwardState
import dev.compy.rex.ForwardTarget
import dev.compy.rex.PortsReply
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import dev.compy.ui.common.LocalHaptics
import dev.compy.ui.common.Motion
import dev.compy.ui.common.RoundButton
import dev.compy.ui.workspace.WorkspaceController

/**
 * Forwards [target] from this session's machine to this phone, or reuses the forward already
 * doing it, and opens [target]'s link through it in the browser.
 */
internal fun WorkspaceController.forwardAndOpen(context: Context, target: ForwardTarget) {
    val forwards = connection.forwards
    val known = forwards.find(sessionId, target)
    if (known != null) {
        // Even one that is reconnecting: its connections wait for the tunnel to come back.
        openInBrowser(context, target.localLink(known.localPort))
        return
    }
    app.scope.launch(Dispatchers.Main) {
        val forward = try {
            forwards.open(sessionId, target)
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            showMessage(e.message ?: "Couldn't forward port ${target.port}")
            return@launch
        }
        showMessage(
            if (forward.localPort == target.port) "Forwarding port ${target.port}"
            else "Forwarding port ${target.port} to ${forward.localPort} on this phone, since ${target.port} was taken",
        )
        openInBrowser(context, target.localLink(forward.localPort))
    }
}

private fun WorkspaceController.openInBrowser(context: Context, url: String) {
    runCatching {
        context.startActivity(Intent(Intent.ACTION_VIEW, url.toUri()).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }.onFailure { showMessage("No app can open that link") }
}

/**
 * Sends links tapped in [content], such as an agent's chat, through [WorkspaceController.openLink],
 * so that one to the pane's own machine opens through a forward like a link in the terminal does.
 */
@Composable
fun ForwardingLinks(controller: WorkspaceController, blockId: String, content: @Composable () -> Unit) {
    val handler = remember(controller, blockId) {
        object : UriHandler {
            override fun openUri(uri: String) = controller.openLink(blockId, uri)
        }
    }
    CompositionLocalProvider(LocalUriHandler provides handler, content = content)
}

/** A line saying what a server's forwards are doing, or null when it has none. */
internal fun forwardSummary(forwards: List<ForwardInfo>): String? {
    if (forwards.isEmpty()) return null
    val ports = forwards.map { it.target.port }.distinct().sorted()
    val what = if (ports.size == 1) "Forwarding port ${ports[0]}" else "Forwarding ports ${ports.take(4).joinToString(", ")}" + if (ports.size > 4) "…" else ""
    return if (forwards.any { it.state is ForwardState.Reconnecting }) "$what, reconnecting…" else what
}

/**
 * Forward Port… and Close Port Forward…: the ports that programs in this session's terminals
 * listen on, a field for any other, and the forwards already running with ways to open, copy and
 * stop each one.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PortsSheet(controller: WorkspaceController, onClose: () -> Unit) {
    val context = LocalContext.current
    val connection = controller.connection
    val sessionId = controller.sessionId
    val forwards by connection.forwards.forwards.collectAsStateWithLifecycle()
    val here = forwards.filter { it.sessionId == sessionId }
    val views by connection.views.collectAsStateWithLifecycle()
    // The focused pane first, so its program names the port when two panes share one.
    val terminals = remember(views[sessionId], controller.focusedBlockId) {
        val blocks = views[sessionId]?.windows.orEmpty().flatMap { it.blocks }.filter { it.creator.endsWith(".terminal") }.map { it.id }
        (listOfNotNull(controller.focusedBlockId?.takeIf { it in blocks }) + blocks).distinct().take(MAX_TERMINALS)
    }
    var listening by remember { mutableStateOf<PortsReply?>(null) }
    var failure by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(terminals) {
        if (terminals.isEmpty()) return@LaunchedEffect
        // Keeps looking while the sheet is open, and tries again when the connection drops.
        while (true) {
            try {
                connection.forwards.listeningPorts(sessionId, terminals).collect {
                    listening = it
                    failure = null
                }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                failure = e.message ?: "Couldn't list them"
            }
            delay(3_000)
        }
    }
    var typed by remember { mutableStateOf("") }
    val haptics = LocalHaptics.current
    // The forward whose address was just copied, which says so for a moment.
    var copied by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(copied) {
        if (copied != null) {
            delay(1_500)
            copied = null
        }
    }
    val scheme = MaterialTheme.colorScheme
    val muted = scheme.onSurfaceVariant

    fun submit() {
        val target = ForwardTarget.parse(typed)
        if (target == null) {
            haptics.reject()
            controller.showMessage("Type a port, host:port or a link with a port")
            return
        }
        typed = ""
        controller.forwardAndOpen(context, target)
    }

    ModalBottomSheet(
        onDismissRequest = onClose,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = scheme.surfaceContainer,
    ) {
        Column(Modifier.imePadding()) {
            Text("Forward a port", Modifier.padding(horizontal = 24.dp), style = MaterialTheme.typography.titleMedium)
            Text(
                "Open a web server running on this session's computer in this phone's browser.",
                Modifier.padding(start = 24.dp, end = 24.dp, top = 2.dp, bottom = 12.dp),
                style = MaterialTheme.typography.bodySmall,
                color = muted,
            )
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
                    .height(48.dp)
                    .clip(CircleShape)
                    .background(scheme.surfaceContainerHighest)
                    .padding(start = 18.dp, end = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                    if (typed.isEmpty()) Text("Port, host:port or link", style = MaterialTheme.typography.bodyMedium, color = muted)
                    BasicTextField(
                        typed, { typed = it },
                        singleLine = true,
                        textStyle = MaterialTheme.typography.bodyMedium.copy(color = scheme.onSurface, fontFamily = FontFamily.Monospace),
                        cursorBrush = SolidColor(scheme.primary),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go, autoCorrectEnabled = false),
                        keyboardActions = KeyboardActions(onGo = { submit() }),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                TextButton(enabled = typed.isNotBlank(), onClick = ::submit) { Text("Forward") }
            }
            // Gives up height to the keyboard rather than going under it.
            LazyColumn(Modifier.weight(1f, fill = false).heightIn(max = 520.dp), contentPadding = PaddingValues(top = 6.dp, bottom = 20.dp)) {
                if (here.isNotEmpty()) {
                    item(key = "forwarded") { Section("Forwarded", Modifier.animateItem(fadeInSpec = Motion.enter(Motion.BRISK), placementSpec = Motion.spatialOffset(), fadeOutSpec = Motion.exit(Motion.QUICK))) }
                    items(here, key = { "f-" + it.id }) { forward ->
                        ForwardRow(
                            forward,
                            Modifier.animateItem(fadeInSpec = Motion.enter(Motion.BRISK), placementSpec = Motion.spatialOffset(), fadeOutSpec = Motion.exit(Motion.QUICK)),
                            copied = copied == forward.id,
                            onOpen = { controller.forwardAndOpen(context, forward.target) },
                            onCopy = {
                                haptics.confirm()
                                controller.copy("http://${forward.localAddress}")
                                copied = forward.id
                            },
                            onStop = { connection.forwards.stop(forward.id) },
                        )
                    }
                }
                item(key = "listening") { Section("Listening in this session", Modifier.animateItem(fadeInSpec = Motion.enter(Motion.BRISK), placementSpec = Motion.spatialOffset(), fadeOutSpec = Motion.exit(Motion.QUICK))) }
                val reply = listening
                val note = when {
                    terminals.isEmpty() -> "No terminals here to look in."
                    failure != null -> "Couldn't list them: $failure"
                    reply == null -> "Looking…"
                    !reply.supported -> "This computer can't list its ports. Type one above."
                    reply.ports.isEmpty() -> "Nothing is listening in these panes. Type a port above if it's elsewhere."
                    !reply.complete -> "Some programs couldn't be looked at, so this may miss some."
                    else -> null
                }
                reply?.ports?.let { ports ->
                    items(ports, key = { "p-" + it.port }) { port ->
                        val forward = here.firstOrNull { it.target.port == port.port && it.target.dialHost == port.target.dialHost }
                        PortRow(
                            title = ":${port.port}",
                            detail = listOfNotNull(port.program, port.addresses.joinToString(", ")).joinToString(" · "),
                            forwarded = forward != null,
                            modifier = Modifier.animateItem(fadeInSpec = Motion.enter(Motion.BRISK), placementSpec = Motion.spatialOffset(), fadeOutSpec = Motion.exit(Motion.QUICK)),
                        ) { controller.forwardAndOpen(context, port.target) }
                    }
                }
                note?.let {
                    item(key = "note") {
                        Row(Modifier.animateItem(fadeInSpec = Motion.enter(Motion.BRISK), placementSpec = Motion.spatialOffset(), fadeOutSpec = Motion.exit(Motion.QUICK)).padding(horizontal = 24.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                            if (reply == null && failure == null && terminals.isNotEmpty()) {
                                CircularProgressIndicator(Modifier.padding(end = 10.dp).size(14.dp), strokeWidth = 2.dp)
                            }
                            Text(it, style = MaterialTheme.typography.bodySmall, color = muted)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Section(title: String, modifier: Modifier = Modifier) {
    Text(
        title,
        modifier.padding(start = 24.dp, top = 14.dp, bottom = 4.dp),
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun PortRow(title: String, detail: String, forwarded: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    Row(
        modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp)
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .heightIn(min = 56.dp)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title, Modifier.padding(end = 14.dp), style = MaterialTheme.typography.bodyLarge, fontFamily = FontFamily.Monospace)
        Text(detail, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(
            if (forwarded) "Open" else "Forward",
            Modifier.padding(start = 12.dp),
            style = MaterialTheme.typography.labelLarge,
            color = scheme.primary,
        )
    }
}

@Composable
private fun ForwardRow(forward: ForwardInfo, modifier: Modifier = Modifier, copied: Boolean, onOpen: () -> Unit, onCopy: () -> Unit, onStop: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val state = when (val s = forward.state) {
        ForwardState.Starting -> "Starting…"
        is ForwardState.Reconnecting -> "Reconnecting…"
        ForwardState.Open -> when (forward.connections) {
            0 -> null
            1 -> "1 connection"
            else -> "${forward.connections} connections"
        }
    }
    Row(
        modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp)
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onOpen)
            .heightIn(min = 56.dp)
            .padding(start = 16.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Icon(Icons.Rounded.SettingsEthernet, null, Modifier.size(18.dp), tint = if (forward.state == ForwardState.Open) scheme.primary else scheme.onSurfaceVariant)
        Column(Modifier.padding(start = 12.dp).weight(1f)) {
            Text(forward.remoteAddress, style = MaterialTheme.typography.bodyMedium, fontFamily = FontFamily.Monospace, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                if (copied) "Copied" else listOfNotNull("on ${forward.localAddress}", state).joinToString(" · "),
                style = MaterialTheme.typography.labelSmall,
                color = if (copied) scheme.primary else scheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        RoundButton(Icons.Rounded.OpenInBrowser, "Open in browser", size = 44.dp, filled = false, tint = scheme.onSurfaceVariant, onClick = onOpen)
        RoundButton(if (copied) Icons.Rounded.Check else Icons.Rounded.ContentCopy, if (copied) "Copied" else "Copy address", size = 44.dp, filled = false, tint = if (copied) scheme.primary else scheme.onSurfaceVariant, onClick = onCopy)
        RoundButton(Icons.Rounded.Close, "Stop forwarding", size = 44.dp, filled = false, tint = scheme.onSurfaceVariant, onClick = onStop)
    }
}

/** Panes asked for their ports at most: each answer is one call when the sheet opens. */
private const val MAX_TERMINALS = 16
