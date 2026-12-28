package com.example.mymaser.gmail

import androidx.datastore.preferences.core.preferencesOf
import com.example.mymaser.ai.gemini.AiError
import com.example.mymaser.ai.gemini.AiInput
import com.example.mymaser.ai.gemini.AiResult
import com.example.mymaser.ai.gemini.MAX_FILE_BYTES
import com.example.mymaser.ai.reading.AiClient
import com.example.mymaser.ai.reading.DocumentEntry
import com.example.mymaser.ai.reading.DocumentImporter
import com.example.mymaser.ai.reading.ExtractedEntry
import com.example.mymaser.ai.reading.Unlocked
import com.example.mymaser.ai.reading.entriesFromJson
import com.example.mymaser.ai.reading.entriesToJson
import com.example.mymaser.ai.reading.unlockPdfs
import com.example.mymaser.data.PendingImport
import com.example.mymaser.data.PendingImportStore
import com.example.mymaser.document.PdfOpen
import com.example.mymaser.preferences.MaserBasis
import com.example.mymaser.preferences.SettingsKeys
import java.io.IOException
import java.time.LocalDate
import java.time.ZoneId
import java.util.Base64
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GmailTest {

    private fun encode(text: String) = Base64.getUrlEncoder().encodeToString(text.toByteArray())

    private val decode: (String) -> String = { String(Base64.getUrlDecoder().decode(it)) }

    @Test
    fun `query searches recent mail for any keyword`() {
        assertEquals(
            "newer_than:35d (תלוש OR \"pay slip\" OR receipt)",
            buildGmailQuery("תלוש, pay slip ,receipt,")
        )
        assertTrue(buildGmailQuery(" , ").contains("payslip"))
    }

    @Test
    fun `default query finds donation platforms' charge confirmations`() {
        val query = buildGmailQuery(DEFAULT_GMAIL_KEYWORDS)
        assertTrue(query.contains("\"אישור ביצוע תשלום\""))
        assertTrue(query.contains("\"הוראת קבע\""))
    }

    @Test
    fun `message ids`() {
        assertEquals(listOf("a", "b"), parseMessageIds("""{"messages":[{"id":"a"},{"id":"b"}]}"""))
        assertEquals(emptyList<String>(), parseMessageIds("""{"resultSizeEstimate":0}"""))
    }

    @Test
    fun `message subject, plain text and pdf parts`() {
        val json = """
            {"id":"m1","payload":{"mimeType":"multipart/mixed",
              "headers":[{"name":"Subject","value":"תלוש שכר אוקטובר"}],
              "parts":[
                {"mimeType":"multipart/alternative","parts":[
                  {"mimeType":"text/plain","filename":"","body":{"data":"${encode("Net pay 9,000")}"}},
                  {"mimeType":"text/html","filename":"","body":{"data":"${encode("<b>ignored</b>")}"}}]},
                {"mimeType":"application/pdf","filename":"slip.pdf","body":{"attachmentId":"att1","size":1234}}]}}
        """
        val message = parseMessage(json, decode)
        assertEquals("תלוש שכר אוקטובר", message.subject)
        assertEquals("Net pay 9,000", message.text)
        assertEquals(listOf(GmailMessage.PdfRef("att1", null, 1234)), message.pdfs)
        assertEquals(null, message.receivedMillis)
    }

    @Test
    fun `message arrival time`() {
        val json =
            """{"id":"m3","internalDate":"1796716057000","payload":{"mimeType":"text/plain"}}"""
        assertEquals(1796716057000L, parseMessage(json, decode).receivedMillis)
    }

    @Test
    fun `a payslip with no payment date printed gets the email's arrival day`() {
        // 2026-12-08 07:47 UTC, already the 8th in Israel.
        val arrived = 1796716057000L
        val source =
            FakeSource(mapOf("1" to GmailMessage("1", "slip", "body ₪100", emptyList(), arrived)))
        val store = FakeStore()
        val client = ScriptedClient(
            mapOf(
                "slip" to AiResult.Success(
                    """{"entries":[{"kind":"income","name":"Acme","amount":9000,"payMonth":"2026-11"},
                    {"kind":"donation","name":"Yad","amount":180,"date":"2026-12-01"}]}"""
                )
            )
        )
        runBlocking {
            GmailImporter(
                store,
                DocumentImporter(client) { true },
                zone = ZoneId.of("Asia/Jerusalem")
            )
                .run(
                    source,
                    "q",
                    MaserBasis.Net,
                    "ILS",
                    nowMillis = arrived
                )
        }
        assertEquals(
            listOf(LocalDate.of(2026, 12, 8), LocalDate.of(2026, 12, 1)),
            entriesFromJson(store.items.getValue("1").entriesJson).map { it.date }
        )
    }

    @Test
    fun `html only mail becomes text`() {
        val json = """{"id":"m2","payload":{"mimeType":"text/html","body":{"data":"${encode(
            "<style>p{}</style><p>Thank you for your donation</p><p>Total: 180&nbsp;₪</p>"
        )}"}}}"""
        assertEquals("Thank you for your donation\nTotal: 180 ₪", parseMessage(json, decode).text)
    }

    @Test
    fun `characters written as numbers are read, so their amounts are found`() {
        val text =
            htmlToText("&#1514;&#1512;&#1493;&#1502;&#1492;&#160;&#8362;180 &#x20AC;5")
        assertEquals("תרומה ₪180 €5", text)
        assertEquals("&#9999999;", htmlToText("&#9999999;"))
    }

    @Test
    fun `an email with no amount is settled without being sent`() {
        var sent = 0
        val client = object : AiClient {
            override suspend fun extract(inputs: List<AiInput>): AiResult<String> {
                sent++
                return AiResult.Success("""{"entries":[]}""")
            }
        }
        val pdf = listOf(GmailMessage.PdfRef(null, "AQ", 1))
        val source = FakeSource(
            mapOf(
                "1" to GmailMessage("1", "Your receipt", "Attached. Sent 12/2026", emptyList()),
                "2" to GmailMessage("2", "Your receipt", "It's attached", pdf),
                "3" to GmailMessage("3", "קבלה", "סכום התרומה: 180", emptyList())
            )
        )
        val store = FakeStore()
        assertEquals(GmailRun(found = 0), run(source, store, client))
        assertEquals(2, sent)
        assertEquals(PendingImport.DONE, store.items.getValue("1").status)
    }

    @Test
    fun `entries survive storage`() {
        val entries = listOf(
            ExtractedEntry(false, "Acme", 9000.0, "ILS", LocalDate.of(2026, 10, 31)),
            ExtractedEntry(true, "יד אליעזר", 180.0, "USD", null, knownName = "Yad Eliezer"),
            ExtractedEntry(true, "Shul", 50.0, "ILS", null, onPhone = true)
        )
        assertEquals(entries, entriesFromJson(entriesToJson(entries)))
    }

    private class FakeSource(private val messages: Map<String, GmailMessage>) : GmailSource {
        override suspend fun search(query: String) = messages.keys.toList()

        override suspend fun message(id: String) = messages.getValue(id)

        override suspend fun pdf(messageId: String, ref: GmailMessage.PdfRef): ByteArray =
            byteArrayOf(1)
    }

    private class FakeStore(known: List<String> = emptyList()) : PendingImportStore {
        val items = known
            .associateWith { PendingImport(it, "", "[]", 0, PendingImport.DONE) }
            .toMutableMap()

        override suspend fun knownIds(ids: List<String>) =
            ids.filter { items[it]?.let { item -> item.status != PendingImport.RETRY } == true }

        override suspend fun retryIds(ids: List<String>) =
            ids.filter { items[it]?.status == PendingImport.RETRY }

        override suspend fun insert(item: PendingImport) {
            items[item.messageId] = item
        }
    }

    private class ScriptedClient(private val replies: Map<String, AiResult<String>>) : AiClient {
        override suspend fun extract(inputs: List<AiInput>): AiResult<String> {
            val text = (inputs.first() as AiInput.Text).text
            return replies.entries.first { text.contains(it.key) }.value
        }
    }

    private val receipt = DocumentEntry(isDonation = true, name = "Shul", amount = 180.0)

    private fun message(id: String, subject: String) =
        GmailMessage(id, subject, "body ₪100", emptyList())

    private fun run(source: GmailSource, store: FakeStore, client: AiClient) = runBlocking {
        GmailImporter(store, DocumentImporter(client) { true })
            .run(
                source,
                "q",
                MaserBasis.Net,
                "ILS",
                nowMillis = 1
            )
    }

    @Test
    fun `new emails with entries wait for review, others are remembered as done`() {
        val source = FakeSource(
            mapOf(
                "1" to message("1", "slip"),
                "2" to message("2", "newsletter"),
                "3" to message("3", "old")
            )
        )
        val store = FakeStore(known = listOf("3"))
        val client = ScriptedClient(
            mapOf(
                "slip" to
                    AiResult.Success(
                        """{"entries":[{"kind":"income","name":"Acme","amount":9000}]}"""
                    ),
                "newsletter" to AiResult.Success("""{"entries":[]}""")
            )
        )
        assertEquals(GmailRun(found = 1), run(source, store, client))
        assertEquals(PendingImport.PENDING, store.items.getValue("1").status)
        assertEquals("Acme", entriesFromJson(store.items.getValue("1").entriesJson).single().name)
        assertEquals(PendingImport.DONE, store.items.getValue("2").status)
    }

    @Test
    fun `quota stops the run without remembering the email`() {
        val store = FakeStore()
        val client = ScriptedClient(mapOf("slip" to AiResult.Error(AiError.QuotaExceeded)))
        assertEquals(
            GmailRun(found = 0, stoppedBy = AiError.QuotaExceeded),
            run(FakeSource(mapOf("1" to message("1", "slip"))), store, client)
        )
        assertTrue(store.items.isEmpty())
    }

    @Test
    fun `an email whose PDF can't be opened yet is left for a later run`() {
        val store = FakeStore()
        val client = ScriptedClient(mapOf("slip" to AiResult.Success("""{"entries":[]}""")))
        val source = FakeSource(
            mapOf(
                "1" to GmailMessage("1", "slip", "body", listOf(GmailMessage.PdfRef(null, "AQ", 1)))
            )
        )
        val found = runBlocking {
            GmailImporter(
                store,
                DocumentImporter(client) { true },
                unlock = { Unlocked(emptyList(), locked = 1, unreadable = 0) }
            )
                .run(
                    source,
                    "q",
                    MaserBasis.Net,
                    "ILS",
                    nowMillis = 1
                )
        }
        assertEquals(GmailRun(found = 0, locked = 1), found)
        assertTrue(store.items.isEmpty())
    }

    @Test
    fun `many locked emails don't keep the ones after them from being read`() {
        val locked =
            (1..12).map {
                GmailMessage("$it", "locked", "", listOf(GmailMessage.PdfRef(null, "AQ", 1)))
            }
        val source = FakeSource((locked + message("last", "slip")).associateBy { it.id })
        val client = ScriptedClient(
            mapOf(
                "slip" to
                    AiResult.Success(
                        """{"entries":[{"kind":"income","name":"Acme","amount":9000}]}"""
                    )
            )
        )
        val run = runBlocking {
            GmailImporter(
                FakeStore(),
                DocumentImporter(client) { true },
                unlock = { inputs ->
                    val files = inputs.filterIsInstance<AiInput.File>()
                    Unlocked(inputs - files.toSet(), locked = files.size, unreadable = 0)
                }
            )
                .run(
                    source,
                    "q",
                    MaserBasis.Net,
                    "ILS",
                    nowMillis = 1
                )
        }
        assertEquals(GmailRun(found = 1, locked = 12), run)
    }

    @Test
    fun `an email whose receipt was read on the phone is found without the AI`() {
        val store = FakeStore()
        val run = runBlocking {
            GmailImporter(
                store,
                DocumentImporter(ScriptedClient(emptyMap())) { error("Nothing is sent") },
                unlock = { Unlocked(emptyList(), 0, 0, entries = listOf(receipt)) }
            )
                .run(
                    FakeSource(mapOf("1" to message("1", "receipt"))),
                    "q",
                    MaserBasis.Net,
                    "ILS",
                    nowMillis = 1
                )
        }
        assertEquals(GmailRun(found = 1), run)
        val stored = store.items.values.single()
        assertEquals(PendingImport.PENDING, stored.status)
        val entry = entriesFromJson(stored.entriesJson).single()
        assertEquals(180.0, entry.amount, 0.0)
        assertTrue(entry.onPhone)
    }

    @Test
    fun `an email with a statement is settled without sending any of it`() {
        val store = FakeStore()
        val statement = AiInput.File(byteArrayOf(1), "application/pdf")
        val heard = mutableListOf<Pair<String, Int>>()
        val run = runBlocking {
            GmailImporter(
                store,
                DocumentImporter(ScriptedClient(emptyMap())) { error("Nothing is sent") },
                unlock = {
                    Unlocked(
                        listOf(AiInput.Text("Your charge is ₪3,200")),
                        locked = 0,
                        unreadable = 0,
                        statements = listOf(statement)
                    )
                },
                onLeftOut = { id, why ->
                    assertEquals(GmailLeftOut.Statement, why)
                    heard += id to store.items.size
                }
            ).run(
                FakeSource(
                    mapOf("1" to message("1", "statement"), "2" to message("2", "statement"))
                ),
                "q",
                MaserBasis.Net,
                "ILS",
                nowMillis = 1
            )
        }
        assertEquals(GmailRun(found = 0), run)
        // Told of before it's settled, or stopping the run in between would hide it for good.
        assertEquals(listOf("1" to 0, "2" to 1), heard)
        assertEquals(PendingImport.DONE, store.items.getValue("1").status)
    }

    @Test
    fun `emails left out add up over checks, each counted once and for a while`() {
        val first = emptySet<String>().withLeftOut("a", nowMillis = 100)
            .withLeftOut("b", nowMillis = 200)
        assertEquals(2, first.size)
        // The next check reads one it was stopped at again.
        val next = first.withLeftOut("b", nowMillis = 300).withLeftOut("c", nowMillis = 300)
        assertEquals(3, next.size)
        assertEquals(setOf("300:b", "300:c"), next.foundSince(200))
        assertTrue(next.foundSince(301).isEmpty())
    }

    @Test
    fun `Settings tells of an email left out for a week, even without another check`() {
        val prefs = preferencesOf(
            SettingsKeys.GMAIL_STATEMENT_EMAILS to emptySet<String>().withLeftOut("a", 100),
            SettingsKeys.GMAIL_UNCHECKED_EMAILS to
                emptySet<String>().withLeftOut("b", 100).withLeftOut("c", 200)
        )

        fun counts(nowMillis: Long) =
            prefs.gmailSettings(nowMillis).let { it.statements to it.unchecked }
        assertEquals(1 to 2, counts(100 + KEEP_LEFT_OUT_MILLIS))
        assertEquals(0 to 1, counts(101 + KEEP_LEFT_OUT_MILLIS))
        assertEquals(0 to 0, counts(201 + KEEP_LEFT_OUT_MILLIS))
    }

    /** Runs over one email that has [receipt] read on the phone, and [others] besides. */
    private fun runPartly(
        others: List<AiInput>,
        store: FakeStore,
        client: AiClient = ScriptedClient(emptyMap()),
        entries: List<DocumentEntry> = listOf(receipt)
    ) = runBlocking {
        GmailImporter(
            store,
            DocumentImporter(client) { true },
            unlock = { Unlocked(others, 0, 0, entries = entries) },
            zone = ZoneId.of("Asia/Jerusalem")
        )
            // 2026-12-08 in Israel.
            .run(
                FakeSource(mapOf("1" to message("1", "receipt"))),
                "q",
                MaserBasis.Net,
                "ILS",
                nowMillis = 1796716057000L
            )
    }

    private fun FakeStore.entries() = entriesFromJson(items.values.single().entriesJson)

    @Test
    fun `what was read on the phone is kept when the rest of the email states no amount`() {
        val store = FakeStore()
        val run = runPartly(listOf(AiInput.Text("Dear donor")), store)
        assertEquals(GmailRun(found = 1), run)
        assertEquals(PendingImport.PENDING, store.items.values.single().status)
        assertEquals(180.0, store.entries().single().amount, 0.0)
    }

    @Test
    fun `what was read on the phone is kept when the AI gives up on the rest`() {
        val rest = listOf(AiInput.Text("slip ₪100"))
        val store = FakeStore()
        val failing = ScriptedClient(mapOf("slip" to AiResult.Error(AiError.Failed)))
        assertEquals(GmailRun(found = 0), runPartly(rest, store, failing))
        assertEquals(PendingImport.RETRY, store.items.values.single().status)
        assertEquals(GmailRun(found = 1), runPartly(rest, store, failing))
        assertEquals(PendingImport.PENDING, store.items.values.single().status)
        assertEquals(listOf("Shul"), store.entries().map { it.name })

        val reply = """{"entries":[{"kind":"donation","name":"Kollel","amount":100}]}"""
        val reading = ScriptedClient(mapOf("slip" to AiResult.Success(reply)))
        val both = FakeStore()
        assertEquals(GmailRun(found = 1), runPartly(rest, both, reading))
        assertEquals(listOf("Shul", "Kollel"), both.entries().map { it.name })
    }

    @Test
    fun `a receipt read on the phone keeps its date, and a later one becomes today`() {
        val store = FakeStore()
        val today = LocalDate.of(2026, 12, 8)
        val dated = listOf(today.minusDays(3), today.plusDays(1)).map { receipt.copy(date = it) }
        runPartly(emptyList(), store, entries = dated)
        assertEquals(listOf(today.minusDays(3), today), store.entries().map { it.date })
    }

    @Test
    fun `emails found before the network failed are still reported`() {
        val client = ScriptedClient(
            mapOf(
                "slip" to
                    AiResult.Success(
                        """{"entries":[{"kind":"income","name":"Acme","amount":9000}]}"""
                    ),
                "next" to AiResult.Error(AiError.Network)
            )
        )
        val run =
            run(
                FakeSource(mapOf("1" to message("1", "slip"), "2" to message("2", "next"))),
                FakeStore(),
                client
            )
        assertEquals(1, run.found)
        assertTrue(run.failure != null)
    }

    @Test
    fun `an email the AI fails on is tried once more before it's given up`() {
        val source = FakeSource(mapOf("1" to message("1", "slip")))
        val store = FakeStore()
        val failing = ScriptedClient(mapOf("slip" to AiResult.Error(AiError.Failed)))

        assertEquals(GmailRun(found = 0), run(source, store, failing))
        assertEquals(PendingImport.RETRY, store.items.getValue("1").status)

        assertEquals(GmailRun(found = 0), run(source, store, failing))
        assertEquals(PendingImport.DONE, store.items.getValue("1").status)
    }

    @Test
    fun `a retried email that reads fine waits for review`() {
        val source = FakeSource(mapOf("1" to message("1", "slip")))
        val store = FakeStore()
        run(source, store, ScriptedClient(mapOf("slip" to AiResult.Error(AiError.Failed))))
        val reading = ScriptedClient(
            mapOf(
                "slip" to
                    AiResult.Success(
                        """{"entries":[{"kind":"donation","name":"Shul","amount":50}]}"""
                    )
            )
        )

        assertEquals(GmailRun(found = 1), run(source, store, reading))
        assertEquals(PendingImport.PENDING, store.items.getValue("1").status)
    }

    @Test(expected = IOException::class)
    fun `network failure is thrown so the worker retries`() {
        val client = ScriptedClient(mapOf("slip" to AiResult.Error(AiError.Network)))
        run(FakeSource(mapOf("1" to message("1", "slip"))), FakeStore(), client)
    }

    @Test
    fun `AI unavailable for the whole project stops the run without giving up the email`() {
        val store = FakeStore()
        val client = ScriptedClient(mapOf("slip" to AiResult.Error(AiError.Unavailable)))
        assertEquals(
            GmailRun(found = 0, stoppedBy = AiError.Unavailable),
            run(FakeSource(mapOf("1" to message("1", "slip"))), store, client)
        )
        assertTrue(store.items.isEmpty())
    }

    @Test
    fun `a run reads at most ten emails and leaves the rest for the next`() {
        val source = FakeSource((1..15).associate { "$it" to message("$it", "slip") })
        val store = FakeStore()
        var calls = 0
        val client = object : AiClient {
            override suspend fun extract(inputs: List<AiInput>): AiResult<String> {
                calls++
                return AiResult.Success(
                    """{"entries":[{"kind":"income","name":"Acme","amount":9000}]}"""
                )
            }
        }

        assertEquals(GmailRun(found = 10), run(source, store, client))
        assertEquals(10, calls)
        assertEquals(10, store.items.size)

        assertEquals(GmailRun(found = 5), run(source, store, client))
        assertEquals(15, store.items.size)
    }

    @Test
    fun `an email with a locked PDF that's only partly read is settled with none of it sent`() {
        val store = FakeStore()
        val heard = mutableListOf<Pair<String, GmailLeftOut>>()
        val pdf = GmailMessage.PdfRef("att", null, 1)
        val email = GmailMessage("1", "charge", "Your card charge is ₪3,200", listOf(pdf))
        runBlocking {
            GmailImporter(
                store,
                DocumentImporter(ScriptedClient(emptyMap())) { error("Nothing is sent") },
                unlock = { inputs ->
                    val partly = PdfOpen.Text("Page 2", isPartial = true)
                    unlockPdfs(inputs, { _, _ -> partly }, listOf("pw12"), redactAll = true)
                },
                onLeftOut = { id, why -> heard += id to why }
            ).run(FakeSource(mapOf("1" to email)), "q", MaserBasis.Net, "ILS", nowMillis = 1)
        }
        assertEquals(listOf("1" to GmailLeftOut.Unchecked), heard)
        assertEquals(PendingImport.DONE, store.items.getValue("1").status)
    }

    @Test
    fun `an email with a PDF that can't be checked is settled without sending any of it`() {
        val store = FakeStore()
        val heard = mutableListOf<Pair<String, GmailLeftOut>>()
        runBlocking {
            GmailImporter(
                store,
                DocumentImporter(ScriptedClient(emptyMap())) { error("Nothing is sent") },
                unlock = {
                    Unlocked(
                        listOf(AiInput.Text("Your charge is ₪3,200")),
                        locked = 0,
                        unreadable = 0,
                        unchecked = listOf(AiInput.File(byteArrayOf(1), "application/pdf"))
                    )
                },
                onLeftOut = { id, why -> heard += id to why }
            ).run(
                FakeSource(mapOf("1" to message("1", "statement"))),
                "q",
                MaserBasis.Net,
                "ILS",
                nowMillis = 1
            )
        }
        assertEquals(PendingImport.DONE, store.items.getValue("1").status)
        assertEquals(listOf("1" to GmailLeftOut.Unchecked), heard)
    }

    @Test
    fun `a PDF bigger than what's left of the budget isn't downloaded`() {
        val requested = mutableListOf<Int>()
        val big = GmailMessage.PdfRef("att", null, MAX_FILE_BYTES + 1)
        val small = GmailMessage.PdfRef("att2", null, 1)
        val source = object : GmailSource {
            override suspend fun search(query: String) = listOf("1")

            override suspend fun message(id: String) =
                GmailMessage("1", "slip", "body", listOf(big, small))

            override suspend fun pdf(messageId: String, ref: GmailMessage.PdfRef): ByteArray {
                requested += ref.size
                return byteArrayOf(1)
            }
        }
        // It may be a statement, so nothing that came with it is sent either.
        val client = object : AiClient {
            override suspend fun extract(inputs: List<AiInput>) = error("Nothing is sent")
        }
        val store = FakeStore()
        val heard = mutableListOf<Pair<String, GmailLeftOut>>()
        runBlocking {
            GmailImporter(
                store,
                DocumentImporter(client) { true },
                onLeftOut = { id, why -> heard += id to why }
            ).run(source, "q", MaserBasis.Net, "ILS", nowMillis = 1)
        }
        assertEquals(listOf(1), requested)
        assertEquals(PendingImport.DONE, store.items.getValue("1").status)
        assertEquals(listOf("1" to GmailLeftOut.Unchecked), heard)
    }
}
