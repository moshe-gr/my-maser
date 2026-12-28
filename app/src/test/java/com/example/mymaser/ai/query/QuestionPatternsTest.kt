package com.example.mymaser.ai.query

import com.example.mymaser.history.History
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class QuestionPatternsTest {

    private val now = ZonedDateTime.of(2026, 11, 12, 10, 0, 0, 0, ZoneId.of("Asia/Jerusalem"))
    private val today = now.toLocalDate()

    private val names = listOf("Yad Eliezer Fund", "Shul", "יד אליעזר", "מאיר פנים", "O'Neil & Co.")

    private fun dataWith(names: List<String>) =
        names.map { History(name = it, amount = 1.0, isDonation = true) }.let {
            ChatData(it, "ILS", balance = 0.0, forecast = null, now = now, shekelEntries = it)
        }

    private val data = dataWith(names)
    private val total = RecordQuery(QueryMeasure.Total, QuerySubject.Donations)

    private fun pattern(question: String, query: RecordQuery) = patternOf(question, query, names)

    /** What [asked] is taken for after [question] was answered with [query]. */
    private fun afterwards(question: String, query: RecordQuery, asked: String): RecordQuery? {
        val learned = checkNotNull(pattern(question, query)) { question }
        val stored = patternsFromJson(patternsToJson(listOf(learned)), today)
        assertEquals(listOf(learned), stored)
        return queryFor(asked, stored, data)
    }

    @Test
    fun `the same question about another name and year is answered`() {
        val query = total.copy(name = "Shul", period = QueryPeriod.Year(2025))
        assertEquals(
            total.copy(name = "yad eliezer", period = QueryPeriod.Year(2024)),
            afterwards(
                "How much did I give to Shul in 2025?",
                query,
                "how much did i give to  Yad Eliezer in 2024"
            )
        )
        assertEquals(
            total.copy(name = "O'Neil & Co.", period = QueryPeriod.Year(2026)),
            afterwards("Gave Shul in 2025?", query, "gave O'Neil & Co. in 2026")
        )
    }

    @Test
    fun `Hebrew words joined to a name, month or year are kept apart from it`() {
        val question = "כמה תרמתי ליד אליעזר בנובמבר 2025?"
        val query = total.copy(name = "יד אליעזר", period = QueryPeriod.Month(11, 2025))
        assertEquals("כמה תרמתי ל{name} ב{month} {year}", pattern(question, query)?.template)
        assertEquals(
            total.copy(name = "מאיר פנים", period = QueryPeriod.Month(3, 2026)),
            afterwards(question, query, "כמה תרמתי למאיר פנים במרץ 2026")
        )
        assertEquals(
            total.copy(period = QueryPeriod.Year(2024)),
            afterwards(
                "כמה תרמתי ב-2025",
                total.copy(period = QueryPeriod.Year(2025)),
                "כמה תרמתי ב2024?"
            )
        )
    }

    @Test
    fun `digits of another alphabet are the same as plain ones`() {
        assertEquals("last 5 donations", normalizedQuestion("last ٥ donations"))
        assertNull(pattern("last ٥ donations", total))
        val query = total.copy(period = QueryPeriod.Year(2025))
        assertEquals(query, afterwards("given in 2025", query, "given in ٢٠٢٥"))
    }

    @Test
    fun `a balance question with this year in it is remembered`() {
        val query = RecordQuery(QueryMeasure.MaserLeft, period = QueryPeriod.Year(2026))
        val question = "how much maser do I have left for 2026?"
        assertEquals(query, afterwards(question, query, question))
        // The balance of another year isn't known.
        assertNull(afterwards(question, query, question.replace("2026", "2025")))
    }

    @Test
    fun `limits and counts are told apart`() {
        val question = "donations over 1,000 and under 5000 shekels"
        val query = total.copy(min = 1000.0, max = 5000.0)
        assertEquals(
            total.copy(min = 20.5, max = 300.0),
            afterwards(question, query, "Donations over 20.5 and under 300 shekels")
        )
        val over = total.copy(min = 500.0)
        assertEquals(over, afterwards("donations > 500", over, "donations >500"))
        assertNull(afterwards("donations > 500", over, "donations < 500"))
        assertNull(afterwards("donations > 500", over, "donations 500"))
        val last = total.copy(
            measure = QueryMeasure.Entries,
            sort = QuerySort.Newest,
            limit = 5
        )
        assertEquals(last, afterwards("my last 5 donations", last, "My last 5 donations?"))
        assertNull(afterwards("my last 5 donations", last, "my last 7 donations"))
    }

    @Test
    fun `a relative time stays relative`() {
        val query = total.copy(period = QueryPeriod.LastYear)
        assertEquals(query, afterwards("how much last year", query, "How much last year?"))
        // Read as a fixed year, it would be wrong from January on.
        assertNull(pattern("how much last year", total.copy(period = QueryPeriod.Year(2025))))
        assertNull(pattern("this month?", total.copy(period = QueryPeriod.Month(11, null))))
        val days = QueryPeriod.Between(LocalDate.of(2026, 1, 1), LocalDate.of(2026, 1, 9))
        assertNull(pattern("between 2026-01-01 and 2026-01-09", total.copy(period = days)))
    }

    @Test
    fun `nothing is learned when part of the question isn't in the query`() {
        assertNull(pattern("given to Shul in 2025", total.copy(name = "Shul")))
        assertNull(pattern("given to Shul", total))
        assertNull(pattern("given in March", total))
        assertNull(pattern("given 2025 or 2025", total.copy(period = QueryPeriod.Year(2025))))
        assertNull(pattern("given to the synagogue", total.copy(name = "Shul")))
        assertNull(pattern("over 50", total))
        assertNull(pattern("shul and shul", total.copy(name = "Shul")))
    }

    @Test
    fun `a near miss or an unknown name isn't answered from memory`() {
        val query = total.copy(name = "Shul")
        val question = "How much did I give to Shul?"
        listOf(
            "how much did I give to Shul last year?",
            "how much did I give to someone?",
            "how much did I give to Yad?",
            "how much did I not give to Shul?",
            "why did I give to Shul?"
        ).forEach { assertNull(it, afterwards(question, query, it)) }
        val general = pattern("how much did I give to charity", total)!!
        assertEquals(total, queryFor("how much did I give to charity", listOf(general), data))
        assertNull(
            queryFor("how much did I give to charity", listOf(general), dataWith(listOf("Charity")))
        )
    }

    @Test
    fun `patterns that disagree answer nothing`() {
        val patterns = listOf(
            QuestionPattern("given in {year}", total.copy(period = QueryPeriod.Year(2000))),
            QuestionPattern("given in 2025", total)
        )
        assertNull(queryFor("given in 2025", patterns, data))
        assertEquals(
            total.copy(period = QueryPeriod.Year(2024)),
            queryFor("given in 2024", patterns, data)
        )
    }

    @Test
    fun `a rejected question isn't learned again, and the oldest make room`() {
        val learned = pattern("how much", total)!!
        val rejected = listOf(learned).rejecting(learned)
        assertEquals(rejected, rejected.learning(learned))
        assertNull(queryFor("how much", rejected, data))
        assertEquals(rejected, patternsFromJson(patternsToJson(rejected), today))
        val many = (0..MAX_PATTERNS).fold(emptyList<QuestionPattern>()) { all, number ->
            all.learning(QuestionPattern("question $number", total))
        }
        assertEquals(MAX_PATTERNS, many.size)
        assertEquals("question 1", many.first().template)
        assertEquals(MAX_PATTERNS, many.learning(many.first()).size)
        // The one still asked stays, however long ago it was learned.
        val used = many.asking("question 1", data).learning(QuestionPattern("new", total))
        assertEquals(listOf("question 1", "new"), used.takeLast(2).map { it.template })
        assertEquals("question 3", used.first().template)
    }

    @Test
    fun `damaged or newer storage is ignored`() {
        val stored = patternsToJson(listOf(pattern("how much", total)!!))
        listOf(null, "", "{", "[]", stored.replace("\"version\":1", "\"version\":2")).forEach {
            assertEquals(emptyList<QuestionPattern>(), patternsFromJson(it, today))
        }
        assertEquals(
            emptyList<QuestionPattern>(),
            patternsFromJson(stored.replace("\"total\"", "\"sum\""), today)
        )
    }

    @Test
    fun `how often each was asked is kept, and patterns from before it was counted still work`() {
        val query = RecordQuery(QueryMeasure.Total, QuerySubject.Donations)
        val today = LocalDate.of(2026, 11, 12)
        val asked = QuestionPattern("how much", query).asked(" How much? ", today)
        assertEquals(QuestionPattern("how much", query, 1, today, "How much?"), asked)
        val twice = listOf(asked).learning(QuestionPattern("how much", query).asked("how", today))
        assertEquals(2, twice.single().timesAsked)
        assertEquals("how", twice.single().wording)
        assertEquals(twice, patternsFromJson(patternsToJson(twice), today))
        val before = """{"version":1,"patterns":[{"question":"how much","query":""" +
            """{"measure":"total","of":"donations"}}]}"""
        assertEquals(
            listOf(QuestionPattern("how much", query)),
            patternsFromJson(before, today)
        )
    }
}
