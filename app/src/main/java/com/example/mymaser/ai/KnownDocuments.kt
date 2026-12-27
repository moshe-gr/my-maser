package com.example.mymaser.ai

import com.example.mymaser.finance.statement.looksLikeStatement
import java.time.YearMonth
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * The entries of a document whose layout the app knows, read without the model, or null for any
 * other. Each reader checks what it read against the document's own totals and gives up on any
 * doubt, as the model can still read the document then.
 */
internal fun readKnownDocument(cells: List<PdfCell>): List<DocumentEntry>? =
    readDonationReceipt(cells)?.let(::listOf)
        ?: readTaxReport(cells)?.donations
        ?: readPayslip(cells)?.let(::listOf)

/** The pages of a file that are a known document's own, rather than of something put with it. */
internal fun knownPages(cells: List<PdfCell>, layouts: List<LearnedLayout>): Set<Int> {
    val employer = readPayslip(cells)?.name
    return cells.groupBy { it.page }.filterValues { page ->
        readKnownDocument(page) != null || readLearnedDocument(page, layouts) != null ||
            (employer != null && page.isHeadedBy(employer))
    }.keys
}

private val DATE_OR_AMOUNT = Regex("\\d[.,/-]\\d")

/** Whether [employer] stands over the page: a bank lists it too, beside the salary it paid. */
private fun List<PdfCell>.isHeadedBy(employer: String): Boolean {
    val name = filter { it.text == employer }.minByOrNull { it.y } ?: return false
    val start = filter { it.y < name.y || it.isOnLineOf(name) }
    return start.none { DATE_OR_AMOUNT.containsMatchIn(it.text) } &&
        !looksLikeStatement(start, isPart = true)
}

private const val ILS = "ILS"

/** Less than the smallest coin, for sums of amounts printed with two decimals. */
internal const val ROUNDING = 0.005
internal val AMOUNT = Regex("\\d{1,3}(?:,\\d{3})+(?:\\.\\d{1,2})?|\\d+(?:\\.\\d{1,2})?")
private val SHEKELS = Regex("₪ ?(?:$AMOUNT)|(?:$AMOUNT) ?₪")
private val DATE = Regex("\\d{2}/\\d{2}/\\d{4}")

internal fun amountIn(text: String): Double? =
    AMOUNT.find(text)?.value?.replace(",", "")?.toDoubleOrNull()

private fun shekels(text: String): Double? =
    text.trim().takeIf { SHEKELS.matches(it) }?.let(::amountIn)

private infix fun Double.isSameAs(other: Double) = abs(this - other) < ROUNDING

// Donation receipts made with EasyCount, as Nedarim Plus sends them.

private val RECEIPT_TITLE = Regex("קבלה על תרומה מספר (\\d+)")
private const val RECEIPT_TOTAL = "סה\"כ:"
private const val ALIGNED = 10f

/** Dues paid through a donation platform aren't donations; the model tells them apart. */
internal val MAYBE_DUES = Regex("שכר לימוד|ועד בית|ועד הבית|דמי חבר|ארנונה|כרטיסים")
private val SECTION_46 = Regex("סעיף 46(?!\\d)")
private val RECOGNISED = Regex("^למוסד אישור מס הכנסה לענין תרומות לפי סעיף 46(?!\\d)")

internal fun readDonationReceipt(cells: List<PdfCell>): DocumentEntry? {
    val title = cells.singleOrNull { RECEIPT_TITLE.matches(it.text) } ?: return null
    if (cells.any { it.page != title.page || MAYBE_DUES.containsMatchIn(it.text) }) return null
    if (cells.any { NOT_FINAL.containsMatchIn(it.text) }) return null
    val registered = cells.singleOrNull { it.text.startsWith("עמותה רשומה:") } ?: return null
    val name = cells
        .filter { it.y < registered.y && abs(it.right - registered.right) < ALIGNED }
        .joinToString(" ") { it.text }
    val table = cells.singleOrNull { it.text == "אמצעי תשלום" } ?: return null
    val totalLine = cells.singleOrNull { it.text.startsWith(RECEIPT_TOTAL) } ?: return null
    val total = shekels(totalLine.text.removePrefix(RECEIPT_TOTAL)) ?: return null
    val rows = cells.filter { it.y > table.y && it.y < totalLine.y }
    // Several payments, maybe on different days, are left to the model.
    val paid = rows.mapNotNull { shekels(it.text) }.singleOrNull() ?: return null
    val date = rows.singleOrNull { DATE.matches(it.text) }?.let { parseDate(it.text) }
    if (name.isBlank() || date == null || total <= 0 || !(paid isSameAs total)) return null
    val section46 = cells.filter { SECTION_46.containsMatchIn(it.text) }
    if (section46.any { !RECOGNISED.containsMatchIn(it.text) }) return null
    return DocumentEntry(
        isDonation = true,
        name = name,
        amount = total,
        currency = ILS,
        date = date,
        taxCredit = section46.isNotEmpty(),
        receipt = RECEIPT_TITLE.matchEntire(title.text)?.groupValues?.get(1)
    )
}

// The Tax Authority's list of a year's donations.

/** The donations the Israel Tax Authority lists for a year. */
internal data class TaxReport(val donations: List<DocumentEntry>, val total: Double)

/** The report cuts names at this length, maybe in the middle of a word. */
private const val REPORT_NAME_CHARS = 35
private const val COLUMN_WIDTH = 18f
private const val HEADER_HEIGHT = 12f
private const val DONATION = "תרומה"

private fun hasTaxReportTitle(cells: List<PdfCell>): Boolean =
    cells.any { it.text.startsWith("ריכוז תרומות לשנת מס") }

internal fun readTaxReport(cells: List<PdfCell>): TaxReport? {
    if (!hasTaxReportTitle(cells)) return null
    val amountHeader = cells.singleOrNull { it.text == "סכום" } ?: return null
    val firstPage = amountHeader.page
    val header = cells.filter {
        it.page == firstPage && abs(it.y - amountHeader.y) < HEADER_HEIGHT
    }

    fun column(title: String) = header.singleOrNull { it.text.replace(" ", "") == title }?.center

    val amountColumn = amountHeader.center
    val typeColumn = column("סוג") ?: return null
    val receiptColumn = column("קבלה") ?: return null
    val nameColumn = column("שםהעמותה") ?: return null
    val dateColumn = column(DONATION) ?: return null

    val donations = mutableListOf<DocumentEntry>()
    val body = cells.filter {
        it.page > firstPage || (it.page == firstPage && it.y > amountHeader.y + HEADER_HEIGHT)
    }
    for (page in body.groupBy { it.page }.values) {
        fun inColumn(center: Float) = page.filter { abs(it.center - center) < COLUMN_WIDTH }

        val rows = inColumn(dateColumn).filter { DATE.matches(it.text) }
        if (rows.isEmpty()) continue
        if (inColumn(amountColumn).size != rows.size) return null
        val names = inColumn(nameColumn).perRow(rows) ?: return null
        val receipts = inColumn(receiptColumn).perRow(rows) ?: return null
        if (receipts.before.isNotEmpty()) return null
        // A name can go on at the top of the next page.
        if (names.before.isNotEmpty()) {
            val last = donations.removeLastOrNull() ?: return null
            donations += last.copy(name = (listOf(last.name) + names.before).joinToString(" "))
        }
        rows.forEachIndexed { index, row ->
            fun beside(center: Float) = inColumn(center).singleOrNull { it.isOnLineOf(row) }?.text

            // A cancelled donation is left to the model, and so is anything else unexpected.
            if (beside(typeColumn) != DONATION) return null
            val amount = beside(amountColumn)?.takeIf(AMOUNT::matches)?.let(::amountIn)
            donations += DocumentEntry(
                isDonation = true,
                name = names.rows[index].joinToString(" "),
                amount = amount ?: return null,
                currency = ILS,
                date = parseDate(row.text) ?: return null,
                taxCredit = true,
                receipt = receipts.rows[index].joinToString("")
            )
        }
    }
    val totals = cells.filter { it.page == firstPage && it.y < amountHeader.y }
        .mapNotNull { shekels(it.text) }
    if (totals.size != 3 || donations.isEmpty()) return null
    val [net, cancelled, total] = totals
    val sum = donations.sumOf { it.amount ?: 0.0 }
    // Rows are rounded to whole shekels one by one, so they add up to about the total.
    val rounding = sqrt(donations.size.toDouble())
    if (cancelled != 0.0 || !(net isSameAs total) || abs(sum - total) > rounding) return null
    return TaxReport(donations.map { it.copy(name = it.name.withoutCutWord()) }, total)
}

private fun String.withoutCutWord(): String =
    if (length < REPORT_NAME_CHARS) this else substringBeforeLast(' ')

/** A column's text for each row of a page, and what's above the first row's. */
private class RowText(val before: List<String>, val rows: List<List<String>>)

/**
 * Shares out a column's lines among [rows], given by a cell that's one line high in each. Text is
 * centered on its row, so counting up from the page's last line, only one number of lines fits.
 */
private fun List<PdfCell>.perRow(rows: List<PdfCell>): RowText? {
    var end = size
    val texts = rows.asReversed().map { row ->
        val start = (end - 1 downTo 0).firstOrNull {
            abs((this[it].y + this[end - 1].y) / 2 - row.y) < 1.5f
        } ?: return null
        subList(start, end).map { it.text }.also { end = start }
    }
    return RowText(take(end).map { it.text }, texts.asReversed())
}

/** The report for a question about it: what's compared with the records, and nothing personal. */
internal fun TaxReport.asText(): String = buildString {
    appendLine("The Israel Tax Authority's list of the user's donations, read on their phone.")
    appendLine("Long names are cut short. Total: $total $ILS")
    appendLine("Date | Organisation | Receipt number | Amount in $ILS")
    donations.forEach {
        appendLine("${it.date} | ${it.name} | ${it.receipt} | ${it.amount}")
    }
}.trim()

// Payslips made by Hilan.

internal val PAY_MONTH = Regex("(\\p{L}+) (20\\d{2})")

/** The month of a [match] of [PAY_MONTH], when its word is a month's name. */
internal fun payMonth(match: MatchResult): YearMonth? {
    val [name, year] = match.destructured
    return MONTH_NAMES[name.lowercase()]?.let { YearMonth.of(year.toInt(), it) }
}

/** The employer's number at the Tax Authority, printed under its name and address. */
internal const val TAX_FILE = "תיק ניכויים"

internal val PAYSLIP_TITLE = Regex(
    "(?<!\\p{L})תלוש ה?(?:שכר|משכורת)(?!\\p{L})|\\b(?:pay ?slip|pay ?stub|salary slip)\\b",
    RegexOption.IGNORE_CASE
)
private val NET_LABEL = Regex(
    "^(?:(?:סה\"כ |שכר |סכום |משכורת )?נטו|לתשלום נטו|סכום לתשלום)(?!\\p{L})|" +
        "^(?:net (?:pay|payment|salary|earnings)|total net|take home pay)\\b|^net(?! ?\\p{L})",
    RegexOption.IGNORE_CASE
)

/** A longer text only mentions a payslip, as a letter may. */
private const val MAX_PAY_TITLE_CHARS = 80

/** Whether they're a payslip's, of whatever layout, to offer keeping the rest of what it says. */
internal fun looksLikePayslip(cells: List<PdfCell>): Boolean =
    cells.any { it.text.length <= MAX_PAY_TITLE_CHARS && PAYSLIP_TITLE.containsMatchIn(it.text) } &&
        cells.any { NET_LABEL.containsMatchIn(it.text) }

private const val NET_PAY = "נטו לתשלום"
private const val TOTAL_PAY = "סך-כל התשלומים"
private const val PAY_SUMMARY = "ריכוז הנתונים בתלוש"

/** Pay before personal deductions, a subtotal between the total and the net. */
private const val NET_SUBTOTAL = "שכר נטו"

internal fun readPayslip(cells: List<PdfCell>): DocumentEntry? {
    val firstPage = cells.filter { it.page == cells.first().page }

    fun lineOf(cell: PdfCell) = firstPage.filter { it.isOnLineOf(cell) }

    val monthLabel =
        firstPage.singleOrNull { it.text.startsWith("תלוש שכר לחודש") } ?: return null
    val month = lineOf(monthLabel).filter { it.right <= monthLabel.right }.asReversed()
        .joinToString(" ") { it.text }
        .let { PAY_MONTH.find(it.substringAfter("לחודש")) }?.let(::payMonth)
        ?: return null

    val summary =
        firstPage.singleOrNull { it.text.startsWith(PAY_SUMMARY) } ?: return null
    val netLabel = firstPage.singleOrNull { it.text == NET_PAY } ?: return null
    // Several payslips in one file are left to the model, which gives an entry for each.
    val later = cells.filter { it.page != firstPage.first().page }
    if (later.any { it.text == NET_PAY || it.text.startsWith(PAY_SUMMARY) }) return null
    // Each amount is printed left of its label.
    val amounts = firstPage
        .filter {
            it.y > summary.y && (it.y < netLabel.y || it.isOnLineOf(netLabel)) &&
                it.right <= netLabel.right && AMOUNT.matches(it.text)
        }
        .mapNotNull { amount ->
            val label = lineOf(amount).firstOrNull { it.left > amount.right } ?: return null
            amountIn(amount.text)?.let { label.text to it }
        }
    val total = amounts.singleOrNull { it.first == TOTAL_PAY }?.second ?: return null
    val net = amounts.singleOrNull { it.first == NET_PAY }?.second ?: return null
    val deducted = amounts.filter { it.first !in setOf(TOTAL_PAY, NET_PAY, NET_SUBTOTAL) }
        .sumOf { it.second }
    if (net <= 0 || !(total - deducted isSameAs net)) return null

    return DocumentEntry(
        isDonation = false,
        name = employerOn(cells, firstPage) ?: return null,
        gross = total,
        net = net,
        currency = ILS,
        payMonth = month
    )
}

/** The employer is printed with its address on the first page, and alone on the second. */
private fun employerOn(cells: List<PdfCell>, firstPage: List<PdfCell>): String? {
    val taxFile = firstPage.singleOrNull { it.text.startsWith(TAX_FILE) } ?: return null
    val name = firstPage
        .lastOrNull { it.y < taxFile.y && abs(it.right - taxFile.right) < ALIGNED }
        ?.text?.substringBefore(',')?.trim()
        ?.takeIf { it.isNotEmpty() } ?: return null
    val others = cells - firstPage.toSet()
    return name.takeIf { others.isEmpty() || others.any { it.text == name } }
}
