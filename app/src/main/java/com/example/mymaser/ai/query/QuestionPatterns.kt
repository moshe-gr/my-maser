package com.example.mymaser.ai.query

import com.example.mymaser.ai.review.aliasKey
import com.example.mymaser.document.MONTH_NAMES
import com.example.mymaser.document.parseDate
import com.example.mymaser.history.nameKey
import java.time.LocalDate
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull

/**
 * A question answered before, with its name, year, month and limits taken out, so the same question
 * about others is answered without Gemini. [query] has stand-ins for them. It's null when the user
 * said the question means something else, so it isn't learned again.
 */
data class QuestionPattern(
    val template: String,
    val query: RecordQuery?,
    val timesAsked: Int = 0,
    val lastAsked: LocalDate? = null,
    /** How the user last asked it, names and all, to offer it again. It never leaves the phone. */
    val wording: String? = null
)

/** Where the patterns are kept between conversations. */
interface PatternStore {
    suspend fun load(): List<QuestionPattern>

    suspend fun update(change: (List<QuestionPattern>) -> List<QuestionPattern>)
}

internal const val MAX_PATTERNS = 200

/** A question asked this often is worth a button. */
private const val MIN_TIMES_ASKED = 2
private const val MAX_MOST_ASKED = 4
private const val ASKED_LATELY_DAYS = 365L
private const val MAX_WORDING = 200
private const val PATTERNS_VERSION = 1

private const val NAME_SLOT = "{name}"
private const val YEAR_SLOT = "{year}"
private const val MONTH_SLOT = "{month}"
private const val MIN_SLOT = "{min}"
private const val MAX_SLOT = "{max}"

/** What [QuestionPattern.query] holds until the slots are filled in. */
private const val ANY_YEAR = 2000
private const val ANY_MONTH = 1
private const val ANY_MIN = 1.0
private const val ANY_MAX = 2.0

/** A name shorter than this is too likely to be an ordinary word of the question. */
private const val MIN_NAME_CHARS = 3

/** Hebrew joins words like "to" and "in" to the word after them, up to two at a time. */
private const val PREFIX = "[ולמבהכש]{0,2}"
private const val START = "(?<![\\p{L}\\p{N}{.])"
private const val END = "(?![\\p{L}\\p{N}}]|\\.\\d)"

private const val YEAR_PATTERN = "(?:19|20)\\d{2}"
private const val NUMBER_PATTERN = "\\d+(?:\\.\\d+)?"
private val MONTH_PATTERN = MONTH_NAMES.keys.sortedByDescending { it.length }.joinToString("|")

private val YEAR_IN_TEXT = Regex("$START($PREFIX)($YEAR_PATTERN)$END")
private val MONTH_IN_TEXT = Regex("$START($PREFIX)($MONTH_PATTERN)$END")
private val NUMBER_IN_TEXT = Regex("$START($PREFIX)($NUMBER_PATTERN)$END")

private val QUOTE_MARKS = Regex("[\"'`’‘“”״׳]")

/** Signs that change what's asked, which would be lost with the punctuation. */
private val SIGN_WORDS = mapOf(
    '>' to " over ",
    '≥' to " over ",
    '<' to " under ",
    '≤' to " under ",
    '+' to " plus "
)
private val THOUSANDS = Regex("(?<=\\d),(?=\\d{3}(?!\\d))")
private val PREFIX_HYPHEN = Regex("(?<!\\p{L})([ולמבהכש])[-־](?=[\\p{L}\\p{N}])")
private val NOT_WORDS = Regex("(?:[^\\p{L}\\p{N}.]|\\.(?!\\d)|(?<!\\d)\\.)+")

/** The question's words alone, so spaces, punctuation and capitals make no difference. */
internal fun normalizedQuestion(question: String): String = question.lowercase()
    // Some keyboards type digits of their own, which the patterns take for digits too.
    .map { if (it.isDigit()) '0' + it.digitToInt() else it }.joinToString("")
    .map { SIGN_WORDS[it] ?: "$it" }.joinToString("")
    .replace(QUOTE_MARKS, "")
    .replace(THOUSANDS, "")
    .replace(PREFIX_HYPHEN, "$1")
    .replace(NOT_WORDS, " ")
    .trim()

/**
 * The pattern [question] and its [query] make, or null when it can't be told for sure which words
 * stand for what: each year, month, name and limit of the query has to be in the question once, and
 * the question can't have others. [names] are the user's own.
 */
internal fun patternOf(
    question: String,
    query: RecordQuery,
    names: Collection<String>
): QuestionPattern? {
    var text = normalizedQuestion(question)
    var general = query

    /** Puts [slot] in place of the one match that is [wanted]. */
    fun take(pattern: Regex, slot: String, wanted: (String) -> Boolean): Boolean {
        val match = pattern.findAll(text).filter { wanted(it.groupValues[2]) }.singleOrNull()
            ?: return false
        text = text.replaceRange(match.range, match.groupValues[1] + slot)
        return true
    }

    if (query.name != null) {
        val name = normalizedQuestion(query.name)
        if (name.isEmpty() || !take(nameInText(name), NAME_SLOT) { true }) return null
        general = general.copy(name = NAME_SLOT)
    }
    if (names.any { mentions(text, it) }) return null

    val period = when (val period = query.period) {
        is QueryPeriod.Year -> {
            if (!take(YEAR_IN_TEXT, YEAR_SLOT) { it.toInt() == period.year }) return null
            QueryPeriod.Year(ANY_YEAR)
        }

        is QueryPeriod.Month -> {
            if (!take(MONTH_IN_TEXT, MONTH_SLOT) { MONTH_NAMES[it] == period.month }) return null
            val hasYear = period.year != null
            if (hasYear && !take(YEAR_IN_TEXT, YEAR_SLOT) { it.toInt() == period.year }) return null
            QueryPeriod.Month(ANY_MONTH, if (hasYear) ANY_YEAR else null)
        }

        // Its days would be the same ones the next time.
        is QueryPeriod.Between -> return null

        else -> period
    }
    if (query.min != null) {
        if (!take(NUMBER_IN_TEXT, MIN_SLOT) { it.toDouble() == query.min }) return null
        general = general.copy(min = ANY_MIN)
    }
    if (query.max != null) {
        if (!take(NUMBER_IN_TEXT, MAX_SLOT) { it.toDouble() == query.max }) return null
        general = general.copy(max = ANY_MAX)
    }
    // "Last 5" and "last 3 months" stay as they are. Another number means something was missed.
    val counts = listOfNotNull(query.limit, (period as? QueryPeriod.LastMonths)?.count)
    val numbers = NUMBER_IN_TEXT.findAll(text).map { it.groupValues[2].toDouble() }.toList()
    if (numbers.any { number -> counts.none { it.toDouble() == number } }) return null
    if (text.any(Char::isDigit) && numbers.isEmpty()) return null
    if (MONTH_IN_TEXT.containsMatchIn(text)) return null
    return QuestionPattern(text, general.copy(period = period))
}

private fun nameInText(name: String) = Regex("$START($PREFIX)(${Regex.escape(name)})$END")

private fun mentions(text: String, name: String): Boolean {
    val words = normalizedQuestion(name)
    return words.length >= MIN_NAME_CHARS && nameInText(words).containsMatchIn(text)
}

/**
 * The query for [question] when it's one of [patterns] but for its name, year, month and limits.
 * Null if none fits, or several do with different meanings: only an exact match is used, as a near
 * one could answer another question.
 */
internal fun queryFor(
    question: String,
    patterns: List<QuestionPattern>,
    data: ChatData
): RecordQuery? = fitting(question, patterns, data).map { it.second }.distinct().singleOrNull()

/** Each of [patterns] that [question] fits, with the query it makes there. */
private fun fitting(
    question: String,
    patterns: List<QuestionPattern>,
    data: ChatData
): List<Pair<QuestionPattern, RecordQuery>> {
    val text = normalizedQuestion(question)
    val names = data.names()
    val today = data.now.toLocalDate()
    return patterns.mapNotNull { pattern ->
        pattern.query?.filledFrom(text, pattern.template, names, data, today)
            ?.let { pattern to it }
    }
}

/** Asked once more, as [question]. */
internal fun QuestionPattern.asked(question: String, today: LocalDate) = copy(
    timesAsked = timesAsked + 1,
    lastAsked = today,
    wording = question.trim().takeIf { it.length <= MAX_WORDING }
)

/** With the patterns that answered [question] asked once more, and last to be dropped. */
internal fun List<QuestionPattern>.asking(question: String, data: ChatData): List<QuestionPattern> {
    val used = fitting(question, this, data).map { it.first.template }.toSet()
    val today = data.now.toLocalDate()
    val [asked, others] = partition { it.template in used }
    return others + asked.map { it.asked(question, today) }
}

internal fun ChatData.names(): List<String> = entries.map { it.name.trim() }.distinctBy(::nameKey)

/** What the user asks most, in their own words; only what the phone can answer as things are. */
internal fun mostAsked(patterns: List<QuestionPattern>, data: ChatData): List<String> {
    val since = data.now.toLocalDate().minusDays(ASKED_LATELY_DAYS)
    return patterns
        .filter {
            it.timesAsked >= MIN_TIMES_ASKED && it.lastAsked != null && it.lastAsked >= since
        }
        .sortedWith(
            compareByDescending<QuestionPattern> { it.timesAsked }
                .thenByDescending { it.lastAsked }
        )
        .asSequence()
        .mapNotNull { it.wording }
        .filter { queryFor(it, patterns, data) != null }
        .take(MAX_MOST_ASKED)
        .toList()
}

private val SLOTS = Regex("\\{(name|year|month|min|max)\\}")

private fun RecordQuery.filledFrom(
    text: String,
    template: String,
    names: List<String>,
    data: ChatData,
    today: LocalDate
): RecordQuery? {
    val slots = SLOTS.findAll(template).map { it.value }.toList()
    val pattern = SLOTS.split(template).map(Regex::escape).reduceIndexed { index, before, after ->
        val value = when (slots[index - 1]) {
            NAME_SLOT -> ".+"
            YEAR_SLOT -> YEAR_PATTERN
            MONTH_SLOT -> MONTH_PATTERN
            else -> NUMBER_PATTERN
        }
        "$before($value)$after"
    }
    val match = Regex(pattern).matchEntire(text) ?: return null
    val values = slots.zip(match.groupValues.drop(1)).toMap()
    val name = values[NAME_SLOT]?.let { knownName(it, names, data) ?: return null }
    // A question without a name can come to have one, when an entry is added under one of its words.
    if (name == null && names.any { mentions(text, it) }) return null
    val year = values[YEAR_SLOT]?.toInt()
    return copy(
        name = name,
        period = when (period) {
            is QueryPeriod.Year -> QueryPeriod.Year(year ?: return null)

            is QueryPeriod.Month ->
                QueryPeriod.Month(MONTH_NAMES[values[MONTH_SLOT]] ?: return null, year)

            else -> period
        },
        min = values[MIN_SLOT]?.toDouble(),
        max = values[MAX_SLOT]?.toDouble()
    ).takeIf { it.makesSense(today) }
}

/** The user's name [asked] is, or [asked] itself when it's two or more whole words of one. */
private fun knownName(asked: String, names: List<String>, data: ChatData): String? {
    names.firstOrNull { normalizedQuestion(it) == asked }?.let { return it }
    val renamed = listOf(true, false).any { aliasKey(it, asked) in data.aliases }
    val partOfOne = ' ' in asked && names.any { " $asked " in " ${normalizedQuestion(it)} " }
    return asked.takeIf { renamed || partOfOne }
}

/** With [learned] as the newest, unless the user rejected it before. */
internal fun List<QuestionPattern>.learning(learned: QuestionPattern): List<QuestionPattern> {
    val known = firstOrNull { it.template == learned.template }
    if (known != null && known.query == null) return this
    val counted = learned.copy(timesAsked = learned.timesAsked + (known?.timesAsked ?: 0))
    return (this - setOfNotNull(known) + counted).takeLast(MAX_PATTERNS)
}

/** Without the pattern [rejected] came from or would become. */
internal fun List<QuestionPattern>.rejecting(rejected: QuestionPattern): List<QuestionPattern> =
    (filterNot { it.template == rejected.template } + rejected.copy(query = null))
        .takeLast(MAX_PATTERNS)

internal fun patternsToJson(patterns: List<QuestionPattern>): String = JsonObject(
    mapOf(
        "version" to JsonPrimitive(PATTERNS_VERSION),
        "patterns" to JsonArray(
            patterns.map {
                JsonObject(
                    mapOf(
                        "question" to JsonPrimitive(it.template),
                        "query" to (it.query?.toJson() ?: JsonNull),
                        "asked" to JsonPrimitive(it.timesAsked),
                        "last" to JsonPrimitive(it.lastAsked?.toString()),
                        "wording" to JsonPrimitive(it.wording)
                    )
                )
            }
        )
    )
).toString()

/** Empty when [json] is another version's or damaged, as they're only learned again. */
internal fun patternsFromJson(json: String?, today: LocalDate): List<QuestionPattern> {
    if (json.isNullOrEmpty()) return emptyList()
    val stored = try {
        Json.parseToJsonElement(json) as? JsonObject
    } catch (_: IllegalArgumentException) {
        null
    }
    if ((stored?.get("version") as? JsonPrimitive)?.intOrNull != PATTERNS_VERSION) {
        return emptyList()
    }
    return (stored["patterns"] as? JsonArray).orEmpty().mapNotNull { item ->
        val pattern = item as? JsonObject ?: return@mapNotNull null
        val template = (pattern["question"] as? JsonPrimitive)?.contentOrNull
            ?: return@mapNotNull null
        val form = pattern["query"] as? JsonObject
            ?: return@mapNotNull QuestionPattern(template, null)
        readQuery(form, today)?.let {
            QuestionPattern(
                template = template,
                query = it,
                timesAsked = (pattern["asked"] as? JsonPrimitive)?.intOrNull ?: 0,
                lastAsked = (pattern["last"] as? JsonPrimitive)?.contentOrNull?.let(::parseDate),
                wording = (pattern["wording"] as? JsonPrimitive)?.contentOrNull
            )
        }
    }
}
