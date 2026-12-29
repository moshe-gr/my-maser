package com.example.mymaser.gui.viewmodels

import com.example.mymaser.FakeApp
import com.example.mymaser.ai.gemini.AiError
import com.example.mymaser.ai.gemini.AiInput
import com.example.mymaser.ai.gemini.AiResult
import com.example.mymaser.ai.reading.AiClient
import com.example.mymaser.ai.reading.DocumentOpener
import com.example.mymaser.ai.reading.ReadDocuments
import com.example.mymaser.ai.reading.Unlocked
import com.example.mymaser.ai.reading.entriesToJson
import com.example.mymaser.data.HistoryRepository
import com.example.mymaser.data.PendingImport
import com.example.mymaser.document.MIME_PDF
import com.example.mymaser.history.NewEntry
import com.example.mymaser.onOneThread
import com.example.mymaser.records.FakeRecords
import com.example.mymaser.records.Notice
import com.example.mymaser.records.Notices
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private fun file(content: Int) = AiInput.File(byteArrayOf(content.toByte()), MIME_PDF)

private fun reply(vararg names: String) = AiResult.Success(
    names.joinToString(prefix = """{"entries":[""", postfix = "]}") {
        """{"kind":"donation","name":"$it","amount":180}"""
    }
)

/** Answers with [replies] in turn, each once it's completed. */
private class FakeClient : AiClient {
    val sent = mutableListOf<List<AiInput>>()
    val replies = ArrayDeque<CompletableDeferred<AiResult<String>>>()

    fun will(reply: AiResult<String>) {
        replies += CompletableDeferred(reply)
    }

    override suspend fun extract(inputs: List<AiInput>): AiResult<String> {
        sent += inputs
        return replies.removeFirst().await()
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
    var unchecked = emptySet<AiInput.File>()
    var locked = emptySet<AiInput.File>()

    /** While there is one, checking pictures takes until it's completed. */
    var checking: CompletableDeferred<Unit>? = null
    val openings = mutableListOf<Opening>()

    override suspend fun openRedacted(
        inputs: List<AiInput>,
        readHere: Boolean,
        allowed: Set<AiInput.File>,
        sendWhole: Set<AiInput.File>,
        checkPictures: Boolean,
        cleared: Set<AiInput.File>,
        onPictures: () -> Unit
    ): Unlocked {
        assertTrue(checkPictures)
        openings += Opening(inputs, allowed, sendWhole, cleared)
        checking?.let {
            onPictures()
            it.await()
        }
        val given = inputs.toSet()
        val held = given intersect (statements - allowed)
        val unread = given intersect (unchecked - sendWhole)
        return Unlocked(
            inputs = inputs - held - unread - locked,
            locked = (given intersect locked).size,
            unreadable = 0,
            statements = held.filterIsInstance<AiInput.File>(),
            unchecked = unread.filterIsInstance<AiInput.File>()
        )
    }
}

class ImportViewModelTest {
    private val records = FakeRecords()
    private val client = FakeClient()
    private val opener = FakeOpener()
    private val notices = Notices { 0 }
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
        assertEquals(listOf(first), model.takeStatements())
        model.awaitReview()
        assertEquals(listOf(listOf(second)), client.sent)

        // With nothing else there's nothing to go on with.
        model.dismiss()
        model.readFiles(first)
        model.await<ImportState.Statement>()
        assertEquals(listOf(first), model.takeStatements())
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
        assertEquals(listOf("School"), model.awaitReview())
        late.complete(reply("Shul"))
        repeat(10) { yield() }
        assertEquals(listOf("School"), model.awaitReview())
    }

    @Test
    fun `checking pictures is told apart, and can be stopped`() = test { model ->
        opener.checking = CompletableDeferred()
        model.readFiles(first)
        model.await<ImportState.Checking>()
        model.dismiss()
        opener.checking?.complete(Unit)
        repeat(10) { yield() }
        assertEquals(ImportState.Idle, model.state.value)
        assertTrue(client.sent.isEmpty())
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
    fun `a note with one entry opens the form, not the review`() = test { model ->
        client.will(reply("Shul"))
        model.quickAdd("something for the shul, I think it was like last time")
        assertEquals("Shul", model.prefills.first().name)
        assertEquals(ImportState.Idle, model.state.value)
        assertNull(notices.current.value)
    }
}
