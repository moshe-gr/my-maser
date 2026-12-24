package com.example.mymaser.ai

import com.example.mymaser.history.NewEntry
import com.example.mymaser.history.Prefill
import java.time.LocalDate
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull

/**
 * A quick-add wording the user saved an entry from, with its amount taken out, and the entry it
 * means. [currency] is null when the wording names none.
 */
data class NotePattern(
    val template: String,
    val name: String,
    val isDonation: Boolean,
    val currency: String? = null
)

/** A quick-add note opened in the form, to learn its wording from what the user saves. */
data class QuickNote(
    val template: String,
    val amount: Float,
    /** What the form was filled in with. */
    val currency: String?,
    val namesCurrency: Boolean,
    /** What the app makes of the note without having learned it, if anything. */
    val readAs: Prefill? = null
)

private const val AMOUNT_SLOT = "{amount}"
private const val MAX_NOTES = 100
private const val NOTES_VERSION = 1

/** The parts of a note: its wording without the amount and the day, and those. */
internal class NoteWording(
    val template: String,
    val amount: Float,
    val date: LocalDate?,
    val namesCurrency: Boolean
)

/**
 * [note] taken apart, or null when it can't be told for sure which number is the amount or which
 * day it's about. [names] are the user's own.
 */
internal fun wordingOf(note: String, names: List<String>, today: LocalDate): NoteWording? {
    val [undated, date] = when (val day = findDay(note, today, names)) {
        NoteDay.None -> note to null
        NoteDay.Unclear -> return null
        is NoteDay.Found -> note.replaceRange(day.range, " ") to day.date
    }
    val match = NUMBER.findAll(undated).singleOrNull() ?: return null
    val amount = match.toAmount() ?: return null
    val before = undated.substring(0, match.range.first)
    val after = undated.substring(match.range.last + 1)
    if ((before + after).any(Char::isDigit)) return null
    val words = listOf(before, after).map { normalizedQuestion(it.withCurrencyCodes()) }
    val all = words.flatMap { it.split(' ') }.filter { it.isNotEmpty() }
    // A name like "May" says no time, but the word may be there for that as well.
    val unnamed = names.filter { it.isNotBlank() }.sortedByDescending { it.length }
        .fold(listOf(before, after).joinToString(" | ")) { rest, name ->
            val asWord = "(?<![\\p{L}\\d])${Regex.escape(name.trim())}(?![\\p{L}\\d])"
            rest.replaceFirst(Regex(asWord, RegexOption.IGNORE_CASE), " ")
        }
    if (sayUnclearTime(normalizedQuestion(unnamed).split(' '))) return null
    // Something has to be left that says what it was for.
    val telling = all.filter { it !in CURRENCY_WORDS && it !in FILLER_WORDS }
    if (telling.isEmpty()) return null
    return NoteWording(
        template = listOf(words[0], AMOUNT_SLOT, words[1]).filter { it.isNotEmpty() }.joinToString(
            " "
        ),
        amount = amount,
        date = date,
        namesCurrency = all.any { it in CURRENCY_WORDS }
    )
}

/** With "$" as a word like "usd", which would be lost with the punctuation. */
private fun String.withCurrencyCodes(): String = map { char ->
    if (char in CURRENCY_SYMBOLS) " ${currencyOf(char)?.lowercase().orEmpty()} " else "$char"
}.joinToString("")

/** Whether [note] says a currency, also when the rest of its wording can't be told for sure. */
private fun namesCurrency(note: String): Boolean {
    val words = note.map { if (it.isDigit()) ' ' else it }.joinToString("").withCurrencyCodes()
    return normalizedQuestion(words).split(' ').any { it in CURRENCY_WORDS }
}

/** The entry [note] means going by [patterns]; only for a wording that's exactly the same. */
internal fun fromPatterns(
    note: String,
    patterns: List<NotePattern>,
    names: List<String>,
    today: LocalDate
): QuickAdd.Parsed? {
    val wording = wordingOf(note, names, today) ?: return null
    val known = patterns.lastOrNull { it.template == wording.template } ?: return null
    return QuickAdd.Parsed(
        Prefill(known.name, wording.amount, known.currency, known.isDonation),
        wording.date?.takeIf { it != today }
    )
}

/**
 * [prefill], opened in the form for [note], with what's needed to learn the wording once it's
 * saved. [readAs] is what the app makes of the note by itself. When Gemini read it,
 * [fallbackCurrency] is what it got if Gemini found no currency, so any other was in the note.
 */
internal fun Prefill.withNote(
    note: String,
    names: List<String>,
    today: LocalDate,
    readAs: Prefill?,
    fallbackCurrency: String? = null
): Prefill {
    val wording = wordingOf(note, names, today)?.takeIf { it.amount == amount }
    return copy(
        note = wording?.let {
            QuickNote(it.template, it.amount, currency, it.namesCurrency, readAs)
        },
        isStated = true,
        isCurrencyStated = currency != null &&
            (namesCurrency(note) || (fallbackCurrency != null && currency != fallbackCurrency))
    )
}

/**
 * With the wording [saved] was typed as, unless the user changed its amount or currency, when the
 * note may have been misread. A wording the app reads the same by itself needs no remembering.
 */
internal fun List<NotePattern>.learning(saved: NewEntry): List<NotePattern> {
    val note = saved.typedAs ?: return this
    if (saved.amount != note.amount) return this
    if (note.currency != null && saved.currency != note.currency) return this
    val others = filterNot { it.template == note.template }
    val name = saved.name.trim()
    if (note.readAs?.name == name && note.readAs.isDonation == saved.isDonation) return others
    val learned = NotePattern(
        template = note.template,
        name = name,
        isDonation = saved.isDonation,
        currency = saved.currency.takeIf { note.namesCurrency }
    )
    return (others + learned).takeLast(MAX_NOTES)
}

internal fun notesToJson(patterns: List<NotePattern>): String = JsonObject(
    mapOf(
        "version" to JsonPrimitive(NOTES_VERSION),
        "notes" to JsonArray(
            patterns.map {
                JsonObject(
                    mapOf(
                        "note" to JsonPrimitive(it.template),
                        "name" to JsonPrimitive(it.name),
                        "isDonation" to JsonPrimitive(it.isDonation),
                        "currency" to (it.currency?.let(::JsonPrimitive) ?: JsonNull)
                    )
                )
            }
        )
    )
).toString()

/** Empty when [json] is another version's or damaged, as they're only learned again. */
internal fun notesFromJson(json: String?): List<NotePattern> {
    if (json.isNullOrEmpty()) return emptyList()
    val stored = try {
        Json.parseToJsonElement(json) as? JsonObject
    } catch (_: IllegalArgumentException) {
        null
    }
    if ((stored?.get("version") as? JsonPrimitive)?.intOrNull != NOTES_VERSION) return emptyList()
    return (stored["notes"] as? JsonArray).orEmpty().mapNotNull { item ->
        fun text(key: String) = ((item as? JsonObject)?.get(key) as? JsonPrimitive)?.contentOrNull
        NotePattern(
            template = text("note")?.takeIf { AMOUNT_SLOT in it } ?: return@mapNotNull null,
            name = text("name")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null,
            isDonation = ((item as? JsonObject)?.get("isDonation") as? JsonPrimitive)
                ?.booleanOrNull ?: return@mapNotNull null,
            currency = text("currency")
        )
    }
}
