package com.example.mymaser.ai.chat

import com.example.mymaser.ai.gemini.AiError
import com.example.mymaser.ai.gemini.AiResult
import com.example.mymaser.ai.query.ActionTarget
import com.example.mymaser.ai.query.AskedQuestion
import com.example.mymaser.ai.query.ChatData
import com.example.mymaser.ai.query.PatternStore
import com.example.mymaser.ai.query.QueryAnswer
import com.example.mymaser.ai.query.QueryMeasure
import com.example.mymaser.ai.query.QueryPeriod
import com.example.mymaser.ai.query.QueryPlan
import com.example.mymaser.ai.query.QueryPlanner
import com.example.mymaser.ai.query.QuerySubject
import com.example.mymaser.ai.query.QuestionPattern
import com.example.mymaser.ai.query.RecordAction
import com.example.mymaser.ai.query.RecordQuery
import com.example.mymaser.ai.query.mostAsked
import com.example.mymaser.ai.review.EntryPatch
import com.example.mymaser.ai.review.aliasKey
import com.example.mymaser.history.History
import java.io.IOException
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RecordQuestionsTest {

    private val now = ZonedDateTime.of(2026, 11, 12, 10, 0, 0, 0, ZoneId.of("Asia/Jerusalem"))

    private val entries = listOf(
        History(
            id = 1,
            timeStamp = now.minusMonths(1).toInstant().toEpochMilli(),
            name = "יד אליעזר",
            amount = 180.0,
            isDonation = true
        )
    )

    private val data = ChatData(
        entries,
        "ILS",
        balance = 0.0,
        forecast = null,
        now = now,
        shekelEntries = entries
    )

    private val total = RecordQuery(QueryMeasure.Total, QuerySubject.Donations)

    private class FakePlanner(var result: AiResult<QueryPlan>) : QueryPlanner {
        val asked = mutableListOf<Pair<String, List<AskedQuestion>>>()

        override suspend fun plan(
            question: String,
            earlier: List<AskedQuestion>,
            today: LocalDate
        ): AiResult<QueryPlan> {
            asked += question to earlier
            return result
        }
    }

    private class MemoryPatterns : PatternStore {
        var patterns = emptyList<QuestionPattern>()

        override suspend fun load() = patterns

        override suspend fun update(change: (List<QuestionPattern>) -> List<QuestionPattern>) {
            patterns = change(patterns)
        }
    }

    private val memory = MemoryPatterns()

    private fun plan(query: RecordQuery?) = AiResult.Success(QueryPlan(query, true))

    @Test
    fun `a question that fits is answered, and the next one is told of its form`() = runBlocking {
        val planner = FakePlanner(plan(total))
        val questions = RecordQuestions(planner, memory)
        val outcome = questions.answer("how much did I give", data) as QuestionOutcome.Answered
        assertEquals(180.0, (outcome.answer as QueryAnswer.Records).total, 0.001)
        questions.answer("and last year?", data)
        assertEquals(
            "and last year?" to listOf(AskedQuestion("how much did I give", total)),
            planner.asked.last()
        )
    }

    @Test
    fun `a question that doesn't fit goes to the chat, and so does an unreadable reply`() =
        runBlocking {
            val planner = FakePlanner(plan(null))
            val questions = RecordQuestions(planner, memory)
            assertEquals(QuestionOutcome.NotForTheForm, questions.answer("why?", data))
            planner.result = AiResult.Error(AiError.Failed)
            assertEquals(QuestionOutcome.NotForTheForm, questions.answer("why not?", data))
            planner.result = plan(total.copy(name = "Nobody Known"))
            assertEquals(QuestionOutcome.NotForTheForm, questions.answer("to nobody?", data))
            questions.answer("next", data)
            assertTrue(planner.asked.last().second.all { it.query == null })
        }

    @Test
    fun `a failure the chat would have too is reported at once`() = runBlocking {
        val questions = RecordQuestions(
            FakePlanner(AiResult.Error(AiError.QuotaExceeded)),
            memory
        )
        assertEquals(
            QuestionOutcome.Failed(AiError.QuotaExceeded),
            questions.answer("how much", data)
        )
    }

    @Test
    fun `picking a suggested name answers with it and follow-ups build on it`() = runBlocking {
        val planner = FakePlanner(plan(total.copy(name = "Yad Eliezer")))
        val questions = RecordQuestions(planner, memory)
        val outcome = questions.answer("to Yad Eliezer?", data) as QuestionOutcome.Answered
        val unknown = outcome.answer as QueryAnswer.UnknownName
        val answer = questions.answerAbout(unknown, unknown.suggestions.single(), data)
        assertEquals(180.0, (answer as QueryAnswer.Records).total, 0.001)
        questions.answer("and before?", data)
        // The name picked is one of the user's own, so it's sent as a code.
        assertEquals("N1", planner.asked.last().second.single().query?.name)
    }

    @Test
    fun `a suggested name the phone can't answer about goes on to Gemini in the question`() =
        runBlocking {
            val inEuros = RecordAction.Change(
                ActionTarget.Matching(RecordQuery(QueryMeasure.Entries, name = "Yad Eliezer")),
                EntryPatch(amount = 50.0),
                currency = "EUR"
            )
            val questions = RecordQuestions(FakePlanner(action(inEuros)), memory)
            val question = "change yad eliezer to 50 euros"
            val outcome = questions.answer(question, data) as QuestionOutcome.Answered
            val unknown = outcome.answer as QueryAnswer.UnknownName
            assertEquals(null, questions.answerAbout(unknown, "יד אליעזר", data))
            assertEquals("change יד אליעזר to 50 euros", unknown.askedAbout(question, "יד אליעזר"))
            assertEquals("change it (יד אליעזר)", unknown.askedAbout("change it", "יד אליעזר"))
        }

    @Test
    fun `a misunderstood question leaves no form, and asking again isn't a follow-up to itself`() =
        runBlocking {
            // Not remembered, so each time is sent.
            val planner = FakePlanner(AiResult.Success(QueryPlan(total, standalone = false)))
            val questions = RecordQuestions(planner, memory)
            questions.answer("how much", data)
            questions.misunderstood(data)
            questions.answer("next", data)
            assertEquals(listOf(AskedQuestion("how much", null)), planner.asked.last().second)
            questions.answer("next", data)
            assertEquals(3, planner.asked.size)
            assertEquals(listOf(AskedQuestion("how much", null)), planner.asked.last().second)
        }

    @Test
    fun `a question like one answered before isn't sent, until it was misunderstood`() =
        runBlocking {
            val planner = FakePlanner(plan(total.copy(period = QueryPeriod.Year(2025))))
            RecordQuestions(planner, memory).answer("given in 2025?", data)
            val questions = RecordQuestions(planner, memory)
            val outcome = questions.answer("Given in 2026", data) as QuestionOutcome.Answered
            assertTrue(outcome.fromMemory)
            assertEquals(180.0, (outcome.answer as QueryAnswer.Records).total, 0.001)
            assertEquals(1, planner.asked.size)

            questions.misunderstood(data)
            planner.result = plan(total.copy(period = QueryPeriod.Year(2024)))
            val again = questions.answer("given in 2024", data) as QuestionOutcome.Answered
            assertFalse(again.fromMemory)
            assertEquals(2, planner.asked.size)
            assertTrue(memory.patterns.all { it.query == null })
        }

    @Test
    fun `a question is answered though it can't be remembered`() = runBlocking {
        val full = object : PatternStore {
            override suspend fun load(): List<QuestionPattern> = throw IOException("disk full")

            override suspend fun update(change: (List<QuestionPattern>) -> List<QuestionPattern>) =
                throw IOException("disk full")
        }
        var failures = 0
        val questions = RecordQuestions(FakePlanner(plan(total)), full) { failures++ }
        assertTrue(questions.answer("how much did I give", data) is QuestionOutcome.Answered)
        assertEquals(2, failures)
        questions.misunderstood(data)
        assertEquals(3, failures)
    }

    @Test
    fun `a name deleted since is hidden in questions that were answered without sending them`() =
        runBlocking {
            val asked = "כמה נתתי ליד אליעזר?"
            val planner = FakePlanner(plan(total.copy(name = "N1")))
            RecordQuestions(planner, memory).answer(asked, data)
            // Not remembered, so each one below is sent.
            planner.result = AiResult.Success(QueryPlan(total, standalone = false))
            val deleted = data.copy(
                entries = emptyList(),
                shekelEntries = emptyList(),
                stored = emptyList()
            )
            val fromMemory = RecordQuestions(planner, memory)
            assertTrue((fromMemory.answer(asked, data) as QuestionOutcome.Answered).fromMemory)
            fromMemory.answer("why?", deleted)
            assertEquals("כמה נתתי ל-N1?", planner.asked.last().second.single().question)
            val noted = RecordQuestions(planner, memory)
            noted.note(asked, data)
            noted.answer("why?", deleted)
            assertEquals("כמה נתתי ל-N1?", planner.asked.last().second.single().question)
            assertEquals(3, planner.asked.size)
            assertFalse("אליעזר" in planner.asked.toString())
        }

    @Test
    fun `a follow-up isn't remembered, as it means something else elsewhere`() = runBlocking {
        val planner = FakePlanner(AiResult.Success(QueryPlan(total, standalone = false)))
        RecordQuestions(planner, memory).answer("and altogether?", data)
        assertTrue(memory.patterns.isEmpty())
    }

    @Test
    fun `no saved name is in what's sent, and the answer is about the right one`() = runBlocking {
        val planner = FakePlanner(plan(total.copy(name = "N1")))
        val questions = RecordQuestions(planner, memory)
        val outcome = questions.answer("כמה נתתי ליד אליעזר?", data) as QuestionOutcome.Answered
        assertEquals("יד אליעזר", (outcome.answer as QueryAnswer.Records).query.name)
        questions.answer("ולפני שנה?", data)
        assertEquals("כמה נתתי ל-N1?", planner.asked.first().first)
        val sent = planner.asked.last()
        assertEquals("N1", sent.second.single().query?.name)
        assertFalse("אליעזר" in planner.asked.toString())
        assertEquals("כמה נתתי ל{name}", memory.patterns.first().template)
    }

    @Test
    fun `a name only a document wrote is hidden too`() = runBlocking {
        val planner = FakePlanner(plan(total))
        val aliased = data.copy(aliases = mapOf(aliasKey(true, "Ezer Fund") to "יד אליעזר"))
        RecordQuestions(planner, memory).answer("how much to Ezer Fund", aliased)
        assertEquals("how much to N1", planner.asked.single().first)
    }

    private fun action(action: RecordAction) =
        AiResult.Success(QueryPlan(null, standalone = true, action = action))

    @Test
    fun `a request is prepared with the names back in place, and isn't remembered`() = runBlocking {
        val request = RecordAction.Add("N1", 200.0, QuerySubject.Donations, note = "של N1")
        val planner = FakePlanner(action(request))
        val questions = RecordQuestions(planner, memory)
        val outcome = questions.answer("תוסיף 200 ליד אליעזר", data) as QuestionOutcome.Answered
        val add = (outcome.answer as QueryAnswer.Changes).proposal.adds.single()
        assertEquals("יד אליעזר", add.entry.name)
        assertEquals("של יד אליעזר", add.note)
        assertEquals("תוסיף 200 ל-N1", planner.asked.single().first)
        assertTrue(memory.patterns.isEmpty())
    }

    @Test
    fun `this is the last answer worked out here, and nothing once Gemini answered`() =
        runBlocking {
            val planner = FakePlanner(plan(total))
            val questions = RecordQuestions(planner, memory)
            val delete = RecordAction.Delete(ActionTarget.LastAnswer())
            questions.answer("how much did I give", data)
            planner.result = action(delete)
            val outcome = questions.answer("delete it", data) as QuestionOutcome.Answered
            assertEquals(setOf(1), (outcome.answer as QueryAnswer.Changes).proposal.deletes)

            questions.note("what does the attached file say", data)
            assertEquals(QuestionOutcome.NotForTheForm, questions.answer("delete that", data))
        }

    @Test
    fun `a suggested name can be picked for a request too`() = runBlocking {
        val target = ActionTarget.Matching(
            RecordQuery(QueryMeasure.Entries, QuerySubject.Donations, name = "Yad Eliezer")
        )
        val questions = RecordQuestions(FakePlanner(action(RecordAction.Delete(target))), memory)
        val outcome = questions.answer("delete Yad Eliezer", data) as QuestionOutcome.Answered
        val unknown = outcome.answer as QueryAnswer.UnknownName
        val answer = questions.answerAbout(unknown, unknown.suggestions.single(), data)
        assertEquals(setOf(1), (answer as QueryAnswer.Changes).proposal.deletes)
    }

    @Test
    fun `a question asked twice is offered in its last words, as long as the phone answers it`() =
        runBlocking {
            val planner = FakePlanner(plan(total.copy(name = "יד אליעזר")))
            val questions = RecordQuestions(planner, memory)
            questions.answer("כמה נתתי ליד אליעזר", data)
            assertTrue(mostAsked(memory.patterns, data).isEmpty())
            questions.answer("כמה נתתי ל-יד אליעזר?", data)
            assertEquals(1, planner.asked.size)
            assertEquals(listOf("כמה נתתי ל-יד אליעזר?"), mostAsked(memory.patterns, data))
            assertEquals(2, memory.patterns.single().timesAsked)
            // Its name isn't in the records any more, so Gemini would have to be asked.
            val without = data.copy(entries = emptyList(), stored = emptyList())
            assertTrue(mostAsked(memory.patterns, without).isEmpty())
            val muchLater = data.copy(now = now.plusYears(2))
            assertTrue(mostAsked(memory.patterns, muchLater).isEmpty())

            questions.misunderstood(data)
            assertTrue(mostAsked(memory.patterns, data).isEmpty())
            assertEquals(null, memory.patterns.single().wording)
        }
}
