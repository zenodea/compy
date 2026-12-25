package dev.compy.ui.common

import androidx.compose.animation.ContentTransform
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.ui.unit.IntOffset

/**
 * How things move in Compy, in one place so the whole app moves the same way.
 *
 * The rules behind it:
 * - Something arriving takes its time and slows into place; something leaving is quicker and
 *   speeds away. A way out is always shorter than the way in.
 * - Two screens are never both half see-through at once: the old one is gone before the new one
 *   shows, which is what [fadeThrough] and [sharedAxisX] do. Two dark terminals fading over a light
 *   page would otherwise wash the screen grey.
 * - Things that have a place and a size (panes, markers, sheets) move on springs, so a second tap
 *   while they are on their way turns them around without a jump.
 * - A terminal's own text is never animated, and no key or tap ever waits for an animation.
 */
object Motion {
    const val QUICK = 100
    const val SHORT = 150
    const val BRISK = 200
    const val MEDIUM = 250
    const val LONG = 300
    const val SLOW = 400

    val Standard = CubicBezierEasing(0.2f, 0f, 0f, 1f)
    val StandardAccelerate = CubicBezierEasing(0.3f, 0f, 1f, 1f)
    val EmphasizedDecelerate = CubicBezierEasing(0.05f, 0.7f, 0.1f, 1f)
    val EmphasizedAccelerate = CubicBezierEasing(0.3f, 0f, 0.8f, 0.15f)

    /** For what arrives. */
    fun <T> enter(duration: Int = LONG, delay: Int = 0): FiniteAnimationSpec<T> = tween(duration, delay, EmphasizedDecelerate)

    /** For what leaves. */
    fun <T> exit(duration: Int = SHORT): FiniteAnimationSpec<T> = tween(duration, easing = EmphasizedAccelerate)

    /** For what stays on screen and changes place or size at a set pace. */
    fun <T> move(duration: Int = MEDIUM): FiniteAnimationSpec<T> = tween(duration, easing = Standard)

    /** Stop at the destination: even a small overshoot moves a full-height pane several pixels. */
    fun <T> spatial(): FiniteAnimationSpec<T> = spring(dampingRatio = 1f, stiffness = 700f)

    fun spatialOffset(): FiniteAnimationSpec<IntOffset> = spring(1f, 700f, IntOffset.VisibilityThreshold)

    /** [spatial] for places given as fractions of a window, which must settle to well under a pixel. */
    fun spatialFraction(): FiniteAnimationSpec<Float> = spring(1f, 700f, visibilityThreshold = 0.0002f)

    /** For see-through and color, which should never bounce. */
    fun <T> effects(): FiniteAnimationSpec<T> = spring(dampingRatio = 1f, stiffness = 1600f)

    /** Between two things that aren't related: the old fades out, then the new fades in a little larger. */
    fun fadeThrough(): ContentTransform =
        (fadeIn(enter(210, 90)) + scaleIn(enter(210, 90), initialScale = 0.96f)) togetherWith
            fadeOut(tween(90, easing = StandardAccelerate))

    /** Going deeper ([forward]) or back along one line, as from a list to one of its entries. [slidePx] is about 30 dp. */
    fun sharedAxisX(forward: Boolean, slidePx: Int): ContentTransform {
        val direction = if (forward) 1 else -1
        return (slideInHorizontally(enter(LONG)) { direction * slidePx } + fadeIn(enter(210, 90))) togetherWith
            (slideOutHorizontally(exit(LONG)) { -direction * slidePx } + fadeOut(tween(90, easing = StandardAccelerate)))
    }

    /** From one window of a session to the one beside it: [direction] is 1 toward the right, -1 toward the left. */
    fun windowSwitch(direction: Int): ContentTransform =
        (slideInHorizontally(enter(LONG)) { direction * it / 10 } + fadeIn(enter(210, 90))) togetherWith
            fadeOut(tween(90, easing = StandardAccelerate))

    /** A notice that lies over the top of the screen and pushes nothing aside. */
    val bannerIn: EnterTransition get() = slideInVertically(enter(MEDIUM)) { -it } + fadeIn(enter(BRISK))
    val bannerOut: ExitTransition get() = slideOutVertically(exit(BRISK)) { -it } + fadeOut(exit(SHORT))
}
