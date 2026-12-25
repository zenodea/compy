package dev.compy.term

import android.graphics.Color
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class KittyImageTest {
    private val terminal = GhosttyTerminal.create(10, 5).apply {
        resize(10, 5, 8, 16)
        render(true)
    }

    @After fun close() = terminal.close()

    private fun send(command: String) = terminal.write("\u001b_G$command\u001b\\".toByteArray())

    // C=1 keeps the cursor still. No text, cursor or scroll changes can trigger a repaint.
    private fun show(pixels: String) = send("a=T,f=32,i=1,p=1,s=1,v=1,C=1,q=2;$pixels")

    private fun assertPicture(color: Int) {
        assertEquals(1, terminal.imageCount)
        assertEquals(color, terminal.picture(1)!!.bitmap.getPixel(0, 0))
    }

    @Test fun animationAdvancesOnlyWhenDueAndStopsScheduling() {
        show("/wAA/w==")
        send("a=f,f=32,i=1,s=1,v=1,z=40,q=2;AAD//w==")
        send("a=a,i=1,r=1,z=30,q=2")
        send("a=a,i=1,s=3,q=2")
        assertEquals(1030L, terminal.tickImages(1000))
        assertTrue(terminal.render(false))
        assertPicture(Color.RED)
        assertEquals(1030L, terminal.tickImages(1029))
        assertFalse(terminal.render(false))
        assertEquals(1070L, terminal.tickImages(1030))
        assertTrue(terminal.render(false))
        assertPicture(Color.BLUE)
        assertEquals(1100L, terminal.tickImages(1070))
        assertTrue(terminal.render(false))
        assertPicture(Color.RED)
        send("a=a,i=1,s=1,q=2")
        assertEquals(0L, terminal.tickImages(1100))
    }

    @Test fun imageOnlyChangesPublishNewFrames() {
        assertFalse(terminal.render(false))
        show("/wAA/w==")
        assertTrue(terminal.render(false))
        assertPicture(Color.RED)
        val generation = terminal.images[1]
        show("AAD//w==")
        assertTrue(terminal.render(false))
        assertNotEquals(generation, terminal.images[1])
        assertPicture(Color.BLUE)
        send("a=d,d=I,i=1,q=2")
        assertTrue(terminal.render(false))
        assertEquals(0, terminal.imageCount)
        assertFalse(terminal.render(false))
    }
}
