package com.example.mymaser.ai.reading

import com.example.mymaser.FakeApp
import com.example.mymaser.ai.gemini.AiInput
import com.example.mymaser.document.PdfOpen
import com.example.mymaser.document.PdfUnlocker
import com.example.mymaser.document.ReadShare
import com.example.mymaser.onOneThread
import org.junit.Assert.assertEquals
import org.junit.Test

class LockedPdfOpenerTest {
    private val photo = AiInput.File(byteArrayOf(1), "image/jpeg")
    private val other = AiInput.File(byteArrayOf(2), "image/jpeg")
    private val checked = mutableListOf<Byte>()

    /** What the phone makes of each picture, by what's in it. */
    private val isStatement = mutableMapOf<Byte, Boolean?>()
    private val opener = LockedPdfOpener(
        FakeApp,
        { PdfUnlocker { _, _ -> PdfOpen.NotLocked() } },
        { files, onRead ->
            checked += files.map { it.single() }
            onRead(ReadShare(0, files.size, 1f))
            files.map { isStatement[it.single()] }
        }
    )

    private fun test(test: suspend () -> Unit) = onOneThread {
        FakeApp.reset()
        test()
    }

    @Test
    fun `a photo for the chat is checked before it's attached`() = test {
        isStatement += mapOf(1.toByte() to true, 2.toByte() to false)
        val told = mutableListOf<Float?>()
        val opened = opener.open(listOf(photo, other)) { told += it.ofAll }
        assertEquals(listOf(photo), opened.statements)
        assertEquals(listOf<AiInput>(other), opened.inputs)
        // Also that it began, which takes a while to get any further.
        assertEquals(listOf(null, 0.5f), told)
    }

    @Test
    fun `a photo the phone can't check is asked about`() = test {
        val opened = opener.open(listOf(photo))
        assertEquals(listOf(photo), opened.unchecked)
        assertEquals(emptyList<AiInput>(), opened.inputs)
    }

    @Test
    fun `what the user allowed is attached without another check`() = test {
        isStatement[1] = true
        val allowed = opener.open(listOf(photo), allowStatements = true)
        assertEquals(listOf<AiInput>(photo), allowed.inputs)
        val agreed = opener.open(listOf(photo), sendWhole = setOf(photo))
        assertEquals(listOf<AiInput>(photo), agreed.inputs)
        assertEquals(emptyList<Byte>(), checked)
    }

    @Test
    fun `pictures in emails aren't checked, but those in an import are`() = test {
        isStatement[1] = true
        assertEquals(listOf<AiInput>(photo), opener.openRedacted(listOf(photo)).inputs)
        assertEquals(emptyList<Byte>(), checked)
        val shared = opener.openRedacted(listOf(photo), checkPictures = true)
        assertEquals(listOf(photo), shared.statements)
    }
}
