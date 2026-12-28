package dev.compy.ui.insert

import dev.compy.rex.agent.TranscriptFeed.Conversation
import dev.compy.system.InsertFiles
import dev.compy.system.PhotoShrink
import dev.compy.system.RecentScreenshots
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class InsertTest {
    @Test
    fun keepsWhereAPickerAnswerGoes() {
        val pane = InsertTarget("block:1")
        val message = InsertTarget("block:1", Conversation("agent:1", "chat:\n2"))
        assertEquals(pane, InsertTarget.decode("p:block:1"))
        assertEquals(pane, InsertTarget.decode(pane.encode()))
        assertFalse(message.encode().contains('\n'))
        assertEquals(message, InsertTarget.decode(message.encode()))
        assertFalse(message == InsertTarget("block:1", Conversation("agent:1", "different")))
        assertFalse(message == InsertTarget("block:1", Conversation("other", "chat:\n2")))
        assertNull(InsertTarget.decode(null))
        assertNull(InsertTarget.decode("x:block:1"))
        assertNull(InsertTarget.decode("p:"))
        assertNull(InsertTarget.decode("m:block:1"))
        assertNull(InsertTarget.decode("c:broken"))
        assertNull(InsertTarget.decode("""c:["block","agent"]"""))
        assertNull(InsertTarget.decode("""c:["block","agent"," "]"""))
    }

    @Test
    fun restoredPickStaysWithItsOriginalServerSessionAndConversation() {
        val target = InsertTarget("block", Conversation("rip", "chat\n1"))
        val pick = InsertPickers.Pending("host", "session", target)
        assertEquals(pick, InsertPickers.Pending.decode(pick.encode()))
        assertNull(InsertPickers.Pending.decode("\nsession\n${target.encode()}"))
        assertNull(InsertPickers.Pending.decode("host\n \n${target.encode()}"))
        assertNull(InsertPickers.Pending.decode("host\nsession\nm:block"))
    }

    @Test
    fun shrinksOnlyPhotosLargerThanTheLimit() {
        assertNull(PhotoShrink.targetSize(2000, 1500))
        assertNull(PhotoShrink.targetSize(800, 600))
        assertNull(PhotoShrink.targetSize(0, 600))
        assertEquals(2000 to 1500, PhotoShrink.targetSize(4000, 3000))
        // Upright photos keep their shape too.
        assertEquals(1500 to 2000, PhotoShrink.targetSize(3000, 4000))
        assertEquals(2000 to 1, PhotoShrink.targetSize(9000, 2))
    }

    @Test
    fun shrinksPhotosButNotScreenshotsOrAnimations() {
        assertTrue(PhotoShrink.shrinks("image/jpeg"))
        assertTrue(PhotoShrink.shrinks("image/HEIC"))
        assertFalse(PhotoShrink.shrinks("image/png"))
        assertFalse(PhotoShrink.shrinks("image/gif"))
        assertFalse(PhotoShrink.shrinks("application/pdf"))
        assertFalse(PhotoShrink.shrinks(null))
        assertEquals("IMG_1.jpg", PhotoShrink.shrunkName("IMG_1.heic"))
        assertEquals("photo.jpg", PhotoShrink.shrunkName("photo"))
        assertEquals(".hidden.jpg", PhotoShrink.shrunkName(".hidden"))
    }

    @Test
    fun knowsScreenshotsByFolderOrName() {
        assertTrue(RecentScreenshots.isScreenshot("Pictures/Screenshots/", "a.png"))
        assertTrue(RecentScreenshots.isScreenshot("DCIM/Screenshots/", "b.jpg"))
        assertTrue(RecentScreenshots.isScreenshot(null, "Screenshot_20261217-093000.png"))
        assertFalse(RecentScreenshots.isScreenshot("DCIM/Camera/", "IMG_1.jpg"))
        assertFalse(RecentScreenshots.isScreenshot(null, null))
    }

    @Test
    fun offersOnlyScreenshotsFromTheLastFewMinutes() {
        val now = 1_000_000_000L
        assertTrue(RecentScreenshots.isRecent(now - 60_000, now))
        assertTrue(RecentScreenshots.isRecent(now - RecentScreenshots.WINDOW_MS, now))
        assertFalse(RecentScreenshots.isRecent(now - RecentScreenshots.WINDOW_MS - 1, now))
        // A clock set a little differently is forgiven, one far in the future isn't.
        assertTrue(RecentScreenshots.isRecent(now + 30_000, now))
        assertFalse(RecentScreenshots.isRecent(now + 3_600_000, now))
        assertEquals("just now", RecentScreenshots.age(now - 20_000, now))
        assertEquals("3 min ago", RecentScreenshots.age(now - 3 * 60_000 - 5, now))
    }

    @Test
    fun makesNamesSafeForTheCache() {
        assertEquals("photo.jpg", InsertFiles.safeName("photo.jpg"))
        assertEquals("b.png", InsertFiles.safeName("a/b.png"))
        assertEquals("ab.png", InsertFiles.safeName("a\u0000b.png"))
        assertNull(InsertFiles.safeName(".."))
        assertNull(InsertFiles.safeName("  "))
        assertNull(InsertFiles.safeName(null))
        assertEquals(120, InsertFiles.safeName("x".repeat(300))?.length)
        assertEquals("x".repeat(116) + ".png", InsertFiles.safeName("x".repeat(300) + ".png"))
    }

    @Test
    fun saysHowFarAnUploadHasGot() {
        assertEquals("1.2 of 4.8 MB", progressText(1_200_000, 4_800_000))
        assertEquals("300 of 900 KB", progressText(300_000, 900_000))
        assertEquals("0 of 12 bytes", progressText(0, 12))
        assertEquals("1.5 GB", byteSize(1_500_000_000))
    }
}
