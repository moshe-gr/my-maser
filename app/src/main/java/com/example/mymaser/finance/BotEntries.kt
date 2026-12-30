package com.example.mymaser.finance

import com.example.mymaser.ai.reading.DocumentEntry
import com.example.mymaser.ai.reading.ExtractedEntry
import com.example.mymaser.ai.reading.toExtracted
import com.example.mymaser.core.usableAmount
import com.example.mymaser.document.isTrue
import com.example.mymaser.document.list
import com.example.mymaser.document.shown
import com.example.mymaser.document.string
import com.example.mymaser.finance.statement.withoutLongNumbers
import com.example.mymaser.preferences.MaserBasis
import java.time.LocalDate
import java.time.YearMonth
import kotlinx.serialization.json.JsonObject

/** Long enough for all that's worth reading again; what Muse sends may be far longer. */
private const val MAX_NOTE = 1000

/** What the tax authority knows an organisation by, which is public. A person's begins otherwise. */
private val ORGANISATION = Regex("5\\d{8}")

/** An income or donation that a bot sent. What the app has no field for goes into its [note]. */
data class BotEntry(val entry: ExtractedEntry, val note: String)

/**
 * A checked `entries` as the review takes them. [organisationNumber] says what such a number is, in
 * the user's language.
 */
internal fun JsonObject.toEntries(
    basis: MaserBasis,
    today: LocalDate,
    organisationNumber: (String) -> String
): List<BotEntry> = list("entries").mapNotNull { item ->
    val entry = item.toDocumentEntry()
    listOf(entry).toExtracted(basis, entry.currency.orEmpty(), today).singleOrNull()
        ?.let { BotEntry(it, item.toNote(organisationNumber)) }
}

private fun JsonObject.toDocumentEntry(): DocumentEntry {
    fun amount(field: String) = string(field)?.toDoubleOrNull()?.let(::usableAmount)
    return DocumentEntry(
        isDonation = string("kind") == "donation",
        name = string("name")?.shown()?.let(::withoutLongNumbers).orEmpty(),
        amount = amount("amount"),
        gross = amount("grossAmount"),
        net = amount("netAmount"),
        currency = string("currency"),
        date = string("date")?.let(LocalDate::parse),
        payMonth = string("payMonth")?.let(YearMonth::parse),
        taxCredit = isTrue("taxCredit"),
        receipt = string("receiptNumber")?.shown()
    )
}

/** One line each. Notes may reach Gemini with the entry, so no whole account number is in them. */
private fun JsonObject.toNote(organisationNumber: (String) -> String): String {
    fun text(field: String) = string(field)?.shown()?.let(::withoutLongNumbers)
    val lines = listOfNotNull(
        text("purpose"),
        text("paymentMethod"),
        string("organisationNumber")?.shown()
            ?.let { if (ORGANISATION.matches(it)) it else withoutLongNumbers(it) }
            ?.let(organisationNumber)
    ) + list("extra").map { extra ->
        val label = extra.string("label").orEmpty().shown()
        val value = extraValue(label, extra.string("value").orEmpty().shown())
        "${withoutLongNumbers(label)}: $value"
    }
    return lines.joinToString("\n").take(MAX_NOTE)
}
