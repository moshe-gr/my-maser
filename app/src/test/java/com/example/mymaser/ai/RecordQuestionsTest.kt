package com.example.mymaser.ai

import com.example.mymaser.history.History
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RecordQuestionsTest {

    private val now = ZonedDateTime.of(2026, 11, 12, 10, 0, 0, 0, ZoneId.of("Asia/Jerusalem"))

    private val entries = listOf(
        History(
            id = 1,
            timeStamp = now.minusMonths(1).toInstant().toEpochMilli(),
            name = "יד אליעזר",
            amount = 180F,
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

    private fun plan(query: RecordQuery?) = AiResult.Success(QueryPlan(query, true))

    @Test
    fun `a question that fits is answered, and the next one is told of its form`() = runBlocking {
        val planner = FakePlanner(plan(total))
        val questions = RecordQuestions(planner)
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
            val questions = RecordQuestions(planner)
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
        val questions = RecordQuestions(FakePlanner(AiResult.Error(AiError.QuotaExceeded)))
        assertEquals(
            QuestionOutcome.Failed(AiError.QuotaExceeded),
            questions.answer("how much", data)
        )
    }

    @Test
    fun `picking a suggested name answers with it and follow-ups build on it`() = runBlocking {
        val planner = FakePlanner(plan(total.copy(name = "Yad Eliezer")))
        val questions = RecordQuestions(planner)
        val outcome = questions.answer("to Yad Eliezer?", data) as QuestionOutcome.Answered
        val unknown = outcome.answer as QueryAnswer.UnknownName
        val answer = questions.answerAbout(unknown, unknown.suggestions.single(), data)
        assertEquals(180.0, (answer as QueryAnswer.Records).total, 0.001)
        questions.answer("and before?", data)
        assertEquals("יד אליעזר", planner.asked.last().second.single().query?.name)
    }

    @Test
    fun `a misunderstood question leaves no form, and asking again isn't a follow-up to itself`() =
        runBlocking {
            val planner = FakePlanner(plan(total))
            val questions = RecordQuestions(planner)
            questions.answer("how much", data)
            questions.misunderstood()
            questions.answer("next", data)
            assertEquals(listOf(AskedQuestion("how much", null)), planner.asked.last().second)
            questions.answer("next", data)
            assertEquals(1, planner.asked.last().second.size)
        }
}
