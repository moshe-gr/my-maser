package com.example.mymaser.ai

/** What became of a question the phone tried to answer from the records itself. */
sealed interface QuestionOutcome {
    data class Answered(val answer: QueryAnswer) : QuestionOutcome

    /** It needs a conversation with Gemini instead, see [AiChat]. */
    data object NotForTheForm : QuestionOutcome

    data class Failed(val error: AiError) : QuestionOutcome
}

/**
 * Answers questions on the phone: Gemini only turns the words of a question into a [RecordQuery],
 * so nothing from the records is sent. Lives as long as the conversation.
 */
class RecordQuestions(private val planner: QueryPlanner) {

    private val asked = mutableListOf<AskedQuestion>()

    suspend fun answer(question: String, data: ChatData): QuestionOutcome {
        val today = data.now.toLocalDate()
        val earlier = asked.filterNot { it.question == question }
        val plan = when (val result = planner.plan(question, earlier, today)) {
            is AiResult.Success -> result.value

            // The chat would fail the same way, only slower. A reply that made no sense may not.
            is AiResult.Error -> if (result.reason == AiError.Failed) {
                QueryPlan(null)
            } else {
                return QuestionOutcome.Failed(result.reason)
            }
        }
        val answer = plan.query?.let { runQuery(it, data) }
        note(question, plan.query.takeIf { answer != null })
        return if (answer == null) {
            QuestionOutcome.NotForTheForm
        } else {
            QuestionOutcome.Answered(answer)
        }
    }

    /** Answers the last question again, about a name the user picked from the suggestions. */
    fun answerAbout(answer: QueryAnswer.UnknownName, name: String, data: ChatData): QueryAnswer? {
        val query = answer.query.copy(name = name)
        asked.removeLastOrNull()?.let { note(it.question, query) }
        return runQuery(query, data)
    }

    /** The last question was misunderstood, so no follow-up should build on its form. */
    fun misunderstood() {
        asked.removeLastOrNull()?.let { note(it.question, null) }
    }

    /** Notes a question answered another way, for follow-ups to it. */
    fun note(question: String, query: RecordQuery? = null) {
        // One asked again after a problem takes its own place.
        asked.removeAll { it.question == question }
        asked += AskedQuestion(question, query)
        if (asked.size > EARLIER_QUESTIONS) asked.removeAt(0)
    }
}
