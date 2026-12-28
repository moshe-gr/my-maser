package com.example.mymaser.document.ocr

import ai.onnxruntime.OrtException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

private const val SIDE = 1_440
private const val ROWS = 40

/** Finds [ROWS] lines on a page, which are all read as [sureness] sure. */
private class FakeModels(
    private val sureness: (Int) -> Float = { 1f },
    private val onFind: () -> Unit = {},
    private val onRead: (Int) -> Unit = {}
) : TextModels {
    val found = AtomicInteger()
    val read = AtomicInteger()
    override val alphabet = "אב"

    override fun find(page: GrayImage): TextMap {
        found.incrementAndGet()
        onFind()
        return TextMap(
            page.width,
            page.height,
            FloatArray(page.width * page.height) {
                val row = it / page.width
                val isText = row % 32 in 8..20 && it % page.width in 100..500 && row / 32 < ROWS
                if (isText) 0.9f else 0f
            }
        )
    }

    override fun read(line: GrayImage): LineScores {
        val count = read.incrementAndGet()
        onRead(count)
        // Two strips, each with a letter that's ahead of the rest by as much as it's sure.
        val lead = if (sureness(count) >= 1f) 20f else 1f
        return LineScores(2, floatArrayOf(0f, lead, 0f, 0f, 0f, lead))
    }
}

class PageReaderTest {
    private val page = GrayImage(SIDE, SIDE, FloatArray(SIDE * SIDE) { WHITE })

    @Test
    fun `lines read to tell the way up aren't read again`() = runBlocking {
        val models = FakeModels()
        assertEquals(2 * ROWS, models.glyphsOn(page, 0).size)
        assertEquals(1 to ROWS, models.found.get() to models.read.get())
    }

    @Test
    fun `a page upside down is turned with the text that was found on it`() = runBlocking {
        // The six longest read badly as they are, and well once they're turned.
        val models = FakeModels(sureness = { if (it <= 6) 0f else 1f })
        val glyphs = models.glyphsOn(page, 0)
        assertEquals(2 * ROWS, glyphs.size)
        assertEquals(1 to ROWS + 6, models.found.get() to models.read.get())
    }

    @Test
    fun `a page that isn't needed any more isn't read to its end`() {
        fun cancelled(models: (Job) -> FakeModels): FakeModels {
            lateinit var made: FakeModels
            assertThrows(CancellationException::class.java) {
                runBlocking {
                    coroutineScope {
                        made = models(coroutineContext.job)
                        made.glyphsOn(page, 0)
                    }
                }
            }
            return made
        }
        val whileFinding = cancelled { job -> FakeModels(onFind = { job.cancel() }) }
        assertEquals(1 to 0, whileFinding.found.get() to whileFinding.read.get())
        // Also while it's found out which way up it is; four lines are read at once.
        val isCancelled = CountDownLatch(1)
        val whileReading = cancelled { job ->
            FakeModels(
                onRead = {
                    if (it == 1) {
                        job.cancel()
                        isCancelled.countDown()
                    }
                    // None of the others is done, and goes on to another line, before that.
                    assertTrue(isCancelled.await(1, TimeUnit.MINUTES))
                }
            )
        }
        assertTrue("${whileReading.read.get()}", whileReading.read.get() <= 4)
    }

    @Test
    fun `what was opened is closed when the rest can't be`() {
        val closed = mutableListOf<Int>()
        val whole = opening {
            listOf(1, 2, 3).forEach { keep(AutoCloseable { closed += it }) }
            this
        }
        assertEquals(emptyList<Int>(), closed)
        whole.close()
        assertEquals(listOf(3, 2, 1), closed)
        closed.clear()
        assertThrows(OrtException::class.java) {
            opening {
                keep(AutoCloseable { closed += 1 })
                OnnxTextModels.open(ByteArray(8), ByteArray(8))
            }
        }
        assertEquals(listOf(1), closed)
    }
}
