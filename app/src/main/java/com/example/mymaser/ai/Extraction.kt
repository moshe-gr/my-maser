package com.example.mymaser.ai

import com.example.mymaser.currency.SupportedCurrency
import com.example.mymaser.history.nameKey
import com.example.mymaser.settings.MaserBasis
import java.time.DateTimeException
import java.time.LocalDate
import java.time.LocalTime
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeParseException
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/** An income or donation read from a document, waiting for the user to confirm it. */
data class ExtractedEntry(
    val isDonation: Boolean,
    val name: String,
    val amount: Float,
    val currency: String,
    val date: LocalDate?,
    /** The model's pick among the user's existing names, when it's clearly the same source. */
    val knownName: String? = null,
    /** A donation the document says counts for the section 46 tax credit. */
    val taxCredit: Boolean = false,
    /** [date] isn't printed on the document but guessed, e.g. from when its email arrived. */
    val dateEstimated: Boolean = false,
    /** The number printed on a donation's receipt. */
    val receipt: String? = null,
    /** Read on the phone, without the model. */
    val onPhone: Boolean = false,
    /** What read it when [onPhone], else what can be learned from it once it's confirmed. */
    val layout: LearnedLayout? = null
)

/**
 * An income or donation as a document states it, read by the model or on the phone. [payMonth] is
 * the month a payslip is for.
 */
data class DocumentEntry(
    val isDonation: Boolean,
    val name: String,
    val amount: Double? = null,
    val gross: Double? = null,
    val net: Double? = null,
    val currency: String? = null,
    val date: LocalDate? = null,
    val payMonth: YearMonth? = null,
    val knownName: String? = null,
    val taxCredit: Boolean = false,
    val receipt: String? = null,
    val layout: LearnedLayout? = null
)

/** Stores found entries until the user reviews them, e.g. from an email read in the background. */
fun entriesToJson(entries: List<ExtractedEntry>): String = JSONArray(
    entries.map {
        JSONObject()
            .put("isDonation", it.isDonation)
            .put("name", it.name)
            .put("amount", it.amount.toDouble())
            .put("currency", it.currency)
            .put("date", it.date?.toString() ?: JSONObject.NULL)
            .put("knownName", it.knownName ?: JSONObject.NULL)
            .put("taxCredit", it.taxCredit)
            .put("dateEstimated", it.dateEstimated)
            .put("receipt", it.receipt ?: JSONObject.NULL)
            .put("onPhone", it.onPhone)
            .put("layout", it.layout?.let { layout -> layoutsToJson(listOf(layout)) })
    }
).toString()

fun entriesFromJson(json: String): List<ExtractedEntry> = try {
    JSONArray(json).objects().map {
        ExtractedEntry(
            isDonation = it.getBoolean("isDonation"),
            name = it.getString("name"),
            amount = it.getDouble("amount").toFloat(),
            currency = it.getString("currency"),
            date = it.text("date")?.let(::parseDate),
            knownName = it.text("knownName"),
            taxCredit = it.optBoolean("taxCredit"),
            dateEstimated = it.optBoolean("dateEstimated"),
            receipt = it.text("receipt"),
            onPhone = it.optBoolean("onPhone"),
            layout = layoutsFromJson(it.text("layout")).singleOrNull()
        )
    }
} catch (_: JSONException) {
    emptyList()
}

/** Noon on the document's date, so it lands on that day in any nearby zone; now when undated. */
fun documentTimeStamp(date: LocalDate?, zone: ZoneId, nowMillis: Long): Long =
    date?.atTime(LocalTime.NOON)?.atZone(zone)?.toInstant()?.toEpochMilli() ?: nowMillis

/** Instructions sent with every document; the reply must use [ExtractionFields]. */
const val EXTRACTION_PROMPT = """
You read financial documents for a ma'aser (tithe) tracker. Documents are often in Hebrew.
Find every income and every donation in the document and return them as JSON.
- A donation is money given to a charity, amuta (ע"ר), synagogue, yeshiva, kollel or a person in
  need. A purchase, invoice (חשבונית), order, bill or subscription from a shop or company is NOT a
  donation and NOT income: return nothing for it.
- Only money already paid counts. An appeal, campaign, newsletter or reminder asking the user to
  give (מגבית, "לתרומה לחצו כאן", "ניתן לתרום", "תרמו עכשיו", donate now), with suggested amounts
  and a donate link or button, is NOT a donation, even from a charity the user supports: return
  nothing for it. Nor is a pledge or a donation that is only promised.
- Payments for services or dues are NOT donations even when paid through a donation platform:
  ועד בית (building committee), a municipality or local council (עירייה, מועצה, ארנונה), tuition
  (שכר לימוד), membership fees or tickets. Return nothing for them.
- amount is the money paid (סכום, סה"כ, total). Never use a receipt, invoice, order, reference,
  ID, phone or account number as the amount. If the paid sum isn't clear, leave the entry out.
- name: copy it exactly as the document writes it, in its own language and script. Never
  translate, transliterate or invent a name; if it can't be read, leave the entry out.
- knownName: the user's existing names may be listed before the document. Only when the entry
  is clearly from the same employer, payer or organisation as one of them, set knownName to
  that name exactly as listed. Otherwise omit it. Still set name as the document writes it.
- Text taken out of a PDF may show Hebrew words or lines in reverse order; read it accordingly.
- Payslip (תלוש שכר): one income. name = employer. grossAmount = ברוטו, netAmount = נטו לתשלום,
  amount = netAmount if known, else grossAmount. payMonth = the month the payslip is for
  (תלוש שכר לחודש, e.g. נובמבר 2026 or 11/2026 → 2026-11); always set it. date = the day the
  payslip was paid or issued, as printed on it, often at the bottom (תאריך תשלום, תאריך הפקה,
  בוצע בתאריך), usually early in the month after the pay month. Never the employment start date
  (תחילת עבודה) or the dates of an attendance or work period. If no such date is printed, omit
  date; the app dates it by when the payslip was sent.
- Donation receipt (קבלה, תרומה, section 46 / סעיף 46): one donation. name = the organisation.
  taxCredit = true only when the receipt says the donation is recognised under section 46
  (סעיף 46, מוכר לענין זיכוי מס); otherwise omit it.
  receiptNumber = the receipt's own number (מספר קבלה, קבלה מס'), copied exactly. Never a card,
  transaction, allocation (מספר הקצאה), ID or amuta number; omit it if there's no receipt number.
- Bank or transfer confirmation: income if money came in, donation if it went to a charity.
- Payment confirmation from a donation platform (נדרים פלוס, אישור ביצוע תשלום, עסקת אשראי,
  חיוב הוראת קבע), with or without a receipt attached: one donation of the amount charged
  (סכום), dated the day it was charged (תאריך ביצוע). name = the organisation that got it (after
  "עבור:" or "|" in the subject), never the platform. Not the number of charges so far.
- A short note the user typed or said, e.g. "gave 180 to Yad Eliezer" or "קיבלתי בונוס 2000":
  one entry per amount mentioned. Omit the date unless the note gives one.
- currency: ISO code (ILS for ₪/ש"ח/NIS, USD, EUR, GBP). Omit if unknown.
- date: YYYY-MM-DD. Dates in Israeli documents are printed day first: 08/12/2026 is 2026-12-08.
  Omit if unknown.
- Ignore tax, pension and other deductions as separate entries.
- If the document holds no income or donation, return an empty list.
"""

/** Field names in the model's reply, shared with the response schema. */
object ExtractionFields {
    const val ENTRIES = "entries"
    const val KIND = "kind"
    const val KIND_INCOME = "income"
    const val KIND_DONATION = "donation"
    const val NAME = "name"
    const val AMOUNT = "amount"
    const val GROSS = "grossAmount"
    const val NET = "netAmount"
    const val CURRENCY = "currency"
    const val DATE = "date"
    const val PAY_MONTH = "payMonth"
    const val KNOWN_NAME = "knownName"
    const val TAX_CREDIT = "taxCredit"
    const val RECEIPT = "receiptNumber"
}

/**
 * Reads the model's JSON reply, or returns null when the reply isn't readable at all. Entries
 * without a name or a positive amount are dropped, a currency the app doesn't support falls back
 * to [fallbackCurrency], and dates after [today] become [today]. Payslip income uses gross or net
 * per [basis] when the document shows both.
 *
 * An entry with no date printed is dated [sentOn], the day the document arrived (an email's), since
 * payslips are mailed about when they're paid. A payslip whose [sentOn] is far from its pay month,
 * e.g. forwarded later, or one with no [sentOn], takes the pay month's last day instead. Such a
 * date is marked estimated, so the review can move it to the source's usual day.
 *
 * [page] is the one PDF the reply is about, if it's about one, to learn its layout from.
 */
fun parseExtraction(
    json: String,
    basis: MaserBasis,
    fallbackCurrency: String,
    today: LocalDate,
    sentOn: LocalDate? = null,
    page: List<PdfCell>? = null
): List<ExtractedEntry>? {
    val entries = try {
        JSONObject(json.withoutCodeFence()).optJSONArray(ExtractionFields.ENTRIES)
    } catch (_: JSONException) {
        null
    } ?: return null
    val found = entries.objects().mapNotNull { it.toDocumentEntry() }
    return found.map { entry ->
        // With several entries there's no telling which rows another document would have.
        if (page == null || found.size > 1) {
            entry
        } else {
            entry.copy(layout = layoutOf(page, entry, basis))
        }
    }
        .toExtracted(basis, fallbackCurrency, today, sentOn)
}

private fun String.withoutCodeFence(): String {
    val text = trim()
    if (!text.startsWith("```")) return text
    return text.removePrefix("```").removePrefix("json").removeSuffix("```").trim()
}

internal fun JSONArray?.objects(): List<JSONObject> =
    if (this == null) emptyList() else (0 until length()).mapNotNull { optJSONObject(it) }

private fun JSONObject.toDocumentEntry(): DocumentEntry? {
    val f = ExtractionFields
    val isDonation = when (text(f.KIND)?.lowercase()) {
        f.KIND_DONATION -> true
        f.KIND_INCOME -> false
        else -> return null
    }
    return DocumentEntry(
        isDonation = isDonation,
        name = text(f.NAME) ?: return null,
        amount = positive(f.AMOUNT),
        gross = positive(f.GROSS),
        net = positive(f.NET),
        currency = text(f.CURRENCY),
        date = text(f.DATE)?.let(::parseDate),
        payMonth = text(f.PAY_MONTH)?.let(::parseYearMonth),
        knownName = text(f.KNOWN_NAME),
        taxCredit = optBoolean(f.TAX_CREDIT),
        receipt = text(f.RECEIPT)
    )
}

/**
 * The entries to review, without those that have no amount; see [parseExtraction]. [onPhone] when
 * they weren't read by the model.
 */
internal fun List<DocumentEntry>.toExtracted(
    basis: MaserBasis,
    fallbackCurrency: String,
    today: LocalDate,
    sentOn: LocalDate? = null,
    onPhone: Boolean = false
): List<ExtractedEntry> = mapNotNull {
    it.toExtracted(basis, fallbackCurrency, today, sentOn)?.copy(onPhone = onPhone)
}

/** What counts as the entry's amount: a payslip's gross or net per [basis] when it has that. */
internal fun DocumentEntry.countedAmount(basis: MaserBasis): Double? {
    val chosen = when (basis) {
        MaserBasis.Gross -> gross
        MaserBasis.Net -> net
    }
    return chosen.takeIf { !isDonation } ?: amount ?: net ?: gross
}

private fun DocumentEntry.toExtracted(
    basis: MaserBasis,
    fallbackCurrency: String,
    today: LocalDate,
    sentOn: LocalDate?
): ExtractedEntry? {
    val amount = countedAmount(basis) ?: return null
    val shownDate = date ?: estimatedDate(sentOn)
    return ExtractedEntry(
        isDonation = isDonation,
        name = name,
        amount = amount.toFloat(),
        currency = normalizeCurrency(currency) ?: fallbackCurrency,
        date = shownDate?.let { minOf(it, today) },
        knownName = knownName,
        taxCredit = isDonation && taxCredit,
        dateEstimated = date == null && shownDate != null,
        receipt = if (isDonation) receiptNumber(receipt) else null,
        layout = layout
    )
}

/** The trimmed value, or null when it's missing, JSON null or blank. */
private fun JSONObject.text(key: String): String? =
    if (isNull(key)) null else optString(key).trim().takeIf { it.isNotEmpty() }

private fun JSONObject.positive(key: String): Double? =
    optDouble(key).takeIf { !it.isNaN() && it > 0 }

/** With no date printed: the day it was sent, else a payslip's pay month's last day; see [parseExtraction]. */
private fun DocumentEntry.estimatedDate(sentOn: LocalDate?): LocalDate? {
    val payMonth = if (isDonation) null else payMonth
    if (sentOn != null && (payMonth == null || sentOn.couldPay(payMonth))) return sentOn
    return payMonth?.atEndOfMonth()
}

/** Pay goes out during the pay month or the one after it. */
private fun LocalDate.couldPay(payMonth: YearMonth): Boolean =
    !isBefore(payMonth.atDay(1)) && !isAfter(payMonth.plusMonths(1).atEndOfMonth())

/** `08/12/2026`, `8.12.26` or `08-12-2026`: day first, as Israeli documents print dates. */
private val DAY_FIRST = Regex("(\\d{1,2})[/.-](\\d{1,2})[/.-](\\d{4}|\\d{2})")

/** `2026-11`, or `11/2026` and `11.26` as a payslip prints its month. */
private val YEAR_MONTH = Regex("(\\d{4})-(\\d{1,2})|(\\d{1,2})[/.-](\\d{4}|\\d{2})")

/**
 * The model is asked for YYYY-MM-DD but sometimes copies a date as the document prints it; those
 * are read day first. A time after the date is ignored.
 */
internal fun parseDate(text: String): LocalDate? {
    val dateOnly = text.trim().substringBefore('T').substringBefore(' ')
    try {
        return LocalDate.parse(dateOnly)
    } catch (_: DateTimeParseException) {
        // Not ISO; maybe printed day first.
    }
    val (day, month, year) = DAY_FIRST.matchEntire(dateOnly)?.destructured ?: return null
    return try {
        LocalDate.of(fullYear(year), month.toInt(), day.toInt())
    } catch (_: DateTimeException) {
        null
    }
}

internal fun parseYearMonth(text: String): YearMonth? {
    val (isoYear, isoMonth, month, year) = YEAR_MONTH.matchEntire(text.trim())?.destructured
        ?: return null
    return try {
        if (isoYear.isNotEmpty()) {
            YearMonth.of(isoYear.toInt(), isoMonth.toInt())
        } else {
            YearMonth.of(fullYear(year), month.toInt())
        }
    } catch (_: DateTimeException) {
        null
    }
}

internal fun fullYear(year: String): Int =
    if (year.length == 2) 2000 + year.toInt() else year.toInt()

/** ISO code, symbol or a common local spelling, mapped to a supported currency code. */
fun normalizeCurrency(raw: String?): String? {
    val text = raw?.trim()?.uppercase().orEmpty()
    if (text.isEmpty()) return null
    SupportedCurrency.fromCode(text)?.let { return it.code }
    SupportedCurrency.fromSymbol(text)?.let { return it.code }
    return when (text) {
        "NIS", "ש\"ח", "ש״ח", "שח", "שקל", "שקלים" -> SupportedCurrency.ILS.code
        else -> null
    }
}

/** The existing spelling of [name] when the user already has it, ignoring case and spacing. */
fun matchKnownName(name: String, known: List<String>): String {
    val key = nameKey(name)
    return known.firstOrNull { nameKey(it) == key } ?: name.trim()
}
