package com.example.mymaser.ai.review

import com.example.mymaser.ai.chat.ChatTools
import com.example.mymaser.ai.chat.DocumentReads
import com.example.mymaser.ai.chat.notingEarlier
import com.example.mymaser.ai.chat.runTool
import com.example.mymaser.ai.query.ActionTarget
import com.example.mymaser.ai.query.ChatData
import com.example.mymaser.ai.query.QueryAnswer
import com.example.mymaser.ai.query.QueryMeasure
import com.example.mymaser.ai.query.QuerySubject
import com.example.mymaser.ai.query.RecordAction
import com.example.mymaser.ai.query.RecordQuery
import com.example.mymaser.ai.query.prepareAction
import com.example.mymaser.core.toExact
import com.example.mymaser.history.History
import com.example.mymaser.history.NewEntry
import com.example.mymaser.history.localDate
import com.example.mymaser.history.toHistory
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatChangesTest {

    private val zone = ZoneId.of("Asia/Jerusalem")
    private val now = ZonedDateTime.of(2026, 12, 22, 10, 0, 0, 0, zone)

    private fun at(month: Int, day: Int) =
        ZonedDateTime.of(2026, month, day, 12, 0, 0, 0, zone).toInstant().toEpochMilli()

    private fun json(value: Any?): JsonElement = when (value) {
        is Number -> JsonPrimitive(value)
        is List<*> -> JsonArray(value.map(::json))
        is Map<*, *> -> JsonObject(value.entries.associate { [k, v] -> k.toString() to json(v) })
        else -> JsonPrimitive(value.toString())
    }

    private fun args(vararg pairs: Pair<String, Any?>): Map<String, JsonElement> =
        pairs.associate { [key, value] -> key to json(value) }

    private fun donation(
        id: Int,
        name: String,
        amount: Double,
        month: Int,
        day: Int,
        taxCredit: Boolean = true,
        isTaxOnly: Boolean = false,
        currency: String = "ILS"
    ) = History(
        id = id,
        timeStamp = at(month, day),
        name = name,
        amount = amount,
        isDonation = true,
        currency = currency,
        isTaxOnly = isTaxOnly,
        taxCredit = taxCredit
    )

    private fun chatData(vararg stored: History, aliases: Map<String, String> = emptyMap()) =
        ChatData(
            stored.toList(),
            "ILS",
            balance = 0.0,
            forecast = null,
            now = now,
            shekelEntries = stored.toList(),
            aliases = aliases
        )

    private fun item(name: String, amount: Number, date: String?, reference: String? = null) =
        listOf("name" to name, "amount" to amount, "date" to date, "reference" to reference)
            .mapNotNull { [key, value] -> value?.let { key to it } }.toMap()

    private fun taxReport(data: ChatData, vararg items: Map<String, Any>) = compared(
        data,
        "document_type" to "report",
        "record_set" to "tax_credit",
        "from" to "2026-01-01",
        "to" to "2026-12-31",
        "items" to items.toList()
    )

    private fun receipts(data: ChatData, vararg items: Map<String, Any>) = compared(
        data,
        "document_type" to "receipts",
        "record_set" to "tax_credit",
        "items" to items.toList()
    )

    private fun compared(data: ChatData, vararg fields: Pair<String, Any?>): DocumentReads {
        val [result, read] = runTool(
            ChatTools.COMPARE,
            args("document_name" to "Document", *fields),
            data,
            emptyMap(),
            files = 1
        )
        assertNull(result["error"])
        return read
    }

    private fun propose(
        data: ChatData,
        read: DocumentReads,
        vararg args: Pair<String, Any?>
    ): Pair<Map<String, Any?>, ChatProposal?> {
        val [result, _, proposal] =
            runTool(ChatTools.PROPOSE, args(*args), data, read, files = 1)
        return result to proposal
    }

    private fun change(data: ChatData, vararg fields: Pair<String, Any?>) =
        propose(data, emptyMap(), "changes" to listOf(mapOf(*fields)))

    private fun review(
        proposal: ChatProposal?,
        stored: List<History>,
        savedAdds: Map<Int, Int> = emptyMap()
    ) = reviewChanges(proposal!!, stored, emptyMap(), now, savedAdds)

    private fun fixes(vararg names: String) = "document_fixes" to names.toList()

    @Suppress("UNCHECKED_CAST")
    private fun Map<String, Any?>.reasons() =
        (this["not_proposed"] as List<Map<String, Any?>>).map { it["reason"] }

    @Test
    fun `every difference from a tax report becomes a change, without passing the items again`() {
        val data = chatData(
            donation(1, "Yad Eliezer", 200.0, 1, 14),
            donation(2, "Shachar Tov", 1000.0, 2, 10, taxCredit = false),
            donation(3, "Bonei Olam", 100.0, 9, 1),
            donation(4, "Ezrat Achim", 250.0, 3, 2),
            donation(5, "My kollel", 730.0, 3, 19)
        )
        val read = taxReport(
            data,
            item("Yad Eliezer", 200, "2026-01-14"),
            item("Shachar Tov", 1000, "2026-02-10"),
            item("Bonei Olam", 100, "2026-09-14"),
            item("Ezrat Achim", 200, "2026-03-02"),
            item("מעיין התלמוד", 730, "2026-03-19"),
            item("Vaad", 500, "2026-10-12")
        )
        val [result, proposal] = propose(
            data,
            read,
            "document_fixes" to listOf(
                "add_missing",
                "mark_tax_credit",
                "fix_dates",
                "fix_amounts",
                "remember_names"
            )
        )
        assertEquals(5, result["waiting_for_review"])
        val review = review(proposal, data.stored)

        val added = review.adds.single()
        assertEquals("Vaad", added.entry.name)
        assertEquals(500.0, added.entry.amount, 0.0)
        assertEquals(LocalDate.of(2026, 10, 12), added.entry.date)
        assertTrue(added.entry.taxCredit)
        assertNull(added.loggedAs)

        val edits = review.edits.associate { it.before.id to it.after }
        assertEquals(setOf(2, 3, 4), edits.keys)
        assertTrue(edits.getValue(2).taxCredit)
        assertEquals(LocalDate.of(2026, 9, 14), edits.getValue(3).localDate(zone))
        assertEquals(200.0, edits.getValue(4).amount, 0.0)
        assertEquals(listOf(NameLink("מעיין התלמוד", "My kollel", true)), review.links)
    }

    @Test
    fun `only the fixes asked for are proposed`() {
        val data = chatData(donation(1, "Shachar Tov", 1000.0, 2, 10, taxCredit = false))
        val read = taxReport(
            data,
            item("Shachar Tov", 1000, "2026-02-10"),
            item("Vaad", 500, "2026-10-12")
        )
        val proposal = propose(data, read, "document_fixes" to listOf("mark_tax_credit")).second!!
        assertEquals(mapOf(1 to true), proposal.edits.mapValues { it.value.taxCredit })
        assertEquals(1, proposal.size)
    }

    @Test
    fun `a missing donation gets the user's name for it and is like their last one there`() {
        val data = chatData(
            donation(1, "Kollel", 200.0, 9, 10, isTaxOnly = true),
            donation(2, "Kollel", 200.0, 10, 10, isTaxOnly = true)
        )
        val hebrew = "יוצאי חברון"
        val read = taxReport(
            data,
            item(hebrew, 200, "2026-09-10"),
            item(hebrew, 200, "2026-10-10"),
            item(hebrew, 150, "2026-06-27")
        )
        val fixes = "document_fixes" to listOf("add_missing")
        val added = propose(data, read, fixes).second!!.adds.single()
        assertEquals("Kollel", added.entry.name)
        assertEquals(hebrew, added.documentName)
        assertTrue(added.isTaxOnly)

        val [result, asMaser] = propose(data, read, fixes, "donation_type" to "maser")
        assertFalse(asMaser!!.adds.single().isTaxOnly)
        assertEquals(1, result["added_donations_counting_toward_maser_count"])
        assertEquals(
            mapOf("ILS" to 150.0),
            result["added_donations_counting_toward_maser_totals"]
        )
    }

    @Test
    fun `two receipts for the same amount and day are two donations, one listed twice is not`() {
        val data = chatData(donation(1, "Vaad", 500.0, 10, 12))
        val fixes = "document_fixes" to listOf("add_missing")
        val receipts = taxReport(
            data,
            item("Vaad", 500, "2026-10-12", "1"),
            item("Vaad", 500, "2026-10-12", "2"),
            item("Vaad", 500, "2026-10-12", "3")
        )
        val adds = review(propose(data, receipts, fixes).second, data.stored).adds
        assertEquals(listOf(false, false), adds.map { it.repeat })
        assertEquals(listOf(null, null), adds.map { it.loggedAs })

        val twice = taxReport(
            data,
            item("Other", 70, "2026-10-12", "4"),
            item("Other", 70, "2026-10-12", "4")
        )
        assertEquals(
            listOf(false, true),
            propose(data, twice, fixes).second!!.adds.map { it.repeat }
        )
    }

    @Test
    fun `a review opened again leaves out what was saved, and offers it once it's undone`() {
        val before = donation(1, "Shachar Tov", 1000.0, 2, 10, taxCredit = false)
        val data = chatData(before)
        val read = taxReport(
            data,
            item("Shachar Tov", 1000, "2026-02-10"),
            item("Vaad", 500, "2026-10-12", "1"),
            item("Vaad", 500, "2026-10-12", "2")
        )
        val fixes = "document_fixes" to listOf("add_missing", "mark_tax_credit")
        val proposal = propose(data, read, fixes).second
        val savedOne = donation(9, "Vaad", 500.0, 10, 12)
        val again = review(proposal, listOf(before.copy(taxCredit = true), savedOne))
        assertEquals(emptyList<EntryChange>(), again.edits)
        assertEquals(listOf(savedOne, null), again.adds.map { it.loggedAs })

        val undone = review(proposal, listOf(before))
        assertEquals(1, undone.edits.size)
        assertEquals(listOf(null, null), undone.adds.map { it.loggedAs })
    }

    @Test
    fun `changes keep what the user edited since, and skip entries deleted since`() {
        val data = chatData(donation(1, "Vaad", 500.0, 10, 12), donation(2, "Vaad", 70.0, 11, 1))
        val proposal = propose(
            data,
            emptyMap(),
            "changes" to listOf(
                mapOf("action" to "edit", "id" to 1.0, "date" to "2026-10-14"),
                mapOf("action" to "delete", "id" to 2)
            )
        ).second
        val renamed = data.stored.first().copy(name = "Vaad HaRabbanim")
        val review = review(proposal, listOf(renamed))
        assertEquals("Vaad HaRabbanim", review.edits.single().after.name)
        assertEquals(LocalDate.of(2026, 10, 14), review.edits.single().after.localDate(zone))
        assertEquals(emptyList<History>(), review.deletes)
        assertTrue(review(proposal, emptyList()).isEmpty)
    }

    @Test
    fun `a request prepared from older records is checked against them as they are now`() {
        val asked = chatData(donation(1, "Vaad", 500.0, 10, 12))
        val add =
            RecordAction.Add(
                "Vaad",
                70.0,
                QuerySubject.Donations,
                date = LocalDate.of(2026, 12, 21)
            )
        val edit = RecordAction.Change(
            ActionTarget.Matching(RecordQuery(QueryMeasure.Entries, name = "Vaad"), every = true),
            EntryPatch(note = "Ask")
        )

        fun proposed(action: RecordAction) =
            (prepareAction(action, asked) as QueryAnswer.Changes).proposal
        val corrected = asked.stored.single().copy(amount = 600.0)
        val since = donation(2, "Vaad", 70.0, 12, 21)
        val now = listOf(corrected, since)
        assertEquals(since, review(proposed(add), now).adds.single().loggedAs)
        assertEquals(600.0, review(proposed(edit), now).edits.single().after.amount, 0.0)
    }

    @Test
    fun `the day to be reminded is set and cleared with the mark`() {
        val day = LocalDate.of(2027, 1, 5)
        val entry = donation(1, "Vaad", 500.0, 10, 12)
        val marked = entry.patched(EntryPatch(remindOn = day), zone)
        assertEquals(entry.copy(followUp = true, followUpOn = day.toEpochDay()), marked)
        assertEquals(entry, marked.patched(EntryPatch(followUp = false), zone))
        assertEquals(marked.copy(note = "Ask"), marked.patched(EntryPatch(note = "Ask"), zone))
        val remind = EntryPatch(remindOn = day)
        assertEquals(EntryPatch(followUp = false), remind.with(EntryPatch(followUp = false)))
        assertEquals(day, remind.with(EntryPatch(note = "Ask")).remindOn)
    }

    @Test
    fun `an entry can be added from a request, and one already logged is marked`() {
        val logged = donation(1, "Yad Eliezer", 180.0, 12, 21)
        val data = chatData(logged)
        val add = arrayOf("action" to "add", "kind" to "donation", "name" to "yad eliezer")
        val today = change(data, *add, "amount" to 50, "tax_credit" to "no").second!!.adds.single()
        assertEquals("Yad Eliezer", today.entry.name)
        assertEquals(LocalDate.of(2026, 12, 22), today.entry.date)
        assertEquals("ILS", today.entry.currency)
        assertFalse(today.entry.taxCredit)

        val same = change(data, *add, "amount" to 180, "date" to "2026-12-21").second!!
        assertEquals(logged, same.adds.single().loggedAs)
        assertEquals(logged, review(same, data.stored).adds.single().loggedAs)
    }

    @Test
    fun `changes that can't be made come back with the reason`() {
        val income = History(id = 7, timeStamp = at(5, 1), name = "Acme", amount = 9000.0)
        val data = chatData(donation(1, "Vaad", 500.0, 10, 12, currency = "USD"), income)
        val [result, proposal] = propose(
            data,
            emptyMap(),
            "changes" to listOf(
                mapOf("action" to "delete", "id" to 99),
                mapOf("action" to "edit", "id" to 1, "tax_credit" to "yes"),
                mapOf("action" to "edit", "id" to 1, "amount" to 5, "currency" to "ILS"),
                mapOf("action" to "edit", "id" to 7, "tax_credit" to "yes"),
                mapOf("action" to "edit", "id" to 1, "date" to "2027-01-01"),
                mapOf("action" to "add", "name" to "Vaad", "amount" to 5),
                mapOf("action" to "edit", "id" to 1, "amount" to -5)
            )
        )
        assertNull(proposal)
        assertEquals(7, result["not_proposed_count"])
        assertEquals(7, result.reasons().filterNotNull().distinct().size)
    }

    @Test
    fun `a document has to be compared before its differences are fixed`() {
        val data = chatData()
        val fixes = "document_fixes" to listOf("add_missing")
        assertNotNull(propose(data, emptyMap(), fixes).first["error"])
        assertNotNull(propose(data, emptyMap()).first["error"])
        assertNotNull(
            propose(data, emptyMap(), "document_fixes" to listOf("everything")).first["error"]
        )
        val read = taxReport(data, item("Vaad", 500, "2026-10-12"))
        val other = args("document_name" to "Statement", fixes)
        val [result, _, proposal] = runTool(ChatTools.PROPOSE, other, data, read, files = 2)
        assertNotNull(result["error"])
        assertNull(proposal)
    }

    @Test
    fun `a later comparison doesn't take over the period or records of the one before`() {
        val data = chatData()
        val read = taxReport(data, item("Vaad", 500, "2026-10-12"))
        val asked = ChatTools.withDocument(args("record_set" to "all_donations"), read, files = 1)
        assertEquals("all_donations", (asked["record_set"] as JsonPrimitive).content)
        assertFalse("from" in asked)
        assertFalse("to" in asked)
        assertNotNull(asked["items"])
    }

    @Test
    fun `an amount in another currency than the entry's isn't changed`() {
        val stored = donation(1, "Vaad", 100.0, 10, 12, currency = "USD")
        val shown = stored.copy(amount = 370.0, currency = "ILS")
        val data = chatData(shown).copy(stored = listOf(stored))
        val read = taxReport(data, item("Vaad", 380, "2026-10-12"))
        val [result, proposal] = propose(data, read, "document_fixes" to listOf("fix_amounts"))
        assertNull(proposal)
        assertEquals(1, result["not_proposed_count"])

        // A row says what was logged, so an amount asked for is taken in that currency.
        @Suppress("UNCHECKED_CAST")
        val row = (ChatTools.run(ChatTools.FIND, args(), data)["rows"] as List<Map<String, Any?>>)
            .single()
        assertEquals(1, row["id"])
        assertEquals(100.0, row["logged_amount"])
        assertEquals("USD", row["logged_currency"])
    }

    @Test
    fun `edits of one entry are joined, and deleting it leaves them out`() {
        val data = chatData(donation(1, "Vaad", 500.0, 10, 12, taxCredit = false))
        val edits = listOf(
            mapOf("action" to "edit", "id" to 1, "amount" to 600),
            mapOf("action" to "edit", "id" to 1, "donation_type" to "tax_only")
        )
        val both = propose(data, emptyMap(), "changes" to edits).second
        val after = review(both, data.stored).edits.single().after
        assertEquals(600.0, after.amount, 0.0)
        assertTrue(after.isTaxOnly)
        // As in the edit dialog.
        assertTrue(after.taxCredit)

        val delete = mapOf("action" to "delete", "id" to 1)
        val deleted = propose(data, emptyMap(), "changes" to edits + delete).second!!
        assertEquals(1, deleted.size)
        assertEquals(setOf(1), deleted.deletes)
    }

    @Test
    fun `names confirmed in a review are remembered`() {
        val chosen = ChosenChanges(
            adds = listOf(
                NewEntry("Kollel", 200.0, "ILS", true, at(1, 1), documentName = "יוצאי חברון"),
                NewEntry("Vaad", 200.0, "ILS", true, at(1, 1), documentName = "Vaad")
            ),
            links = listOf(NameLink("מעיין התלמוד", "My kollel", true))
        )
        val aliases = aliasesFrom(chosen, emptyMap())
        assertEquals(
            mapOf(
                aliasKey(true, "יוצאי חברון") to "Kollel",
                aliasKey(true, "מעיין התלמוד") to "My kollel"
            ),
            aliases
        )
        val data = chatData(donation(1, "My kollel", 730.0, 3, 19), aliases = aliases)
        val read = taxReport(data, item("מעיין התלמוד", 730, "2026-03-19"))
        val fixes = "document_fixes" to listOf("remember_names")
        assertNull(propose(data, read, fixes).second)
    }

    @Test
    fun `a name the user explains is remembered only for one they have`() {
        val data = chatData(donation(1, "Ezer Mizion", 180.0, 3, 1))
        val remember = arrayOf(
            "action" to "remember_name",
            "kind" to "donation",
            "name_in_document" to "עזר מציון"
        )
        assertEquals(
            listOf(NameLink("עזר מציון", "Ezer Mizion", true)),
            change(data, *remember, "name" to "ezer mizion").second!!.links
        )
        val [unknown, proposal] = change(data, *remember, "name" to "Someone")
        assertEquals(1, unknown["not_proposed_count"])
        assertNull(proposal)
    }

    @Test
    fun `changes proposed twice in one answer say what became of the first`() {
        val result = mapOf<String, Any?>("waiting_for_review" to 1)
        val earlier = ChatProposal(deletes = setOf(1))
        val proposed = ChatProposal(deletes = setOf(2))
        assertEquals(result, notingEarlier(result, proposed, null))
        assertEquals(result, notingEarlier(result, null, null))

        val replaced = notingEarlier(result, proposed, earlier)
        assertEquals(setOf("replaced_earlier_changes"), replaced.keys - result.keys)
        val kept = notingEarlier(result, null, earlier)
        assertEquals(setOf("earlier_changes_still_waiting"), kept.keys - result.keys)
    }

    @Test
    fun `receipt numbers from a tax report are saved on added and logged donations`() {
        val data = chatData(
            donation(1, "Yad Eliezer", 200.0, 1, 14),
            donation(2, "Bonei Olam", 100.0, 9, 14).copy(receipt = "555"),
            donation(3, "Vaad", 50.0, 2, 1).copy(receipt = "0088"),
            donation(4, "Shul", 60.0, 4, 1)
        )
        val read = taxReport(
            data,
            item("Yad Eliezer", 200, "2026-01-14", "10234"),
            item("Bonei Olam", 100, "2026-09-14", "556"),
            item("Vaad", 50, "2026-02-01", "88"),
            // Hidden in a locked PDF, so not a number to save.
            item("Shul", 60, "2026-04-01", "•••"),
            item("Ezrat Achim", 70, "2026-03-02", "901")
        )
        val fixes = "document_fixes" to listOf("add_missing", "save_receipt_numbers")
        val [result, proposal] = propose(data, read, fixes)
        val review = review(proposal, data.stored)
        assertEquals("901", review.adds.single().entry.receipt)
        assertEquals(data.stored[0].copy(receipt = "10234"), review.edits.single().after)
        assertEquals(2, result["receipt_numbers_to_save_count"])
        // The user's own number isn't replaced.
        assertTrue("555" in result.reasons().single().toString())
    }

    @Test
    fun `a bank statement's references aren't saved as receipt numbers`() {
        val data = chatData(donation(1, "Yad Eliezer", 200.0, 1, 14))
        val items = listOf(
            item("Yad Eliezer", 200, "2026-01-14", "777"),
            item("Ezrat Achim", 70, "2026-01-20", "778"),
            item("Ezrat Achim", 70, "2026-01-20", "779")
        )
        val [_, read] = runTool(
            ChatTools.COMPARE,
            args(
                "document_name" to "Statement",
                "document_type" to "report",
                "record_set" to "all_donations",
                "from" to "2026-01-01",
                "to" to "2026-01-31",
                "items" to items
            ),
            data,
            emptyMap(),
            files = 1
        )
        val [_, added] = propose(data, read, "document_fixes" to listOf("add_missing"))
        assertEquals(listOf(null, null), added!!.adds.map { it.entry.receipt })
        assertTrue(added.adds.none { it.repeat })
        // Asked for with the rest, it doesn't stop them.
        val [result, all] = propose(data, read, fixes("add_missing", "save_receipt_numbers"))
        assertEquals(added.adds, all!!.adds)
        assertTrue("receipt numbers" in result.reasons().single().toString())
    }

    @Test
    fun `records missing from a report are marked to take care of, keeping what they say`() {
        val note = "Not in the 2026 report, ask the tax authority"
        val data = chatData(
            donation(1, "Yad Eliezer", 200.0, 1, 14),
            donation(2, "Bonei Olam", 100.0, 9, 14),
            donation(3, "Vaad", 50.0, 2, 1).copy(note = "Paid in cash"),
            donation(4, "Ezrat Achim", 70.0, 3, 2).copy(note = note, followUp = true)
        )
        val read = taxReport(data, item("Yad Eliezer", 200, "2026-01-14"))
        val [result, proposal] = propose(
            data,
            read,
            "document_fixes" to listOf("follow_up_missing"),
            "follow_up_note" to note
        )
        assertEquals(2, result["marked_to_take_care_of_count"])
        assertEquals(
            listOf(
                data.stored[1].copy(note = note, followUp = true),
                data.stored[2].copy(note = "Paid in cash\n$note", followUp = true)
            ),
            review(proposal, data.stored).edits.map { it.after }
        )
    }

    @Test
    fun `an entry marked to take care of is pointed out once it's in the document`() {
        val marked = donation(1, "Yad Eliezer", 200.0, 1, 14).copy(note = "Ask", followUp = true)
        val data = chatData(marked)
        val result = ChatTools.run(
            ChatTools.COMPARE,
            taxReport(data, item("Yad Eliezer", 200, "2026-01-14")).values.single(),
            data
        )
        assertEquals(1, result["follow_up_now_in_document_count"])

        val done = change(data, "action" to "edit", "id" to 1, "follow_up" to "no").second
        assertEquals(marked.copy(followUp = false), review(done, data.stored).edits.single().after)
    }

    @Test
    fun `a note, receipt number and mark can be set on single entries`() {
        val income = History(id = 7, timeStamp = at(5, 1), name = "Acme", amount = 9000.0)
        val data = chatData(donation(1, "Vaad", 500.0, 10, 12), income)
        val fields = arrayOf("receipt_number" to "44", "note" to "Get a receipt")
        val [_, edit] =
            change(data, "action" to "edit", "id" to 1, "follow_up" to "yes", *fields)
        assertEquals(
            data.stored[0].copy(receipt = "44", note = "Get a receipt", followUp = true),
            review(edit, data.stored).edits.single().after
        )
        val add = change(
            data,
            "action" to "add",
            "kind" to "donation",
            "name" to "Shul",
            "amount" to 50,
            "follow_up" to "yes",
            *fields
        ).second!!.adds.single()
        assertEquals("44", add.entry.receipt)
        assertEquals("Get a receipt", add.note)
        assertTrue(add.followUp)
        assertNull(change(data, "action" to "edit", "id" to 7, "receipt_number" to "44").second)
    }

    @Test
    fun `entries are found by receipt number or by what's still to be done`() {
        val data = chatData(
            donation(1, "Yad Eliezer", 200.0, 1, 14).copy(receipt = "0088", note = "Ask"),
            donation(2, "Vaad", 50.0, 2, 1).copy(followUp = true)
        )

        @Suppress("UNCHECKED_CAST")
        fun found(vararg filter: Pair<String, Any?>) =
            ChatTools.run(ChatTools.FIND, args(*filter), data)["rows"] as List<Map<String, Any?>>
        val row = found("receipt_number" to "88").single()
        assertEquals("0088", row["receipt_number"])
        assertEquals("Ask", row["note"])
        assertEquals(listOf(2), found("follow_up" to "yes").map { it["id"] })
        assertFalse("note" in found("follow_up" to "yes").single())
        // Nothing is left of these, which isn't the same as having no receipt number.
        listOf("•••", "000", "-").forEach {
            assertNotNull(
                ChatTools.run(ChatTools.FIND, args("receipt_number" to it), data)["error"]
            )
        }
    }

    @Test
    fun `one receipt for several logged donations isn't added on top of them`() {
        val data = chatData(
            donation(1, "Shachar Tov", 600.0, 1, 10),
            donation(2, "Shachar Tov", 600.0, 2, 10),
            donation(3, "Shachar Tov", 100.0, 3, 10, taxCredit = false),
            // Not on the report, so the name's totals differ.
            donation(4, "Shachar Tov", 50.0, 11, 10)
        )
        val read = taxReport(
            data,
            item("Shachar Tov", 1300, "2026-12-20"),
            item("Shachar Tov", 270, "2026-08-01")
        )
        val [result, proposal] = propose(data, read, fixes("add_missing", "fix_amounts"))
        assertEquals(270.0, proposal!!.adds.single().entry.amount, 0.0)
        assertEquals(1, proposal.size)
        assertTrue("3 entries" in result.reasons().single().toString())
    }

    @Test
    fun `a donation isn't raised to the amount of a receipt that covers another one too`() {
        val near = chatData(
            donation(1, "Vaad", 500.0, 3, 1),
            donation(2, "Vaad", 500.0, 3, 5)
        )
        val whole = taxReport(near, item("Vaad", 1000, "2026-03-05"))
        val [result, proposal] = propose(near, whole, fixes("add_missing", "fix_amounts"))
        assertNull(proposal)
        assertEquals(1, result["not_proposed_count"])

        // The number on both says so even when the sum doesn't.
        val sameReceipt = chatData(
            donation(1, "Vaad", 500.0, 3, 1).copy(receipt = "77"),
            donation(2, "Vaad", 400.0, 3, 5).copy(receipt = "77")
        )
        val read = taxReport(sameReceipt, item("Vaad", 1000, "2026-03-05", "77"))
        assertNull(propose(sameReceipt, read, fixes("fix_amounts")).second)
    }

    @Test
    fun `a name whose totals agree gets nothing added, however it's split`() {
        val data = chatData(
            donation(1, "Vaad", 600.0, 1, 10),
            donation(2, "Vaad", 500.0, 2, 10),
            donation(3, "Vaad", 200.0, 3, 10)
        )
        val read =
            taxReport(data, item("Vaad", 800, "2026-12-20"), item("Vaad", 500, "2026-12-20"))
        val [result, proposal] = propose(data, read, fixes("add_missing"))
        assertNull(proposal)
        assertEquals(2, result["not_proposed_count"])
    }

    @Test
    fun `one donation logged for several receipts is split, never counted twice`() {
        val near = chatData(donation(1, "Vaad", 1000.0, 3, 5))
        val items = arrayOf(item("Vaad", 500, "2026-03-05"), item("Vaad", 500, "2026-03-20"))
        val read = taxReport(near, *items)
        val both = propose(near, read, fixes("add_missing", "fix_amounts")).second!!
        assertEquals(500.0, both.adds.single().entry.amount, 0.0)
        assertEquals(500.0, both.edits.getValue(1).amount)
        // Reviewed as one, until either part of it is done.
        assertEquals(1, review(both, near.stored).adds.single().splitOf)
        val lowered = near.stored.map { it.copy(amount = 500.0) }
        assertNull(review(both, lowered).adds.single().splitOf)
        // Changed by the user to less, so the edit raises it, and still belongs with the rest.
        val less = near.stored.map { it.copy(amount = 400.0) }
        assertEquals(1, review(both, less).adds.single().splitOf)
        // Only half of it would leave 1500 or 500 logged.
        assertNull(propose(near, read, fixes("add_missing")).second)
        assertNull(propose(near, read, fixes("fix_amounts")).second)

        val far = chatData(donation(1, "Vaad", 1000.0, 8, 5))
        val [result, proposal] =
            propose(far, taxReport(far, *items), fixes("add_missing", "fix_amounts"))
        assertNull(proposal)
        assertEquals(2, result["not_proposed_count"])
    }

    @Test
    fun `a statement's references aren't receipt numbers, whatever it's compared with`() {
        val data = chatData(
            donation(1, "Shul", 500.0, 3, 1).copy(receipt = "71"),
            donation(2, "Shul", 100.0, 3, 5)
        )
        val listed = item("Shul", 100, "2026-03-05", reference = "71")

        fun read(type: String) = compared(
            data,
            "document_type" to type,
            "record_set" to "tax_credit",
            "from" to "2026-01-01",
            "to" to "2026-12-31",
            "items" to listOf(listed)
        )
        assertNull(propose(data, read("statement"), fixes("fix_amounts")).second)
        assertNull(propose(data, read("statement"), fixes("save_receipt_numbers")).second)
        val report = propose(data, read("report"), fixes("fix_amounts")).second!!
        assertEquals(setOf(1), report.edits.keys)
    }

    @Test
    fun `alike parts of a split are all added`() {
        val data = chatData(donation(1, "Vaad", 1500.0, 3, 5))
        val part = item("Vaad", 500, "2026-03-05")
        val proposal = propose(
            data,
            taxReport(data, part, part, part),
            fixes("add_missing", "fix_amounts")
        ).second!!
        assertEquals(500.0, proposal.edits.getValue(1).amount)
        assertEquals(listOf(1, 1), proposal.adds.map { it.splitOf })
        assertEquals(listOf(false, false), proposal.adds.map { it.repeat })
    }

    @Test
    fun `a later change takes back an earlier one`() {
        val data = chatData(donation(1, "Vaad", 500.0, 10, 12))
        val edit = mapOf("action" to "edit", "id" to 1)

        fun edits(vararg changes: Pair<String, Any?>) =
            propose(data, emptyMap(), "changes" to changes.map { edit + it })
        val [cleared, nothing] = edits("note" to "Ask", "note" to "")
        assertNull(nothing)
        assertEquals(0, cleared["not_proposed_count"])
        val kept = edits("note" to "Ask", "amount" to 550, "amount" to 500).second!!
        assertEquals(
            data.stored.single().copy(note = "Ask"),
            review(kept, data.stored).edits.single().after
        )
        assertEquals(1, edits("amount" to 500).first["not_proposed_count"])
    }

    @Test
    fun `an amount too small or large to store is refused`() {
        val data = chatData(donation(1, "Vaad", 500.0, 10, 12))
        listOf(1e-50, 1e100).forEach { amount ->
            val [result, none] =
                change(data, "action" to "edit", "id" to 1, "amount" to amount)
            assertNull(none)
            assertEquals(1, result["not_proposed_count"])
            val read = taxReport(data, item("Vaad", 500, "2026-10-12"), item("A", amount, null))
            assertNull(propose(data, read, fixes("add_missing")).second)
        }
    }

    @Test
    fun `an amount a Float had cut off can be corrected, though it's known as the same one`() {
        val old = donation(1, "Vaad", 250_000.57f.toExact(), 10, 12)
        val data = chatData(old)
        val edited = change(data, "action" to "edit", "id" to 1, "amount" to 250_000.57).second
        val edit = review(edited, data.stored).edits.single()
        assertEquals(250_000.56, edit.before.amount, 0.0)
        assertEquals(250_000.57, edit.after.amount, 0.0)
        val again = change(
            data,
            "action" to "add",
            "kind" to "donation",
            "name" to "Vaad",
            "amount" to 250_000.57,
            "date" to "2026-10-12"
        ).second!!
        assertEquals(old, again.adds.single().loggedAs)
    }

    @Test
    fun `a large amount is exact however the chat changes the records`() {
        val large = 1_234_567.89
        val data = chatData(donation(1, "Vaad", 500.0, 10, 12).copy(receipt = "71"))
        val add = arrayOf("action" to "add", "kind" to "donation", "name" to "Shul")
        val added = change(data, *add, "amount" to large).second!!
        assertEquals(large, added.adds.single().entry.amount, 0.0)
        val edited = change(data, "action" to "edit", "id" to 1, "amount" to large).second!!
        assertEquals(large, edited.edits.getValue(1).amount!!, 0.0)

        val read = taxReport(
            data,
            item("Vaad", large, "2026-10-12", "71"),
            item("Shul", large, "2026-05-01", "72")
        )
        val fixed = propose(data, read, fixes("add_missing", "fix_amounts")).second!!
        assertEquals(large, fixed.adds.single().entry.amount, 0.0)
        assertEquals(large, fixed.edits.getValue(1).amount!!, 0.0)
    }

    @Test
    fun `an amount the model added up is the one it stands for`() {
        val sum = 100.1 + 200.2
        val data = chatData(donation(1, "Vaad", 300.3, 10, 12))
        val same = change(data, "action" to "edit", "id" to 1, "amount" to sum)
        assertNull(same.second)
        assertEquals(1, same.first["not_proposed_count"])
        val add = mapOf("action" to "add", "kind" to "donation", "name" to "Shul")
        val adds = propose(
            data,
            emptyMap(),
            "changes" to listOf(add + ("amount" to 300.3), add + ("amount" to sum))
        ).second!!.adds
        assertEquals(listOf(300.3, 300.3), adds.map { it.entry.amount })
        assertEquals(listOf(false, true), adds.map { it.repeat })
        val read = taxReport(data, item("Shul", sum, "2026-05-01"))
        val missing = propose(data, read, fixes("add_missing")).second!!
        assertEquals(300.3, missing.adds.single().entry.amount, 0.0)
    }

    @Test
    fun `a donation that's really missing is added, whatever else its name has`() {
        val monthly = (1..12).filter { it != 2 }
        // One month is only in the app and another only on the report, so the totals agree.
        val data = chatData(*monthly.map { donation(it, "Kollel", 100.0, it, 10) }.toTypedArray())
        val listed = (2..12).map { item("Kollel", 100, "2026-%02d-10".format(it)) }
        val read = taxReport(data, *listed.toTypedArray())
        val [result, proposal] = propose(data, read, fixes("add_missing"))
        assertEquals(LocalDate.of(2026, 2, 10), proposal!!.adds.single().entry.date)
        assertEquals(0, result["not_proposed_count"])

        // Wrong amounts that happen to add up to the same.
        val swapped = chatData(
            donation(1, "Kollel", 300.0, 3, 1),
            donation(2, "Kollel", 200.0, 5, 1)
        )
        val right = taxReport(
            swapped,
            item("Kollel", 200, "2026-03-01"),
            item("Kollel", 300, "2026-05-01")
        )
        val edits = propose(swapped, right, fixes("fix_amounts")).second!!.edits
        assertEquals(mapOf(1 to 200.0, 2 to 300.0), edits.mapValues { it.value.amount })
    }

    @Test
    fun `a receipt that may be for donations already logged starts out not chosen`() {
        val data = chatData(
            donation(1, "Shachar Tov", 600.0, 1, 10),
            donation(2, "Shachar Tov", 700.0, 2, 10)
        )
        val read = receipts(data, item("Shachar Tov", 1300, "2026-12-20"))
        val [result, proposal] = propose(data, read, fixes("add_missing"))
        assertEquals(data.stored[1], proposal!!.adds.single().loggedAs)
        assertEquals(1, result["possibly_already_logged_count"])
        assertEquals(data.stored[1], review(proposal, data.stored).adds.single().loggedAs)

        val other = receipts(data, item("Shachar Tov", 250, "2026-12-20"))
        assertNull(propose(data, other, fixes("add_missing")).second!!.adds.single().loggedAs)
    }

    @Test
    fun `an item that may be waiting for its exchange rate isn't added again`() {
        val waiting = donation(1, "Vaad", 100.0, 10, 12, currency = "USD")
        val data = chatData(waiting)
            .copy(entries = emptyList(), shekelEntries = emptyList(), shekelsWaitingForRates = 1)
        val read = taxReport(
            data,
            item("Vaad", 370, "2026-10-12"),
            item("Vaad", 200, "2026-05-01"),
            item("Shul", 50, "2026-10-12")
        )
        val [result, proposal] = propose(data, read, fixes("add_missing"))
        assertEquals(
            listOf(200.0, 50.0),
            proposal!!.adds.map { it.entry.amount }.sortedDescending()
        )
        assertTrue("exchange rate" in result.reasons().single().toString())
        assertEquals(1, result["entries_left_out_waiting_for_exchange_rates"])
    }

    @Test
    fun `an item without a date is added in the period its document covers`() {
        val data = chatData()
        val undated = item("Vaad", 500, null)
        val lastYear = compared(
            data,
            "document_type" to "report",
            "record_set" to "tax_credit",
            "from" to "2025-01-01",
            "to" to "2025-12-31",
            "items" to listOf(undated)
        )
        val old = propose(data, lastYear, fixes("add_missing")).second!!.adds.single().entry
        assertEquals(LocalDate.of(2025, 12, 31), old.date)
        assertTrue(old.dateEstimated)

        val now = propose(data, taxReport(data, undated), fixes("add_missing")).second!!
        assertEquals(LocalDate.of(2026, 12, 22), now.adds.single().entry.date)
    }

    @Test
    fun `a donation not marked for the credit also gets the document's amount and date`() {
        val before = donation(1, "Yad Eliezer", 300.0, 7, 1, taxCredit = false).copy(receipt = "73")
        // Six days off, but in the year before.
        val lastYear = donation(2, "Vaad", 100.0, 1, 1, taxCredit = false).copy(
            timeStamp = ZonedDateTime.of(2025, 12, 30, 12, 0, 0, 0, zone).toInstant()
                .toEpochMilli(),
            receipt = "74"
        )
        val data = chatData(before, lastYear)
        val read = taxReport(
            data,
            item("Yad Eliezer", 350, "2026-07-20", "73"),
            item("Vaad", 100, "2026-01-05", "74")
        )
        val all = fixes("mark_tax_credit", "fix_amounts", "fix_dates")
        val after = review(propose(data, read, all).second, data.stored).edits
            .associate { it.before.id to it.after }
        assertEquals(350.0, after.getValue(1).amount, 0.0)
        assertEquals(LocalDate.of(2026, 7, 20), after.getValue(1).localDate(zone))
        assertEquals(LocalDate.of(2026, 1, 5), after.getValue(2).localDate(zone))
        assertTrue(after.values.all { it.taxCredit })
    }

    @Test
    fun `a date the document doesn't give isn't fixed`() {
        val data = chatData(donation(1, "Yad Eliezer", 100.0, 2, 3).copy(receipt = "71"))
        val read = compared(
            data,
            "document_type" to "receipts",
            "record_set" to "tax_credit",
            "from" to "2026-01-01",
            "to" to "2026-01-31",
            "items" to listOf(item("Yad Eliezer", 100, null, "71"))
        )
        val [result, proposal] = propose(data, read, fixes("fix_dates"))
        assertNull(proposal)
        assertEquals(1, result["not_proposed_count"])
    }

    @Test
    fun `items that couldn't be compared are told, not dropped`() {
        val data = chatData()
        val read = taxReport(
            data,
            item("Vaad", 500, "2026-10-12"),
            item("Friends of Vaad", 100, "2026-10-12") + ("currency" to "USD"),
            item("Shul", 70, "2025-10-12"),
            item("Kollel", -5, "2026-10-12")
        )
        val [result, proposal] = propose(data, read, fixes("add_missing"))
        assertEquals("Vaad", proposal!!.adds.single().entry.name)
        assertEquals(3, result["not_proposed_count"])
        assertEquals(3, result.reasons().filterNotNull().distinct().size)
    }

    @Test
    fun `items dated after today aren't added or used to fix a date`() {
        val data = chatData(donation(1, "Bonei Olam", 100.0, 12, 20))
        val read = taxReport(
            data,
            item("Vaad", 500, "2026-12-27"),
            item("Bonei Olam", 100, "2026-12-30")
        )
        val [result, proposal] = propose(data, read, fixes("add_missing", "fix_dates"))
        assertNull(proposal)
        assertEquals(List(2) { "it's dated after today" }, result.reasons())
    }

    @Test
    fun `missing records need a period, and a review has a limit`() {
        val data = chatData(donation(1, "Vaad", 500.0, 10, 12))
        val noPeriod = compared(
            data,
            "record_set" to "all_donations",
            "items" to listOf(item("Shul", 50, "2026-10-12"))
        )
        val [missing, none] = propose(data, noPeriod, fixes("follow_up_missing"))
        assertNotNull(missing["error"])
        assertNull(none)

        fun adds(count: Int) = "changes" to List(count) {
            mapOf("action" to "add", "kind" to "donation", "name" to "Shul", "amount" to it + 1)
        }
        assertEquals(300, propose(data, emptyMap(), adds(300)).second!!.size)
        val [tooMany, proposal] = propose(data, emptyMap(), adds(301))
        assertNotNull(tooMany["error"])
        assertNull(proposal)
    }

    @Test
    fun `a donation missing from the maser donations counts toward the maser`() {
        val data = chatData(donation(1, "Kollel", 200.0, 9, 10, isTaxOnly = true))
        val read = compared(
            data,
            "document_type" to "report",
            "record_set" to "maser_donations",
            "from" to "2026-01-01",
            "to" to "2026-12-31",
            "items" to listOf(item("Kollel", 150, "2026-06-27"))
        )
        val [result, proposal] = propose(data, read, fixes("add_missing"))
        assertFalse(proposal!!.adds.single().isTaxOnly)
        assertEquals(
            mapOf("ILS" to 150.0),
            result["added_donations_counting_toward_maser_totals"]
        )
    }

    @Test
    fun `an added donation counts for the tax credit like the last one to that name`() {
        listOf(true, false).forEach { taxCredit ->
            val data = chatData(donation(1, "Yad Eliezer", 200.0, 1, 14, taxCredit = taxCredit))
            val add = change(
                data,
                "action" to "add",
                "kind" to "donation",
                "name" to "Yad Eliezer",
                "amount" to 50
            ).second!!.adds.single()
            assertEquals(taxCredit, add.entry.taxCredit)
        }
    }

    @Test
    fun `a document's name is remembered as the one most of its items are under, never on a tie`() {
        val hebrew = "יוצאי חברון"
        val shul = donation(3, "Shul", 220.0, 3, 10)
        val data = chatData(
            donation(1, "Kollel", 200.0, 1, 10),
            donation(2, "Kollel", 210.0, 2, 10),
            shul
        )
        val items = arrayOf(
            item(hebrew, 200, "2026-01-10"),
            item(hebrew, 210, "2026-02-10"),
            item(hebrew, 220, "2026-03-10")
        )
        val most = propose(data, taxReport(data, *items), fixes("remember_names")).second!!
        assertEquals(listOf(NameLink(hebrew, "Kollel", true)), most.links)

        val tied = chatData(data.stored.first(), shul)
        val read = taxReport(tied, items.first(), items.last())
        val [result, none] = propose(tied, read, fixes("remember_names"))
        assertNull(none)
        assertEquals(1, result["not_proposed_count"])
    }

    @Test
    fun `an entry that already is tax-only keeps its tax credit off`() {
        val entry = donation(1, "Kollel", 200.0, 9, 10, taxCredit = false, isTaxOnly = true)
        assertEquals(entry, entry.patched(EntryPatch(isTaxOnly = true), zone))
        val maser = entry.copy(isTaxOnly = false)
        assertTrue(maser.patched(EntryPatch(isTaxOnly = true), zone).taxCredit)
    }

    @Test
    fun `a note or receipt number is cleared by an empty text, and kept when left out`() {
        val entry = donation(1, "Vaad", 500.0, 10, 12)
            .copy(receipt = "44", note = "Ask", followUp = true)
        val data = chatData(entry)
        val edit = arrayOf("action" to "edit", "id" to 1)

        fun after(vararg fields: Pair<String, Any?>) =
            review(change(data, *edit, *fields).second, data.stored).edits.single().after
        assertEquals(entry.copy(note = ""), after("note" to ""))
        assertEquals(entry.copy(receipt = ""), after("receipt_number" to " "))
        assertEquals(entry.copy(followUp = false), after("follow_up" to "no"))

        // Hidden in a locked PDF: the number stays, and the rest is still proposed.
        val [masked, none] = change(data, *edit, "receipt_number" to "•••")
        assertNull(none)
        assertTrue("receipt number" in masked.reasons().single().toString())
        val [partly, noted] =
            change(data, *edit, "receipt_number" to "•••", "note" to "Asked")
        assertEquals(EntryPatch(note = "Asked"), noted!!.edits.getValue(1))
        assertEquals(1, partly["not_proposed_count"])
    }

    @Test
    fun `an added entry the user corrected is still known as saved`() {
        val data = chatData()
        val read = taxReport(
            data,
            item("Vaad", 500, "2026-10-12"),
            item("Vaad", 550, "2026-10-12"),
            item("Shul", 70, "2026-11-01")
        )
        val proposal = propose(data, read, fixes("add_missing")).second!!
        val index = proposal.adds.indexOfFirst { it.entry.amount == 500.0 }
        val corrected = NewEntry("Vaad HaRabbanim", 550.0, "ILS", true, at(10, 12))
        val saved = corrected.toHistory(10F).copy(id = 9)
        val ids = savedAdds(
            ChosenChanges(adds = listOf(corrected), addIndexes = listOf(index)),
            AppliedChanges(listOf(saved), emptyList(), emptyList(), emptyMap(), emptyMap())
        )
        assertEquals(mapOf(index to 9), ids)
        val again = review(proposal, listOf(saved), ids).adds
        assertEquals(saved, again[index].loggedAs)
        assertEquals(1, again.count { it.loggedAs != null })
        // Deleted since, so it can be added again.
        assertTrue(review(proposal, emptyList(), ids).adds.all { it.loggedAs == null })
    }

    @Test
    fun `saved income isn't taken for an added donation of the same name and amount`() {
        val data = chatData()
        val proposal = propose(
            data,
            emptyMap(),
            "changes" to listOf("donation", "income").map {
                mapOf("action" to "add", "kind" to it, "name" to "Dad", "amount" to 500)
            }
        ).second
        val income = History(id = 9, timeStamp = at(12, 22), name = "Dad", amount = 500.0)
        assertEquals(
            listOf(null, income),
            review(proposal, listOf(income)).adds.map { it.loggedAs }
        )
    }

    @Test
    fun `undo leaves an entry edited since alone`() {
        val first = donation(1, "Vaad", 500.0, 10, 12)
        val second = donation(2, "Shul", 70.0, 11, 1)
        val edits = listOf(first, second).map { EntryChange(it, it.copy(followUp = true)) }
        val applied = AppliedChanges(emptyList(), edits, emptyList(), emptyMap(), emptyMap())
        assertEquals(listOf(first, second), editsToUndo(applied, edits.map { it.after }))
        val stored = listOf(edits[0].after.copy(amount = 550.0), edits[1].after)
        assertEquals(listOf(second), editsToUndo(applied, stored))
        assertEquals(emptyList<History>(), editsToUndo(applied, emptyList()))
        // The same for added ones, which are deleted instead.
        val added = applied.copy(added = listOf(first, second), edits = emptyList())
        assertEquals(listOf(first, second), addsToUndo(added, listOf(first, second)))
        val corrected = listOf(first.copy(amount = 550.0), second)
        assertEquals(listOf(second), addsToUndo(added, corrected))
    }

    @Test
    fun `undo takes back a whole split or none of it`() {
        val before = donation(1, "Vaad", 1000.0, 3, 5)
        val source = before.copy(amount = 500.0)
        val part = donation(2, "Vaad", 500.0, 3, 20)
        val other = donation(3, "Shul", 70.0, 11, 1)
        val chosen = ChosenChanges(addSplits = listOf(1, null))
        val applied = AppliedChanges(
            added = listOf(part, other),
            edits = listOf(EntryChange(before, source)),
            deleted = emptyList(),
            aliases = emptyMap(),
            previousAliases = emptyMap(),
            splits = splitsOf(chosen, listOf(part, other))
        )

        fun undone(vararg stored: History) = editsToUndo(applied, stored.toList()) to
            addsToUndo(applied, stored.toList())
        assertEquals(listOf(before) to listOf(part, other), undone(source, part, other))
        // Either part edited since keeps both, and what's unrelated is still undone.
        val none = emptyList<History>()
        assertEquals(none to listOf(other), undone(source, part.copy(note = "Ask"), other))
        assertEquals(none to listOf(other), undone(source.copy(note = "Ask"), part, other))
    }

    @Test
    fun `correcting the name of an entry the user asked for isn't a rename to remember`() {
        val add = change(
            chatData(),
            "action" to "add",
            "kind" to "donation",
            "name" to "Moshe",
            "amount" to 100
        ).second!!.adds.single()
        val saved =
            NewEntry("David", 100.0, "ILS", true, at(12, 22), documentName = add.documentName)
        assertEquals(
            emptyMap<String, String>(),
            aliasesFrom(ChosenChanges(adds = listOf(saved)), emptyMap())
        )
    }

    @Test
    fun `names already remembered are left out, and a confirmed one wins over a rename`() {
        val link = NameLink("מעיין התלמוד", "My kollel", true)
        val proposal = ChatProposal(links = listOf(link))

        fun links(remembered: String) = reviewChanges(
            proposal,
            emptyList(),
            mapOf(aliasKey(true, link.documentName) to remembered),
            now
        ).links
        assertEquals(emptyList<NameLink>(), links("My kollel"))
        assertEquals(listOf(link), links("Other"))

        val renamed = NewEntry(
            "Kollel",
            200.0,
            "ILS",
            true,
            at(1, 1),
            documentName = link.documentName
        )
        assertEquals(
            mapOf(aliasKey(true, link.documentName) to "My kollel"),
            aliasesFrom(ChosenChanges(adds = listOf(renamed), links = listOf(link)), emptyMap())
        )
    }

    @Test
    fun `a comparison says which receipt numbers differ, but not for a statement`() {
        val data = chatData(
            donation(1, "Yad Eliezer", 200.0, 1, 14),
            donation(2, "Bonei Olam", 100.0, 9, 14).copy(receipt = "555"),
            donation(3, "Vaad", 50.0, 2, 1).copy(receipt = "0088")
        )
        val items = listOf(
            item("Yad Eliezer", 200, "2026-01-14", "10234"),
            item("Bonei Olam", 100, "2026-09-14", "556"),
            item("Vaad", 50, "2026-02-01", "88")
        )

        fun report(set: String) = ChatTools.run(
            ChatTools.COMPARE,
            args("document_type" to "report", "record_set" to set, "items" to items),
            data
        )
        val report = report("tax_credit")
        assertEquals(1, report["receipt_numbers_not_saved_yet_count"])
        assertEquals(1, report["receipt_number_differs_count"])
        assertTrue("Bonei Olam" in report["receipt_number_differs"].toString())
        val statement = report("all_donations")
        assertFalse("receipt_numbers_not_saved_yet_count" in statement)
        assertFalse("receipt_number_differs" in statement)
    }
}
