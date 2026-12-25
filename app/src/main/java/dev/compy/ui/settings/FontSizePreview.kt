package dev.compy.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.ui.graphics.Color
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.compy.AppState
import dev.compy.term.TerminalView
import kotlin.math.roundToInt
import dev.compy.ui.common.LocalHaptics

/** Terminal text size steps by half a point, the finest step anyone can tell apart. */
private const val FONT_STEP = 0.5f

/** The terminal text size, in half points, with a tick for each and a firmer one on whole sizes. */
@Composable
internal fun FontSizeSlider(size: Float, onChange: (Float) -> Unit, onDone: () -> Unit) {
    val haptics = LocalHaptics.current
    val steps = ((TerminalView.MAX_FONT - TerminalView.MIN_FONT) / FONT_STEP).roundToInt() - 1
    Slider(
        size,
        onValueChange = {
            if (it != size) {
                if (it % 1f == 0f) haptics.tick() else haptics.fineTick()
            }
            onChange(it)
        },
        onValueChangeFinished = onDone,
        valueRange = TerminalView.MIN_FONT..TerminalView.MAX_FONT,
        steps = steps,
        // Fifty marks would only make a dotted line.
        colors = SliderDefaults.colors(activeTickColor = Color.Transparent, inactiveTickColor = Color.Transparent),
    )
}

/** Two lines in the terminal's font at [size], so a size can be judged before it's let go. */
@Composable
internal fun FontSizePreview(app: AppState, size: Float) {
    val fonts by app.fonts.collectAsStateWithLifecycle()
    val family = remember(fonts) { FontFamily(androidx.compose.ui.text.font.Typeface(fonts.regular)) }
    val scheme = MaterialTheme.colorScheme
    val style = TextStyle(fontFamily = family, fontSize = size.sp, color = scheme.onSurface)
    Column(
        Modifier
            .padding(vertical = 6.dp)
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(scheme.surfaceContainerHighest)
            .padding(horizontal = 12.dp, vertical = 8.dp),
    ) {
        Text("~/project ❯ git status", style = style, maxLines = 1, softWrap = false, overflow = TextOverflow.Clip)
        Text("On branch main, 2 files changed", style = style.copy(color = scheme.onSurfaceVariant), maxLines = 1, softWrap = false, overflow = TextOverflow.Clip)
    }
}
