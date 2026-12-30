package com.example.mymaser.mailbox

import com.example.mymaser.document.BotDocumentType
import java.io.File
import java.io.IOException
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

private const val ADDRESS = "https://a.workers.dev"
private const val NOW = 1_798_711_200_000

private val OFFLINE = IOException("No internet")

/** The user's mailbox, which does what it's asked unless [failing] says otherwise. */
private class FakeCalls : MailboxCalls {
    val items = mutableListOf<WaitingItem>()
    val requests = mutableListOf<MuseRequest>()
    val done = mutableListOf<String>()

    /** What's thrown at a call, by its name, instead of doing it. */
    val failing = mutableMapOf<String, IOException>()

    /** The answer to a call is lost, though it was done. */
    val losing = mutableSetOf<String>()

    /** A download waits for this. */
    var gate: CompletableDeferred<Unit>? = null
    val began = CompletableDeferred<Unit>()
    var museKey: String? = null

    private fun call(name: String, what: () -> Unit = {}) {
        failing[name]?.let { throw it }
        done += name
        what()
        if (losing.remove(name)) throw OFFLINE
    }

    override suspend fun claim(connection: Connection, museKey: String) =
        call("claim") { this.museKey = museKey }

    override suspend fun replaceMuseKey(museKey: String) = call("key") { this.museKey = museKey }

    override suspend fun waiting(): Waiting {
        call("waiting")
        return Waiting(items.toList(), requests.toList())
    }

    override suspend fun download(item: WaitingItem): ByteArray {
        began.complete(Unit)
        gate?.await()
        call("get ${item.id}")
        failing["get"]?.let { throw it }
        return ByteArray(item.bytes)
    }

    override suspend fun delete(id: String) = call("delete") {
        done += "delete $id"
        items.removeAll { it.id == id }
    }

    override suspend fun ask(id: String, question: MuseQuestion) =
        call("ask") { requests += MuseRequest(id, question, NOW) }

    override suspend fun cancel(id: String) = call("cancel") { requests.removeAll { it.id == id } }

    override suspend fun disconnect() = call("disconnect") { items.clear() }
}

private class FakeVault : ConnectionVault {
    var kept: Connection? = null
    var isSilent = false
    var isFull = false

    override fun read() = when {
        isSilent -> VaultRead.Unavailable
        else -> kept?.let { VaultRead.Found(it) } ?: VaultRead.Empty
    }

    override fun write(connection: Connection) {
        if (isFull) throw IOException("Full")
        kept = connection
    }

    override fun clear() {
        kept = null
    }
}

class MailboxTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val calls = FakeCalls()
    private val vault = FakeVault()
    private var now = NOW
    private val mailbox by lazy { started() }

    /** As when the app is started again. */
    private fun started() = Mailbox(folder.root, vault, { _, _ -> calls }, { now })

    private fun send(bytes: Int = 3, at: Long = NOW): WaitingItem {
        val id = UUID.randomUUID().toString()
        return WaitingItem(Envelope(id, id, at, ItemKind.Document), bytes, null)
            .also { calls.items += it }
    }

    private val ids get() = mailbox.items.value.orEmpty().map { it.id }
    private val connected get() = mailbox.status.value as MailboxStatus.Connected

    /** With a mailbox that's this phone's, unless it's [new]. */
    private fun test(new: Boolean = false, what: suspend () -> Unit) = runBlocking {
        withTimeout(20_000) {
            if (!new) {
                vault.kept = Connection.create().with(address = ADDRESS, museKey = null)
                mailbox.load()
            }
            what()
        }
    }

    @Test
    fun `what's collected is on the phone before it's deleted in the mailbox`() = test {
        val item = send()
        assertEquals(Collected(1), mailbox.collect())
        assertEquals(listOf("waiting", "get ${item.id}", "delete", "delete ${item.id}"), calls.done)
        assertEquals(listOf(item), started().also { it.load() }.items.value)
        assertEquals(Collected(0), mailbox.collect())
    }

    @Test
    fun `what couldn't be fetched or stored stays in the mailbox`() = test {
        val item = send()
        calls.failing["get"] = OFFLINE
        assertEquals(Collected(0, MailboxProblem.Unreachable), mailbox.collect())
        calls.failing.clear()
        // Nothing can be put where a file is in the way.
        val inTheWay = File(folder.root, "inbox").apply {
            deleteRecursively()
            writeText("")
        }
        assertEquals(Collected(0, MailboxProblem.PhoneFull), mailbox.collect())
        assertEquals(listOf(item), calls.items)
        inTheWay.delete()
        assertEquals(Collected(1), mailbox.collect())
    }

    @Test
    fun `one that couldn't be deleted counts once, and is deleted the next time`() = test {
        val item = send()
        calls.failing["delete"] = OFFLINE
        assertEquals(Collected(1, MailboxProblem.Unreachable), mailbox.collect())
        assertEquals(listOf(item.id), ids)
        calls.failing.clear()
        calls.done.clear()
        assertEquals(Collected(0), mailbox.collect())
        assertEquals(listOf("waiting", "delete", "delete ${item.id}"), calls.done)
        assertEquals(listOf(item.id), ids)
    }

    @Test
    fun `an inbox that's full takes no more, and says so`() = test {
        repeat(201) { send() }
        assertEquals(Collected(200, MailboxProblem.InboxFull), mailbox.collect())
        assertEquals(1, calls.items.size)
        mailbox.settle(ids.take(1))
        assertEquals(Collected(1), mailbox.collect())
    }

    @Test
    fun `a clock that's far ahead deletes nothing`() = test {
        send()
        now += TimeUnit.DAYS.toMillis(40)
        assertEquals(Collected(0), mailbox.collect())
        assertEquals(1, calls.items.size)
        now = NOW
        assertEquals(Collected(1), mailbox.collect())
    }

    @Test
    fun `one item that fails doesn't hold up those behind it`() = test {
        val [expired, broken, right] = List(3) { send() }
        calls.failing["get ${expired.id}"] = MailboxRefusal(404, "not-found")
        calls.failing["get ${broken.id}"] = MailboxRefusal(500, "failed")
        assertEquals(Collected(1, MailboxProblem.Other), mailbox.collect())
        assertEquals(listOf(right.id), ids)
        // When all do, it's the mailbox itself.
        repeat(5) { send() }
        calls.failing["get"] = MailboxRefusal(500, "failed")
        calls.done.clear()
        mailbox.collect()
        assertEquals(2, calls.done.count { it.startsWith("get ") })
    }

    @Test
    fun `what's here can be opened and settled during a download`() = test {
        val [first, second] = List(2) { send() }
        calls.items -= second
        mailbox.collect()
        calls.items += second
        calls.gate = CompletableDeferred()
        runBlocking {
            val collecting = launch { mailbox.collect() }
            calls.gate!!.let { gate ->
                while (calls.done.last() != "waiting") yield()
                assertEquals(OpenedItem.Broken, mailbox.open(first))
                mailbox.settle(listOf(first.id))
                val question = MuseQuestion(setOf(BotDocumentType.Loan))
                assertNull(mailbox.ask(first.id, question))
                gate.complete(Unit)
            }
            collecting.join()
        }
        assertEquals(listOf(second.id), ids)
    }

    @Test
    fun `nothing comes to a phone that was disconnected during the download`() = test {
        send()
        calls.gate = CompletableDeferred()
        runBlocking {
            val collecting = launch { mailbox.collect() }
            calls.began.await()
            assertNull(mailbox.disconnect())
            calls.gate!!.complete(Unit)
            collecting.join()
        }
        assertEquals(emptyList<String>(), ids)
        assertEquals(MailboxStatus.Disconnected, mailbox.status.value)
    }

    @Test
    fun `many that come together are shown together`() = test {
        val shown = mutableListOf<List<WaitingItem>?>()
        runBlocking {
            val watching = launch { mailbox.items.toList(shown) }
            yield()
            repeat(20) { send() }
            mailbox.collect()
            yield()
            watching.cancelAndJoin()
        }
        assertEquals(listOf(0, 20), shown.map { it!!.size })
    }

    @Test
    fun `collecting that was stopped or failed is done again at once`() = test {
        send()
        calls.gate = CompletableDeferred()
        runBlocking {
            val stopped = launch { mailbox.collectIfDue(1000) }
            calls.began.await()
            stopped.cancelAndJoin()
        }
        calls.gate = null
        calls.failing["waiting"] = OFFLINE
        mailbox.collectIfDue(1001)
        assertEquals(0, ids.size)
        calls.failing.clear()
        mailbox.collectIfDue(1002)
        assertEquals(1, ids.size)
        // Once it went well there's no hurry.
        send()
        mailbox.collectIfDue(1003)
        assertEquals(1, ids.size)
        mailbox.collectIfDue(1002 + TimeUnit.MINUTES.toMillis(5))
        assertEquals(2, ids.size)
    }

    @Test
    fun `a mailbox that's another phone's now says so until it's this one's again`() = test {
        calls.failing["waiting"] = MailboxRefusal(401, "wrong-key")
        assertEquals(Collected(0, MailboxProblem.NotOurs), mailbox.collect())
        assertTrue(connected.isRefused)
        calls.failing["waiting"] = OFFLINE
        mailbox.collect()
        assertTrue(connected.isRefused)
        calls.failing.clear()
        mailbox.collect()
        assertFalse(connected.isRefused)
    }

    @Test
    fun `an answer to an earlier connection says nothing of the new one`() = test {
        send()
        calls.gate = CompletableDeferred()
        coroutineScope {
            val collecting = async { mailbox.collect() }
            calls.began.await()
            calls.failing["get"] = MailboxRefusal(401, "wrong-key")
            assertNull(mailbox.disconnect())
            assertNull(mailbox.startSetup())
            calls.gate!!.complete(Unit)
            assertEquals(MailboxProblem.NotOurs, collecting.await().problem)
        }
        assertNull(mailbox.connect(ADDRESS))
        assertFalse(connected.isRefused)
    }

    @Test
    fun `a request that was sent isn't a failure when looking again fails`() = test {
        val question = MuseQuestion(setOf(BotDocumentType.Payslip))
        calls.failing["waiting"] = OFFLINE
        assertNull(mailbox.ask("a", question))
        assertNull(mailbox.ask("a", question))
        val asked = mailbox.requests.value!!.single()
        assertEquals("a" to question, asked.id to asked.question)
        assertNull(mailbox.cancel(asked))
        assertEquals(emptyList<MuseRequest>(), mailbox.requests.value)
        calls.failing["ask"] = MailboxRefusal(429, "too-many-requests")
        assertEquals(MailboxProblem.TooManyRequests, mailbox.ask("b", question))
        assertEquals(emptyList<MuseRequest>(), mailbox.requests.value)
    }

    @Test
    fun `a claim that failed keeps its code, and asking twice does no harm`() = test(new = true) {
        mailbox.load()
        assertNull(mailbox.startSetup())
        val code = (mailbox.status.value as MailboxStatus.SettingUp).setupCode
        assertEquals(MailboxProblem.BadAddress, mailbox.connect("nothing"))
        calls.failing["claim"] = MailboxRefusal(401, "wrong-code")
        assertEquals(MailboxProblem.WrongCode, mailbox.connect(ADDRESS))
        calls.failing.clear()
        calls.losing += "claim"
        assertEquals(MailboxProblem.Unreachable, mailbox.connect(ADDRESS))
        assertEquals(MailboxStatus.SettingUp(code), mailbox.status.value)
        assertNull(mailbox.connect(ADDRESS))
        assertEquals(calls.museKey, mailbox.museKey())
        // The settings were left and opened again meanwhile.
        assertNull(mailbox.connect("$ADDRESS/"))
        assertEquals(MailboxProblem.Other, mailbox.connect("https://b.workers.dev"))
        mailbox.museKeyGiven()
        assertNull(mailbox.museKey())
        assertEquals(MailboxStatus.Connected(ADDRESS, hasNewMuseKey = false), connected)
    }

    @Test
    fun `Muse's new key isn't lost with the mailbox's answer`() = test {
        calls.losing += "key"
        assertEquals(MailboxProblem.Unreachable, mailbox.replaceMuseKey())
        assertTrue(connected.isMuseKeyUnsure)
        val sent = calls.museKey
        // Also when the app was closed meanwhile.
        val again = started()
        assertNull(again.replaceMuseKey())
        assertEquals(sent, calls.museKey)
        assertEquals(sent, again.museKey())
        val status = again.status.value as MailboxStatus.Connected
        assertEquals(true to false, status.hasNewMuseKey to status.isMuseKeyUnsure)
        // Another time it's another key, and one that can't be kept isn't sent.
        again.museKeyGiven()
        assertNull(again.replaceMuseKey())
        assertFalse(sent == calls.museKey)
        again.museKeyGiven()
        val last = calls.museKey
        vault.isFull = true
        assertEquals(MailboxProblem.NotSaved, again.replaceMuseKey())
        assertEquals(last, calls.museKey)
    }

    @Test
    fun `disconnecting forgets nothing until the mailbox knows, unless the user says so`() = test {
        send()
        mailbox.collect()
        calls.failing["disconnect"] = OFFLINE
        assertEquals(MailboxProblem.Unreachable, mailbox.disconnect())
        assertEquals(1 to ADDRESS, ids.size to connected.address)
        assertNull(mailbox.disconnect(anyway = true))
        assertEquals(0 to MailboxStatus.Disconnected, ids.size to mailbox.status.value)
        assertNull(vault.kept)
    }

    @Test
    fun `a mailbox that doesn't know the phone needn't be told`() = test {
        calls.failing["disconnect"] = MailboxRefusal(401, "wrong-key")
        assertNull(mailbox.disconnect())
        assertEquals(MailboxStatus.Disconnected, mailbox.status.value)
    }

    @Test
    fun `a keystore that doesn't answer isn't taken for no mailbox`() = test {
        send()
        mailbox.collect()
        vault.isSilent = true
        val restarted = started()
        assertEquals(Collected(0, MailboxProblem.NoKey), restarted.collect())
        assertEquals(MailboxProblem.NoKey, restarted.disconnect())
        assertEquals(MailboxStatus.Unavailable, restarted.status.value)
        assertEquals(1, restarted.items.value!!.size)
        vault.isSilent = false
        restarted.load()
        assertEquals(ADDRESS, (restarted.status.value as MailboxStatus.Connected).address)
        // One that never answers again.
        vault.isSilent = true
        val last = started()
        assertNull(last.disconnect(anyway = true))
        assertEquals(MailboxStatus.Disconnected, last.status.value)
        assertEquals(emptyList<WaitingItem>(), last.items.value)
    }

    @Test
    fun `the notification is only for what came since`() {
        val [one, two] = List(2) { send() }
        assertNull(newlyWaiting(emptyList(), emptyList()))
        assertNull(newlyWaiting(listOf(one, two), listOf(one)))
        assertEquals(2, newlyWaiting(listOf(one), listOf(one, two)))
        assertEquals(1, newlyWaiting(listOf(one), listOf(two)))
    }
}
