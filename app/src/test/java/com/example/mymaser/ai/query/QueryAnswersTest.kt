package com.example.mymaser.ai.query

import com.example.mymaser.ai.chat.ChatTools
import com.example.mymaser.ai.review.aliasKey
import com.example.mymaser.ai.review.alikeNames
import com.example.mymaser.history.History
import com.example.mymaser.history.HistoryQuery
import com.example.mymaser.history.TimeFilter
import com.example.mymaser.history.TypeFilter
import com.example.mymaser.history.filterHistory
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class QueryAnswersTest {

    private val zone = ZoneId.of("Asia/Jerusalem")
    private val now = ZonedDateTime.of(2026, 11, 12, 10, 0, 0, 0, zone)
    private val today = now.toLocalDate()
    private var nextId = 1

    private fun entry(day: String, name: String, amount: Int, donation: Boolean = true) = History(
        id = nextId++,
        timeStamp = LocalDate.parse(day).atTime(12, 0).atZone(zone).toInstant().toEpochMilli(),
        name = name,
        amount = amount.toDouble(),
        isDonation = donation,
        maserPercentage = 10F
    )

    private val entries = listOf(
        entry("2024-05-03", "Yad Eliezer", 70),
        entry("2025-03-03", "Yad Eliezer", 100),
        entry("2025-12-20", "Yad Eliezer", 999),
        entry("2026-01-05", "Yad Eliezer", 100),
        entry("2026-02-05", "Shul", 40),
        entry("2026-04-05", "yad  eliezer", 300),
        entry("2026-04-09", "עזר מציון", 60).copy(isTaxOnly = true),
        entry("2026-04-10", "Acme", 10_000, donation = false),
        entry("2026-11-10", "Acme", 12_000, donation = false)
    )

    private val data = ChatData(
        entries,
        "ILS",
        balance = 1200.0,
        forecast = null,
        now = now,
        shekelEntries = entries,
        waitingForRates = 1
    )

    private val donations = RecordQuery(QueryMeasure.Total, QuerySubject.Donations)

    private fun records(query: RecordQuery, data: ChatData = this.data): QueryAnswer.Records {
        assertTrue("$query", query.makesSense(today))
        return runQuery(query, data) as QueryAnswer.Records
    }

    private fun QueryAnswer.Records.table() = rows.map { it.label to it.total }

    @Test
    fun `months come newest or oldest first, whatever order the entries are in`() {
        val stored = data.copy(entries = entries.sortedByDescending { it.timeStamp })
        val byMonth =
            donations.copy(period = QueryPeriod.ThisYear, groupBy = QueryGrouping.Month)

        fun months(sort: QuerySort, limit: Int) = listOf(data, stored).map { data ->
            records(byMonth.copy(sort = sort, limit = limit), data).rows
                .map { (it.label as RowLabel.Month).month.monthValue }
        }.distinct().single()
        assertEquals(listOf(4, 2, 1), months(QuerySort.Newest, limit = 3))
        assertEquals(listOf(4), months(QuerySort.Newest, limit = 1))
        assertEquals(listOf(1, 2, 4), months(QuerySort.Oldest, limit = 3))
        assertEquals(listOf(1), months(QuerySort.Oldest, limit = 1))
        // Nothing was given in March, which is the least there can be.
        assertEquals(listOf(3), months(QuerySort.Smallest, limit = 1))
        val average = byMonth.copy(QueryMeasure.Average, sort = QuerySort.Smallest, limit = 5)
        assertEquals(3, records(average).rows.size)
    }

    @Test
    fun `a total comes with the months it's made of, gaps included`() {
        val answer = records(donations.copy(name = "yad eliezer", period = QueryPeriod.ThisYear))
        assertEquals(400.0, answer.total, 0.001)
        assertEquals(2, answer.count)
        assertEquals(1, answer.waitingForRates)
        assertEquals(
            listOf(1 to 100.0, 2 to 0.0, 3 to 0.0, 4 to 300.0).map { [month, total] ->
                RowLabel.Month(YearMonth.of(2026, month)) to total
            },
            answer.table()
        )
    }

    @Test
    fun `a total over years shows the years, and one of a single month its entries`() {
        val years = records(donations).table()
        assertEquals(
            listOf(2024 to 70.0, 2025 to 1099.0, 2026 to 500.0)
                .map { [year, total] -> RowLabel.Year(year) to total },
            years
        )
        val april = records(donations.copy(period = QueryPeriod.Month(4, 2026)))
        assertEquals(
            listOf("עזר מציון", "yad  eliezer"),
            april.rows.map {
                (it.label as RowLabel.Entry).name
            }
        )
    }

    @Test
    fun `the same filters give the figures the chat's tools give`() {
        val subjects = mapOf(
            QuerySubject.Donations to "all_donations_total_including_tax_only",
            QuerySubject.MaserDonations to "maser_donations_total",
            QuerySubject.TaxOnlyDonations to "tax_only_donations_total",
            QuerySubject.Income to "income_total",
            QuerySubject.MaserFromIncome to "maser_from_income"
        )
        for ([subject, field] in subjects) {
            for (year in 2024..2026) {
                val tool = ChatTools.run(
                    ChatTools.TOTALS,
                    mapOf("year" to JsonPrimitive(year), "min_amount" to JsonPrimitive(60)),
                    data
                )
                val answer = records(
                    donations.copy(of = subject, period = QueryPeriod.Year(year), min = 60.0)
                )
                assertEquals("$subject $year", tool[field] as Double, answer.total, 0.001)
            }
        }
    }

    @Test
    fun `the month given the most is one row, sorted by what's measured`() {
        val most = records(
            donations.copy(groupBy = QueryGrouping.Month, sort = QuerySort.Largest, limit = 1)
        )
        assertEquals(listOf(RowLabel.Month(YearMonth.of(2025, 12)) to 999.0), most.table())
        val often = records(
            donations.copy(
                measure = QueryMeasure.Count,
                groupBy = QueryGrouping.Name
            )
        )
        assertEquals(listOf(5, 1, 1), often.rows.map { it.count })
        assertEquals(RowLabel.Name("yad  eliezer"), often.rows.first().label)
    }

    @Test
    fun `a year still running is compared with the same part of the last one`() {
        val answer = records(
            donations.copy(
                period = QueryPeriod.ThisYear,
                compareWith = QueryComparison.PreviousPeriod
            )
        )
        val before = DayRange(LocalDate.of(2025, 1, 1), LocalDate.of(2025, 11, 12))
        assertEquals(PeriodTotal(before, 100.0, 1), answer.before)
        assertEquals(500.0, answer.total, 0.001)
        assertEquals(2, answer.rows.size)
    }

    @Test
    fun `other periods are compared with whole ones just before or a year before`() {
        fun before(period: QueryPeriod, comparison: QueryComparison) =
            period.range(today).before(comparison, today)

        fun months(from: YearMonth, to: YearMonth) = DayRange(from.atDay(1), to.atEndOfMonth())
        val previous = QueryComparison.PreviousPeriod
        val lastYear = QueryComparison.LastYear
        assertEquals(
            DayRange.of(YearMonth.of(2026, 10)),
            before(QueryPeriod.ThisMonth, previous)
        )
        assertEquals(DayRange.of(YearMonth.of(2025, 11)), before(QueryPeriod.ThisMonth, lastYear))
        assertEquals(DayRange.ofYear(2024), before(QueryPeriod.LastYear, previous))
        assertEquals(
            months(YearMonth.of(2026, 6), YearMonth.of(2026, 8)),
            before(QueryPeriod.LastMonths(3), previous)
        )
        assertEquals(
            DayRange(LocalDate.of(2026, 3, 1), LocalDate.of(2026, 3, 10)),
            before(
                QueryPeriod.Between(LocalDate.of(2026, 3, 11), LocalDate.of(2026, 3, 20)),
                previous
            )
        )
    }

    @Test
    fun `a monthly average is over the months that have begun since the first entry`() {
        val average = donations.copy(measure = QueryMeasure.MonthlyAverage)
        assertEquals(11, records(average.copy(period = QueryPeriod.ThisYear)).months)
        assertEquals(8, records(average.copy(period = QueryPeriod.Year(2024))).months)
        assertEquals(31, records(average).months)
        assertEquals(
            500.0 / 11,
            records(average.copy(period = QueryPeriod.ThisYear)).monthlyAverage,
            0.001
        )
    }

    @Test
    fun `lists are sorted and cut, and say how many there are`() {
        val list = donations.copy(measure = QueryMeasure.Entries)
        val biggest = records(list.copy(sort = QuerySort.Largest, limit = 2))
        assertEquals(listOf(999.0, 300.0), biggest.rows.map { it.total })
        assertEquals(7, biggest.count)
        assertEquals(2, biggest.rowCount)
        assertFalse(biggest.isCut)
        val many = data.copy(entries = List(150) { entry("2026-05-05", "Shul", 1) })
        assertEquals(MAX_QUERY_ROWS, records(list, many).rows.size)
        assertEquals(150, records(list, many).rowCount)
        assertTrue(records(list, many).isCut)
        assertFalse(records(list).isCut)
    }

    @Test
    fun `a name matches where a word starts, and else anywhere`() {
        val named = data.copy(
            entries = listOf(entry("2026-05-05", "Ari", 5), entry("2026-05-05", "Charity Fund", 7))
        )
        assertEquals(listOf("Ari"), records(donations.copy(name = "ari"), named).names)
        assertEquals(
            listOf("Charity Fund"),
            records(donations.copy(name = "harity"), named).names
        )
    }

    @Test
    fun `a name spelled in the other alphabet is asked about, not assumed`() {
        val answer = runQuery(donations.copy(name = "Ezer Mizion"), data)
        assertEquals(
            listOf("עזר מציון"),
            (answer as QueryAnswer.UnknownName).suggestions
        )
        val renamed = data.copy(aliases = mapOf(aliasKey(true, "Ezer Mizion") to "עזר מציון"))
        assertEquals(60.0, records(donations.copy(name = "Ezer Mizion"), renamed).total, 0.001)
        assertNull(runQuery(donations.copy(name = "Nobody Known"), data))
        // A payer isn't someone the user gave to.
        assertNull(runQuery(donations.copy(name = "Acme"), data))
    }

    @Test
    fun `names sound alike across alphabets and small spelling differences`() {
        fun alike(name: String, vararg names: String) = alikeNames(name, names.toList())
        assertEquals(listOf("Yad Eliezer"), alike("יד אליעזר", "Shul", "Yad Eliezer"))
        assertEquals(listOf("Yad Eliezer"), alike("Yad Eleizer", "Yad Eliezer", "Chabad"))
        assertEquals(listOf("ישיבת מיר"), alike("Yeshivas Mir", "ישיבת מיר", "עזר מציון"))
        assertEquals(emptyList<String>(), alike("Mir", "Meir Panim"))
        assertEquals(emptyList<String>(), alike("", ""))
    }

    @Test
    fun `opening a row shows in History exactly what it counts`() {
        val queries = listOf(
            donations,
            donations.copy(period = QueryPeriod.ThisYear),
            donations.copy(name = "Yad", period = QueryPeriod.ThisYear),
            donations.copy(of = QuerySubject.MaserDonations),
            donations.copy(min = 100.0),
            donations.copy(groupBy = QueryGrouping.Name, period = QueryPeriod.LastYear),
            donations.copy(groupBy = QueryGrouping.Name, of = QuerySubject.Income),
            donations.copy(
                period = QueryPeriod.Between(LocalDate.of(2026, 1, 6), LocalDate.of(2026, 4, 30))
            ),
            donations.copy(
                period = QueryPeriod.ThisYear,
                compareWith = QueryComparison.PreviousPeriod
            )
        )
        var opened = 0
        queries.flatMap { records(it).rows }.forEach { row ->
            val open = row.open ?: return@forEach
            opened++
            val shown = filterHistory(entries, open, now, DayOfWeek.SUNDAY)
            assertEquals("$row", row.count, shown.size)
            assertEquals("$row", row.total, shown.sumOf { it.amount }, 0.001)
        }
        assertEquals(12, opened)
        assertTrue(records(donations.copy(min = 100.0)).rows.all { it.open == null })
        assertEquals(
            HistoryQuery(type = TypeFilter.Donations, time = TimeFilter.SpecificYear, year = 2024),
            records(donations).rows.first().open
        )
    }

    @Test
    fun `the balance, the tax credit and what recurs come from where the app shows them`() {
        assertEquals(
            QueryAnswer.Known(answerLocally(SuggestedQuestion.MaserLeft, data)),
            runQuery(RecordQuery(QueryMeasure.MaserLeft), data)
        )
        val credit = runQuery(
            RecordQuery(QueryMeasure.TaxCredit, period = QueryPeriod.LastYear),
            data
        ) as QueryAnswer.Known
        assertEquals(2025, (credit.answer as LocalAnswer.TaxCredit).current.year)
        assertTrue(credit.answer.isOver)

        val monthly = data.copy(
            entries = (6..11).flatMap {
                val month = it.toString().padStart(2, '0')
                listOf(
                    entry("2026-$month-01", "Shul", 40),
                    entry("2026-$month-10", "Acme", 9000, donation = false)
                )
            }
        )
        val recurring = runQuery(
            RecordQuery(QueryMeasure.Recurring, QuerySubject.Donations),
            monthly
        ) as QueryAnswer.Recurring
        assertEquals(listOf("Shul" to 1), recurring.sources.map { it.name to it.typicalDay })
        assertNotNull(recurring.sources.single().nextExpected)
    }
}
