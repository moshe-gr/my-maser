package com.example.mymaser.ai

import com.example.mymaser.history.History
import com.example.mymaser.settings.MaserBasis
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
            amount = 10_000F,
            maserPercentage = 10F
        ),
        History(
            id = 2,
            timeStamp = at(2026, 2, 10),
            name = "Acme",
            amount = 10_000F,
            maserPercentage = 10F
        ),
        History(
            id = 3,
            timeStamp = at(2026, 2, 15),
            name = "Yad Eliezer",
            amount = 500F,
            isDonation = true,
            maserPercentage = 10F,
            taxCredit = true
        ),
        History(
            id = 4,
            timeStamp = at(2026, 3, 1),
            name = "Kupat Ha'ir",
            amount = 300F,
            isDonation = true,
            maserPercentage = 10F
        ),
        History(
            id = 5,
            timeStamp = at(2025, 12, 31),
            name = "Yad Eliezer",
            amount = 999F,
            isDonation = true,
            maserPercentage = 10F
        )
    )
    private val taxOnly = History(
        id = 6,
        timeStamp = at(2026, 2, 20),
        name = "Shul",
        amount = 200F,
        isDonation = true,
        isTaxOnly = true,
        taxCredit = true
    )
    private val data = ChatData(entries, "ILS", balance = 1200.0, forecast = null, now = now)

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
            "• ⁨2026-12-21⁩ · ⁨יוצאי חברון⁩ · ⁨₪500⁩\nTotal ₪500",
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
}
