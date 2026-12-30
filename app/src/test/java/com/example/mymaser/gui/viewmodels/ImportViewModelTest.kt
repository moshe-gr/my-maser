package com.example.mymaser.gui.viewmodels

import com.example.mymaser.FakeApp
import com.example.mymaser.ai.gemini.AiError
import com.example.mymaser.ai.gemini.AiInput
import com.example.mymaser.ai.gemini.AiResult
import com.example.mymaser.ai.reading.AiClient
import com.example.mymaser.ai.reading.DocumentEntry
import com.example.mymaser.ai.reading.DocumentOpener
import com.example.mymaser.ai.reading.ReadDocuments
import com.example.mymaser.ai.reading.Unlocked
import com.example.mymaser.ai.reading.entriesToJson
import com.example.mymaser.data.HistoryRepository
import com.example.mymaser.data.PendingImport
import com.example.mymaser.document.MIME_PDF
import com.example.mymaser.document.ReadShare
import com.example.mymaser.document.ReadingStep
import com.example.mymaser.document.SentToGemini
import com.example.mymaser.gui.components.ReviewRow
import com.example.mymaser.history.NewEntry
import com.example.mymaser.mailbox.FakeMuse
import com.example.mymaser.mailbox.OpenedItem
import com.example.mymaser.onOneThread
import com.example.mymaser.records.FakeRecords
import com.example.mymaser.records.Notice
import com.example.mymaser.records.Notices
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private fun file(content: Int) = AiInput.File(byteArrayOf(content.toByte()), MIME_PDF)

private fun reply(vararg names: String) = AiResult.Success(
    names.joinToString(prefix = """{"entries":[""", postfix = "]}") {
        """{"kind":"donation","name":"$it","amount":180}"""
    }
)

/** Counts how often the work waiting for something was stopped, rather than only ignored. */
private class Stops {
    private val count = MutableStateFlow(0)

    suspend fun <T> watch(wait: suspend () -> T): T = try {
        wait()
    } catch (e: CancellationException) {
        count.value++
        throw e
    }

    suspend fun awaitOne() = assertEquals(1, count.first { it > 0 })
}

/** Answers with [replies] in turn, each once it's completed. */
private class FakeClient : AiClient {
    val sent = mutableListOf<List<AiInput>>()
    val replies = ArrayDeque<CompletableDeferred<AiResult<String>>>()
    val stops = Stops()

    fun will(reply: AiResult<String>) {
        replies += CompletableDeferred(reply)
    }

    override suspend fun extract(inputs: List<AiInput>): AiResult<String> {
        sent += inputs
        val reply = replies.removeFirst()
        return stops.watch { reply.await() }
    }
}

/** What an import said that may be sent, by [DocumentOpener.openRedacted]. */
private class Opening(
    val inputs: List<AiInput>,
    val allowed: Set<AiInput.File>,
    val sendWhole: Set<AiInput.File>,
    val cleared: Set<AiInput.File>
)

/** Holds back what's said to be a statement or unreadable, until the user allows it. */
private class FakeOpener : DocumentOpener {
    var statements = emptySet<AiInput.File>()

    /** For files that only the import itself has. */
    var areAllStatements = false
    var unchecked = emptySet<AiInput.File>()
    var locked = emptySet<AiInput.File>()

    /** PDFs that go as their text, and those among them the phone can read by itself. */
    var withText = emptySet<AiInput.File>()
    var known = emptySet<AiInput.File>()
    var payslips = emptySet<AiInput.File>()

    /** While there is one, checking pictures takes until it's completed. */
    var checking: CompletableDeferred<Unit>? = null
    val stops = Stops()
    val openings = mutableListOf<Opening>()

    override suspend fun openRedacted(
        inputs: List<AiInput>,
        readHere: Boolean,
        allowed: Set<AiInput.File>,
        sendWhole: Set<AiInput.File>,
        checkPictures: Boolean,
        cleared: Set<AiInput.File>,
        onPictures: (ReadShare) -> Unit
    ): Unlocked {
        assertTrue(checkPictures)
        openings += Opening(inputs, allowed, sendWhole, cleared)
        checking?.let {
            onPictures(ReadShare(0, 2, 0.5f))
            stops.watch { it.await() }
        }
        val given = inputs.toSet()
        val held = given intersect ((if (areAllStatements) given else statements) - allowed)
        val unread = given intersect (unchecked - sendWhole)
        val onPhone =
            if (readHere) known.filter { it in given && it !in held }.toSet() else emptySet()
        return Unlocked(
            inputs = (inputs - held - unread - locked - onPhone).map {
                if (it in withText) AiInput.Text("Its text", isReady = true) else it
            },
            locked = (given intersect locked).size,
            unreadable = 0,
            entries = onPhone.map { DocumentEntry(isDonation = true, "Known", amount = 50.0) },
            statements = held.filterIsInstance<AiInput.File>(),
            unchecked = unread.filterIsInstance<AiInput.File>(),
            payslips = payslips.filter { it in given && it !in held },
            onPhone = onPhone
        )
    }
}

class ImportViewModelTest {
    private val records = FakeRecords()
    private val client = FakeClient()
    private val opener = FakeOpener()
    private val notices = Notices { 0 }
    private val muse = FakeMuse()
    private val first = file(1)
    private val second = file(2)

    private fun test(isAiOn: Boolean = true, test: suspend (ImportViewModel) -> Unit) =
        onOneThread { scope ->
            FakeApp.reset(isAiOn)
            test(model(scope))
        }

    private fun model(scope: CoroutineScope) = ImportViewModel(
        FakeApp,
        HistoryRepository(records.historyDao),
        records.emailDao,
        records.source(scope),
        records.changes(scope),
        notices,
        client,
        opener,
        muse,
        scope
    )

    private fun ImportViewModel.readFiles(vararg files: AiInput.File) =
        read { ReadDocuments(files.toList(), skipped = 0) }

    private suspend inline fun <reified T : ImportState> ImportViewModel.await(): T =
        state.first { it is T } as T

    private suspend fun ImportViewModel.awaitReview(): List<String> =
        await<ImportState.Review>().entries.map { it.entry.name }

    private fun entry(name: String) = NewEntry(name, 180.0, "ILS", isDonation = true)

    @Test
    fun `a document is read, reviewed, saved and undone`() = test { model ->
        client.will(reply("Shul"))
        model.readFiles(first)
        assertEquals(ImportState.Reading, model.state.value)
        assertEquals(listOf("Shul"), model.awaitReview())
        assertEquals(listOf(listOf(first)), client.sent)
        assertTrue(records.entries.isEmpty())

        model.saveReview(listOf(entry("Shul")))
        assertEquals(ImportState.Idle, model.state.value)
        val posted = notices.current.first { it != null }!!
        assertEquals(Notice.EntriesSaved(1), posted.notice)
        assertEquals(listOf("Shul"), records.entries.map { it.name })
        // A second tap has nothing to save any more.
        model.saveReview(listOf(entry("Shul")))
        assertEquals(1, records.entries.size)

        notices.undo(posted)
        records.stored.first { it.isEmpty() }
    }

    @Test
    fun `a file from Muse is settled once an entry from it is saved, and comes back`() =
        test { model ->
            val id = muse.add(OpenedItem.File("a.pdf", "%PDF-1.7".encodeToByteArray()))
            client.will(reply("Shul"))
            model.readFromMuse(id)
            assertEquals(listOf("Shul"), model.awaitReview())
            assertEquals(
                "application/pdf",
                (client.sent.single().single() as AiInput.File).mimeType
            )
            model.dismiss()
            assertEquals(1, muse.items.value!!.size)

            // What's read after it has nothing to do with it.
            client.will(reply("Shul"))
            model.readFiles(first)
            model.awaitReview()
            model.saveReview(listOf(entry("Shul")))
            notices.current.first { it != null }
            assertEquals(1, muse.items.value!!.size)

            client.will(reply("School"))
            model.readFromMuse(id)
            model.awaitReview()
            model.saveReview(listOf(entry("School")))
            muse.items.first { it!!.isEmpty() }
            notices.undo(notices.current.first { records.entries.size == 2 }!!)
            muse.items.first { it!!.size == 1 }
            assertEquals(listOf("Shul"), records.entries.map { it.name })
        }

    @Test
    fun `a file from Muse that's taken to Finances is settled there`() = test { model ->
        val id = muse.add(OpenedItem.File("a.pdf", "%PDF-1.7".encodeToByteArray()))
        opener.areAllStatements = true
        model.readFromMuse(id)
        model.await<ImportState.Statement>()
        assertEquals(listOf(id), model.takeStatements().map { it.museItem })
        assertEquals(1, muse.items.value!!.size)

        // What's shared by the user is none of Muse's.
        model.readFiles(first)
        model.await<ImportState.Statement>()
        assertEquals(listOf(null), model.takeStatements().map { it.museItem })
    }

    @Test
    fun `an entry edited after an import outlives its undo`() = test { model ->
        client.will(reply("Shul", "School"))
        model.readFiles(first)
        model.awaitReview()
        model.saveReview(listOf(entry("Shul"), entry("School")))
        val posted = notices.current.first { it != null }!!
        val edited = records.entries.first().copy(amount = 200.0)
        records.stored.value += edited.id to edited

        notices.undo(posted)
        val after = notices.current.first { it != null }!!
        assertEquals(Notice.EditedKept(1), after.notice)
        assertEquals(listOf(edited), records.entries)
    }

    @Test
    fun `a statement isn't sent unless the user says so`() = test { model ->
        opener.statements = setOf(first)
        model.readFiles(first, second)
        assertEquals(ImportState.Statement(1), model.await<ImportState.Statement>())
        assertTrue(client.sent.isEmpty())

        client.will(reply("Shul"))
        model.readStatementsAnyway()
        model.awaitReview()
        assertEquals(setOf(first), opener.openings.last().allowed)
        assertEquals(listOf(listOf(first, second)), client.sent)
    }

    @Test
    fun `a statement taken to Finances leaves the other documents to be read`() = test { model ->
        opener.statements = setOf(first)
        model.readFiles(first, second)
        model.await<ImportState.Statement>()
        client.will(reply("Shul"))
        assertEquals(listOf(ForFinances(first)), model.takeStatements())
        model.awaitReview()
        assertEquals(listOf(listOf(second)), client.sent)

        // With nothing else there's nothing to go on with.
        model.dismiss()
        model.readFiles(first)
        model.await<ImportState.Statement>()
        assertEquals(listOf(ForFinances(first)), model.takeStatements())
        assertEquals(ImportState.Idle, model.state.value)
        assertEquals(1, client.sent.size)
    }

    @Test
    fun `a file the phone couldn't check is sent only when the user agrees`() = test { model ->
        opener.unchecked = setOf(first)
        model.readFiles(first)
        assertEquals(ImportState.Unchecked(1), model.await<ImportState.Unchecked>())
        model.skipUnchecked()
        assertEquals(ImportState.Idle, model.state.value)
        assertTrue(client.sent.isEmpty())

        model.readFiles(first)
        model.await<ImportState.Unchecked>()
        client.will(reply("Shul"))
        model.sendUnchecked()
        model.awaitReview()
        assertEquals(setOf(first), opener.openings.last().sendWhole)
        assertEquals(listOf(listOf(first)), client.sent)
    }

    @Test
    fun `with a statement and an unchecked file, the user is asked about each`() = test { model ->
        opener.statements = setOf(first)
        opener.unchecked = setOf(second)
        model.readFiles(first, second)
        model.await<ImportState.Statement>()
        model.takeStatements()
        assertEquals(ImportState.Unchecked(1), model.state.value)
        assertTrue(client.sent.isEmpty())
    }

    @Test
    fun `a locked or an empty document is said so`() = test { model ->
        opener.locked = setOf(first)
        model.readFiles(first)
        assertEquals(ImportState.Empty(skipped = 0, locked = 1), model.await<ImportState.Empty>())
        assertTrue(client.sent.isEmpty())

        model.dismiss()
        client.will(reply())
        model.readFiles(second)
        assertEquals(ImportState.Empty(skipped = 0), model.await<ImportState.Empty>())
    }

    @Test
    fun `nothing is sent while AI is off`() = test(isAiOn = false) { model ->
        model.readFiles(first)
        assertEquals(ImportState.Failed(AiError.Disabled), model.await<ImportState.Failed>())
        assertTrue(client.sent.isEmpty())
    }

    @Test
    fun `a failed read is tried again without asking again`() = test { model ->
        opener.statements = setOf(first)
        model.readFiles(first)
        model.await<ImportState.Statement>()
        client.will(AiResult.Error(AiError.Network))
        model.readStatementsAnyway()
        assertEquals(ImportState.Failed(AiError.Network), model.await<ImportState.Failed>())

        client.will(reply("Shul"))
        model.retry()
        assertEquals(listOf("Shul"), model.awaitReview())
        assertEquals(List(2) { listOf(first) }, client.sent)
        assertEquals(setOf(first), opener.openings.last().allowed)
    }

    @Test
    fun `an answer that comes after it was closed changes nothing`() = test { model ->
        val late = CompletableDeferred<AiResult<String>>()
        client.replies += late
        model.readFiles(first)
        while (client.sent.isEmpty()) yield()
        model.dismiss()
        assertEquals(ImportState.Idle, model.state.value)
        client.stops.awaitOne()
        late.complete(reply("Shul"))
        repeat(10) { yield() }
        assertEquals(ImportState.Idle, model.state.value)
    }

    @Test
    fun `a new document takes the place of the one being read`() = test { model ->
        val late = CompletableDeferred<AiResult<String>>()
        client.replies += late
        client.will(reply("School"))
        model.readFiles(first)
        while (client.sent.isEmpty()) yield()
        model.readFiles(second)
        client.stops.awaitOne()
        assertEquals(listOf("School"), model.awaitReview())
        late.complete(reply("Shul"))
        repeat(10) { yield() }
        assertEquals(listOf("School"), model.awaitReview())
    }

    @Test
    fun `checking pictures is told apart, and can be stopped`() = test { model ->
        opener.checking = CompletableDeferred()
        model.readFiles(first)
        val checking = model.progress.first { it?.percent != null }!!
        assertEquals(ReadingStep.CheckPictures, checking.current)
        assertEquals(25, checking.percent)
        assertEquals(SentToGemini.Nothing, checking.sent)
        model.dismiss()
        assertNull(model.progress.value)
        opener.stops.awaitOne()
        opener.checking?.complete(Unit)
        repeat(10) { yield() }
        assertEquals(ImportState.Idle, model.state.value)
        assertTrue(client.sent.isEmpty())
    }

    private suspend fun ImportViewModel.awaitStep(step: ReadingStep) =
        progress.first { it?.current == step }!!

    @Test
    fun `it says that something left the phone from when it does`() = test { model ->
        val answer = CompletableDeferred<AiResult<String>>()
        opener.statements = setOf(first)
        model.read { ReadDocuments(listOf(first), skipped = 0, name = "receipt.pdf") }
        model.await<ImportState.Statement>()
        assertEquals(SentToGemini.Nothing, model.progress.value?.sent)

        client.replies += answer
        model.readStatementsAnyway()
        assertEquals(SentToGemini.Nothing, model.progress.value?.sent)
        val sent = model.awaitStep(ReadingStep.Gemini)
        assertEquals(SentToGemini.Documents, sent.sent)
        assertEquals("receipt.pdf", sent.name)
        assertEquals(
            listOf(ReadingStep.Open, ReadingStep.Gemini, ReadingStep.Compare),
            sent.steps
        )
        answer.complete(AiResult.Error(AiError.Network))
        model.await<ImportState.Failed>()

        // It was sent once, so that's still so while it's read again.
        client.will(reply("Shul"))
        model.retry()
        assertEquals(SentToGemini.Documents, model.progress.value?.sent)
        model.awaitReview()

        client.will(reply("Shul"))
        model.readFiles(second)
        assertEquals(SentToGemini.Nothing, model.progress.value?.sent)
        model.awaitReview()
    }

    @Test
    fun `a PDF that went as text is still that document when it's read again`() = test { model ->
        opener.withText = setOf(first)
        client.will(AiResult.Error(AiError.Network))
        model.read { ReadDocuments(listOf(first), skipped = 0, name = "receipt.pdf") }
        model.await<ImportState.Failed>()

        client.replies += CompletableDeferred<AiResult<String>>()
        model.retry()
        while (client.sent.size < 2) yield()
        val again = model.progress.value!!
        assertEquals(listOf("receipt.pdf", 1), listOf(again.name, again.documents))
        assertEquals(SentToGemini.Documents, again.sent)
    }

    @Test
    fun `text alone is sent as text`() = test { model ->
        client.replies += CompletableDeferred<AiResult<String>>()
        model.read { ReadDocuments(listOf(AiInput.Text("I gave 180")), skipped = 0) }
        val progress = model.awaitSent()
        assertEquals(SentToGemini.Text, progress.sent)
        assertEquals(listOf(ReadingStep.Gemini, ReadingStep.Compare), progress.steps)
        assertEquals(0, progress.documents)
        assertFalse(progress.isNote)
    }

    private suspend fun ImportViewModel.awaitSent() =
        progress.first { it != null && it.sent != SentToGemini.Nothing }!!

    @Test
    fun `what the phone reads is sent only once the user asks for Gemini`() = test { model ->
        opener.known = setOf(first)
        model.readFiles(first)
        assertEquals(listOf("Known"), model.awaitReview())
        assertTrue(client.sent.isEmpty())
        val onPhone = model.progress.value!!
        assertEquals(SentToGemini.Nothing, onPhone.sent)
        assertEquals(ReadingStep.Compare, onPhone.current)

        client.replies += CompletableDeferred<AiResult<String>>()
        model.readWithGemini()
        assertEquals(SentToGemini.Documents, model.awaitSent().sent)
        assertEquals(listOf(listOf(first)), client.sent)
    }

    @Test
    fun `what was sent before a question is still told after it`() = test { model ->
        opener.known = setOf(first)
        client.will(reply("Shul"))
        model.readFiles(first, second)
        model.awaitReview()

        opener.statements = setOf(second)
        model.readWithGemini()
        model.await<ImportState.Statement>()
        client.will(reply("Shul"))
        assertEquals(listOf(ForFinances(second, wasSent = true)), model.takeStatements())
        assertEquals(ImportState.Reading, model.state.value)
        assertEquals(SentToGemini.Documents, model.progress.value?.sent)
        model.awaitReview()
    }

    @Test
    fun `Finances is told which payslips were sent`() = test { model ->
        opener.payslips = setOf(first, second)
        opener.known = setOf(first)
        opener.withText = setOf(second)
        client.will(reply("Acme"))
        model.readFiles(first, second)
        model.awaitReview()
        model.keepPayslips(true)
        assertEquals(
            listOf(ForFinances(first), ForFinances(second, wasSent = true)),
            model.closeReview()
        )

        // Those of another import have nothing to do with it.
        opener.known = setOf(second)
        model.readFiles(second)
        model.awaitReview()
        model.keepPayslips(true)
        assertEquals(listOf(ForFinances(second)), model.closeReview())
    }

    @Test
    fun `a note is no document, and has nothing to open`() = test { model ->
        client.replies += CompletableDeferred<AiResult<String>>()
        model.quickAdd("something for the shul, I think it was like last time")
        val progress = model.progress.first { it?.sent == SentToGemini.Text }!!
        assertTrue(progress.isNote)
        assertEquals(listOf(ReadingStep.Gemini, ReadingStep.Compare), progress.steps)
    }

    @Test
    fun `with AI off nothing is said to be sent`() = test(isAiOn = false) { model ->
        model.readFiles(first)
        model.await<ImportState.Failed>()
        assertEquals(SentToGemini.Nothing, model.progress.value?.sent)
    }

    @Test
    fun `emails are reviewed, and settled only once saved`() = test { model ->
        client.will(reply("Shul"))
        model.readFiles(first)
        val found = model.await<ImportState.Review>().entries.map { it.entry }
        model.dismiss()

        val email =
            PendingImport("mail", "", entriesToJson(found), createdAt = 0, PendingImport.PENDING)
        records.pendingEmails.value = listOf(email)
        // Only read while a screen shows them.
        model.pendingEmails.first { it.isNotEmpty() }
        model.reviewEmails()
        assertEquals(listOf("mail"), model.await<ImportState.Review>().emailIds)
        model.closeReview()
        assertTrue(records.settledEmails.value.isEmpty())

        model.reviewEmails()
        model.await<ImportState.Review>()
        model.saveReview(listOf(entry("Shul")))
        notices.current.first { it != null }
        assertEquals(setOf("mail"), records.settledEmails.value)
    }

    @Test
    fun `undoing a review of several emails loses none of them`() = test { model ->
        client.will(reply("Shul", "School"))
        model.readFiles(first)
        val found = model.await<ImportState.Review>().entries.map { it.entry }
        model.dismiss()
        records.pendingEmails.value = found.map {
            PendingImport(it.name, "", entriesToJson(listOf(it)), 0, PendingImport.PENDING)
        }
        model.pendingEmails.first { it.size == 2 }
        model.reviewEmails()
        val rows = model.await<ImportState.Review>().entries.map(::ReviewRow)
        // Whatever the user corrects or leaves out, the others still belong to their own email.
        model.saveReview(rows.mapNotNull { it.copy(name = "Corrected").toNewEntry(nowMillis = 0) })
        val posted = notices.current.first { it != null }!!
        assertEquals(setOf("Shul", "School"), records.settledEmails.value)
        val edited = records.entries.first().copy(amount = 200.0)
        records.stored.value += edited.id to edited

        notices.undo(posted)
        records.settledEmails.first { it == setOf("Shul") }
        assertEquals(listOf(edited), records.entries)
    }

    @Test
    fun `a note with one entry opens the form, not the review`() = test { model ->
        client.will(reply("Shul"))
        model.quickAdd("something for the shul, I think it was like last time")
        assertEquals("Shul", model.prefills.first().name)
        assertEquals(ImportState.Idle, model.state.value)
        assertNull(notices.current.value)
    }
}
