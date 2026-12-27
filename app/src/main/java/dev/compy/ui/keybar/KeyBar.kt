package dev.compy.ui.keybar

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imeAnimationSource
import androidx.compose.foundation.layout.imeAnimationTarget
import androidx.compose.foundation.layout.navigationBars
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
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.layout.layout
import kotlin.math.roundToInt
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
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.compy.data.KeyDef
import dev.compy.rex.RexKey
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs
import dev.compy.ui.common.LocalHaptics
import dev.compy.ui.common.Motion
import dev.compy.ui.common.RoundButton
import dev.compy.ui.insert.AttachMenu
import dev.compy.ui.insert.InsertTarget
import dev.compy.ui.workspace.WorkspaceController

private fun iconFor(name: String?): ImageVector? = when (name) {
    "command" -> Icons.Rounded.KeyboardCommandKey
    "left" -> Icons.AutoMirrored.Rounded.ArrowBack
    "right" -> Icons.AutoMirrored.Rounded.ArrowForward
    "up" -> Icons.Rounded.ArrowUpward
    "down" -> Icons.Rounded.ArrowDownward
    "backspace" -> Icons.AutoMirrored.Rounded.KeyboardBackspace
    "enter" -> Icons.AutoMirrored.Rounded.KeyboardReturn
    "paste" -> Icons.Rounded.ContentPaste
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


/** The room under the keys where the page marker sits. */
private val PageMarkerRoom = 6.dp
private val PageDot = 4.dp
private val PageDotLong = 12.dp

/** Track the keyboard in pixels, including reversals. Switching between two open IMEs keeps the row full. */
internal fun visibleKeyHeight(height: Int, bottom: Int, bars: Int, source: Int, target: Int): Int {
    if (bottom <= bars) return 0
    if (source > bars && target > bars) return height
    val travel = maxOf(source, target, bottom) - bars
    return (height * ((bottom - bars).toFloat() / travel)).roundToInt()
}

/**
 * Swipeable pages of extra keys above the keyboard. Modifiers latch for
 * the next key, and a second tap holds them on.
 */
@OptIn(ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)
@Composable
fun KeyBar(
    controller: WorkspaceController,
    modifier: Modifier = Modifier,
) {
    val settings by controller.app.settings.collectAsStateWithLifecycle()
    val pages = settings.keyBarPages.filter { it.isNotEmpty() }
    if (pages.isEmpty()) return
    val ime = WindowInsets.ime
    val source = WindowInsets.imeAnimationSource
    val target = WindowInsets.imeAnimationTarget
    val navigation = WindowInsets.navigationBars
    Row(
        modifier
            .clipToBounds()
            .layout { measurable, constraints ->
                // Reveal the fixed-size keys in the same layout pass as the moving keyboard.
                val bottom = ime.getBottom(this)
                val bars = navigation.getBottom(this)
                if (bottom <= bars) return@layout layout(constraints.maxWidth, 0) {}
                val row = measurable.measure(constraints)
                val shown = visibleKeyHeight(row.height, bottom, bars, source.getBottom(this), target.getBottom(this))
                layout(row.width, shown) { row.place(0, 0) }
            }
            .fillMaxWidth()
            .height(52.dp)
            .padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val pager = rememberPagerState { pages.size.coerceAtLeast(1) }
        Box(Modifier.weight(1f).fillMaxHeight()) {
            HorizontalPager(pager, Modifier.fillMaxSize()) { page ->
                Row(
                    Modifier.fillMaxSize().padding(bottom = PageMarkerRoom),
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                    verticalAlignment = Alignment.Bottom,
                ) {
                    pages.getOrNull(page).orEmpty().forEach { def -> KeyButton(controller, def) }
                }
            }
            if (pages.size > 1) PageMarker(pager, Modifier.align(Alignment.BottomCenter))
        }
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
internal fun PaneButtons(
    controller: WorkspaceController, blockId: String, keyboardVisible: Boolean, modifier: Modifier,
    showQuickKeys: Boolean,
) {
    val bit = RexKey.SUPER
    val active = controller.stickyMods and bit != 0
    val scheme = MaterialTheme.colorScheme
    val haptics = LocalHaptics.current
    val background by animateColorAsState(
        if (active) scheme.primary else scheme.secondaryContainer.copy(alpha = 0.92f),
        Motion.effects(),
        label = "command",
    )
    Row(modifier.fillMaxWidth().padding(6.dp), horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.Bottom) {
        RoundButton(
            Icons.Rounded.KeyboardCommandKey, "Commands", size = 36.dp,
            tint = if (active) scheme.onPrimary else scheme.onSecondaryContainer,
            containerColor = background,
            // Hold to latch ⌘; tap again to release it.
            onLongClick = { controller.toggleSticky(bit) },
        ) {
            if (active) {
                controller.toggleSticky(bit)
                haptics.toggle(false)
            } else {
                controller.paletteOpen = true
            }
        }
        BoxWithConstraints {
            // Leave room above the stack for the chat toggle and pane handles on short splits.
            val showStack = showQuickKeys && !keyboardVisible && maxHeight >= 228.dp
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                // Animate the faces, not the column height: the keyboard button stays anchored.
                AnimatedVisibility(showStack, enter = EnterTransition.None, exit = ExitTransition.None) {
                    @Composable fun quickKey(icon: ImageVector, label: String, key: RexKey, index: Int) {
                        val delayIn = index * 28
                        val delayOut = (2 - index) * 16
                        RoundButton(
                            icon, label, size = 36.dp, tint = scheme.onSecondaryContainer,
                            containerColor = scheme.secondaryContainer.copy(alpha = 0.92f),
                            modifier = Modifier.animateEnterExit(
                                enter = fadeIn(Motion.enter(Motion.SHORT, delayIn)) +
                                    scaleIn(Motion.enter(Motion.BRISK, delayIn), initialScale = 0.84f) +
                                    slideInVertically(Motion.enter(Motion.BRISK, delayIn)) { it / 2 },
                                exit = fadeOut(tween(110, delayOut, Motion.StandardAccelerate)) +
                                    scaleOut(tween(110, delayOut, Motion.StandardAccelerate), targetScale = 0.84f) +
                                    slideOutVertically(tween(110, delayOut, Motion.StandardAccelerate)) { it / 2 },
                            ),
                        ) {
                            if (showStack) {
                                haptics.key()
                                controller.sendKey(key, blockId)
                            }
                        }
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        quickKey(Icons.Rounded.ArrowUpward, "Up arrow", RexKey.UP, 2)
                        quickKey(Icons.Rounded.ArrowDownward, "Down arrow", RexKey.DOWN, 1)
                        quickKey(Icons.AutoMirrored.Rounded.KeyboardReturn, "Enter", RexKey.ENTER, 0)
                    }
                }
                RoundButton(
                    if (keyboardVisible) Icons.Rounded.KeyboardHide else Icons.Rounded.Keyboard,
                    if (keyboardVisible) "Hide keyboard" else "Show keyboard",
                    size = 36.dp, tint = scheme.onSecondaryContainer,
                    containerColor = scheme.secondaryContainer.copy(alpha = 0.92f),
                ) {
                    controller.view(blockId)?.let { if (keyboardVisible) it.hideKeyboard() else it.showKeyboard() }
                }
            }
        }
    }
}

@Composable
private fun RowScope.KeyButton(controller: WorkspaceController, def: KeyDef) {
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

    fun click(first: Boolean) {
        when (def.kind) {
            "sticky" -> return toggleModifier()
            "insert" -> attaching = true
            else -> controller.press(def)
        }
        if (first) haptics.key()
    }

    // The key takes touches over the row's whole height; what it draws stays a little inside that.
    Box(
        Modifier
            .weight(1f)
            .height(44.dp)
            .semantics {
                contentDescription = def.label
                onClick { click(true); true }
            }
            // Keyed on the controller too, or a key pressed before would go on typing into the
            // session it was first shown for.
            .pointerInput(def, controller) {
                detectTapGestures(
                    onPress = {
                        // Seen at once, but felt only when the key does something: a finger that
                        // lands here may be starting a swipe to another page.
                        pressed = true
                        try {
                            keyGesture(repeats, { tryAwaitRelease() }, ::click)
                        } finally {
                            pressed = false
                        }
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

/** Let the pager claim a swipe before sending anything. A hold repeats only until release or cancellation. */
internal suspend fun keyGesture(
    repeats: Boolean,
    released: suspend () -> Boolean,
    press: (first: Boolean) -> Unit,
) = coroutineScope {
    var sent = false
    val repeat = if (repeats) launch {
        delay(400)
        while (true) {
            press(!sent)
            sent = true
            delay(60)
        }
    } else null
    try {
        if (released() && !sent) press(true)
    } finally {
        repeat?.cancel()
    }
}
