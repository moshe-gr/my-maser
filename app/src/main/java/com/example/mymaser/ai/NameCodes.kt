package com.example.mymaser.ai

import com.example.mymaser.history.nameKey
import com.google.firebase.ai.type.Content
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
private val CODE = Regex("(?<![A-Za-z0-9_])N\\d+(?![\\p{L}\\p{N}_])")

/** Hebrew letters that join "to", "from", "in" and the like to the next word. */
private const val JOINED = "ולמבהכש"

private fun String.wordKey() = lowercase().replace(QUOTES_IN_WORD, "")

private fun wordsOf(text: String): List<String> =
    WORD.findAll(text).map { it.value.wordKey() }.toList()

/**
 * Words the app and its questions use themselves. Hiding a name made only of them, like "Maser",
 * would hide what's being asked, and it says nothing about anyone.
 */
private val ORDINARY: Set<String> by lazy {
    val examples = wordsOf("עזר מציון Ezer Mizion")
    val framing =
        "today is answer in hebrew english files attached to this question earlier form " +
            "names written as codes such part of"
    (wordsOf(QUERY_PROMPT) + wordsOf(ChatTools.SYSTEM_PROMPT) + wordsOf(framing))
        .toSet() + MONTH_NAMES.keys - examples.toSet()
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

    /** Sets the names to hide from now on; codes given before stay as they are. */
    fun know(saved: Collection<String>) {
        val all = saved.map { it.trim() }.filter { it.isNotEmpty() }.toSet()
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
            val [phrase, end, joined] = found
            val start = words[at].range.first + joined
            val stop = words[end - 1].range.last + 1
            hidden.append(text, copied, start)
            // Hebrew: "ל-N1" rather than one word with the code.
            if (joined > 0) hidden.append('-')
            hidden.append(codeFor(phrase, text.substring(start, stop)))
            copied = stop
            at = end
        }
        return hidden.append(text, copied, text.length).toString()
    }

    /** The longest run of words from [at] to hide, where it ends, and the letters joined before it. */
    private fun longestFrom(words: List<MatchResult>, at: Int): Triple<String, Int, Int>? {
        val first = words[at].value
        val joined = first.takeWhile { it in JOINED }.length.coerceAtMost(2)
        for (end in minOf(words.size, at + longest) downTo at + 1) {
            val rest = words.subList(at + 1, end).map { it.value.wordKey() }
            for (letters in 0..joined) {
                if (letters == first.length) break
                val phrase = (listOf(first.drop(letters).wordKey()) + rest).joinToString(" ")
                if (phrase in phrases && isHidden(phrase)) return Triple(phrase, end, letters)
            }
        }
        return null
    }

    private fun isHidden(phrase: String): Boolean {
        val telling = phrase.split(' ').filter { it !in ORDINARY }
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
