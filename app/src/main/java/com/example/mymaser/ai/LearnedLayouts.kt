package com.example.mymaser.ai

import com.example.mymaser.currency.SupportedCurrency
import com.example.mymaser.settings.MaserBasis
import java.security.MessageDigest
import java.time.LocalDate
import java.time.YearMonth
import kotlin.math.abs
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull

/** What a document's amount is. A payslip's pay is only read for a user who counts that one. */
enum class LearnedAmount { Paid, Gross, Net }

/** Where a value is, seen from its label: in the same text, to one side of it, or under it. */
enum class LabelSide { Same, Left, Right, Under }

/** The value beside [label], a hash. In the label's own text it's the number at [index]. */
data class ValuePlace(val label: String, val side: LabelSide, val index: Int = 0)

/**
 * Where one organisation's documents print what an entry needs, learned from one Gemini read and the
 * user confirmed. Words of the document are kept only as hashes, and none of its amounts, dates or
 * numbers are. A value printed in several places has them all, as long as each document agreed.
 */
data class LearnedLayout(
    val isDonation: Boolean,
    val amountIs: LearnedAmount,
    /** The organisation's name as printed, a hash, and how many letters it has. */
    val name: String,
    val nameLength: Int,
    val currency: String?,
    /** All currencies on the page, so a receipt in another one isn't taken for the same. */
    val currenciesShown: Set<String>,
    val taxCredit: Boolean,
    /** The page's own words, all of which another document needs to be read the same way. */
    val words: Set<String>,
    val amount: Set<ValuePlace>,
    val date: Set<ValuePlace> = emptySet(),
    /** Only for a payslip without a [date]. */
    val payMonth: Set<ValuePlace> = emptySet(),
    val receipt: Set<ValuePlace> = emptySet(),
    /** Tells the same document read twice from two that agree. */
    val lastDocument: String,
    val confirmations: Int = 1
) {
    val isTrusted get() = confirmations >= TRUSTED_AFTER

    fun suits(basis: MaserBasis) = when (amountIs) {
        LearnedAmount.Paid -> true
        LearnedAmount.Gross -> basis == MaserBasis.Gross
        LearnedAmount.Net -> basis == MaserBasis.Net
    }

    private fun isAbout(other: LearnedLayout) =
        isDonation == other.isDonation && amountIs == other.amountIs && name == other.name

    /** Leaves only what this and a [newer] document agree on; null when that isn't enough. */
    private fun confirmedBy(newer: LearnedLayout): LearnedLayout? {
        val isSameKind = isAbout(newer) && currency == newer.currency &&
            currenciesShown == newer.currenciesShown && taxCredit == newer.taxCredit
        if (!isSameKind) return null
        if (lastDocument == newer.lastDocument) return this

        fun shared(places: (LearnedLayout) -> Set<ValuePlace>): Set<ValuePlace>? {
            val both = places(this) intersect places(newer)
            return both.takeIf {
                it.isNotEmpty() || (places(this).isEmpty() && places(newer).isEmpty())
            }
        }
        return copy(
            words = (words intersect newer.words).takeIf { it.size >= MIN_WORDS } ?: return null,
            amount = shared { it.amount } ?: return null,
            date = shared { it.date } ?: return null,
            payMonth = shared { it.payMonth } ?: return null,
            receipt = shared { it.receipt } ?: return null,
            lastDocument = newer.lastDocument,
            confirmations = confirmations + 1
        )
    }

    companion object {
        /** The [stored] layouts once the user confirmed what [seen] is from. */
        internal fun learning(
            stored: List<LearnedLayout>,
            seen: LearnedLayout
        ): List<LearnedLayout> {
            stored.forEachIndexed { index, layout ->
                layout.confirmedBy(seen)?.let {
                    return stored.filterIndexed { other, _ -> other != index } + it
                }
            }
            return (stored + seen).takeLast(MAX_LAYOUTS)
        }

        /** Without any layout that may have read a document the way [wrong] did. */
        internal fun forgetting(
            stored: List<LearnedLayout>,
            wrong: LearnedLayout
        ): List<LearnedLayout> = stored.filterNot { it.isAbout(wrong) }
    }
}

/** What saving a reviewed entry says about the layout it was read with. */
data class LayoutLesson(val layout: LearnedLayout, val wasRight: Boolean, val wasOnPhone: Boolean)

/** A wrong reading by Gemini teaches nothing; a wrong one by the phone undoes what it learned. */
internal fun List<LearnedLayout>.after(lessons: List<LayoutLesson>): List<LearnedLayout> =
    lessons.fold(this) { layouts, lesson ->
        when {
            lesson.wasRight && !lesson.wasOnPhone ->
                LearnedLayout.learning(layouts, lesson.layout)

            !lesson.wasRight && lesson.wasOnPhone ->
                LearnedLayout.forgetting(layouts, lesson.layout)

            // One still in use is the last to make room for others.
            lesson.layout in layouts -> layouts - lesson.layout + lesson.layout

            else -> layouts
        }
    }

/** The first document teaches a layout, and the second has to agree with it. */
private const val TRUSTED_AFTER = 2
private const val MAX_LAYOUTS = 50
private const val MAX_WORDS = 60

/** Many times a receipt or payslip. A long statement takes too long to look through. */
private const val MAX_CELLS = 2_000

/** Fewer words in common don't show that two documents have the same layout. */
private const val MIN_WORDS = 3
private const val MIN_NAME_LENGTH = 3

/** How far under its label a value can be, in points. */
private const val UNDER = 40f

/** The same organisation may print these in the layout of its receipts. */
internal val NOT_FINAL =
    Regex("מבוטל|בוטל|טיוטה|(?i:\\b(?:cancel(?:l?ed)?|void|draft|refund(?:ed)?)\\b)")

/** Money given back may be printed as below zero: `-75.50`, `₪-75`, `₪75-`, `75.50-`, `(₪75)`. */
private val NEGATIVE = run {
    val dash = "[-−–]"
    val currency = "(?:[₪$€£]|ש[\"״']?ח(?!\\p{L}))"
    val decimals = "\\d[\\d,]*\\.\\d{2}(?!\\d)"
    val before = "(?<![\\p{L}\\p{N}])$dash"
    val whole = "$currency ?\\d[\\d,]*|\\d[\\d,]* ?$currency"
    Regex(
        "$before$decimals|$before ?$currency ?\\d|$before\\d[\\d,.]* ?$currency|" +
            "[₪$€£] ?$dash ?\\d|$decimals$dash(?!\\d)|" +
            "\\((?:$currency ?)?$decimals(?: ?$currency)?\\)|" +
            "(?:$whole)$dash(?!\\d)|\\((?:$whole)\\)"
    )
}

private val CURRENCY_WORD =
    Regex("(?<!\\p{L})(?:ש[\"״']?ח|(?i:nis|ils|usd|eur|gbp))(?!\\p{L})|[₪$€£]")

private val MONTH_WORD = MONTH_NAMES.keys.sortedByDescending { it.length }.joinToString("|")

/** `November 2026`, `8 November 2026` or `November 8, 2026`, in either language. */
private val WRITTEN_DATE = Regex(
    "(?<![\\p{L}\\d])(?:(\\d{1,2}) )?ב?(?i:($MONTH_WORD))(?: (\\d{1,2}))?,? (20\\d{2})(?!\\d)"
)
private val VALUE = Regex(
    "${WRITTEN_DATE.pattern}|(?:[A-Za-z]+-?)?\\d[\\dA-Za-z]*(?:[.,:/-][\\dA-Za-z]+)*"
)

/** Printed text with its numbers and dates taken out, so it's the same in every document. */
private class PrintedText(val cell: PdfCell) {
    val values: List<String> = VALUE.findAll(cell.text).map { it.value }.toList()
    private val words =
        cell.text.replace(VALUE, "#").replace(CURRENCY_WORD, " ").lowercase()
            .filter { it.isLetter() || it == '#' }

    /** Null for a value alone, such as "₪180". */
    val label: String? = words.takeIf { text -> text.count(Char::isLetter) >= 2 }?.let(::hashOf)
    val value: String? = values.singleOrNull()?.takeIf { label == null }
    val isEmpty = label == null && values.isEmpty()
}

/** 48 bits: enough to tell a page's words apart, and too little to say what they were. */
private fun hashOf(text: String): String = MessageDigest.getInstance("SHA-256")
    .digest(text.toByteArray()).take(6).joinToString("") { "%02x".format(it) }

private fun lettersOf(text: String) = text.lowercase().filter(Char::isLetterOrDigit)

/** The part of a text on the page whose letters have this [hash] and [length]. */
private fun List<PdfCell>.findName(hash: String, length: Int): String? = firstNotNullOfOrNull {
    val words = it.text.split(' ')
    words.indices.firstNotNullOfOrNull { start ->
        (start + 1..words.size).map { end -> words.subList(start, end).joinToString(" ") }
            .firstOrNull { part ->
                val letters = lettersOf(part)
                letters.length == length && hashOf(letters) == hash
            }
    }
}?.trim(',', ':', '-', ' ')

private fun List<PdfCell>.currencies(): Set<String> = flatMapTo(mutableSetOf()) { cell ->
    CURRENCY_WORD.findAll(cell.text).mapNotNull {
        normalizeCurrency(it.value.replace('\'', '"'))
    }
}

private class PrintedPage(val cells: List<PdfCell>) {
    val texts = cells.map(::PrintedText).filterNot { it.isEmpty }
    val words = texts.mapNotNullTo(linkedSetOf()) { it.label }.take(MAX_WORDS).toSet()

    private fun leftOf(text: PrintedText) = texts
        .filter { it.cell.isOnLineOf(text.cell) && it.cell.right <= text.cell.left }
        .maxByOrNull { it.cell.right }

    private fun rightOf(text: PrintedText) = texts
        .filter { it.cell.isOnLineOf(text.cell) && it.cell.left >= text.cell.right }
        .minByOrNull { it.cell.left }

    private fun columnOf(text: PrintedText) = texts.filter {
        it.cell.page == text.cell.page && !it.cell.isOnLineOf(text.cell) &&
            it.cell.left < text.cell.right && it.cell.right > text.cell.left
    }

    private fun under(text: PrintedText) = columnOf(text)
        .filter { it.cell.y > text.cell.y && it.cell.y - text.cell.y < UNDER }
        .minByOrNull { it.cell.y }

    private fun above(text: PrintedText) = columnOf(text).filter { it.cell.y < text.cell.y }
        .maxByOrNull { it.cell.y }

    /** What's in [place], or null when its label is missing or printed more than once. */
    fun <T : Any> read(place: ValuePlace, parse: (String) -> T?): T? {
        val label = texts.singleOrNull { it.label == place.label } ?: return null
        val value = when (place.side) {
            LabelSide.Same -> return label.values.getOrNull(place.index)?.let(parse)
            LabelSide.Left -> leftOf(label)
            LabelSide.Right -> rightOf(label)
            LabelSide.Under -> under(label)
        }
        val found = value?.value?.let(parse) ?: return null
        // A column that goes on has several entries, or a total that isn't the first of them.
        val next = if (place.side == LabelSide.Under) under(value)?.value?.let(parse) else null
        return found.takeIf { next == null || next == found }
    }

    /** All the places where [read] finds [wanted]. */
    fun <T : Any> placesOf(wanted: T, parse: (String) -> T?): Set<ValuePlace> = texts
        .flatMap { text ->
            val inText = text.values.indices.mapNotNull { index ->
                text.label?.let { ValuePlace(it, LabelSide.Same, index) }
            }
            val beside = if (text.value == null) {
                emptyList()
            } else {
                listOfNotNull(
                    rightOf(text)?.label?.let { ValuePlace(it, LabelSide.Left) },
                    leftOf(text)?.label?.let { ValuePlace(it, LabelSide.Right) },
                    above(text)?.label?.let { ValuePlace(it, LabelSide.Under) }
                )
            }
            inText + beside
        }
        .filterTo(mutableSetOf()) { read(it, parse) == wanted }

    /** The value all of [places] give, or null when any of them is missing or differs. */
    fun <T : Any> agreed(places: Set<ValuePlace>, parse: (String) -> T?): T? =
        places.map { read(it, parse) }.distinct().singleOrNull()
}

private fun amountOf(text: String): Double? =
    text.takeIf { AMOUNT.matches(it) }?.let(::amountIn)?.takeIf { it > 0 }

private fun dateOf(text: String): LocalDate? {
    val [day, month, dayAfter, year] =
        WRITTEN_DATE.matchEntire(text)?.destructured ?: return parseDate(text)
    val dayOfMonth = (day + dayAfter).toIntOrNull() ?: return null
    return parseDate("$dayOfMonth/${MONTH_NAMES[month.lowercase()]}/$year")
}

private fun monthOf(text: String): YearMonth? {
    val [day, month, dayAfter, year] =
        WRITTEN_DATE.matchEntire(text)?.destructured ?: return parseYearMonth(text)
    val number = MONTH_NAMES[month.lowercase()] ?: return null
    return if ((day + dayAfter).isEmpty()) YearMonth.of(year.toInt(), number) else null
}

private fun receiptOf(text: String): String? = receiptKey(text).takeIf { it.isNotEmpty() }

/** Leaves a document to Gemini when words on it could mean it isn't what it looks like. */
private fun List<PdfCell>.isDoubtful(isDonation: Boolean) = any {
    NOT_FINAL.containsMatchIn(it.text) ||
        (isDonation && (MAYBE_DUES.containsMatchIn(it.text) || NEGATIVE.containsMatchIn(it.text)))
}

/**
 * The layout of a document Gemini found one [entry] in, to learn once the user confirms it. Null
 * when not everything the entry needs is printed where another document would have it too.
 */
internal fun layoutOf(
    cells: List<PdfCell>,
    entry: DocumentEntry,
    basis: MaserBasis
): LearnedLayout? {
    if (cells.size !in 1..MAX_CELLS || cells.isDoubtful(entry.isDonation)) return null
    val amount = entry.countedAmount(basis) ?: return null
    val name = lettersOf(entry.name)
    if (name.length < MIN_NAME_LENGTH || cells.findName(hashOf(name), name.length) == null) {
        return null
    }
    val page = PrintedPage(cells)
    val payMonth = entry.payMonth.takeIf { entry.date == null && !entry.isDonation }
    val receipt = if (entry.isDonation) receiptNumber(entry.receipt) else null
    val layout = LearnedLayout(
        isDonation = entry.isDonation,
        amountIs = entry.amountIs(amount, basis) ?: return null,
        name = hashOf(name),
        nameLength = name.length,
        currency = normalizeCurrency(entry.currency),
        currenciesShown = cells.currencies(),
        taxCredit = entry.isDonation && entry.taxCredit,
        words = page.words,
        amount = page.placesOf(amount, ::amountOf),
        date = entry.date?.let { page.placesOf(it, ::dateOf) }.orEmpty(),
        payMonth = payMonth?.let { page.placesOf(it, ::monthOf) }.orEmpty(),
        receipt = receipt?.let { page.placesOf(receiptKey(it), ::receiptOf) }.orEmpty(),
        lastDocument = hashOf(cells.joinToString("\n") { it.text })
    )
    val hasAll = layout.words.size >= MIN_WORDS && layout.amount.isNotEmpty() &&
        (layout.date.isNotEmpty() || layout.payMonth.isNotEmpty()) &&
        (receipt == null || layout.receipt.isNotEmpty())
    return layout.takeIf { hasAll }
}

private fun DocumentEntry.amountIs(amount: Double, basis: MaserBasis): LearnedAmount? {
    val isGross = gross != null && abs(gross - amount) < ROUNDING
    val isNet = net != null && abs(net - amount) < ROUNDING
    return when {
        isDonation -> LearnedAmount.Paid

        isGross && isNet ->
            if (basis == MaserBasis.Gross) LearnedAmount.Gross else LearnedAmount.Net

        isGross -> LearnedAmount.Gross

        isNet -> LearnedAmount.Net

        // It's a payslip, and which of its amounts this is isn't known.
        gross != null || net != null || payMonth != null -> null

        else -> LearnedAmount.Paid
    }
}

/**
 * The entry of a document one of the trusted [layouts] fits, or null. It's left to Gemini when a
 * label is missing or repeated, when places that should agree don't, or when two layouts differ.
 */
internal fun readLearnedDocument(
    cells: List<PdfCell>,
    layouts: List<LearnedLayout>
): DocumentEntry? {
    val trusted = layouts.filter { it.isTrusted }
    if (trusted.isEmpty() || cells.size !in 1..MAX_CELLS) return null
    val page = PrintedPage(cells)
    val entries =
        trusted.mapNotNull { if (cells.isDoubtful(it.isDonation)) null else page.entry(it) }
    return entries.takeIf { found -> found.distinctBy { it.copy(layout = null) }.size == 1 }
        ?.first()
}

private fun PrintedPage.entry(layout: LearnedLayout): DocumentEntry? {
    val allWords = texts.mapNotNull { it.label }.toSet()
    if (!allWords.containsAll(layout.words)) return null
    if (cells.currencies() != layout.currenciesShown) return null
    val name = cells.findName(layout.name, layout.nameLength) ?: return null
    val amount = agreed(layout.amount, ::amountOf) ?: return null
    val date = agreed(layout.date, ::dateOf)
    val payMonth = agreed(layout.payMonth, ::monthOf)
    if (date == null && payMonth == null) return null
    // Which receipt it is goes by its key, and the entry has the number as printed.
    val isSameReceipt = agreed(layout.receipt, ::receiptOf) != null
    if (layout.receipt.isNotEmpty() && !isSameReceipt) return null
    return DocumentEntry(
        isDonation = layout.isDonation,
        name = name,
        amount = amount.takeIf { layout.amountIs == LearnedAmount.Paid },
        gross = amount.takeIf { layout.amountIs == LearnedAmount.Gross },
        net = amount.takeIf { layout.amountIs == LearnedAmount.Net },
        currency = layout.currency,
        date = date,
        payMonth = payMonth,
        taxCredit = layout.taxCredit,
        receipt = layout.receipt.firstNotNullOfOrNull { read(it) { text -> text } },
        layout = layout
    )
}

private const val LAYOUTS_VERSION = 1

internal fun layoutsToJson(layouts: List<LearnedLayout>): String = JsonObject(
    mapOf(
        "version" to JsonPrimitive(LAYOUTS_VERSION),
        "layouts" to JsonArray(layouts.map { it.toJson() })
    )
).toString()

/** Empty when [json] is another version's or damaged, as they're only learned again. */
internal fun layoutsFromJson(json: String?): List<LearnedLayout> {
    if (json.isNullOrEmpty()) return emptyList()
    val stored = try {
        Json.parseToJsonElement(json) as? JsonObject
    } catch (_: IllegalArgumentException) {
        null
    }
    if ((stored?.get("version") as? JsonPrimitive)?.intOrNull != LAYOUTS_VERSION) {
        return emptyList()
    }
    return (stored["layouts"] as? JsonArray).orEmpty()
        .mapNotNull { (it as? JsonObject)?.toLayout() }
}

private fun LearnedLayout.toJson() = JsonObject(
    mapOf(
        "isDonation" to JsonPrimitive(isDonation),
        "amountIs" to JsonPrimitive(amountIs.name),
        "name" to JsonPrimitive(name),
        "nameLength" to JsonPrimitive(nameLength),
        "currency" to (currency?.let(::JsonPrimitive) ?: JsonNull),
        "currenciesShown" to JsonArray(currenciesShown.map(::JsonPrimitive)),
        "taxCredit" to JsonPrimitive(taxCredit),
        "words" to JsonArray(words.map(::JsonPrimitive)),
        "amount" to amount.toJson(),
        "date" to date.toJson(),
        "payMonth" to payMonth.toJson(),
        "receipt" to receipt.toJson(),
        "lastDocument" to JsonPrimitive(lastDocument),
        "confirmations" to JsonPrimitive(confirmations)
    )
)

/** Each place as `label:side:index`. */
private fun Set<ValuePlace>.toJson() =
    JsonArray(map { JsonPrimitive("${it.label}:${it.side.name}:${it.index}") })

private fun JsonObject.toLayout(): LearnedLayout? {
    fun value(key: String) = (this[key] as? JsonPrimitive)?.contentOrNull

    fun flag(key: String) = (this[key] as? JsonPrimitive)?.booleanOrNull

    fun number(key: String) = (this[key] as? JsonPrimitive)?.intOrNull

    fun texts(key: String): Set<String>? = (this[key] as? JsonArray)
        ?.map { (it as? JsonPrimitive)?.contentOrNull ?: return null }?.toSet()

    fun places(key: String): Set<ValuePlace>? = texts(key)?.map { text ->
        val parts = text.split(':').takeIf { it.size == 3 } ?: return null
        ValuePlace(
            label = parts[0],
            side = LabelSide.entries.firstOrNull { it.name == parts[1] } ?: return null,
            index = parts[2].toIntOrNull() ?: return null
        )
    }?.toSet()

    return LearnedLayout(
        isDonation = flag("isDonation") ?: return null,
        amountIs = LearnedAmount.entries.firstOrNull { it.name == value("amountIs") }
            ?: return null,
        name = value("name") ?: return null,
        nameLength = number("nameLength") ?: return null,
        currency = SupportedCurrency.fromCode(value("currency"))?.code,
        currenciesShown = texts("currenciesShown") ?: return null,
        taxCredit = flag("taxCredit") ?: return null,
        words = texts("words") ?: return null,
        amount = places("amount")?.takeIf { it.isNotEmpty() } ?: return null,
        date = places("date") ?: return null,
        payMonth = places("payMonth") ?: return null,
        receipt = places("receipt") ?: return null,
        lastDocument = value("lastDocument") ?: return null,
        confirmations = number("confirmations") ?: return null
    )
}
