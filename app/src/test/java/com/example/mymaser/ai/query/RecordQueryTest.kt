package com.example.mymaser.ai.query

import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RecordQueryTest {

    private val today = LocalDate.of(2026, 11, 12)

    private fun plan(fields: String) = parseQueryPlan("""{"fits":true,$fields}""", today)

    private fun query(fields: String) = plan(fields).query

    @Test
    fun `a filled in form becomes a query`() {
        val plan = plan(
            """"standalone":true,"measure":"total","of":"donations","name":" Yad Eliezer ",
            "period":"specific_year","year":2025,"group_by":"month""""
        )
        assertTrue(plan.standalone)
        assertEquals(
            RecordQuery(
                QueryMeasure.Total,
                QuerySubject.Donations,
                name = "Yad Eliezer",
                period = QueryPeriod.Year(2025),
                groupBy = QueryGrouping.Month
            ),
            plan.query
        )
    }

    @Test
    fun `a form that doesn't fit, or isn't one, has no query`() {
        listOf(
            """{"fits":false,"measure":"total","of":"income"}""",
            """{"measure":"total","of":"income"}""",
            """{"fits":"yes please","measure":"total","of":"income"}""",
            """[{"fits":true}]""",
            "I can't do that",
            "",
            """{"fits":true"""
        ).forEach { assertNull(it, parseQueryPlan(it, today).query) }
    }

    @Test
    fun `anything unknown or impossible doesn't fit`() {
        listOf(
            """"of":"income"""",
            """"measure":"median","of":"income"""",
            """"measure":"total","of":"loans"""",
            """"measure":"total","of":"income","period":"next_year"""",
            """"measure":"total","of":"income","period":"specific_year"""",
            """"measure":"total","of":"income","period":"specific_year","year":26""",
            """"measure":"total","of":"income","period":"specific_year","year":2027""",
            """"measure":"total","of":"income","period":"specific_month","month":13""",
            """"measure":"total","of":"income","period":"specific_month","month":12,"year":2026""",
            """"measure":"total","of":"income","period":"last_months"""",
            """"measure":"total","of":"income","period":"last_months","months":2.5""",
            """"measure":"total","of":"income","period":"between","from":"2026-02-30","to":"2026-03-01"""",
            """"measure":"total","of":"income","period":"between","from":"2026-03-02","to":"2026-03-01"""",
            """"measure":"total","of":"income","min_amount":-5""",
            """"measure":"total","of":"income","min_amount":"NaN"""",
            """"measure":"total","of":"income","min_amount":50,"max_amount":20""",
            """"measure":"list","of":"income","limit":101""",
            """"measure":"list","of":"income","limit":1e12"""
        ).forEach { assertNull(it, query(it)) }
    }

    @Test
    fun `parts that mean nothing for the measure don't fit, rather than being ignored`() {
        listOf(
            """"measure":"total"""",
            """"measure":"average","of":"everything"""",
            """"measure":"maser_left","name":"Acme"""",
            """"measure":"maser_left","period":"last_year"""",
            """"measure":"maser_left","of":"income"""",
            """"measure":"maser_left","of":"tax_only_donations"""",
            """"measure":"tax_credit","period":"last_month"""",
            """"measure":"tax_credit","of":"maser_donations"""",
            """"measure":"tax_credit","name":"Shul"""",
            """"measure":"recurring","of":"donations","min_amount":100""",
            """"measure":"list","of":"donations","group_by":"month"""",
            """"measure":"total","of":"donations","limit":3""",
            """"measure":"total","of":"donations","group_by":"month","limit":3""",
            """"measure":"total","of":"donations","group_by":"name","sort":"newest"""",
            """"measure":"total","of":"donations","compare_with":"previous_period"""",
            """"measure":"total","of":"donations","period":"this_year","group_by":"month",
                "compare_with":"previous_period""""
        ).forEach { assertNull(it, query(it)) }
    }

    @Test
    fun `a question with a field only requests have doesn't fit`() {
        val list = """"measure":"list","of":"donations""""
        listOf(
            """$list,"take_care":"yes"""",
            """$list,"last_answer":true""",
            """$list,"currency":"USD"""",
            """$list,"remind_on":"2026-11-15""""
        ).forEach { assertNull(it, query(it)) }
        val empty = """$list,"take_care":"","last_answer":false,"currency":null,"set_amount":0"""
        assertEquals(RecordQuery(QueryMeasure.Entries, QuerySubject.Donations), query(empty))
    }

    @Test
    fun `empty fields count as left out, and extra ones have to agree`() {
        val thisYear = RecordQuery(
            QueryMeasure.Total,
            QuerySubject.Income,
            period = QueryPeriod.ThisYear
        )
        val base = """"measure":"total","of":"income","period":"this_year""""
        assertEquals(thisYear, query("""$base,"name":"","limit":0,"min_amount":0,"sort":null"""))
        assertEquals(thisYear, query("""$base,"year":2026,"from":"2026-01-01","to":"2026-11-12""""))
        assertNull(query("""$base,"year":2025"""))
        assertNull(query("""$base,"from":"2026-02-01""""))
        assertNull(query("""$base,"month":3"""))
        assertEquals(thisYear, query("""$base,"months":12"""))
        assertNull(query("""$base,"months":3"""))
        assertNull(query(""""measure":"total","of":"income","months":3"""))
    }

    @Test
    fun `periods follow the day they're asked on`() {
        fun range(period: QueryPeriod) = period.range(today)

        fun days(from: String, to: String) = DayRange(LocalDate.parse(from), LocalDate.parse(to))

        assertEquals(DayRange.ALL, range(QueryPeriod.AllTime))
        assertEquals(days("2026-10-01", "2026-10-31"), range(QueryPeriod.LastMonth))
        assertEquals(days("2025-01-01", "2025-12-31"), range(QueryPeriod.LastYear))
        assertEquals(days("2026-09-01", "2026-11-30"), range(QueryPeriod.LastMonths(3)))
        assertEquals(days("2026-11-01", "2026-11-30"), range(QueryPeriod.Month(11, null)))
        assertEquals(days("2025-12-01", "2025-12-31"), range(QueryPeriod.Month(12, null)))
        assertEquals(days("2024-02-01", "2024-02-29"), range(QueryPeriod.Month(2, 2024)))
        assertEquals(
            days("2027-01-01", "2027-12-31"),
            QueryPeriod.ThisYear.range(LocalDate.of(2027, 1, 1))
        )
    }

    @Test
    fun `a query written as a form reads back the same`() {
        val donations = RecordQuery(QueryMeasure.Total, QuerySubject.Donations)
        val queries = listOf(
            RecordQuery(QueryMeasure.MaserLeft),
            RecordQuery(QueryMeasure.TaxCredit, period = QueryPeriod.LastYear),
            RecordQuery(QueryMeasure.Recurring, QuerySubject.Income, name = "Acme"),
            RecordQuery(
                QueryMeasure.Entries,
                sort = QuerySort.Largest,
                limit = 5,
                min = 10.5,
                max = 900.0
            ),
            donations.copy(name = "יד \"אליעזר\"", groupBy = QueryGrouping.Name),
            donations.copy(
                period = QueryPeriod.ThisYear,
                compareWith = QueryComparison.PreviousPeriod
            )
        ) + listOf(
            QueryPeriod.Today,
            QueryPeriod.ThisMonth,
            QueryPeriod.LastMonth,
            QueryPeriod.LastMonths(6),
            QueryPeriod.Year(2024),
            QueryPeriod.Month(3, null),
            QueryPeriod.Month(3, 2025),
            QueryPeriod.Between(LocalDate.of(2025, 9, 1), LocalDate.of(2026, 8, 31))
        ).map { donations.copy(period = it) }
        queries.forEach { assertEquals(it, parseQuery(it.toJson(), today)) }
    }

    @Test
    fun `only the last questions are sent with a new one, and never an answer`() {
        val asked = (1..7).map {
            AskedQuestion(
                "question\n$it",
                RecordQuery(QueryMeasure.MaserLeft).takeIf { _ -> it > 6 }
            )
        }
        val framed = framedPlan("and last year?", asked, today)
        assertFalse("question 2" in framed)
        assertTrue("- question 3\n  no form" in framed)
        assertTrue(
            """- question 7
  {"measure":"maser_left"""" in framed
        )
        assertTrue(framed.startsWith("Today is Thursday, 2026-11-12."))
        assertTrue(framed.endsWith("and last year?"))
    }

    @Test
    fun `the prompt names every value of the form`() {
        val values = QueryMeasure.entries.map { it.key } + QuerySubject.entries.map { it.key } +
            QueryComparison.entries.filter { it == QueryComparison.PreviousPeriod }.map {
                "compare_with"
            }
        val actions = ActionKind.entries.map { it.key } + with(ActionFields) {
            listOf(
                LAST_ANSWER, EVERY, CURRENCY, SET_NAME, SET_AMOUNT, SET_DATE, SET_TYPE,
                SET_TAX_CREDIT, SET_RECEIPT, SET_NOTE, TAKE_CARE, REMIND_ON
            )
        }
        (values + actions).forEach {
            assertTrue(it, Regex("\\b$it\\b").containsMatchIn(QUERY_PROMPT))
        }
    }
}
