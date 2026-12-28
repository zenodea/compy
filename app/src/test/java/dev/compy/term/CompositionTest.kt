package dev.compy.term

import org.junit.Assert.assertEquals
import org.junit.Test

class CompositionTest {
    private fun edit(old: String, new: String) = buildString {
        editComposition(old, new, { append('\b') }, { append(it) })
    }

    @Test fun changingAnEmojiDoesNotEraseThePrecedingCharacter() {
        assertEquals("\b😁", edit("a😀", "a😁"))
        assertEquals("\b\b", edit("a😀b", "a"))
    }

    @Test fun committingAnUnchangedPrefixDoesNotSendItAgain() {
        assertEquals("", edit("a😀", "a😀"))
        assertEquals("b", edit("a😀", "a😀b"))
    }
}
