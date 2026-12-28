package com.example.mymaser.ai.chat

import com.example.mymaser.ai.query.ChatData
import com.example.mymaser.ai.query.QUERY_PROMPT
import com.example.mymaser.document.MONTH_NAMES
import com.example.mymaser.history.nameKey
import com.google.firebase.ai.type.Content
import com.google.firebase.ai.type.FunctionCallPart
import com.google.firebase.ai.type.FunctionResponsePart
import com.google.firebase.ai.type.TextPart
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** Shorter names and parts of names are left, as they're too likely to be part of the question. */
private const val MIN_HIDDEN_CHARS = 3
private const val MIN_PART_CHARS = 4

/** A word, with the quote marks inside one like עמותת חב"ד or O'Neil. */
private val WORD = Regex("[\\p{L}\\p{N}_]+(?:[\"'`’״׳][\\p{L}\\p{N}_]+)*")
private val QUOTES_IN_WORD = Regex("[\"'`’״׳]")
private val POSSESSIVE = Regex("['’]s$", RegexOption.IGNORE_CASE)
private val CODE = Regex("(?<![A-Za-z0-9_])N\\d+(?![\\p{L}\\p{N}_])")

/** Hebrew letters that join "to", "from", "in" and the like to the next word. */
private const val JOINED = "ולמבהכש"
private const val MAX_JOINED = 2

private fun String.wordKey() = lowercase().replace(QUOTES_IN_WORD, "")

private fun wordsOf(text: String): List<String> =
    WORD.findAll(text).map { it.value.wordKey() }.toList()

/** What questions in Hebrew are asked with; the prompts [ORDINARY] is made of are in English. */
private const val HEBREW_QUESTION_WORDS =
    "הכנסה הכנסות תרומה תרומות תרמתי נתתי קיבלתי הרווחתי צדקה מעשר מעשרות חומש מזכה מזכות זיכוי " +
        "קבלה קבלות סכום סכומים רשומה רשומות ממוצע יתרה נשאר נותר שקל שקלים דולר דולרים " +
        "היום אתמול מחר שבוע שבועות חודש חודשים חודשי חודשית שנה שנים שנת שנתי שנתית " +
        "שעבר שעברה אחרון אחרונה אחרונים אחרונות ראשון ראשונה גדול גדולה גדולות קטן קטנה " +
        "כמה אילו איזה תוסיף תוסיפי הוסף הוסיפי תמחק תמחקי מחק תשנה עדכן תעדכן " +
        "תזכיר תזכירי תזכורת לטפל קבוע קבועה קבועים קבועות רגיל רגילה רגילים רגילות"

/**
 * Words the app and its questions use themselves. Hiding a name made only of them, like "Maser",
 * would hide what's being asked, and it says nothing about anyone.
 */
private val ORDINARY: Set<String> by lazy {
    val examples = wordsOf("עזר מציון Ezer Mizion")
    val framing =
        "today is answer in hebrew english files attached to this question earlier form " +
            "names written as codes such part of"
    (
        wordsOf(QUERY_PROMPT) + wordsOf(ChatTools.SYSTEM_PROMPT) + wordsOf(framing) +
            wordsOf(HEBREW_QUESTION_WORDS)
        )
        .toSet() + MONTH_NAMES.keys - examples.toSet()
}

/**
 * Also a number, as hiding the year in "Dinner 2025" would hide it in every question about that
 * year, and a Hebrew word with letters joined to it, like השנה.
 */
private fun isOrdinary(word: String): Boolean {
    if (word in ORDINARY || word.none { it.isLetter() }) return true
    val joined = word.takeWhile { it in JOINED }.length.coerceAtMost(MAX_JOINED)
    return (1..joined).any {
        val rest = word.drop(it)
        rest.length >= MIN_HIDDEN_CHARS && rest in ORDINARY
    }
}

/**
 * Stands codes like N1 in for the user's saved names in what's sent to Gemini, and puts the names
 * back in what it answers. A name keeps its code for the whole conversation. A part of a name the
 * user typed gets a code of its own, so it comes back just as it was typed. Names that aren't saved
 * can't be told from other words, and stay.
 */
class NameCodes {

    private val names = mutableMapOf<String, String>()

    /** Code by the words it stands for. */
    private val codes = mutableMapOf<String, String>()
    private val reserved = mutableSetOf<String>()

    /** The full names each run of words is in. */
    private var phrases = emptyMap<String, Set<String>>()
    private var fullNames = emptyMap<String, String>()
    private var longest = 0
    private var known = emptySet<String>()

    /**
     * Adds the names to hide from now on; codes given before stay as they are. One the user renamed
     * or deleted since is still in the conversation, so it stays hidden too.
     */
    fun know(saved: Collection<String>) {
        val all = saved.map { it.trim() }.filter { it.isNotEmpty() }.toSet() + known
        if (all == known) return
        known = all
        val byPhrase = mutableMapOf<String, MutableSet<String>>()
        val full = mutableMapOf<String, String>()
        longest = 0
        for (name in all) {
            val words = wordsOf(name)
            if (words.isEmpty()) continue
            longest = maxOf(longest, words.size)
            val key = words.joinToString(" ")
            full.putIfAbsent(key, name)
            for (start in words.indices) {
                for (end in start + 1..words.size) {
                    byPhrase.getOrPut(words.subList(start, end).joinToString(" ")) {
                        mutableSetOf()
                    } += key
                }
            }
        }
        fullNames = full
        phrases = byPhrase
    }

    /** [text] with every saved name in it, whole or in part, as a code. */
    fun hide(text: String): String {
        reserved += CODE.findAll(text).map { it.value }.filter { it !in names }
        // The whole of it, so no punctuation of the name is left beside the code.
        val whole = wordsOf(text).joinToString(" ")
        if (whole in fullNames && isHidden(whole)) return codeFor(whole, text.trim())
        val words = WORD.findAll(text).toList()
        val hidden = StringBuilder()
        var copied = 0
        var at = 0
        while (at < words.size) {
            val found = longestFrom(words, at)
            if (found == null) {
                at++
                continue
            }
            val start = words[at].range.first + found.joined
            val stop = words[found.end - 1].range.last + 1 - found.ending
            hidden.append(text, copied, start)
            // Hebrew: "ל-N1" rather than one word with the code.
            if (found.joined > 0) hidden.append('-')
            hidden.append(codeFor(found.phrase, text.substring(start, stop)))
            copied = stop
            at = found.end
        }
        return hidden.append(text, copied, text.length).toString()
    }

    /**
     * A run of words to hide, up to the word before [end], and how many letters of its first and
     * last word aren't the name's own.
     */
    private class Found(val phrase: String, val end: Int, val joined: Int, val ending: Int)

    /** The longest run of words from [at] to hide. */
    private fun longestFrom(words: List<MatchResult>, at: Int): Found? {
        val first = words[at].value
        val joined = first.takeWhile { it in JOINED }.length.coerceAtMost(MAX_JOINED)
        for (end in minOf(words.size, at + longest) downTo at + 1) {
            val written = words.subList(at, end).map { it.value }
            // "Google's" is Google, unless the name itself ends that way.
            val possessive = POSSESSIVE.find(written.last())?.value?.length
            for (ending in listOfNotNull(0, possessive)) {
                val run = written.dropLast(1) + written.last().dropLast(ending)
                for (letters in 0..joined) {
                    if (letters == first.length) break
                    val phrase = (listOf(run.first().drop(letters)) + run.drop(1))
                        .joinToString(" ") { it.wordKey() }
                    if (phrase in phrases && isHidden(phrase)) {
                        return Found(phrase, end, letters, ending)
                    }
                }
            }
        }
        return null
    }

    private fun isHidden(phrase: String): Boolean {
        val telling = phrase.split(' ').filterNot(::isOrdinary)
        if (telling.isEmpty()) return false
        return if (phrase in fullNames) {
            phrase.length >= MIN_HIDDEN_CHARS
        } else {
            telling.any { it.length >= MIN_PART_CHARS }
        }
    }

    private fun codeFor(phrase: String, written: String): String = codes.getOrPut(phrase) {
        val code = generateSequence(codes.size + 1) { it + 1 }.map { "N$it" }
            .first { it !in reserved && it !in names }
        names[code] = fullNames[phrase] ?: written
        code
    }

    /** [text] with the names back in place of their codes. */
    fun reveal(text: String): String =
        CODE.replace(text) { match -> names[match.value] ?: match.value }

    /**
     * Which codes in [hidden] are part of a longer name's, so an answer about N1 is known to be
     * about the N2 that was asked for. Empty when there are none.
     */
    fun partsNote(hidden: String): String = CODE.findAll(hidden).map { it.value }.distinct()
        .mapNotNull { code ->
            val phrase = codes.entries.firstOrNull { it.value == code }?.key
            if (phrase == null || phrase in fullNames) return@mapNotNull null
            val whole = phrases[phrase]?.singleOrNull()?.takeIf(::isHidden)
                ?: return@mapNotNull null
            "$code is part of the name ${codeFor(whole, whole)}."
        }.joinToString(" ")
}

/** Every name the user has saved, or that a document wrote for one of them. */
internal fun ChatData.savedNames(): List<String> =
    (stored + entries).map { it.name }.distinctBy(::nameKey) +
        aliases.keys.map { it.substringAfter(':') } + aliases.values

internal fun JsonElement.mapText(change: (String) -> String): JsonElement = when (this) {
    is JsonObject -> mapText(change)
    is JsonArray -> JsonArray(map { it.mapText(change) })
    is JsonPrimitive -> if (isString) JsonPrimitive(change(content)) else this
}

internal fun JsonObject.mapText(change: (String) -> String): JsonObject =
    JsonObject(mapValues { [_, value] -> value.mapText(change) })

/**
 * The messages with [change] made to their words and the tools' results. Gemini's own calls and
 * thoughts are left alone, as it signs them and refuses them back altered.
 */
internal fun List<Content>.mapText(change: (String) -> String): List<Content> = map { message ->
    message.copy(
        parts = message.parts.map { part ->
            when (part) {
                is TextPart -> {
                    val changed = if (part.isThought) part.text else change(part.text)
                    if (changed == part.text) part else TextPart(changed)
                }

                is FunctionResponsePart ->
                    FunctionResponsePart(part.name, part.response.mapText(change), part.id)

                else -> part
            }
        }
    )
}

/**
 * The conversation with the names in it hidden by [codes]. A question is left out, with all that
 * came after it up to the next, when Gemini's own calls for it have a name: one the user saved only
 * later, or from when a file was attached. Those can't be altered, see [mapText].
 */
internal fun List<Content>.hidingNames(codes: NameCodes): List<Content> {
    val turns = mutableListOf<MutableList<Content>>()
    for (message in this) {
        val isQuestion = message.role == "user" && message.parts.none { it is FunctionResponsePart }
        if (isQuestion || turns.isEmpty()) turns += mutableListOf<Content>()
        turns.last() += message
    }
    return turns.filterNot { turn -> turn.any { it.hasSignedName(codes) } }
        .flatten().mapText(codes::hide)
}

private fun Content.hasSignedName(codes: NameCodes): Boolean = parts.any { part ->
    when (part) {
        is TextPart -> part.isThought && codes.hide(part.text) != part.text
        is FunctionCallPart -> part.args.values.any { it.mapText(codes::hide) != it }
        else -> false
    }
}
