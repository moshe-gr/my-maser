package com.example.mymaser.ai.chat

import com.example.mymaser.ai.query.ChatData
import com.example.mymaser.history.DisplayHistory
import com.example.mymaser.history.History
import com.example.mymaser.preferences.MaserBasis
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class ChatToolsTest {

    private val zone = ZoneId.of("Asia/Jerusalem")
    private val now = ZonedDateTime.of(2026, 11, 12, 10, 0, 0, 0, zone)

    private fun at(year: Int, month: Int, day: Int) =
        ZonedDateTime.of(year, month, day, 12, 0, 0, 0, zone).toInstant().toEpochMilli()

    private fun json(value: Any?): JsonElement = when (value) {
        null -> JsonNull
        is Number -> JsonPrimitive(value)
        is List<*> -> JsonArray(value.map(::json))
        is Map<*, *> -> JsonObject(value.entries.associate { [k, v] -> k.toString() to json(v) })
        else -> JsonPrimitive(value.toString())
    }

    private fun args(vararg pairs: Pair<String, Any?>): Map<String, JsonElement> =
        pairs.associate { [key, value] -> key to json(value) }

    @Suppress("UNCHECKED_CAST")
    private fun Map<String, Any?>.rows(key: String) = this[key] as List<Map<String, Any?>>

    private val entries = listOf(
        History(
            id = 1,
            timeStamp = at(2026, 1, 10),
            name = "Acme",
            amount = 10_000.0,
            maserPercentage = 10F
        ),
        History(
            id = 2,
            timeStamp = at(2026, 2, 10),
            name = "Acme",
            amount = 10_000.0,
            maserPercentage = 10F
        ),
        History(
            id = 3,
            timeStamp = at(2026, 2, 15),
            name = "Yad Eliezer",
            amount = 500.0,
            isDonation = true,
            maserPercentage = 10F,
            taxCredit = true
        ),
        History(
            id = 4,
            timeStamp = at(2026, 3, 1),
            name = "Kupat Ha'ir",
            amount = 300.0,
            isDonation = true,
            maserPercentage = 10F
        ),
        History(
            id = 5,
            timeStamp = at(2025, 12, 31),
            name = "Yad Eliezer",
            amount = 999.0,
            isDonation = true,
            maserPercentage = 10F
        )
    )
    private val taxOnly = History(
        id = 6,
        timeStamp = at(2026, 2, 20),
        name = "Shul",
        amount = 200.0,
        isDonation = true,
        isTaxOnly = true,
        taxCredit = true
    )
    private val data = ChatData(
        entries,
        "ILS",
        balance = 1200.0,
        forecast = null,
        now = now,
        shekelEntries = entries
    )

    private fun donation(name: String, amount: Double, time: Long, taxCredit: Boolean = false) =
        History(
            timeStamp = time,
            name = name,
            amount = amount,
            isDonation = true,
            taxCredit = taxCredit
        )

    private fun compare(
        items: List<Map<String, Any?>>,
        set: String,
        data: ChatData,
        vararg more: Pair<String, Any?>
    ) = ChatTools.run(
        ChatTools.COMPARE,
        args("record_set" to set, "items" to items, *more),
        data
    )

    @Test
    fun `totals for a range with top recipients`() {
        val result =
            ChatTools.run(ChatTools.TOTALS, args("from" to "2026-01-01", "to" to null), data)
        assertEquals(20_000.0, result["income_total"])
        assertEquals(2_000.0, result["maser_from_income"])
        assertEquals(800.0, result["all_donations_total_including_tax_only"])
        assertEquals("Yad Eliezer", result.rows("top_donation_recipients").first()["name"])
    }

    @Test
    fun `totals split donations by kind, the all-donations total including tax-only ones`() {
        val result = ChatTools.run(
            ChatTools.TOTALS,
            args("year" to 2026),
            data.copy(entries = entries + taxOnly)
        )
        assertEquals(1000.0, result["all_donations_total_including_tax_only"])
        assertEquals(800.0, result["maser_donations_total"])
        assertEquals(200.0, result["tax_only_donations_total"])
        assertEquals(700.0, result["tax_credit_donations_total"])
        assertEquals(2, result["tax_credit_donations_count"])
    }

    @Test
    fun `totals filtered by name ignore case`() {
        val result = ChatTools.run(ChatTools.TOTALS, args("name" to "yad"), data)
        assertEquals(1499.0, result["all_donations_total_including_tax_only"])
        assertEquals(0.0, result["income_total"])
    }

    @Test
    fun `entries waiting for rates are mentioned`() {
        val result = ChatTools.run(ChatTools.TOTALS, args(), data.copy(waitingForRates = 2))
        assertEquals(2, result["entries_left_out_waiting_for_exchange_rates"])
        val none = ChatTools.run(ChatTools.TOTALS, args(), data)
        assertNull(none["entries_left_out_waiting_for_exchange_rates"])
    }

    @Test
    fun `grouped totals by name hold every name, not only the biggest`() {
        val many = (1..12).map {
            History(
                id = 100 + it,
                timeStamp = at(2026, 5, it),
                name = "Charity $it",
                amount = 10.0 * it,
                isDonation = true
            )
        }
        val result = ChatTools.run(
            ChatTools.GROUPED,
            args("group_by" to "name", "kind" to "donation"),
            data.copy(entries = many + entries)
        )
        assertEquals(14, result["groups_count"])
        val groups = result.rows("groups")
        assertEquals(14, groups.size)
        assertEquals("Yad Eliezer", groups.first()["name"])
        assertEquals(1499.0, groups.first()["donations_total"])
        assertEquals(2, groups.first()["donations_count"])
        assertEquals(500.0, groups.first()["of_which_marked_tax_credit"])
        assertNull(result["note"])
    }

    @Test
    fun `grouped totals by name and year keep a name's years together`() {
        val result = ChatTools.run(
            ChatTools.GROUPED,
            args("group_by" to "name", "then_by" to "year", "kind" to "donation"),
            data
        )
        assertEquals(
            listOf("Yad Eliezer" to "2025", "Yad Eliezer" to "2026", "Kupat Ha'ir" to "2026"),
            result.rows("groups").map { it["name"] to it["year"] }
        )
    }

    @Test
    fun `grouped totals by month are in order, and need a grouping`() {
        val result = ChatTools.run(ChatTools.GROUPED, args("group_by" to "month"), data)
        assertEquals(
            listOf("2025-12", "2026-01", "2026-02", "2026-03"),
            result.rows("groups").map { it["month"] }
        )
        assertNotNull(ChatTools.run(ChatTools.GROUPED, args(), data)["error"])
    }

    @Test
    fun `grouped totals keep names with equal totals apart, and order names inside a month`() {
        val equal = data.copy(
            entries = listOf("A" to 1, "B" to 2, "A" to 3, "B" to 4).map { [name, month] ->
                donation(name, 50.0, at(2026, month, 1))
            } + donation("C", 70.0, at(2026, 1, 5))
        )

        fun groups(first: String, second: String) = ChatTools
            .run(ChatTools.GROUPED, args("group_by" to first, "then_by" to second), equal)
            .rows("groups").map { "${it["name"]} ${it["month"]}" }
        assertEquals(
            listOf("A 2026-01", "A 2026-03", "B 2026-02", "B 2026-04", "C 2026-01"),
            groups("name", "month")
        )
        assertEquals(
            listOf("C 2026-01", "A 2026-01", "B 2026-02", "A 2026-03", "B 2026-04"),
            groups("month", "name")
        )
    }

    @Test
    fun `names are counted once whatever quote marks they have, apart when paying and receiving`() {
        val names = data.copy(
            entries = listOf(
                donation("חב\"ד", 50.0, at(2026, 5, 5)),
                donation("חב״ד", 20.0, at(2026, 6, 5)),
                donation("Acme", 5.0, at(2026, 6, 6)),
                entries.first()
            )
        )
        val totals = ChatTools.run(ChatTools.TOTALS, args(), names)
        assertEquals(1, totals["income_sources_count"])
        assertEquals(2, totals["donation_recipients_count"])
        assertEquals(
            listOf(70.0, 5.0),
            totals.rows("top_donation_recipients").map { it["total"] }
        )
        assertNull(totals["note"])
        val groups = ChatTools.run(ChatTools.GROUPED, args("group_by" to "name"), names)
        assertEquals(
            listOf(null, 70.0, 5.0),
            groups.rows("groups").map { it["donations_total"] }
        )
    }

    @Test
    fun `legal forms of one name are totalled together, with the other spellings given`() {
        val names = data.copy(
            entries = listOf(
                donation("עמותת שחר טוב", 50.0, at(2026, 5, 5)),
                donation("שחר טוב", 20.0, at(2026, 6, 5)),
                donation("Chabad Haifa", 5.0, at(2026, 6, 6)),
                donation("Chabad Tel Aviv", 4.0, at(2026, 6, 6))
            )
        )
        val groups = ChatTools.run(ChatTools.GROUPED, args("group_by" to "name"), names)
        assertEquals(
            listOf(
                Triple("שחר טוב", 70.0, listOf("עמותת שחר טוב")),
                Triple("Chabad Haifa", 5.0, null),
                Triple("Chabad Tel Aviv", 4.0, null)
            ),
            groups.rows("groups")
                .map { Triple(it["name"], it["donations_total"], it["also_logged_as"]) }
        )
        val totals = ChatTools.run(ChatTools.TOTALS, args(), names)
        assertEquals(3, totals["donation_recipients_count"])
    }

    @Test
    fun `lists of more than 200 names are cut and say so`() {
        val many = (1..201).map {
            donation("Org $it", it.toDouble(), at(2026, 6, 1), taxCredit = true)
        }
        val all = data.copy(entries = many, shekelEntries = many)
        val grouped = ChatTools.run(ChatTools.GROUPED, args("group_by" to "name"), all)
        assertEquals(201, grouped["groups_count"])
        assertEquals(200, grouped.rows("groups").size)
        assertEquals(true, grouped["note"].toString().startsWith("Partial: only 200 of 201"))
        assertNotNull(ChatTools.run(ChatTools.TOTALS, args(), all)["note"])

        val items = many.map {
            mapOf("name" to it.name, "amount" to it.amount, "date" to "2026-06-01")
        }
        val compared = compare(items, "tax_credit", all)
        assertEquals(201, compared["by_name_count"])
        assertEquals(200, compared.rows("by_name").size)
        assertEquals(listOf("by_name"), compared["truncated_lists"])
    }

    @Test
    fun `a comparison by name says which side is higher, as a plain amount`() {
        val items = listOf("Yad Eliezer" to 300, "Kupat Ha'ir" to 300).map { [name, amount] ->
            mapOf("name" to name, "amount" to amount)
        }
        val period = arrayOf("from" to "2026-01-01", "to" to "2026-12-31")
        val names = compare(items, "all_donations", data, *period).rows("by_name")
        assertEquals(
            listOf(
                Triple("Yad Eliezer", 200.0, "app"),
                Triple("Kupat Ha'ir", 0.0, "equal")
            ),
            names.map { Triple(it["name"], it["difference"], it["higher_side"]) }
        )
    }

    @Test
    fun `a partial list says so`() {
        val cut = ChatTools.run(ChatTools.FIND, args("limit" to 2), data)
        assertEquals(true, cut["note"].toString().startsWith("Partial: only 2 of 5"))
        assertNull(ChatTools.run(ChatTools.FIND, args(), data)["note"])
    }

    @Test
    fun `a comparison has every name's document and app totals`() {
        val result = ChatTools.run(
            ChatTools.COMPARE,
            args(
                "record_set" to "tax_credit",
                "from" to "2026-01-01",
                "to" to "2026-12-31",
                "items" to listOf(
                    mapOf("date" to "2026-02-15", "name" to "Yad Eliezer Fund", "amount" to 520),
                    mapOf("date" to "2026-03-01", "name" to "Kupat Ha'ir", "amount" to 300)
                )
            ),
            data
        )
        val [kupat, yad] = result.rows("by_name")
        assertEquals("Kupat Ha'ir", kupat["name"])
        assertEquals(0.0, kupat["app_total"])
        assertEquals(300.0, kupat["in_app_but_not_marked_tax_credit_total"])
        assertEquals("Yad Eliezer", yad["name"])
        assertEquals(listOf("Yad Eliezer Fund"), yad["names_in_document"])
        assertEquals(520.0, yad["document_total"])
        assertEquals(500.0, yad["app_total"])
        assertEquals(20.0, yad["difference"])
        assertEquals("document", yad["higher_side"])
    }

    private fun report(name: String, vararg amounts: Int) = args(
        "document_name" to name,
        "record_set" to "all_donations",
        "items" to amounts.map { mapOf("name" to "Yad Eliezer", "amount" to it) }
    )

    @Test
    fun `a later comparison uses the items read before, unless it passes its own`() {
        val items = listOf(mapOf("date" to "2026-02-15", "name" to "Yad Eliezer", "amount" to 500))
        val first = args(
            "document_name" to "Tax report",
            "record_set" to "tax_credit",
            "items" to items,
            "document_stated_total" to 500
        )
        val read = ChatTools.remember(first, emptyMap())

        // The only document so far, so another name for it still finds it.
        val followUp = ChatTools.withDocument(
            args("document_name" to "report", "record_set" to "all_donations"),
            read,
            files = 1
        )
        val result = ChatTools.run(ChatTools.COMPARE, followUp, data)
        assertEquals(1, result["document_items"])
        assertEquals("all_donations", result["compared_with"])

        val own = args("record_set" to "income", "items" to listOf(mapOf("name" to "Acme")))
        assertEquals(own, ChatTools.withDocument(own, read, files = 1))
    }

    @Test
    fun `another file's items are never used for one that wasn't compared`() {
        val read = ChatTools.remember(report("Report 2026", 500), emptyMap())
        val older = args("document_name" to "Report 2025", "record_set" to "all_donations")
        val asked = ChatTools.withDocument(older, read, files = 2)
        assertEquals(older, asked)
        assertNotNull(ChatTools.run(ChatTools.COMPARE, asked, data)["error"])
    }

    @Test
    fun `items found by another name keep the document's own`() {
        val read = ChatTools.remember(report("Report 2026", 500), emptyMap())
        val [result, known] = runTool(
            ChatTools.COMPARE,
            args("document_name" to "the file", "record_set" to "all_donations"),
            data,
            read,
            files = 1
        )
        assertEquals("Report 2026", result["document_name"])
        assertEquals(read, known)
    }

    @Test
    fun `the printed total is remembered with the items, unless another is passed`() {
        val read = ChatTools.remember(
            report("Report", 500) + args("document_stated_total" to 800),
            emptyMap()
        )

        fun warning(vararg more: Pair<String, Any?>): Any? {
            val asked =
                args("document_name" to "Report", "record_set" to "all_donations", *more)
            return runTool(ChatTools.COMPARE, asked, data, read, files = 1).first["reading_warning"]
        }
        assertNotNull(warning())
        assertNotNull(warning("document_stated_total" to null))
        assertNull(warning("document_stated_total" to 500))
    }

    @Test
    fun `some of a document's items don't replace all of them, a better reading does`() {
        fun remembered(read: DocumentReads, vararg amounts: Int): DocumentReads =
            runTool(ChatTools.COMPARE, report("Report", *amounts), data, read, files = 1).second

        val total = args("document_stated_total" to 800)
        val full = ChatTools.remember(report("Report", 500, 300) + total, emptyMap())
        assertEquals(full, remembered(full, 500))
        val subset = runTool(ChatTools.COMPARE, report("Report", 500), data, full, files = 1).first
        assertNotNull(subset["reading_warning"])

        val misread = ChatTools.remember(report("Report", 500) + total, emptyMap())
        assertEquals(full, remembered(misread, 500, 300))
    }

    @Test
    fun `only a comparison that worked is remembered`() {
        val failed = args("document_name" to "Report", "record_set" to "all_donations")
        assertEquals(
            emptyMap<String, Any>(),
            runTool(ChatTools.COMPARE, failed, data, emptyMap(), files = 1).second
        )
        val read = ChatTools.remember(report("Report", 500), emptyMap())
        val [balance, known] = runTool(ChatTools.BALANCE, args(), data, read, files = 1)
        assertEquals(1200.0, balance["maser_left_to_give"])
        assertEquals(read, known)
    }

    @Test
    fun `with several documents the one named is used, and a guess is never made`() {
        fun document(name: String, amount: Int) = args(
            "document_name" to name,
            "items" to listOf(mapOf("name" to "A", "amount" to amount))
        )
        val report = document("Tax report", 1)
        val read = ChatTools.remember(
            document("Bank statement", 2),
            ChatTools.remember(report, emptyMap())
        )
        assertEquals(
            report["items"],
            ChatTools.withDocument(args("document_name" to "tax report"), read, files = 2)["items"]
        )
        val unclear = args("document_name" to "the file", "record_set" to "all_donations")
        val asked = ChatTools.withDocument(unclear, read, files = 2)
        assertEquals(unclear, asked)
        assertNotNull(ChatTools.run(ChatTools.COMPARE, asked, data)["error"])
    }

    @Test
    fun `items that don't add up to the document's own total are questioned`() {
        fun warning(stated: Any?) = ChatTools.run(
            ChatTools.COMPARE,
            args(
                "record_set" to "all_donations",
                "document_stated_total" to stated,
                "items" to listOf(
                    mapOf("name" to "Yad Eliezer", "amount" to 500),
                    mapOf("name" to "Yad Eliezer", "amount" to -100)
                )
            ),
            data
        )["reading_warning"]
        assertNull(warning(null))
        assertNull(warning(401))
        assertNotNull(warning(500))
    }

    @Test
    fun `find entries filters, sorts and limits`() {
        val result = ChatTools.run(
            ChatTools.FIND,
            args("kind" to "donation", "sort" to "largest", "limit" to 2),
            data
        )
        assertEquals(3, result["total_matching"])
        assertEquals(1799.0, result["sum_matching"])
        assertEquals(true, result["truncated"])
        val rows = result.rows("rows")
        assertEquals(listOf(999.0, 500.0), rows.map { it["amount"] })
        assertEquals("2025-12-31", rows.first()["date"])
        assertEquals(true, rows[1]["tax_credit"])
    }

    @Test
    fun `find entries by category and amount`() {
        val result = ChatTools.run(
            ChatTools.FIND,
            args("category" to "tax_credit", "year" to 2026, "min_amount" to 300),
            data.copy(entries = entries + taxOnly)
        )
        assertEquals(listOf("Yad Eliezer"), result.rows("rows").map { it["name"] })
        assertEquals(false, result["truncated"])
    }

    @Test
    fun `compare a document with the tax credit donations`() {
        val result = ChatTools.run(
            ChatTools.COMPARE,
            args(
                "record_set" to "tax_credit",
                "items" to listOf(
                    mapOf("date" to "15/02/2026", "name" to "Yad Eliezer", "amount" to 500),
                    mapOf("date" to "2026-03-01", "name" to "Kupat Ha'ir", "amount" to 300),
                    mapOf("date" to "2026-04-01", "name" to "Ezer Mizion", "amount" to 180)
                )
            ),
            data
        )
        assertEquals(980.0, result["document_total"])
        assertEquals(500.0, result["records_total"])
        assertEquals(480.0, result["difference_document_minus_records"])
        assertEquals(1, result["matched_count"])
        assertEquals(
            listOf("Kupat Ha'ir"),
            result.rows("in_records_but_not_marked_tax_credit").map {
                @Suppress("UNCHECKED_CAST")
                (it["record"] as Map<String, Any?>)["name"]
            }
        )
        assertEquals(listOf("Ezer Mizion"), result.rows("only_in_document").map { it["name"] })
        assertEquals("2026-01-01", result["from"])
    }

    @Test
    fun `compare needs items and a known record set`() {
        assertNotNull(
            ChatTools.run(ChatTools.COMPARE, args("record_set" to "tax_credit"), data)["error"]
        )
        assertNotNull(
            ChatTools.run(
                ChatTools.COMPARE,
                args(
                    "record_set" to "everything",
                    "items" to listOf(mapOf("name" to "A", "amount" to 1))
                ),
                data
            )["error"]
        )
        assertNotNull(
            ChatTools.run(
                ChatTools.COMPARE,
                args("record_set" to "income", "items" to listOf(mapOf("name" to "A"))),
                data
            )["error"]
        )
    }

    @Test
    fun `monthly totals for a year`() {
        val result = ChatTools.run(ChatTools.MONTHLY, args("year" to "2026"), data)
        val months = result.rows("months")
        assertEquals(12, months.size)
        assertEquals(500.0, months[1]["maser_donations"])
        assertEquals(500.0, months[1]["tax_credit_donations"])
    }

    @Test
    fun `monthly tax-only donations are apart from the maser ones`() {
        val result = ChatTools.run(
            ChatTools.MONTHLY,
            args("year" to 2026),
            data.copy(entries = entries + taxOnly)
        )
        val february = result.rows("months")[1]
        assertEquals(500.0, february["maser_donations"])
        assertEquals(200.0, february["tax_only_donations"])
    }

    @Test
    fun `tax credit for a year`() {
        val result = ChatTools.run(
            ChatTools.TAX_CREDIT,
            args("year" to 2026),
            data.copy(claimedTaxYears = setOf(2025))
        )
        assertEquals(500.0, result["eligible_donations"])
        assertEquals(true, result["reached_minimum"])
        assertEquals(175.0, result["estimated_credit"])
        assertEquals(false, result["marked_as_claimed"])
        assertEquals(175.0, result["projected_credit"])
        val last = ChatTools.run(
            ChatTools.TAX_CREDIT,
            args("year" to 2025),
            data.copy(claimedTaxYears = setOf(2025))
        )
        assertEquals(true, last["marked_as_claimed"])
        assertEquals(true, last["can_still_be_claimed"])
        assertNull(last["projected_credit"])
    }

    @Test
    fun `settings for payslip questions`() {
        val result = ChatTools.run(
            ChatTools.SETTINGS,
            args(),
            data.copy(maserPercentage = 20F, basis = MaserBasis.Gross)
        )
        assertEquals(20.0, result["maser_percentage"])
        assertEquals("gross pay", result["maser_counted_from"])
    }

    @Test
    fun `questions carry the date and the language to answer in`() {
        val today = now.toLocalDate()
        assertEquals(
            "Today is 2026-11-12. Answer in English.\n\nHow much?",
            ChatTools.framedQuestion("How much?", today)
        )
        assertEquals(
            "Today is 2026-11-12. Answer in Hebrew.\n\nכמה תרמתי?",
            ChatTools.framedQuestion("כמה תרמתי?", today)
        )
        assertEquals(
            "Today is 2026-11-12. Answer in English. Files attached to this question: 2." +
                "\n\nHow much?",
            ChatTools.framedQuestion("How much?", today, files = 2)
        )
    }

    @Test
    fun `markdown is removed from answers`() {
        assertEquals(
            "You gave ₪2,760 this year.\n• Yad Eliezer: ₪500",
            ChatTools
                .cleanAnswer("## Total\nYou gave **₪2,760** this year.\n* Yad Eliezer: ₪500")
                .lines()
                .drop(1)
                .joinToString("\n")
        )
    }

    @Test
    fun `list fields are isolated so Hebrew names keep their place`() {
        assertEquals(
            "• \u20682026-12-21\u2069 · \u2068יוצאי חברון\u2069 · \u2068₪500\u2069\nTotal ₪500",
            ChatTools.cleanAnswer("- 2026-12-21 · יוצאי חברון · ₪500\nTotal ₪500")
        )
    }

    @Test
    fun `a negative balance is reported as given ahead`() {
        val ahead = ChatTools.run(ChatTools.BALANCE, args(), data.copy(balance = -1369.5))
        assertEquals(0.0, ahead["maser_left_to_give"])
        assertEquals(1369.5, ahead["given_ahead"])
    }

    @Test
    fun `balance and bad arguments`() {
        assertEquals(1200.0, ChatTools.run(ChatTools.BALANCE, args(), data)["maser_left_to_give"])
        assertNull(
            ChatTools.run(ChatTools.BALANCE, args(), data)["projected_left_to_give_on_december_31"]
        )
        assertNotNull(ChatTools.run(ChatTools.TOTALS, args("from" to "last week"), data)["error"])
        assertNotNull(ChatTools.run(ChatTools.FIND, args("kind" to "gift"), data)["error"])
        assertNotNull(ChatTools.run(ChatTools.FIND, args("limit" to "many"), data)["error"])
        assertNotNull(ChatTools.run("drop_tables", args(), data)["error"])
    }

    @Test
    fun `the tax credit is worked out in shekels whatever currency is shown`() {
        val dollars = data.copy(
            entries = listOf(
                donation("Yad Eliezer", 135.14, at(2026, 2, 15), taxCredit = true)
                    .copy(currency = "USD")
            ),
            currency = "USD",
            shekelEntries =
                listOf(donation("Yad Eliezer", 500.0, at(2026, 2, 15), taxCredit = true)),
            shekelsWaitingForRates = 3
        )
        val credit = ChatTools.run(ChatTools.TAX_CREDIT, args(), dollars)
        assertEquals("ILS", credit["currency"])
        assertEquals(true, credit["reached_minimum"])
        assertEquals(175.0, credit["estimated_credit"])
        assertEquals(3, credit["entries_left_out_waiting_for_exchange_rates"])

        val report = listOf(mapOf("name" to "Yad Eliezer", "amount" to 500, "date" to "2026-02-15"))
        val compared = compare(report, "tax_credit", dollars)
        assertEquals("ILS", compared["currency"])
        assertEquals("ILS", compared["items_without_a_currency_taken_as"])
        assertEquals(1, compared["matched_count"])
        assertEquals(500.0, compared["records_total"])
        assertEquals(3, compared["entries_left_out_waiting_for_exchange_rates"])
        assertEquals("USD", compare(report, "all_donations", dollars)["currency"])
    }

    @Test
    fun `the projected credit counts recurring donations without recurring income`() {
        val monthly =
            (1..10).map { donation("Pledge", 100.0, at(2026, it, 25), taxCredit = true) }
        val pledges = data.copy(entries = monthly, shekelEntries = monthly)
        val result = ChatTools.run(ChatTools.TAX_CREDIT, args(), pledges)
        assertEquals(350.0, result["estimated_credit"])
        assertEquals(1200.0, result["projected_eligible_by_december_31"])
        assertEquals(420.0, result["projected_credit"])
        val skipped = ChatTools.run(
            ChatTools.TAX_CREDIT,
            args(),
            pledges.copy(dismissedPredictions = setOf("d|pledge|2026-11"))
        )
        assertEquals(1100.0, skipped["projected_eligible_by_december_31"])
    }

    @Test
    fun `a refund can be claimed for the six years before this one`() {
        val claimable = listOf(2026, 2025, 2020, 2019).map {
            ChatTools.run(ChatTools.TAX_CREDIT, args("year" to it), data)["can_still_be_claimed"]
        }
        assertEquals(listOf(false, true, true, false), claimable)
    }

    @Test
    fun `amounts with cents are found by their exact amount`() {
        val cents = data.copy(
            entries = listOf(49.90, 19.99, 135.1351).map {
                donation("Shul", it, at(2026, 5, 5))
            }
        )
        listOf(49.9, 19.99, 135.14).forEach { amount ->
            val result = ChatTools.run(
                ChatTools.FIND,
                args("min_amount" to amount, "max_amount" to amount),
                cents
            )
            assertEquals(listOf(amount), result.rows("rows").map { it["amount"] })
        }
    }

    @Test
    fun `large amounts are told apart to the agora`() {
        val large = data.copy(
            entries = listOf(1_000_000.05, 1_000_000.1).map {
                donation("Shul", it, at(2026, 5, 5))
            }
        )

        fun found(vararg bounds: Pair<String, Any?>) =
            ChatTools.run(ChatTools.FIND, args(*bounds), large).rows("rows").map { it["amount"] }
        assertEquals(listOf(1_000_000.1), found("min_amount" to 1_000_000.1))
        assertEquals(listOf(1_000_000.05), found("max_amount" to 1_000_000.05))
    }

    @Test
    fun `impossible years and numbers are errors, not crashes`() {
        listOf(26, 0, 2_000_000_000, -5_000_000).forEach { year ->
            listOf(ChatTools.TOTALS, ChatTools.FIND, ChatTools.MONTHLY, ChatTools.TAX_CREDIT)
                .forEach { assertNotNull(ChatTools.run(it, args("year" to year), data)["error"]) }
        }
        val farDates = arrayOf("from" to "-999999999-01-01", "to" to "+999999999-12-31")
        val items = listOf(mapOf("name" to "A", "amount" to 1))
        assertNotNull(compare(items, "tax_credit", data, *farDates)["error"])
        assertNotNull(ChatTools.run(ChatTools.FIND, args("min_amount" to "NaN"), data)["error"])
    }

    @Test
    fun `a payslip comparison says which pay the income is counted from`() {
        val payslip = listOf(mapOf("name" to "Acme", "amount" to 10_000, "date" to "2026-02-10"))
        val gross = data.copy(basis = MaserBasis.Gross)
        assertEquals("gross pay", compare(payslip, "income", gross)["maser_counted_from"])
        assertNull(compare(payslip, "all_donations", gross)["maser_counted_from"])
    }

    @Test
    fun `the name filter ignores which quote marks are used`() {
        val chabad = data.copy(entries = listOf(donation("חב\"ד", 50.0, at(2026, 5, 5))))
        listOf("חב\"ד", "חב״ד", "חבד").forEach { name ->
            val result = ChatTools.run(ChatTools.FIND, args("name" to name), chabad)
            assertEquals(1, result["total_matching"])
        }
    }

    @Test
    fun `find entries returns 50 rows by default and never more than 100`() {
        val many = data.copy(
            entries = (1..120).map { donation("Shul", it.toDouble(), at(2026, 5, 5) + it) }
        )

        fun find(vararg pairs: Pair<String, Any?>) =
            ChatTools.run(ChatTools.FIND, args(*pairs), many)
        assertEquals(50, find().rows("rows").size)
        assertEquals(100, find("limit" to 500).rows("rows").size)
        assertEquals(1, find("limit" to 0).rows("rows").size)
        assertEquals(120, find()["total_matching"])
        val first = listOf("newest", "oldest", "largest", "smallest").map {
            find("sort" to it).rows("rows").first()["amount"]
        }
        assertEquals(listOf(120.0, 1.0, 120.0, 1.0), first)
        assertEquals(10, find("max_amount" to 10)["total_matching"])
    }

    @Test
    fun `find entries tells maser and tax-only donations apart`() {
        val all = data.copy(entries = entries + taxOnly)

        fun names(category: String) =
            ChatTools.run(ChatTools.FIND, args("category" to category, "year" to 2026), all)
                .rows("rows").map { it["name"] }
        assertEquals(listOf("Kupat Ha'ir", "Yad Eliezer"), names("maser"))
        assertEquals(listOf("Shul"), names("tax_only"))
    }

    @Test
    fun `a comparison returns every kind of difference with its count`() {
        fun entry(name: String, amount: Double, day: Int) =
            donation(name, amount, at(2026, 6, day), taxCredit = true)
        val records = listOf(
            entry("Same", 10.0, 1),
            entry("Amount", 20.0, 2),
            entry("Date", 30.0, 3),
            entry("Ezer Mizion", 40.0, 4),
            entry("Unmarked", 50.0, 5).copy(taxCredit = false),
            entry("Record", 60.0, 6)
        )

        fun item(name: String, amount: Number, day: Int) =
            mapOf("name" to name, "amount" to amount, "date" to "2026-06-%02d".format(day))
        val result = compare(
            listOf(
                item("Same", 10, 1),
                item("Amount", 25, 2),
                item("Date", 30, 20),
                item("עזר מציון", 40, 4),
                item("Unmarked", 50, 5),
                item("Document", 70, 28),
                item("Dollars", 80, 28) + ("currency" to "USD")
            ),
            "tax_credit",
            data.copy(entries = records, shekelEntries = records)
        )
        assertEquals(1, result["matched_count"])
        listOf(
            "amount_differs",
            "date_differs",
            "name_differs_same_amount_and_date",
            "in_records_but_not_marked_tax_credit",
            "only_in_document",
            "only_in_records",
            "other_currency_not_compared"
        ).forEach { key ->
            assertEquals(key, 1, result.rows(key).size)
            assertEquals(key, 1, result["${key}_count"])
        }
        assertEquals(50.0, result["in_records_but_not_marked_tax_credit_total"])
        assertEquals(70.0, result["only_in_document_total"])
        assertEquals(60.0, result["only_in_records_total"])
        assertEquals(emptyList<String>(), result["truncated_lists"])
    }

    @Test
    fun `long lists are cut, named as in the result and counted in full`() {
        val items = (1..130).map {
            mapOf("name" to "Org $it", "amount" to it, "date" to "2026-06-01")
        }
        val records = items.map { donation(it["name"].toString(), 1000.0, at(2026, 6, 1)) }
        val result = compare(items, "tax_credit", data.copy(shekelEntries = records))
        val unpaired = result.rows("only_in_document")
        assertEquals(100, unpaired.size)
        assertEquals(130, result["only_in_document_count"])
        val named = records.map { it.copy(amount = it.name.removePrefix("Org ").toDouble()) }
        val unmarked = compare(items, "tax_credit", data.copy(shekelEntries = named))
        assertEquals(
            listOf("in_records_but_not_marked_tax_credit"),
            unmarked["truncated_lists"]
        )
        assertEquals(130, unmarked["in_records_but_not_marked_tax_credit_count"])
    }

    @Test
    fun `unusable items are returned with the reason, the rest are compared`() {
        val result = compare(
            listOf(
                mapOf("name" to "Yad Eliezer", "amount" to 500, "date" to "2026-02-15"),
                mapOf("name" to "Refund", "amount" to -30, "date" to "2026-02-16"),
                mapOf("name" to "Shul", "amount" to 20, "date" to "someday"),
                mapOf("name" to "Gemach", "amount" to "a few"),
                mapOf("amount" to 5)
            ),
            "tax_credit",
            data
        )
        assertEquals(1, result["matched_count"])
        assertEquals(500.0, result["document_total"])
        assertEquals(4, result["items_not_compared_count"])
        assertEquals(
            listOf("Refund" to "-30", "Shul" to "20", "Gemach" to "a few", null to "5"),
            result.rows("items_not_compared").map { it["name"] to it["amount"] }
        )
        result.rows("items_not_compared").forEach { assertNotNull(it["reason"]) }
    }

    @Test
    fun `a paired record the totals leave out is marked`() {
        val march = arrayOf("from" to "2026-03-01", "to" to "2026-03-31")
        val items = listOf("Yad Eliezer" to 500, "Kupat Ha'ir" to 310).map { [name, amount] ->
            mapOf("name" to name, "amount" to amount, "date" to "2026-03-02")
        }
        val result = compare(items, "all_donations", data, *march)
        val key = "record_outside_period_and_records_total"
        assertEquals(listOf(true), result.rows("date_differs").map { it[key] })
        assertEquals(listOf(null), result.rows("amount_differs").map { it[key] })
        assertEquals(300.0, result["records_total"])
    }

    @Test
    fun `without a period a comparison doesn't mention other records`() {
        val receipt =
            listOf(mapOf("name" to "Yad Eliezer", "amount" to 500, "date" to "2026-02-15"))
        val single = compare(receipt, "all_donations", data)
        assertNull(single["only_in_records"])
        assertNotNull(single["note"])
        assertEquals(500.0, single["records_total"])

        val march = arrayOf("from" to "2026-03-01", "to" to "2026-03-31")
        val period = compare(receipt, "all_donations", data, *march)
        assertEquals(listOf("Kupat Ha'ir"), period.rows("only_in_records").map { it["name"] })
        assertEquals(1, period["outside_period_not_compared_count"])
        assertNull(period["note"])
        assertNotNull(compare(receipt, "all_donations", data, march.first())["error"])
        assertNotNull(
            compare(receipt, "all_donations", data, "from" to "2026-04-01", "to" to "2026-03-01")
                ["error"]
        )
    }

    @Test
    fun `a document in another currency is compared in its own`() {
        fun income(amount: Double, currency: String) = History(
            timeStamp = at(2026, 3, 9),
            name = "Acme",
            amount = amount,
            maserPercentage = 10F,
            currency = currency
        )
        val dollars = data.copy(
            entries = listOf(income(2700.0, "USD")),
            currency = "USD",
            inCurrency = {
                if (it == "ILS") {
                    DisplayHistory(listOf(income(10_000.0, "ILS"), income(5.0, "GBP")), 1)
                } else {
                    DisplayHistory(listOf(income(2700.0, "USD")), 1)
                }
            }
        )

        fun payslip(vararg currencies: String?) = compare(
            currencies.map {
                mapOf(
                    "name" to "Acme",
                    "amount" to 10_000,
                    "date" to "2026-03-09",
                    "currency" to it
                )
            },
            "income",
            dollars
        )
        val shekels = payslip("ILS", "ILS", "USD")
        assertEquals("ILS", shekels["currency"])
        assertEquals(1, shekels["matched_count"])
        assertEquals(10_000.0, shekels["records_total"])
        assertEquals(1, shekels["other_currency_not_compared_count"])
        assertEquals(1, shekels["entries_left_out_waiting_for_exchange_rates"])

        assertEquals("USD", payslip(null)["currency"])
        // No rates for euros yet, so the item is reported rather than compared with nothing.
        val euros = payslip("EUR")
        assertEquals("USD", euros["currency"])
        assertEquals(1, euros["other_currency_not_compared_count"])
    }

    @Test
    fun `separate receipts don't bring in other organisations' donations, in follow-ups too`() {
        val records = listOf(
            donation("Yad Eliezer", 500.0, at(2026, 2, 15), taxCredit = true),
            donation("Kupat Ha'ir", 300.0, at(2026, 3, 1), taxCredit = true),
            donation("Shul", 40.0, at(2026, 4, 1), taxCredit = true)
        )
        val all = data.copy(entries = records, shekelEntries = records)
        val items = listOf(
            mapOf("name" to "Yad Eliezer", "amount" to 500, "date" to "2026-02-15"),
            mapOf("name" to "Kupat Ha'ir", "amount" to 300, "date" to "2026-03-01")
        )
        val report = compare(items, "tax_credit", all)
        assertEquals(listOf("Shul"), report.rows("only_in_records").map { it["name"] })

        val call = args(
            "document_name" to "Receipts",
            "document_type" to "receipts",
            "record_set" to "tax_credit",
            "items" to items
        )
        val [receipts, read] = runTool(ChatTools.COMPARE, call, all, emptyMap(), files = 2)
        assertEquals(0, receipts["only_in_records_count"])
        assertNotNull(receipts["note"])
        val later = args("document_name" to "Receipts", "record_set" to "tax_credit")
        val followUp = runTool(ChatTools.COMPARE, later, all, read, files = 2).first
        assertEquals(0, followUp["only_in_records_count"])
        assertEquals(800.0, followUp["records_total"])
    }
}
