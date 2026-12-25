package dev.compy.ui.palette

import dev.compy.system.withExtension
import org.junit.Assert.assertEquals
import org.junit.Test

class NavigatorTest {
    @Test fun namesAClipboardPictureForWhatItIs() {
        assertEquals("clip.png", withExtension("clip", "image/png"))
        assertEquals("clip.jpg", withExtension("clip", "image/jpeg"))
        assertEquals("drawing.svg", withExtension("drawing", "image/svg+xml"))
        assertEquals("photo.jpg", withExtension("photo.jpg", "image/png"))
        assertEquals("clip", withExtension("clip", null))
        assertEquals(".env", withExtension(".env", null))
    }
}
