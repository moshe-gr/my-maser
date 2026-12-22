package com.example.mymaser.ai

import com.example.mymaser.history.History
import com.example.mymaser.history.NewEntry
import com.example.mymaser.history.localDate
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
        amount: Float,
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

    private fun item(name: String, amount: Number, date: String, reference: String? = null) =
        mapOf("name" to name, "amount" to amount, "date" to date) +
            if (reference == null) emptyMap() else mapOf("reference" to reference)

    private fun taxReport(data: ChatData, vararg items: Map<String, Any>): DocumentReads {
        val [result, read] = runTool(
            ChatTools.COMPARE,
            args(
                "document_name" to "Tax report",
                "document_type" to "report",
                "record_set" to "tax_credit",
                "from" to "2026-01-01",
                "to" to "2026-12-31",
                "items" to items.toList()
            ),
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

    private fun review(proposal: ChatProposal?, stored: List<History>) =
        reviewChanges(proposal!!, stored, emptyMap(), now)

    @Suppress("UNCHECKED_CAST")
    private fun Map<String, Any?>.reasons() =
        (this["not_proposed"] as List<Map<String, Any?>>).map { it["reason"] }

    @Test
    fun `every difference from a tax report becomes a change, without passing the items again`() {
        val data = chatData(
            donation(1, "Yad Eliezer", 200F, 1, 14),
            donation(2, "Shachar Tov", 1000F, 2, 10, taxCredit = false),
            donation(3, "Bonei Olam", 100F, 9, 1),
            donation(4, "Ezrat Achim", 250F, 3, 2),
            donation(5, "My kollel", 730F, 3, 19)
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
        assertEquals(500F, added.entry.amount)
        assertEquals(LocalDate.of(2026, 10, 12), added.entry.date)
        assertTrue(added.entry.taxCredit)
        assertNull(added.loggedAs)

        val edits = review.edits.associate { it.before.id to it.after }
        assertEquals(setOf(2, 3, 4), edits.keys)
        assertTrue(edits.getValue(2).taxCredit)
        assertEquals(LocalDate.of(2026, 9, 14), edits.getValue(3).localDate(zone))
        assertEquals(200F, edits.getValue(4).amount)
        assertEquals(listOf(NameLink("מעיין התלמוד", "My kollel", true)), review.links)
    }

    @Test
    fun `only the fixes asked for are proposed`() {
        val data = chatData(donation(1, "Shachar Tov", 1000F, 2, 10, taxCredit = false))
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
            donation(1, "Kollel", 200F, 9, 10, isTaxOnly = true),
            donation(2, "Kollel", 200F, 10, 10, isTaxOnly = true)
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
        val data = chatData(donation(1, "Vaad", 500F, 10, 12))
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
        val before = donation(1, "Shachar Tov", 1000F, 2, 10, taxCredit = false)
        val data = chatData(before)
        val read = taxReport(
            data,
            item("Shachar Tov", 1000, "2026-02-10"),
            item("Vaad", 500, "2026-10-12", "1"),
            item("Vaad", 500, "2026-10-12", "2")
        )
        val fixes = "document_fixes" to listOf("add_missing", "mark_tax_credit")
        val proposal = propose(data, read, fixes).second
        val savedOne = donation(9, "Vaad", 500F, 10, 12)
        val again = review(proposal, listOf(before.copy(taxCredit = true), savedOne))
        assertEquals(emptyList<EntryChange>(), again.edits)
        assertEquals(listOf(savedOne, null), again.adds.map { it.loggedAs })

        val undone = review(proposal, listOf(before))
        assertEquals(1, undone.edits.size)
        assertEquals(listOf(null, null), undone.adds.map { it.loggedAs })
    }

    @Test
    fun `changes keep what the user edited since, and skip entries deleted since`() {
        val data = chatData(donation(1, "Vaad", 500F, 10, 12), donation(2, "Vaad", 70F, 11, 1))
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
    fun `an entry can be added from a request, and one already logged is marked`() {
        val logged = donation(1, "Yad Eliezer", 180F, 12, 21)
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
        val income = History(id = 7, timeStamp = at(5, 1), name = "Acme", amount = 9000F)
        val data = chatData(donation(1, "Vaad", 500F, 10, 12, currency = "USD"), income)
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
        val stored = donation(1, "Vaad", 100F, 10, 12, currency = "USD")
        val shown = stored.copy(amount = 370F, currency = "ILS")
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
        val data = chatData(donation(1, "Vaad", 500F, 10, 12, taxCredit = false))
        val edits = listOf(
            mapOf("action" to "edit", "id" to 1, "amount" to 600),
            mapOf("action" to "edit", "id" to 1, "donation_type" to "tax_only")
        )
        val both = propose(data, emptyMap(), "changes" to edits).second
        val after = review(both, data.stored).edits.single().after
        assertEquals(600F, after.amount)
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
                NewEntry("Kollel", 200F, "ILS", true, at(1, 1), documentName = "יוצאי חברון"),
                NewEntry("Vaad", 200F, "ILS", true, at(1, 1), documentName = "Vaad")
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
        val data = chatData(donation(1, "My kollel", 730F, 3, 19), aliases = aliases)
        val read = taxReport(data, item("מעיין התלמוד", 730, "2026-03-19"))
        val fixes = "document_fixes" to listOf("remember_names")
        assertNull(propose(data, read, fixes).second)
    }

    @Test
    fun `a name the user explains is remembered only for one they have`() {
        val data = chatData(donation(1, "Ezer Mizion", 180F, 3, 1))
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
    fun `changes proposed twice in one answer say the first were replaced`() {
        val result = mapOf<String, Any?>("waiting_for_review" to 1)
        assertEquals(result, notingReplaced(result, null))
        val replaced = notingReplaced(result, ChatProposal(deletes = setOf(1)))
        assertTrue("replaced_earlier_changes" in replaced)
    }

    @Test
    fun `receipt numbers from a tax report are saved on added and logged donations`() {
        val data = chatData(
            donation(1, "Yad Eliezer", 200F, 1, 14),
            donation(2, "Bonei Olam", 100F, 9, 14).copy(receipt = "555"),
            donation(3, "Vaad", 50F, 2, 1).copy(receipt = "0088"),
            donation(4, "Shul", 60F, 4, 1)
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
        val data = chatData(donation(1, "Yad Eliezer", 200F, 1, 14))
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
        val receipts = "document_fixes" to listOf("save_receipt_numbers")
        assertNotNull(propose(data, read, receipts).first["error"])
    }

    @Test
    fun `records missing from a report are marked to take care of, keeping what they say`() {
        val note = "Not in the 2026 report, ask the tax authority"
        val data = chatData(
            donation(1, "Yad Eliezer", 200F, 1, 14),
            donation(2, "Bonei Olam", 100F, 9, 14),
            donation(3, "Vaad", 50F, 2, 1).copy(note = "Paid in cash"),
            donation(4, "Ezrat Achim", 70F, 3, 2).copy(note = note, followUp = true)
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
        val marked = donation(1, "Yad Eliezer", 200F, 1, 14).copy(note = "Ask", followUp = true)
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
        val income = History(id = 7, timeStamp = at(5, 1), name = "Acme", amount = 9000F)
        val data = chatData(donation(1, "Vaad", 500F, 10, 12), income)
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
            donation(1, "Yad Eliezer", 200F, 1, 14).copy(receipt = "0088", note = "Ask"),
            donation(2, "Vaad", 50F, 2, 1).copy(followUp = true)
        )

        @Suppress("UNCHECKED_CAST")
        fun found(vararg filter: Pair<String, Any?>) =
            ChatTools.run(ChatTools.FIND, args(*filter), data)["rows"] as List<Map<String, Any?>>
        val row = found("receipt_number" to "88").single()
        assertEquals("0088", row["receipt_number"])
        assertEquals("Ask", row["note"])
        assertEquals(listOf(2), found("follow_up" to "yes").map { it["id"] })
        assertFalse("note" in found("follow_up" to "yes").single())
    }
}
