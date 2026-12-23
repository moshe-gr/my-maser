package com.example.mymaser.ai

import com.example.mymaser.history.nameKey

/** What became of a question the phone tried to answer from the records itself. */
sealed interface QuestionOutcome {
    /** [fromMemory] when nothing was sent for it, not even the question. */
    data class Answered(val answer: QueryAnswer, val fromMemory: Boolean = false) :
        QuestionOutcome

    /** It needs a conversation with Gemini instead, see [AiChat]. */
    data object NotForTheForm : QuestionOutcome

    data class Failed(val error: AiError) : QuestionOutcome
}

/**
 * Answers questions on the phone: Gemini only turns the words of a question into a [RecordQuery],
 * so nothing from the records is sent, with saved names in it as [NameCodes], and a question like one answered before isn't sent at all.
 * Lives as long as the conversation.
 */
class RecordQuestions(private val planner: QueryPlanner, private val patterns: PatternStore) {

    private val asked = mutableListOf<AskedQuestion>()
    private val codes = NameCodes()

    suspend fun answer(question: String, data: ChatData): QuestionOutcome {
        answerFromMemory(question, data)?.let { return QuestionOutcome.Answered(it, true) }
        val today = data.now.toLocalDate()
        codes.know(data.savedNames())
        val earlier = asked.filterNot { it.question == question }.map { it.mapText(codes::hide) }
        val plan = when (val result = planner.plan(codes.hide(question), earlier, today)) {
            is AiResult.Success -> result.value.let { plan ->
                plan.copy(query = plan.query?.mapName(codes::reveal))
            }

            // The chat would fail the same way, only slower. A reply that made no sense may not.
            is AiResult.Error -> if (result.reason == AiError.Failed) {
                QueryPlan(null)
            } else {
                return QuestionOutcome.Failed(result.reason)
            }
        }
        val answer = plan.query?.let { runQuery(it, data) }
        note(question, plan.query.takeIf { answer != null })
        if (answer == null) return QuestionOutcome.NotForTheForm
        // The name isn't the user's own, so it would never be recognized in another question.
        if (plan.standalone && answer !is QueryAnswer.UnknownName) {
            patternOf(question, plan.query, data.names())
                ?.let { learned -> patterns.update { it.learning(learned) } }
        }
        return QuestionOutcome.Answered(answer)
    }

    private fun RecordQuery.mapName(change: (String) -> String) = copy(name = name?.let(change))

    private fun AskedQuestion.mapText(change: (String) -> String) =
        AskedQuestion(change(question), query?.mapName(change))

    private suspend fun answerFromMemory(question: String, data: ChatData): QueryAnswer? {
        val query = queryFor(question, patterns.load(), data) ?: return null
        val answer = runQuery(query, data)?.takeIf { it !is QueryAnswer.UnknownName } ?: return null
        note(question, query)
        return answer
    }

    private fun ChatData.names() = entries.map { it.name.trim() }.distinctBy(::nameKey)

    /** Answers the last question again, about a name the user picked from the suggestions. */
    fun answerAbout(answer: QueryAnswer.UnknownName, name: String, data: ChatData): QueryAnswer? {
        val query = answer.query.copy(name = name)
        asked.removeLastOrNull()?.let { note(it.question, query) }
        return runQuery(query, data)
    }

    /** The last question was misunderstood, so neither a follow-up nor its like may use its form. */
    suspend fun misunderstood(data: ChatData) {
        val last = asked.lastOrNull() ?: return
        note(last.question)
        val wrong = last.query?.let { patternOf(last.question, it, data.names()) } ?: return
        patterns.update { it.rejecting(wrong) }
    }

    /** Notes a question answered another way, for follow-ups to it. */
    fun note(question: String, query: RecordQuery? = null) {
        // One asked again after a problem takes its own place.
        asked.removeAll { it.question == question }
        asked += AskedQuestion(question, query)
        if (asked.size > EARLIER_QUESTIONS) asked.removeAt(0)
    }
}
