package com.example.mymaser.ai.query

import android.content.Context
import android.util.Log
import com.example.mymaser.ai.gemini.AI_LOG_TAG
import com.example.mymaser.ai.gemini.AiError
import com.example.mymaser.ai.gemini.AiResult
import com.example.mymaser.ai.gemini.CHAT_MODELS
import com.example.mymaser.ai.gemini.geminiOrNull
import com.example.mymaser.ai.gemini.geminiWithFallback
import com.example.mymaser.ai.gemini.requestOptions
import com.google.firebase.ai.type.Schema
import com.google.firebase.ai.type.content
import com.google.firebase.ai.type.generationConfig
import java.time.LocalDate
import java.time.format.TextStyle
import java.util.Locale

/** A question asked before in this conversation; [query] is null when the form couldn't express it. */
data class AskedQuestion(val question: String, val query: RecordQuery?)

/** Turns a question into a [RecordQuery], or a request into a [RecordAction], from its words alone. */
interface QueryPlanner {
    /** [earlier] questions, oldest first, are for one like "and last year?". */
    suspend fun plan(
        question: String,
        earlier: List<AskedQuestion>,
        today: LocalDate
    ): AiResult<QueryPlan>
}

/** How many earlier questions are sent along; only the last few can be what a follow-up is about. */
internal const val EARLIER_QUESTIONS = 5

internal val QUERY_PROMPT = """
You turn a question about the user's own income, donations and maser (maaser, מעשר, the share of
income given to charity), or a request to change those records, into a form. The user's app fills in
the answer from its records, which you don't see, or prepares the change for the user to review.
Questions are in English or Hebrew. Never answer the question; only fill in the form.

Set fits to true only if the form expresses everything the question asks. Otherwise set it to false
and leave the rest out. It's false for advice, reasons ("why"), rules and halacha, names to remember,
questions about a document, receipt or note, questions about what's marked to take care of,
questions about amounts in another currency, forecasts and future dates (other than a day to be
reminded on), percentages and shares, two separate questions or requests in one, and two names or
kinds compared.

standalone: true if the question is clear without the earlier ones. For a follow-up such as "and
last year?" it's false: start from the last earlier question's form and change what the follow-up
changes. If that question has no form, fits is false.

measure:
- total: how much money. count: how many times. average: a typical single entry.
- average_per_month: how much a month on average.
- list: the entries themselves, such as the last or biggest ones, or when something was given.
- maser_left: maser still owed or given ahead, as of now only.
- tax_credit: the section 46 tax credit or refund for a year.
- recurring: what comes or is given every month, and when it's next expected.

of: which entries. "Gave", "donated", תרמתי and נתתי mean donations, whatever their type. Use
maser_donations, tax_only_donations or tax_credit_donations only when the question says so.
maser_from_income is the maser that income added ("how much maser did I have to give for March").
everything is only for list, count and recurring.

name: the payer or organisation the question names, exactly as written there, without a Hebrew
prefix such as ל, מ or ב that isn't part of it. The app writes names it knows as codes such as N1;
give the code alone. Leave name out if the question names none.

period: when it's about; all_time if it doesn't say. Prefer today, this_month, last_month,
this_year and last_year when the question says it that way. last_months needs months, and counts
the current one. specific_year needs year. specific_month needs month, and year only if the question
says it. between needs from and to, both included.

min_amount and max_amount: only for amounts the question gives as a limit.
group_by: for "by month", "each year", "which month", "to whom", "which organisation".
compare_with: for "more than last year" or "compared to last month"; period is the later one.
sort and limit: for "the most", "biggest", "last 5", "first". "Which month did I give the most" is
total, group_by month, sort largest, limit 1. "Who did I give the most" is the same by name. "My
last donation" is list, sort newest, limit 1. Leave limit out if the question gives no number and
isn't about a single one.

action: only for a request to change the records, never for a question about them. Leave measure,
group_by and compare_with out then.
- add: one new entry. Needs name and set_amount. of is income or donations; leave it out when the
  request doesn't make clear which.
- add_usual: "my usual donations", "the regular income": this month's monthly entries, with of, and
  name when one is named.
- change: entries already there. The set_ fields, take_care and remind_on say what becomes of them.
  Being reminded about something, or marking it, is a change too.
- delete: remove entries already there.

For change and delete, the fields above choose the entries, as they are now: name, of, period,
min_amount, max_amount, sort and limit. "My last donation" is of donations, sort newest, limit 1.
every_match: true only when the request means all of them, such as "all", "every" or a plural.
last_answer: true when the request says "this", "it", "these" or "them" about what the last answer
showed, instead of any field that chooses entries.

set_name, set_amount, set_date, set_note, set_receipt_number, set_type and set_tax_credit: the new
value, only when the request gives it. For add, set_date is the day it happened, if the request says.
currency: the three-letter code, only when the request names a currency for the new amount.
take_care: yes to mark as something to take care of, done when it's taken care of.
remind_on: the day to be reminded on, always after today. "On Sunday" is the next one. When the
request to be reminded gives no day, use take_care yes instead.

Leave out every field the question doesn't need.
""".trim()

/** The question as sent, after the [earlier] ones with their forms. Answers are never sent. */
internal fun framedPlan(question: String, earlier: List<AskedQuestion>, today: LocalDate): String =
    buildString {
        // With the day of the week, for "on Sunday".
        val day = today.dayOfWeek.getDisplayName(TextStyle.FULL, Locale.ENGLISH)
        append("Today is $day, $today.\n")
        val last = earlier.takeLast(EARLIER_QUESTIONS)
        if (last.isNotEmpty()) {
            append("\nEarlier questions:\n")
            last.forEach {
                append("- ${it.question.oneLine()}\n  ${it.query?.toJson() ?: "no form"}\n")
            }
        }
        append("\nQuestion:\n$question")
    }

private fun String.oneLine() = replace(Regex("\\s+"), " ")

class GeminiQueryPlanner(context: Context) : QueryPlanner {

    private val appContext = context.applicationContext

    private val models by lazy {
        val ai = geminiOrNull(appContext) ?: return@lazy emptyList()
        CHAT_MODELS.map { name ->
            ai.generativeModel(
                modelName = name,
                generationConfig = generationConfig {
                    responseMimeType = "application/json"
                    responseSchema = formSchema
                },
                systemInstruction = content { text(QUERY_PROMPT) },
                requestOptions = requestOptions(name, CHAT_MODELS)
            )
        }
    }

    override suspend fun plan(
        question: String,
        earlier: List<AskedQuestion>,
        today: LocalDate
    ): AiResult<QueryPlan> {
        if (models.isEmpty()) return AiResult.Error(AiError.NotConfigured)
        val request = framedPlan(question, earlier, today)
        return geminiWithFallback(models) { model ->
            val started = System.currentTimeMillis()
            val reply = model.generateContent(request).text
            val plan = reply?.let { parseQueryPlan(it, today) }
            Log.d(
                AI_LOG_TAG,
                "form: ${System.currentTimeMillis() - started} ms, " +
                    "measure=${plan?.query?.measure}, " +
                    "action=${plan?.action?.let { it::class.simpleName }}, " +
                    "standalone=${plan?.standalone}"
            )
            if (plan == null) AiResult.Error(AiError.Failed) else AiResult.Success(plan)
        }
    }

    private companion object {
        val actionFields: Map<String, Schema> = with(ActionFields) {
            mapOf(
                ACTION to Schema.enumeration(ActionKind.entries.map { it.key }),
                LAST_ANSWER to Schema.boolean(),
                EVERY to Schema.boolean(),
                CURRENCY to Schema.string("Such as ILS or USD"),
                SET_NAME to Schema.string(),
                SET_AMOUNT to Schema.double(),
                SET_DATE to Schema.string("YYYY-MM-DD"),
                SET_TYPE to Schema.enumeration(listOf(MASER, TAX_ONLY)),
                SET_TAX_CREDIT to Schema.enumeration(listOf(YES, NO)),
                SET_RECEIPT to Schema.string(),
                SET_NOTE to Schema.string(),
                TAKE_CARE to Schema.enumeration(listOf(YES, DONE)),
                REMIND_ON to Schema.string("YYYY-MM-DD")
            )
        }

        val formSchema: Schema = with(QueryFields) {
            val optional = mapOf(
                STANDALONE to Schema.boolean(),
                MEASURE to Schema.enumeration(QueryMeasure.entries.map { it.key }),
                OF to Schema.enumeration(QuerySubject.entries.map { it.key }),
                NAME to Schema.string(),
                PERIOD to Schema.enumeration(PERIODS),
                MONTHS to Schema.integer(),
                MONTH to Schema.integer("1 to 12"),
                YEAR to Schema.integer("Four digits"),
                FROM to Schema.string("YYYY-MM-DD"),
                TO to Schema.string("YYYY-MM-DD"),
                MIN to Schema.double(),
                MAX to Schema.double(),
                GROUP_BY to Schema.enumeration(QueryGrouping.entries.map { it.key }),
                COMPARE_WITH to Schema.enumeration(QueryComparison.entries.map { it.key }),
                SORT to Schema.enumeration(QuerySort.entries.map { it.key }),
                LIMIT to Schema.integer("1 to $MAX_QUERY_ROWS")
            ) + actionFields
            Schema.obj(
                properties = mapOf(FITS to Schema.boolean()) + optional,
                optionalProperties = optional.keys.toList()
            )
        }
    }
}
