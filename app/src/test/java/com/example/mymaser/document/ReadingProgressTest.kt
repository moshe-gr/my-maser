package com.example.mymaser.document

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReadingProgressTest {
    private val steps =
        listOf(ReadingStep.Open, ReadingStep.ReadPages, ReadingStep.FindDetails)
    private val opening = ReadingProgress(steps)

    private fun ReadingProgress.pages(part: Int, read: Float? = null) =
        reading(ReadingStep.ReadPages, ReadShare(part, parts = 2, read))

    @Test
    fun `the bar is of what was read, and never goes back`() {
        val first = opening.pages(0)
        assertEquals(ReadingStep.ReadPages, first.current)
        // Until its lines are found, nobody knows how much there is.
        assertNull(first.percent)
        val half = first.pages(0, 0.5f)
        assertEquals(25, half.percent)
        assertEquals(half, half.pages(0, 0.25f))
        assertEquals(half, half.pages(0))
        val second = half.pages(0, 1f).pages(1)
        assertEquals(listOf(2, 2, 50), listOf(second.part, second.parts, second.percent))
        assertEquals(second, second.pages(0, 1f))
        assertEquals(100, second.pages(1, 1f).percent)
    }

    @Test
    fun `steps only go forward, and only to those there are`() {
        val finding = opening.pages(1, 1f).at(ReadingStep.FindDetails)
        assertNull(finding.percent)
        assertTrue(finding.isDone(ReadingStep.ReadPages))
        assertFalse(finding.isDone(ReadingStep.FindDetails))
        assertEquals(finding, finding.at(ReadingStep.Open))
        assertEquals(finding, finding.at(ReadingStep.Compare))
        assertEquals(finding, finding.pages(1, 1f))
    }

    @Test
    fun `a step found to be needed comes in its own place`() {
        val more = opening.adding(ReadingStep.Compare, ReadingStep.CheckPictures, ReadingStep.Open)
        assertEquals(
            listOf(
                ReadingStep.Open,
                ReadingStep.CheckPictures,
                ReadingStep.ReadPages,
                ReadingStep.FindDetails,
                ReadingStep.Compare
            ),
            more.steps
        )
        assertEquals(ReadingStep.Open, more.current)
    }

    @Test
    fun `what was sent stays told when more is done with the document`() {
        assertEquals(SentToGemini.Nothing, opening.pages(1, 1f).sent)
        val sent = opening.sending(SentToGemini.CoveredPages)
        assertEquals(ReadingStep.Gemini, sent.current)
        val again = sent.startingOver(listOf(ReadingStep.FindDetails, ReadingStep.Compare))
        assertEquals(ReadingStep.FindDetails, again.current)
        assertEquals(SentToGemini.CoveredPages, again.sent)
    }

    @Test
    fun `a reading that was left tells nothing any more`() {
        val board = ReadingBoard()
        val left = board.start(opening)
        left.change { it.at(ReadingStep.ReadPages) }
        assertEquals(ReadingStep.ReadPages, board.progress.value?.current)
        val next = board.start(opening)
        left.change { it.at(ReadingStep.FindDetails) }
        assertEquals(opening, board.progress.value)
        board.stop()
        next.change { it.at(ReadingStep.FindDetails) }
        assertNull(board.progress.value)
    }
}
