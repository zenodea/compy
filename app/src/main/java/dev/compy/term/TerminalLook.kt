package dev.compy.term

/** How the person set terminals to look and behave. Only this device sees these. */
data class TerminalLook(
    /** Row height as a multiple of the font's own. */
    val lineHeight: Float = 1f,
    /** Extra room between letters, in dp. Negative brings them closer. */
    val letterSpacing: Float = 0f,
    /**
     * The cursor's shape, `block`, `bar` or `underline`, until a program asks for another.
     * `program`, which older builds saved, is a block.
     */
    val cursorStyle: String = "program",
    /** The cursor blinks, unless a program asks for a steady one. Off, it never blinks. */
    val cursorBlink: Boolean = true,
    /** How long a blinking cursor stays shown, and then hidden. */
    val cursorBlinkMs: Int = 530,
    /** Thickness of a bar or underline cursor, in dp. */
    val cursorWidth: Float = 2f,
    /** Joins pairs such as `=>` and `!=` into one symbol, in fonts that have them. */
    val ligatures: Boolean = false,
    /** Moves text colors that are too close to their background until they can be read. */
    val improveContrast: Boolean = true,
    /** A tap on the line being typed moves the cursor there. */
    val tapMovesCursor: Boolean = true,
) {
    /** The engine's number for the cursor's shape when no program has asked for one: 0 bar, 1 block, 2 underline. */
    val defaultCursorShape: Int get() = when (cursorStyle) {
        "bar" -> 0
        "underline" -> 2
        else -> 1
    }
}
