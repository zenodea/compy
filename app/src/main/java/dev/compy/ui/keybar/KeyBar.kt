package dev.compy.ui.keybar

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.automirrored.rounded.KeyboardBackspace
import androidx.compose.material.icons.automirrored.rounded.KeyboardReturn
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.AttachFile
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.EditNote
import androidx.compose.material.icons.rounded.Keyboard
import androidx.compose.material.icons.rounded.KeyboardCommandKey
import androidx.compose.material.icons.rounded.KeyboardDoubleArrowDown
import androidx.compose.material.icons.rounded.KeyboardDoubleArrowUp
import androidx.compose.material.icons.rounded.KeyboardHide
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.compy.data.KeyDef
import dev.compy.rex.RexKey
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs
import dev.compy.ui.common.LocalHaptics
import dev.compy.ui.common.Motion
import dev.compy.ui.common.RoundButton
import dev.compy.ui.insert.AttachMenu
import dev.compy.ui.insert.InsertTarget
import dev.compy.ui.workspace.WorkspaceController
import dev.compy.ui.workspace.rememberUpdated

private fun iconFor(name: String?): ImageVector? = when (name) {
    "command" -> Icons.Rounded.KeyboardCommandKey
    "left" -> Icons.AutoMirrored.Rounded.ArrowBack
    "right" -> Icons.AutoMirrored.Rounded.ArrowForward
    "up" -> Icons.Rounded.ArrowUpward
    "down" -> Icons.Rounded.ArrowDownward
    "backspace" -> Icons.AutoMirrored.Rounded.KeyboardBackspace
    "enter" -> Icons.AutoMirrored.Rounded.KeyboardReturn
    "paste" -> Icons.Rounded.ContentPaste
    "composer" -> Icons.Rounded.EditNote
    "prompt-up" -> Icons.Rounded.KeyboardDoubleArrowUp
    "prompt-down" -> Icons.Rounded.KeyboardDoubleArrowDown
    "attach" -> Icons.Rounded.AttachFile
    else -> null
}

/** What a key looks like: its icon, or otherwise its label. */
@Composable
fun KeyFace(def: KeyDef, tint: androidx.compose.ui.graphics.Color, modifier: Modifier = Modifier) {
    val icon = iconFor(def.icon)
    if (icon != null) {
        Icon(icon, null, modifier.size(18.dp), tint = tint)
    } else {
        Text(def.label, modifier, style = MaterialTheme.typography.labelLarge, color = tint, maxLines = 1, softWrap = false)
    }
}

private fun stickyBit(def: KeyDef) = when (def.key) {
    "ctrl" -> RexKey.CTRL
    "alt" -> RexKey.ALT
    "shift" -> RexKey.SHIFT
    "super" -> RexKey.SUPER
    else -> 0
}

private val CommandKey = KeyDef("sticky", "⌘", icon = "command", key = "super")

/** The room under the keys where the page marker sits. */
private val PageMarkerRoom = 6.dp
private val PageDot = 4.dp
private val PageDotLong = 12.dp

/**
 * The extra keys: a command key, swipeable pages of keys and a keyboard toggle. Modifiers latch for
 * the next key, and a second tap holds them on.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun KeyBar(
    controller: WorkspaceController,
    keyboardVisible: Boolean,
    onToggleKeyboard: () -> Unit,
    onOpenComposer: () -> Unit,
    onOpenPalette: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val settings by controller.app.settings.collectAsStateWithLifecycle()
    val pages = settings.keyBarPages.filter { it.isNotEmpty() }
    // The round buttons at the ends keep a margin of their own around what they draw, so the row
    // needs less padding to leave them where they were.
    Row(
        modifier
            .fillMaxWidth()
            .height(52.dp)
            .padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RoundKey(controller, CommandKey, onOpenPalette)
        val pager = rememberPagerState { pages.size.coerceAtLeast(1) }
        Box(Modifier.weight(1f).fillMaxHeight()) {
            HorizontalPager(pager, Modifier.fillMaxSize()) { page ->
                Row(
                    Modifier.fillMaxSize().padding(bottom = PageMarkerRoom),
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                    verticalAlignment = Alignment.Bottom,
                ) {
                    pages.getOrNull(page).orEmpty().forEach { def -> KeyButton(controller, def, onOpenComposer) }
                }
            }
            if (pages.size > 1) PageMarker(pager, Modifier.align(Alignment.BottomCenter))
        }
        RoundButton(
            if (keyboardVisible) Icons.Rounded.KeyboardHide else Icons.Rounded.Keyboard,
            if (keyboardVisible) "Hide keyboard" else "Show keyboard",
            onClick = onToggleKeyboard,
        )
    }
}

/**
 * A small dot for each page under the keys, so it's plain that more keys are a swipe away. The dot
 * of the page in view is long, and the length passes to the next dot as the finger swipes. It is
 * worked out only while drawing, so a swipe doesn't build the bar again for every frame.
 */
@Composable
private fun PageMarker(pager: PagerState, modifier: Modifier = Modifier) {
    val scheme = MaterialTheme.colorScheme
    val on = scheme.primary
    val off = scheme.onSurfaceVariant.copy(alpha = 0.4f)
    val count = pager.pageCount
    Canvas(
        modifier
            .padding(bottom = 1.dp)
            .size(width = PageDot * 3 * count + PageDotLong - PageDot * 3, height = PageDot)
            .clearAndSetSemantics { },
    ) {
        val dot = PageDot.toPx()
        val gap = dot * 2
        val extra = PageDotLong.toPx() - dot
        val at = (pager.currentPage + pager.currentPageOffsetFraction).coerceIn(0f, (count - 1).toFloat())
        var x = 0f
        for (i in 0 until count) {
            // 1 for the page in view, down to 0 a page away, so two dots share the length mid-swipe.
            val near = (1f - abs(at - i)).coerceIn(0f, 1f)
            val width = dot + extra * near
            drawRoundRect(lerp(off, on, near), Offset(x, 0f), Size(width, dot), CornerRadius(dot / 2))
            x += width + gap
        }
    }
}

@Composable
private fun RoundKey(controller: WorkspaceController, def: KeyDef, onOpenPalette: () -> Unit) {
    val bit = stickyBit(def)
    val active = controller.stickyMods and bit != 0
    val scheme = MaterialTheme.colorScheme
    val haptics = LocalHaptics.current
    val background by animateColorAsState(
        if (active) scheme.primary else scheme.surfaceContainerHigh,
        Motion.effects(),
        label = "command",
    )
    RoundButton(
        iconFor(def.icon)!!, "Commands",
        tint = if (active) scheme.onPrimary else scheme.onSurface,
        containerColor = background,
        // A tap opens the commands, which is what you usually want on a phone. Holding latches ⌘;
        // the hold is already felt, so latching adds no second buzz.
        onLongClick = { controller.toggleSticky(bit) },
        onClick = {
            if (active) {
                controller.toggleSticky(bit)
                haptics.toggle(false)
            } else {
                onOpenPalette()
            }
        },
    )
}

@Composable
private fun RowScope.KeyButton(controller: WorkspaceController, def: KeyDef, onOpenComposer: () -> Unit) {
    val haptics = LocalHaptics.current
    val scope = rememberCoroutineScope()
    val bit = stickyBit(def)
    val active = bit != 0 && controller.stickyMods and bit != 0
    val locked = bit != 0 && controller.isLocked(bit)
    val scheme = MaterialTheme.colorScheme
    // Not Enter: held a moment too long, it would answer several of an agent's prompts in a row.
    val repeats = def.kind == "key" && def.mods.isEmpty() && def.icon != null && def.key != "enter"
    var pressed by remember { mutableStateOf(false) }
    var attaching by remember { mutableStateOf(false) }
    val latestComposer = rememberUpdated(onOpenComposer)
    val background by animateColorAsState(
        when {
            locked -> scheme.primary
            active -> scheme.primaryContainer
            pressed -> scheme.surfaceContainerHighest
            else -> scheme.background.copy(alpha = 0f)
        },
        // Presses light up at once and fade out gently, so fast typing still shows each key.
        if (pressed) snap() else Motion.effects(),
        label = "key",
    )
    val scale by animateFloatAsState(if (pressed) 0.92f else 1f, Motion.effects(), label = "key-scale")

    // Latches the modifier, holds it on, or lets it go, and each feels different.
    fun toggleModifier() {
        val wasLocked = controller.isLocked(bit)
        val wasActive = controller.stickyMods and bit != 0
        controller.toggleSticky(bit)
        when {
            wasLocked -> haptics.toggle(false)
            wasActive -> scope.launch {
                haptics.toggle(true)
                delay(60)
                haptics.toggle(true)
            }
            else -> haptics.toggle(true)
        }
    }

    // The key takes touches over the row's whole height; what it draws stays a little inside that.
    Box(
        Modifier
            .weight(1f)
            .height(44.dp)
            .semantics { contentDescription = def.label }
            // Keyed on the controller too, or a key pressed before would go on typing into the
            // session it was first shown for.
            .pointerInput(def, controller) {
                detectTapGestures(
                    onPress = {
                        // Seen at once, but felt only when the key does something: a finger that
                        // lands here may be starting a swipe to another page.
                        pressed = true
                        when {
                            def.kind == "sticky" -> if (tryAwaitRelease()) toggleModifier()
                            def.kind == "composer" -> if (tryAwaitRelease()) {
                                latestComposer.value()
                                haptics.key()
                            }
                            def.kind == "insert" -> if (tryAwaitRelease()) {
                                attaching = true
                                haptics.key()
                            }
                            repeats -> {
                                controller.press(def)
                                haptics.key()
                                val repeat = scope.launch {
                                    delay(400)
                                    while (true) {
                                        controller.press(def)
                                        delay(60)
                                    }
                                }
                                tryAwaitRelease()
                                repeat.cancel()
                            }
                            else -> if (tryAwaitRelease()) {
                                controller.press(def)
                                haptics.key()
                            }
                        }
                        pressed = false
                    },
                )
            },
        contentAlignment = Alignment.Center,
    ) {
        val tint by animateColorAsState(
            when {
                locked -> scheme.onPrimary
                active -> scheme.onPrimaryContainer
                else -> scheme.onSurface
            },
            Motion.effects(),
            label = "key-tint",
        )
        Box(
            Modifier
                .fillMaxWidth()
                .height(40.dp)
                .graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                }
                .clip(RoundedCornerShape(12.dp))
                .background(background),
            contentAlignment = Alignment.Center,
        ) {
            KeyFace(def, tint)
        }
        if (def.kind == "insert") {
            val target = controller.focusedBlockId?.takeIf { controller.insert?.canUpload(it) == true }
            AttachMenu(attaching, { attaching = false }, controller.insert, target?.let { InsertTarget(it) })
        }
    }
}
