package com.example.mymaser.ai.chat

import com.example.mymaser.ai.gemini.AiError
import com.example.mymaser.ai.gemini.AiResult
import com.example.mymaser.ai.query.AskedQuestion
import com.example.mymaser.ai.query.ChatData
import com.example.mymaser.ai.query.EARLIER_QUESTIONS
import com.example.mymaser.ai.query.PatternStore
import com.example.mymaser.ai.query.QueryAnswer
import com.example.mymaser.ai.query.QueryPlan
import com.example.mymaser.ai.query.QueryPlanner
import com.example.mymaser.ai.query.QuestionPattern
import com.example.mymaser.ai.query.RecordAction
import com.example.mymaser.ai.query.RecordQuery
import com.example.mymaser.ai.query.about
import com.example.mymaser.ai.query.asked
import com.example.mymaser.ai.query.asking
import com.example.mymaser.ai.query.learning
import com.example.mymaser.ai.query.mapText
import com.example.mymaser.ai.query.names
import com.example.mymaser.ai.query.patternOf
import com.example.mymaser.ai.query.prepareAction
import com.example.mymaser.ai.query.queryFor
import com.example.mymaser.ai.query.rejecting
import com.example.mymaser.ai.query.runQuery
import java.io.IOException

/** What became of a question the phone tried to answer from the records itself. */
sealed interface QuestionOutcome {
    /** [fromMemory] when nothing was sent for it, not even the question. */
    data class Answered(val answer: QueryAnswer, val fromMemory: Boolean = false) :
        QuestionOutcome

    /** It needs a conversation with Gemini instead, see [AiChat]. */
    data object NotForTheForm : QuestionOutcome

    data class Failed(val error: AiError) : QuestionOutcome
}

/** [question] about the [picked] name instead of the one that isn't known. */
internal fun QueryAnswer.UnknownName.askedAbout(question: String, picked: String): String =
    if (question.contains(name, ignoreCase = true)) {
        question.replace(name, picked, ignoreCase = true)
    } else {
        "$question ($picked)"
    }

/**
 * Answers questions, and prepares changes the user asks for, on the phone. Gemini only turns the
 * words into a [RecordQuery] or a [RecordAction], with saved names in them as [NameCodes], so
 * nothing from the records is sent. A question like one answered before isn't sent at all. Lives as
 * long as the conversation. [onStorageError] is told when [patterns] can't be read or saved.
 */
class RecordQuestions(
    private val planner: QueryPlanner,
    private val patterns: PatternStore,
    private val onStorageError: (IOException) -> Unit = {}
) {

    private val asked = mutableListOf<AskedQuestion>()
    private val codes = NameCodes()

    /** What "this" and "these" in the next request refer to; null when it wasn't answered here. */
    private var last: QueryAnswer? = null

    suspend fun answer(question: String, data: ChatData): QuestionOutcome {
        // Before any answer, as a later question sends this one along, and the name may be gone.
        codes.know(data.savedNames())
        answerFromMemory(question, data)?.let { return QuestionOutcome.Answered(it, true) }
        val today = data.now.toLocalDate()
        val earlier = asked.filterNot { it.question == question }.map { it.mapText(codes::hide) }
        val plan = when (val result = planner.plan(codes.hide(question), earlier, today)) {
            is AiResult.Success -> result.value.let { plan ->
                plan.copy(
                    query = plan.query?.mapName(codes::reveal),
                    action = plan.action?.mapText(codes::reveal)
                )
            }

            // The chat would fail the same way, only slower. A reply that made no sense may not.
            is AiResult.Error -> if (result.reason == AiError.Failed) {
                QueryPlan(null)
            } else {
                return QuestionOutcome.Failed(result.reason)
            }
        }
        val answer = plan.query?.let { runQuery(it, data) }
            ?: plan.action?.let { prepareAction(it, data, last) }
        note(question, plan.query.takeIf { answer != null }, answer)
        if (answer == null) return QuestionOutcome.NotForTheForm
        // The name isn't the user's own, so it would never be recognized in another question.
        if (plan.query != null && plan.standalone && answer !is QueryAnswer.UnknownName) {
            patternOf(question, plan.query, data.names())?.asked(question, today)
                ?.let { learned -> remember { it.learning(learned) } }
        }
        return QuestionOutcome.Answered(answer)
    }

    private suspend fun remembered(): List<QuestionPattern> = try {
        patterns.load()
    } catch (e: IOException) {
        onStorageError(e)
        emptyList()
    }

    /** What can't be stored, e.g. on a full phone, is only learned again; the answer still counts. */
    private suspend fun remember(change: (List<QuestionPattern>) -> List<QuestionPattern>) = try {
        patterns.update(change)
    } catch (e: IOException) {
        onStorageError(e)
    }

    private fun RecordQuery.mapName(change: (String) -> String) = copy(name = name?.let(change))

    private fun AskedQuestion.mapText(change: (String) -> String) =
        AskedQuestion(change(question), query?.mapName(change))

    private suspend fun answerFromMemory(question: String, data: ChatData): QueryAnswer? {
        val query = queryFor(question, remembered(), data) ?: return null
        val answer = runQuery(query, data)?.takeIf { it !is QueryAnswer.UnknownName } ?: return null
        note(question, query, answer)
        remember { it.asking(question, data) }
        return answer
    }

    /** Answers the last question again, about a name the user picked from the suggestions. */
    fun answerAbout(answer: QueryAnswer.UnknownName, name: String, data: ChatData): QueryAnswer? {
        val action = answer.action?.about(name)
        val query = answer.query.copy(name = name).takeIf { action == null }
        val found = when {
            action != null -> prepareAction(action, data)
            query != null -> runQuery(query, data)
            else -> null
        }
        asked.removeLastOrNull()?.let { note(it.question, query.takeIf { found != null }, found) }
        return found
    }

    /** The last question was misunderstood, so neither a follow-up nor its like may use its form. */
    suspend fun misunderstood(data: ChatData) {
        val last = asked.lastOrNull() ?: return
        note(last.question)
        val wrong = last.query?.let { patternOf(last.question, it, data.names()) } ?: return
        remember { it.rejecting(wrong) }
    }

    /** Notes for follow-ups a question that is answered another way. */
    fun note(question: String, data: ChatData) {
        codes.know(data.savedNames())
        note(question)
    }

    private fun note(question: String, query: RecordQuery? = null, answer: QueryAnswer? = null) {
        last = answer
        // One asked again after a problem takes its own place.
        asked.removeAll { it.question == question }
        asked += AskedQuestion(question, query)
        if (asked.size > EARLIER_QUESTIONS) asked.removeAt(0)
    }
}
