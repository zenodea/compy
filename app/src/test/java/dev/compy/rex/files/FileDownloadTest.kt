package dev.compy.rex.files

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import dev.compy.rex.RexError

class FileDownloadTest {
    @Test
    fun `a ticket becomes the hello message`() {
        // A real ticket from Rex: base64url without padding, 16 bytes.
        val hello = FileDownload.hello("UBECUKA5LtUmC8Eqp1iKAQ")
        assertEquals(17, hello?.size)
        assertEquals(0x01.toByte(), hello?.get(0))
        assertArrayEquals(java.util.Base64.getUrlDecoder().decode("UBECUKA5LtUmC8Eqp1iKAQ"), hello?.copyOfRange(1, 17))
        // Padding is harmless.
        assertArrayEquals(hello, FileDownload.hello("UBECUKA5LtUmC8Eqp1iKAQ=="))
    }

    @Test
    fun `a ticket that isn't one is refused`() {
        assertNull(FileDownload.hello(""))
        assertNull(FileDownload.hello("not base64 !"))
        assertNull(FileDownload.hello("AAAA"))
        assertNull(FileDownload.hello("UBECUKA5LtUmC8Eqp1iKAQUBEC"))
    }

    @Test
    fun `only the server's welcome opens the stream`() {
        val welcome = ByteArray(32).also { it[0] = 0x81.toByte() }
        assertTrue(FileDownload.isWelcome(welcome))
        assertFalse(FileDownload.isWelcome(ByteArray(32)))
        assertFalse(FileDownload.isWelcome(ByteArray(0)))
    }

    @Test
    fun `each download gets a reference in the form Rex asks for`() {
        val a = FileDownload.newRef()
        assertTrue(a, Regex("download:[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}").matches(a))
        assertTrue(a != FileDownload.newRef())
    }

    @Test
    fun `refusals become reasons a person can act on`() {
        fun reason(code: String, message: String) = FileDownload.refusal(RexError(code, message, 400), "/x").reason
        assertEquals(DownloadError.Reason.NotFound, reason("not_found", "not found: /x does not exist"))
        assertEquals(DownloadError.Reason.Folder, reason("bad_request", "not a regular file: /x is a directory"))
        assertEquals(DownloadError.Reason.Denied, reason("bad_request", "opening /x: open /x: permission denied"))
        assertEquals(DownloadError.Reason.Failed, reason("bad_request", "not a regular file: /x is a socket"))
        assertEquals(DownloadError.Reason.Lost, reason("disconnected", "Connection closed"))
        assertEquals(DownloadError.Reason.Failed, reason("revision_too_low", "needs 13"))
    }
}
