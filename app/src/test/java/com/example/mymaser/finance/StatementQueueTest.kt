package com.example.mymaser.finance

import com.example.mymaser.document.ReadingStep
import com.example.mymaser.document.SentToGemini
import com.example.mymaser.finance.statement.StatementRead
import java.lang.ref.WeakReference
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** What the queue shows here is the name of the file it read. */
private fun shown(name: String) = StatementImport.Failed(StatementRead.Reason.Locked, name)

private val unreadable = StatementImport.Failed(StatementRead.Reason.Unknown)

class StatementQueueTest {
    private val scope = CoroutineScope(Dispatchers.Unconfined)
    private val queue = StatementQueue(scope) { shown(it.name.orEmpty()) }

    @After
    fun stop() = scope.cancel()

    private fun file(name: String) = StatementFile(ByteArray(0), name)

    private fun ready(name: String): suspend () -> StatementFile? = { file(name) }

    /** A file that takes until it's completed to load. */
    private fun slow(file: CompletableDeferred<StatementFile?>): suspend () -> StatementFile? =
        { file.await() }

    @Test
    fun `files come in the order they were given`() {
        val first = CompletableDeferred<StatementFile?>()
        queue.add(listOf(slow(first), ready("b")))
        queue.add(listOf(ready("c")))
        assertEquals(StatementImport.Reading, queue.state.value)
        first.complete(file("a"))
        listOf("a", "b", "c").forEach {
            assertEquals(shown(it), queue.state.value)
            queue.next()
        }
        assertEquals(StatementImport.Idle, queue.state.value)
    }

    @Test
    fun `a file that can't be read is said so and passed`() {
        queue.add(listOf({ null }, ready("b")))
        assertEquals(unreadable, queue.state.value)
        queue.next()
        assertEquals(shown("b"), queue.state.value)
    }

    @Test
    fun `a file still loading when the one before it is done comes next`() {
        queue.add(listOf(ready("a")))
        val late = CompletableDeferred<StatementFile?>()
        queue.add(listOf(slow(late)))
        assertEquals(shown("a"), queue.state.value)
        queue.next()
        assertEquals(StatementImport.Reading, queue.state.value)
        late.complete(file("b"))
        assertEquals(shown("b"), queue.state.value)
        queue.next()
        assertEquals(StatementImport.Idle, queue.state.value)
    }

    @Test
    fun `skipping one that loads goes on to the next, and it never comes back`() {
        val stuck = CompletableDeferred<StatementFile?>()
        queue.add(listOf(slow(stuck), ready("b")))
        queue.next()
        assertEquals(shown("b"), queue.state.value)
        stuck.complete(file("a"))
        assertEquals(shown("b"), queue.state.value)
        queue.next()
        assertEquals(StatementImport.Idle, queue.state.value)
    }

    @Test
    fun `what may be done once isn't started over, but what comes of it is`() {
        val sent = CompletableDeferred<String>()
        var asked = 0
        val compared = mutableListOf<CompletableDeferred<Unit>>()
        queue.runOnce(
            StatementImport.ReadingPictures,
            ask = {
                asked++
                sent.await()
            },
            then = {
                CompletableDeferred<Unit>().also(compared::add).await()
                shown(it)
            }
        )
        assertFalse(queue.startOver())
        sent.complete("a")
        assertEquals(1, compared.size)
        assertTrue(queue.startOver())
        assertEquals(listOf(1, 2), listOf(asked, compared.size))
        assertEquals(StatementImport.ReadingPictures, queue.state.value)
        compared.last().complete(Unit)
        assertEquals(shown("a"), queue.state.value)
    }

    @Test
    fun `an answer that comes after it was given up is dropped`() {
        val sent = CompletableDeferred<String>()
        queue.runOnce(StatementImport.ReadingPictures, { sent.await() }) { shown(it) }
        queue.next()
        sent.complete("a")
        assertEquals(StatementImport.Idle, queue.state.value)
    }

    private val progress get() = queue.progress.value!!

    @Test
    fun `it's told which file it is, and of how many`() {
        val first = CompletableDeferred<StatementFile?>()
        queue.add(listOf(slow(first), ready("b")))
        assertEquals(listOf(null, 1, 2), with(progress) { listOf(name, file, files) })
        queue.add(listOf(ready("c")))
        first.complete(file("a"))
        assertEquals(listOf("a", 1, 3), with(progress) { listOf(name, file, files) })
        val reading = queue.reading!!
        queue.next()
        assertEquals(listOf("b", 2, 3), with(progress) { listOf(name, file, files) })
        // What the file that was left still tells is of nothing on screen.
        reading.change { it.at(ReadingStep.Compare) }
        assertEquals(ReadingStep.Open, progress.current)
        queue.clear()
        assertNull(queue.progress.value)
        queue.add(listOf(ready("d")))
        assertEquals(listOf("d", 1, 1), with(progress) { listOf(name, file, files) })
    }

    @Test
    fun `what was sent before it came here is told of that file alone`() {
        queue.add(
            listOf(
                { StatementFile(ByteArray(0), name = null, sent = SentToGemini.Documents) },
                ready("b")
            )
        )
        assertEquals(SentToGemini.Documents, progress.sent)
        queue.next()
        assertEquals(SentToGemini.Nothing, progress.sent)
    }

    @Test
    fun `starting over doesn't take the steps back, but other work has its own`() {
        queue.add(listOf(ready("a")))
        val stuck = CompletableDeferred<StatementImport>()
        queue.run { stuck.await() }
        queue.reading?.change { it.at(ReadingStep.FindDetails) }
        assertTrue(queue.startOver())
        assertEquals(ReadingStep.FindDetails, progress.current)
        queue.run(steps = listOf(ReadingStep.DrawPages)) { stuck.await() }
        assertEquals(listOf(ReadingStep.DrawPages), progress.steps)
        assertEquals("a", progress.name)
    }

    @Test
    fun `clearing drops what loads and what waits`() {
        val stuck = CompletableDeferred<StatementFile?>()
        queue.add(listOf(ready("a"), slow(stuck), ready("c")))
        queue.clear()
        stuck.complete(file("b"))
        assertEquals(StatementImport.Idle, queue.state.value)
        queue.add(listOf(ready("d")))
        assertEquals(shown("d"), queue.state.value)
        queue.next()
        assertEquals(StatementImport.Idle, queue.state.value)
    }

    @Test
    fun `later work takes the place of earlier work`() {
        queue.add(listOf(ready("a")))
        val old = CompletableDeferred<StatementImport>()
        queue.run { old.await() }
        queue.run(meanwhile = shown("comparing")) { shown("new") }
        old.complete(shown("old"))
        assertEquals(shown("new"), queue.state.value)
    }

    @Test
    fun `work going on starts over, and finished work doesn't`() {
        queue.add(listOf(ready("a"), ready("b")))
        assertFalse(queue.startOver())
        assertEquals(shown("a"), queue.state.value)
        val answers = List(2) { CompletableDeferred<StatementImport>() }
        var started = 0
        queue.run { answers[started++].await() }
        assertTrue(queue.startOver())
        answers[0].complete(shown("old"))
        assertEquals(StatementImport.Reading, queue.state.value)
        answers[1].complete(shown("new"))
        assertEquals(shown("new"), queue.state.value)
        // What waits is still there.
        queue.next()
        assertEquals(shown("b"), queue.state.value)
    }

    @Test
    fun `work that starts over can be gone on with, and that isn't lost by another start`() {
        queue.add(listOf(ready("a")))
        val answers = List(3) { CompletableDeferred<StatementImport>() }
        var started = 0
        queue.run(meanwhile = shown("comparing")) { answers[started++].await() }
        assertTrue(queue.startOver { shown((it as StatementImport.Failed).layout + ", moved") })
        assertTrue(queue.startOver())
        assertEquals(shown("comparing"), queue.state.value)
        answers.forEachIndexed { index, answer -> answer.complete(shown("answer $index")) }
        assertEquals(shown("answer 2, moved"), queue.state.value)
    }

    @Test
    fun `a file and the pages made of it are let go of once they're read`() {
        lateinit var read: WeakReference<StatementFile>

        fun load(): StatementFile = file("a").also { read = WeakReference(it) }
        queue.add(listOf(suspend { load() }, ready("b")))
        assertEquals(shown("a"), queue.state.value)
        assertTrue(isGone(read))
        lateinit var pages: WeakReference<ByteArray>

        fun send() = ByteArray(9).let { asked ->
            pages = WeakReference(asked)
            queue.runOnce(StatementImport.ReadingPictures, { asked.size }) { shown("$it") }
        }
        send()
        assertEquals(shown("9"), queue.state.value)
        assertTrue(isGone(pages))
        assertFalse(queue.startOver())
        queue.next()
        assertEquals(shown("b"), queue.state.value)
    }

    private fun isGone(held: WeakReference<*>): Boolean = (1..50).any {
        System.gc()
        Thread.sleep(10)
        held.get() == null
    }

    @Test
    fun `only a few files are in memory at a time`() {
        val loaded = mutableListOf<Int>()
        queue.add(
            List(MAX_FILES_HELD + 3) { index ->
                suspend {
                    loaded += index
                    file("$index")
                }
            }
        )
        // The first was let go of once it was read.
        assertEquals(MAX_FILES_HELD + 1, loaded.size)
        repeat(MAX_FILES_HELD + 3) {
            assertEquals(shown("$it"), queue.state.value)
            queue.next()
        }
        assertEquals(List(MAX_FILES_HELD + 3) { it }, loaded)
        assertEquals(StatementImport.Idle, queue.state.value)
    }
}
