package com.example.mymaser.document

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SharedFilesTest {

    @Test
    fun `photos and pdfs are supported, other files are not`() {
        assertTrue(isSupportedMimeType("image/jpeg"))
        assertTrue(isSupportedMimeType("application/pdf"))
        assertFalse(isSupportedMimeType("text/plain"))
        assertFalse(isSupportedMimeType("application/zip"))
        assertFalse(isSupportedMimeType(null))
    }

    @Test
    fun `only content another app offers may be read from a share`() {
        val own = "com.example.mymaser"
        assertTrue(isShareableUri("content", "com.android.providers.media.documents", own))
        assertFalse(isShareableUri("file", null, own))
        assertFalse(isShareableUri("content", own, own))
        assertFalse(isShareableUri("content", "$own.fileprovider", own))
        assertFalse(isShareableUri("content", null, own))
    }

    @Test
    fun `a scan has no type of its own and is read as a pdf`() {
        assertEquals("application/pdf", scannedMimeType("file"))
        assertNull(scannedMimeType("content"))
        assertNull(scannedMimeType(null))
    }
}
