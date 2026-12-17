package dev.compy.ui.common

import android.view.HapticFeedbackConstants
import android.view.View
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalView

/**
 * Every small vibration in the app goes through here, so each kind of action feels the same
 * everywhere and one setting turns them all off.
 *
 * The rules behind it: one for each step of a gesture, and none when a finger only lands, before
 * it is clear what it means to do. One marks the moment something changes on screen, not the
 * moment the server answers. A long press makes its own, so nothing here adds a second.
 */
class Haptics(private val view: View?, private val enabled: () -> Boolean) {
    private fun play(constant: Int) {
        if (enabled()) view?.performHapticFeedback(constant)
    }

    /** A key of the key bar. Follows the phone's own setting for keyboard vibration. */
    fun key() = play(HapticFeedbackConstants.KEYBOARD_TAP)

    /** Something switched on or off: a held modifier, a switch, chat instead of terminal. */
    fun toggle(on: Boolean) = play(if (on) HapticFeedbackConstants.TOGGLE_ON else HapticFeedbackConstants.TOGGLE_OFF)

    /** One step along a row of choices: another tab, a step of a slider, a slot while reordering. */
    fun tick() = play(HapticFeedbackConstants.SEGMENT_TICK)

    /** A step that comes many times a second, as while pinching. Lighter than [tick]. */
    fun fineTick() = play(HapticFeedbackConstants.SEGMENT_FREQUENT_TICK)

    /** A step that lands on a round value: a whole text size, a split at half. */
    fun detent() = play(HapticFeedbackConstants.CLOCK_TICK)

    /** A drag has picked something up. Never for a finger that only touched down. */
    fun lift() = play(HapticFeedbackConstants.GESTURE_START)

    /** What was dragged has been let go. */
    fun drop() = play(HapticFeedbackConstants.GESTURE_END)

    /** It worked: copied, saved, brought back. */
    fun confirm() = play(HapticFeedbackConstants.CONFIRM)

    /** Something was closed, thrown away or refused. */
    fun reject() = play(HapticFeedbackConstants.REJECT)

    /** A handle of the selection moved by a character. */
    fun textStep() = play(HapticFeedbackConstants.TEXT_HANDLE_MOVE)

    /**
     * A hold that was taken: for the few places that notice a hold themselves, such as the
     * terminal or a button that has turned off the one Compose would make, so it obeys the setting.
     */
    fun longPress() = play(HapticFeedbackConstants.LONG_PRESS)
}

/** The app's haptics, given at the root. Outside it, as in a preview, they do nothing. */
val LocalHaptics = staticCompositionLocalOf { Haptics(null) { false } }

@Composable
fun rememberHaptics(enabled: Boolean): Haptics {
    val view = LocalView.current
    val on by rememberUpdatedState(enabled)
    return remember(view) { Haptics(view) { on } }
}
