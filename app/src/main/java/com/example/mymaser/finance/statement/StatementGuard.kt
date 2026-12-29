package com.example.mymaser.finance.statement

import com.example.mymaser.document.PdfCell
import com.example.mymaser.document.UNREADABLE_CELL
import com.example.mymaser.finance.paper.looksLikeLoan
import com.example.mymaser.finance.paper.paperOf

/** Names of documents that are nothing but a list of someone's transactions. */
private val STATEMENT_NAME = Regex(
    "(?<!\\p{L})(?:ד(?:ף|פי) ה?חשבון|תנועות (?:בחשבון|אחרונות)|" +
        "פירוט (?:חיובים|חיובי|עסקאות בכרטיס)|ריכוז חיובים)|" +
        "\\b(?:bank|account|credit card|card) statement\\b|\\bstatement of account\\b",
    RegexOption.IGNORE_CASE
)

/** A title is short, with little before the name; a receipt may speak of a statement too. */
private const val MAX_TITLE_CHARS = 80
private const val MAX_WORDS_BEFORE = 3
private val IN_SENTENCE =
    Regex("\\b(?:on|in|with)\\b|(?<!\\p{L})(?:על|עם)(?!\\p{L})", RegexOption.IGNORE_CASE)

private fun isStatementTitle(text: String): Boolean {
    val title = text.visible()
    val name = STATEMENT_NAME.find(title) ?: return false
    val before = title.take(name.range.first)
    return title.length <= MAX_TITLE_CHARS && !IN_SENTENCE.containsMatchIn(before) &&
        before.split(' ').count { it.isNotEmpty() } <= MAX_WORDS_BEFORE
}

/** With a title row that says enough by itself, or with a statement's name on the page. */
private const val MIN_LISTED = 3
private const val MIN_LISTED_WHEN_NAMED = 1

/** So many that it's a statement whatever its titles are, if it speaks of balances or charges. */
private const val MIN_LISTED_UNTITLED = 8
private val STATEMENT_WORD =
    Regex("יתרה|חיוב|אסמכתא|\\b(?:balance|debit|charged?)\\b", RegexOption.IGNORE_CASE)

/** What only a bank or a card company lists: a donation report has dates and amounts too. */
private val TELLING_COLUMNS = setOf(
    StatementColumn.Balance,
    StatementColumn.Charged,
    StatementColumn.Debit,
    StatementColumn.Credit
)

/** `1?/0?/2026` as a day that it may be, and `1?0.00` as an amount. */
private fun withAnyDigits(text: String): String = text.replace(UNREADABLE_CELL, "1")

/**
 * Whether a PDF is a statement of a bank, a card or a loan, which must not be sent anywhere unasked.
 * Errs on the side of yes for a page that lists transactions, days in any form: missing a statement is worse
 * than asking once too often. With [isPart], [cells] are only the start of a page, where the least
 * sign of one is enough. With [isPictured] they were read off a picture, where any digit may be a
 * "?", and a day or an amount is one all the same.
 */
fun looksLikeStatement(
    cells: List<PdfCell>,
    isPart: Boolean = false,
    isPictured: Boolean = false
): Boolean {
    // Two amounts under one title are none in the table, so the lines as printed count too.
    val printed = printedLines(cells).map { line -> line.map { it.text } }
    val tables = listOf(pdfTable(cells).rows, printed)
    if (looksLikeLoan(paperOf(cells), isPart)) return true
    if (isPart) {
        return cells.any { isStatementTitle(it.text) } || tables.flatten().any { row ->
            headerIn(row) != null || row.any { looksLikeDate(it) || isPrintedAmount(it) }
        }
    }
    val listed = tables.maxOf { rows ->
        rows.map { if (isPictured) it.map(::withAnyDigits) else it }.count { row ->
            row.any(::looksLikeDate) && row.any { !looksLikeDate(it) && isPrintedAmount(it) }
        }
    }
    val isNamed = cells.any { isStatementTitle(it.text) }
    if (isNamed && listed >= MIN_LISTED_WHEN_NAMED) return true
    if (listed >= MIN_LISTED_UNTITLED && cells.any { STATEMENT_WORD.containsMatchIn(it.text) }) {
        return true
    }
    val columns = tables.flatten().mapNotNull(::headerIn)
    return listed >= MIN_LISTED && columns.any { map -> map.values.any { it in TELLING_COLUMNS } }
}
