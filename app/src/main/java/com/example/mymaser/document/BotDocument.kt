package com.example.mymaser.document

import android.content.Context
import com.example.mymaser.document.ProblemCode.BadFormat
import com.example.mymaser.document.ProblemCode.Blank
import com.example.mymaser.document.ProblemCode.DoesNotAddUp
import com.example.mymaser.document.ProblemCode.FutureDate
import com.example.mymaser.document.ProblemCode.GoesWithAnother
import com.example.mymaser.document.ProblemCode.ImpossibleDate
import com.example.mymaser.document.ProblemCode.Missing
import com.example.mymaser.document.ProblemCode.MustBePositive
import com.example.mymaser.document.ProblemCode.NotAllowed
import com.example.mymaser.document.ProblemCode.OutOfOrder
import com.example.mymaser.document.ProblemCode.OutOfRange
import com.example.mymaser.document.ProblemCode.TooFew
import com.example.mymaser.document.ProblemCode.TooLong
import com.example.mymaser.document.ProblemCode.TooMany
import com.example.mymaser.document.ProblemCode.UnknownField
import com.example.mymaser.document.ProblemCode.WrongSign
import com.example.mymaser.document.ProblemCode.WrongType
import java.math.BigDecimal
import java.time.LocalDate
import java.time.format.DateTimeParseException
import java.util.concurrent.ConcurrentHashMap
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

private const val FORMAT = "my-maser"
private const val VERSION = "1"

/** The mailbox takes 1 MB, so a bigger one didn't come through its checks. */
const val MAX_DOCUMENT_BYTES = 1024 * 1024

/** A transaction's extra, the deepest there is, is at 6 with the envelope around it. */
private const val MAX_DEPTH = 8

/** Enough to tell what's wrong. */
private const val MAX_PROBLEMS = 50
private const val MAX_NAME_SHOWN = 40

/** Longer than any number the format allows. */
private const val NUMBER_LENGTH = 18

/** What can be wrong with a document. The mailbox has the same, by their [code]s. */
enum class ProblemCode {
    Missing,
    UnknownField,
    WrongType,
    NotAllowed,
    BadFormat,
    Blank,
    TooLong,
    TooMany,
    TooFew,
    OutOfRange,
    ImpossibleDate,
    FutureDate,
    MustBePositive,
    WrongSign,
    GoesWithAnother,
    OutOfOrder,
    DoesNotAddUp;

    val code: String = name.replace(Regex("(?<=[a-z])(?=[A-Z])"), "-").lowercase()
}

/** Where something is wrong, and what kind of thing. Never what was there. */
data class DocumentProblem(val at: String, val code: ProblemCode)

/** The types of documents a bot can send, by their name in the format. */
enum class BotDocumentType(val key: String) {
    Entries("entries"),
    Statement("statement"),
    Payslip("payslip"),
    Loan("loan"),
    Saving("saving")
}

sealed interface BotDocumentRead {
    /** [fields] follow the format, so what's needed is there and written right. */
    class Read(val type: BotDocumentType, val fields: JsonObject) : BotDocumentRead

    data class Refused(val problems: List<DocumentProblem>) : BotDocumentRead

    /** It's of a version that this app doesn't know yet. */
    data object Newer : BotDocumentRead

    data object Unreadable : BotDocumentRead
}

/**
 * Checks documents by the format's [schema], which the mailbox checks them by too. They're checked
 * again here as the mailbox is out of the phone's hands. The files in `mailbox/examples` keep the
 * two checks alike.
 */
class DocumentFormat(schema: String) {
    private val rules = Json.parseToJsonElement(schema).fields()["\$defs"].fields()

    /** The inbox and an import may read at the same time. */
    private val patterns = ConcurrentHashMap<String, Regex>()

    /** Reads what was sealed for the phone. [today] is where the user is. */
    fun read(bytes: ByteArray, today: LocalDate): BotDocumentRead {
        if (bytes.size > MAX_DOCUMENT_BYTES) return BotDocumentRead.Unreadable
        val text = bytes.decodeToString()
        if (depthOf(text) > MAX_DEPTH) return BotDocumentRead.Unreadable
        val envelope = try {
            Json.parseToJsonElement(text) as? JsonObject
        } catch (_: SerializationException) {
            null
        }
        if (envelope?.string("format") != FORMAT) return BotDocumentRead.Unreadable
        val version = (envelope["version"] as? JsonPrimitive)?.content
        if (version != VERSION) return BotDocumentRead.Newer
        val document = envelope["document"] ?: return BotDocumentRead.Unreadable
        val problems = check(document, today)
        if (problems.isNotEmpty()) return BotDocumentRead.Refused(problems)
        val fields = document.fields()
        val type = BotDocumentType.entries.first { it.key == fields.string("type") }
        return BotDocumentRead.Read(type, fields)
    }

    /** All that's wrong with a [document], or nothing. */
    fun check(document: JsonElement, today: LocalDate): List<DocumentProblem> {
        if (document !is JsonObject) return listOf(DocumentProblem("", WrongType))
        val type = document["type"] ?: return listOf(DocumentProblem("type", Missing))
        val known = BotDocumentType.entries.firstOrNull { it.key == type.text() }
            ?: return listOf(DocumentProblem("type", NotAllowed))
        val checking = Checking(today)
        checking.check(document, rules.getValue(known.key).fields(), "")
        if (checking.problems.isEmpty()) checking.together(known, document)
        return checking.problems
    }

    private inner class Checking(today: LocalDate) {
        val problems = mutableListOf<DocumentProblem>()

        /** The mailbox goes by UTC, and it may be tomorrow there already. */
        private val lastDay = today.plusDays(1).toString()

        fun add(at: String, code: ProblemCode) {
            if (problems.size < MAX_PROBLEMS) problems += DocumentProblem(at, code)
        }

        fun check(value: JsonElement, given: JsonObject, at: String) {
            val rule = given.string("\$ref")
                ?.let { rules.getValue(it.removePrefix("#/\$defs/")).fields() } ?: given
            rule.string("const")?.let {
                if (value.text() != it) add(at, NotAllowed)
                return
            }
            when (rule.string("type")) {
                "string" -> checkText(value, rule, at)

                "integer" -> {
                    val number = (value as? JsonPrimitive)?.takeIf { !it.isString }
                        ?.content?.takeIf { INTEGER.matches(it) }
                    when {
                        number == null -> add(at, WrongType)

                        (number.toLongOrNull() ?: Long.MAX_VALUE) !in
                            rule.limit("minimum")..rule.limit("maximum") -> add(at, OutOfRange)
                    }
                }

                "boolean" -> {
                    val isBoolean = value is JsonPrimitive && !value.isString &&
                        value.content in BOOLEANS
                    if (!isBoolean) add(at, WrongType)
                }

                "array" -> when {
                    value !is JsonArray -> add(at, WrongType)

                    value.size < (rule.number("minItems") ?: 0) -> add(at, TooFew)

                    value.size > rule.limit("maxItems") -> add(at, TooMany)

                    else -> value.forEachIndexed { index, item ->
                        check(item, rule.getValue("items").fields(), "$at[$index]")
                    }
                }

                "object" -> checkFields(value, rule, at)

                else -> error("The schema has a rule this doesn't know")
            }
        }

        private fun checkText(value: JsonElement, rule: JsonObject, at: String) {
            val text = value.text() ?: return add(at, WrongType)
            (rule["enum"] as? JsonArray)?.let { allowed ->
                if (allowed.none { it.text() == text }) add(at, NotAllowed)
                return
            }
            val pattern = rule.string("pattern")
            when {
                text.shown().isEmpty() -> add(at, Blank)

                text.length > (rule.number("maxLength") ?: Long.MAX_VALUE) -> add(at, TooLong)

                pattern != null &&
                    !patterns.getOrPut(pattern) { Regex(pattern.exact()) }.matches(text) ->
                    add(at, BadFormat)

                rule.string("format") == "date" && !text.isRealDay() -> add(at, ImpossibleDate)

                // A month is over the same way: as text, 2026-12 comes before 2026-12-31.
                rule["x-notFuture"] != null && text > lastDay -> add(at, FutureDate)
            }
        }

        private fun checkFields(value: JsonElement, rule: JsonObject, at: String) {
            if (value !is JsonObject) return add(at, WrongType)
            val prefix = if (at.isEmpty()) "" else "$at."
            (rule["required"] as? JsonArray).orEmpty().mapNotNull { it.text() }
                .filter { it !in value }.forEach { add(prefix + it, Missing) }
            val known = rule.getValue("properties").fields()
            value.forEach { [name, item] ->
                val own = known[name]
                if (own != null) {
                    check(item, own.fields(), prefix + name)
                } else {
                    val shown = name.replace(ODD_IN_NAME, "?").take(MAX_NAME_SHOWN)
                    add(prefix + shown, UnknownField)
                }
            }
        }

        /** What fields say of one another, in a [document] that follows the schema. */
        fun together(type: BotDocumentType, document: JsonObject) = when (type) {
            BotDocumentType.Entries -> document.list("entries").forEachIndexed { index, entry ->
                val at = "entries[$index]."
                val amounts = ENTRY_AMOUNTS.filter { it in entry }
                if (amounts.isEmpty()) add(at + ENTRY_AMOUNTS[0], Missing)
                amounts.filter { entry.minor(it) == 0L }.forEach { add(at + it, MustBePositive) }
            }

            BotDocumentType.Statement -> statement(document)

            BotDocumentType.Payslip ->
                if (document.minor("gross") == 0L) add("gross", MustBePositive) else Unit

            BotDocumentType.Loan -> {
                pair(document, "", "schedule", "scheduleOpening")
                val schedule = document.list("schedule")
                val by = if (schedule.any { "date" in it }) "date" else "number"
                val lacking = schedule.indexOfFirst { by !in it }
                if (lacking >= 0) add("schedule[$lacking].$by", Missing)
                if (lacking < 0) goUp(schedule, "schedule", by)
                Unit
            }

            BotDocumentType.Saving ->
                goUp(document.list("history"), "history", "date", before = document.string("date"))
        }

        private fun statement(document: JsonObject) {
            val from = document.string("from")
            val to = document.string("to")
            if (from != null && to != null && from > to) add("to", OutOfOrder)
            var sum = 0L
            var isOneCurrency = true
            document.list("transactions").forEachIndexed { index, txn ->
                val at = "transactions[$index]."
                val amount = txn.minor("amount") ?: 0
                pair(txn, at, "originalAmount", "originalCurrency")
                pair(txn, at, "installment", "installments")
                val part = txn.number("installment")
                val parts = txn.number("installments")
                if (part != null && parts != null && part > parts) {
                    add("${at}installment", OutOfRange)
                }
                val original = txn.minor("originalAmount") ?: 0
                if ((original < 0 && amount > 0) || (original > 0 && amount < 0)) {
                    add("${at}originalAmount", WrongSign)
                }
                val currency = txn.string("currency")
                if (currency != null && currency != document.string("currency")) {
                    isOneCurrency = false
                }
                sum += amount
            }
            val opening = document.minor("opening")
            val closing = document.minor("closing")
            if (isOneCurrency && opening != null && closing != null && opening + sum != closing) {
                add("closing", DoesNotAddUp)
            }
        }

        private fun pair(item: JsonObject, at: String, one: String, other: String) {
            if ((one in item) != (other in item)) {
                add(at + if (one in item) one else other, GoesWithAnother)
            }
        }

        /** Days or numbers, each after the last one, and all [before] a day if one is given. */
        private fun goUp(items: List<JsonObject>, at: String, by: String, before: String? = null) {
            var last: String? = null
            items.forEachIndexed { index, item ->
                // As text, days are in order when they are, and so are numbers of one length.
                val one = item.string(by) ?: item.number(by).toString().padStart(NUMBER_LENGTH, '0')
                val isLate = before != null && one >= before
                if (isLate || last?.let { one <= it } == true) add("$at[$index].$by", OutOfOrder)
                last = one
            }
        }
    }
}

/** The one format this app knows, which is packaged with it. */
fun Context.documentFormat(): DocumentFormat =
    DocumentFormat(assets.open("format.schema.json").bufferedReader().use { it.readText() })

/** How far lists and objects go into one another, told without reading them into one another. */
internal fun depthOf(json: String): Int {
    var depth = 0
    var deepest = 0
    var isText = false
    var index = 0
    while (index < json.length) {
        when (json[index]) {
            '\\' -> if (isText) index++
            '"' -> isText = !isText
            '{', '[' -> if (!isText) deepest = maxOf(deepest, ++depth)
            '}', ']' -> if (!isText) depth--
        }
        index++
    }
    return deepest
}

private val ENTRY_AMOUNTS = listOf("amount", "grossAmount", "netAmount")
private val BOOLEANS = setOf("true", "false")
private val INTEGER = Regex("-?[0-9]{1,18}")
private val ODD_IN_NAME = Regex("[^A-Za-z0-9_-]")

/**
 * Characters that don't show, which could hide a text from the user that a model reads later, or
 * that turn the text around them. The same as the mailbox has.
 */
private val HIDDEN = Regex(
    "[\\u0000-\\u001F\\u007F-\\u009F\\u00AD\\u034F\\u061C\\u115F\\u1160\\u17B4\\u17B5" +
        "\\u180B-\\u180F\\u200B-\\u200F\\u2028-\\u202E\\u2060-\\u206F\\u2800\\u3164" +
        "\\uFE00-\\uFE0F\\uFEFF\\uFFA0\\uFFF0-\\uFFFB\\x{E0000}-\\x{E0FFF}]"
)

private val BREAKS = Regex("[\\t\\n\\r\\u2028\\u2029\\u00A0]+")

/** What can be seen of a text, on one line. */
fun String.shown(): String = replace(BREAKS, " ").replace(HIDDEN, "").trim()

/** In Kotlin, `$` also matches before a last line break. A whole match has no need of either. */
private fun String.exact(): String = removePrefix("^").removeSuffix("$")

private fun String.isRealDay(): Boolean = try {
    LocalDate.parse(this)
    true
} catch (_: DateTimeParseException) {
    false
}

private fun JsonElement?.fields(): JsonObject = this as? JsonObject ?: JsonObject(emptyMap())

private fun JsonElement.text(): String? = (this as? JsonPrimitive)?.takeIf { it.isString }?.content

private fun JsonObject.limit(name: String): Long = number(name) ?: 0

/** A field that's a text, as it was sent. */
fun JsonObject.string(name: String): String? = this[name]?.text()

fun JsonObject.number(name: String): Long? =
    (this[name] as? JsonPrimitive)?.takeIf { !it.isString }?.content?.toLongOrNull()

fun JsonObject.isTrue(name: String): Boolean = (this[name] as? JsonPrimitive)?.content == "true"

/** The objects in a list, or none when it isn't there. */
fun JsonObject.list(name: String): List<JsonObject> =
    (this[name] as? JsonArray).orEmpty().filterIsInstance<JsonObject>()

/** An amount in whole agorot or cents, of a document that was checked. */
fun JsonObject.minor(name: String): Long? = string(name)?.let {
    BigDecimal(it).movePointRight(2).longValueExact()
}
