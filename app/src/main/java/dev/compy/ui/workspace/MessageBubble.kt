package dev.compy.ui.workspace

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ChatBubbleOutline
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.compy.ui.common.Motion
import dev.compy.ui.common.ProgramNames
import dev.compy.ui.common.ProgramTile
import dev.compy.ui.common.RoundButton
import kotlin.math.roundToInt

@Composable
internal fun ComposeButton(controller: WorkspaceController, onClick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val draft = controller.focusedBlockId?.let { controller.app.drafts.get(controller.connection.config.id, it) }.orEmpty()
    RoundButton(
        Icons.Rounded.ChatBubbleOutline, if (draft.isEmpty()) "Message this pane" else "Resume draft",
        containerColor = if (draft.isEmpty()) scheme.secondaryContainer else scheme.primary,
        tint = if (draft.isEmpty()) scheme.onSecondaryContainer else scheme.onPrimary,
        onClick = onClick,
    )
}

/** Keep the whole editor reachable even if its pane is smaller than the editor or behind the IME. */
internal fun bubbleOffset(center: Offset, bubble: IntSize, room: IntSize) = IntOffset(
    (center.x - bubble.width / 2f).roundToInt().coerceIn(0, (room.width - bubble.width).coerceAtLeast(0)),
    (center.y - bubble.height / 2f).roundToInt().coerceIn(0, (room.height - bubble.height).coerceAtLeast(0)),
)

@Composable
internal fun MessageBubble(
    controller: WorkspaceController,
    blockId: String,
    title: String,
    sendsEnter: Boolean,
    onClose: () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    BackHandler(onBack = onClose)
    val scheme = MaterialTheme.colorScheme
    val programs by controller.connection.programs.collectAsStateWithLifecycle()
    val statuses by controller.connection.statuses.collectAsStateWithLifecycle()
    val progress = remember { Animatable(0f) }
    LaunchedEffect(Unit) { progress.animateTo(1f, Motion.effects()) }
    var center by remember { mutableStateOf(Offset.Zero) }
    Box(Modifier.fillMaxSize().zIndex(4f)) {
        Box(Modifier.matchParentSize().pointerInput(Unit) { detectTapGestures { onClose() } })
        Box(
            Modifier.fillMaxSize().safeDrawingPadding().padding(12.dp).onGloballyPositioned { bounds ->
                val pane = controller.view(blockId)
                center = if (pane != null && pane.isShown) {
                    val xy = IntArray(2)
                    pane.getLocationInWindow(xy)
                    Offset(xy[0] + pane.width / 2f, xy[1] + pane.height / 2f) - bounds.positionInWindow()
                } else Offset(bounds.size.width / 2f, bounds.size.height / 2f)
            },
            contentAlignment = Alignment { size, space, _ -> bubbleOffset(center, size, space) },
        ) {
            Surface(
                modifier = Modifier.widthIn(max = 480.dp).fillMaxWidth().graphicsLayer {
                    alpha = progress.value
                    scaleX = 0.95f + progress.value * 0.05f
                    scaleY = scaleX
                },
                shape = RoundedCornerShape(26.dp),
                color = scheme.onSurface.copy(alpha = 0.06f).compositeOver(scheme.surfaceContainerHigh),
                contentColor = scheme.onSurface,
                border = BorderStroke(1.dp, scheme.outlineVariant), shadowElevation = 12.dp,
            ) {
                Column(Modifier.padding(horizontal = 10.dp, vertical = 6.dp)) {
                    Row(Modifier.padding(start = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        ProgramTile(ProgramNames.candidates(statuses[blockId]?.app, programs[blockId]), size = 22.dp)
                        Text(title, Modifier.weight(1f).padding(horizontal = 8.dp), maxLines = 1,
                            overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall)
                        FilterChip(
                            selected = sendsEnter,
                            onClick = { controller.app.updateSettings { it.copy(composerSendsEnter = !sendsEnter) } },
                            modifier = Modifier.semantics { contentDescription = "Press Enter after sending" },
                            label = { Text("Enter") },
                            leadingIcon = if (sendsEnter) ({ Icon(Icons.Rounded.Check, null) }) else null,
                        )
                        RoundButton(Icons.Rounded.Close, "Dismiss composer", filled = false, onClick = onClose)
                    }
                    content()
                }
            }
        }
    }
}
