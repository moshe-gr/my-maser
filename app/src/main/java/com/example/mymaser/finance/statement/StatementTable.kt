package com.example.mymaser.finance.statement

import com.example.mymaser.finance.paper.Paper
import com.example.mymaser.finance.paper.paperOf

/** A statement as rows of text, whatever kind of file it came from. */
data class StatementTable(
    val rows: List<List<String>>,
    /** Copied out of pictures, by Gemini or by the phone, which may misread a digit. */
    val isFromPictures: Boolean = false,
    /** Whether there were several, so that two may show the same lines. */
    val mayOverlap: Boolean = isFromPictures,
    /** The pictures were read by the phone, so Gemini may still be asked to. */
    val isReadOnPhone: Boolean = false,
    /** How many pages the PDF it's from has; 0 for anything else, or when they can't be drawn. */
    val pdfPages: Int = 0,
    /** Places of the rows whose cells can't be told to be under their own titles. */
    val unplaced: Set<Int> = emptySet(),
    /** Places of the rows of titles that are there once more, after another table, and of what. */
    val titlesAgain: Map<Int, Int> = emptyMap(),
    /** Of the pictures' pages, from 1 on, those that nothing could be read on. */
    val emptyPages: List<Int> = emptyList(),
    /** The same for those whose columns can't be told to be where the titles' are. */
    val pagesApart: List<Int> = emptyList(),
    /** How many of the document's pages the user left out, so what's on them isn't here. */
    val leftOut: Int = 0,
    /** Of a PDF with too many pages to cover, those that most likely say what's owed. */
    val loanPages: List<Int> = emptyList(),
    /** Nothing was read: it came as data, so there's nothing to read again, or as something else. */
    val isData: Boolean = false,
    /** The same as it's printed, when that's known. */
    private val printed: Paper? = null
) {
    /** For a paper of labels rather than a list of transactions. */
    val paper: Paper by lazy { printed ?: paperOf(this) }

    val width: Int get() = rows.maxOfOrNull { it.size } ?: 0

    /** Whether anything in it is beside something else; without that it's only text. */
    val hasCells: Boolean get() = rows.any { row -> row.count { it.isNotBlank() } > 1 }
}

/** The same when its pages are only those with these [numbers] in a document of [inAll]. */
internal fun StatementTable.ofPages(numbers: List<Int>, inAll: Int) = copy(
    emptyPages = emptyPages.map { numbers[it - 1] },
    pagesApart = pagesApart.map { numbers[it - 1] },
    leftOut = inAll - numbers.size
)

/** What reading a file gave. */
sealed interface StatementRead {
    data class Table(val table: StatementTable) : StatementRead

    /** [table] is what was read when it's no table of anything, but may be a paper of labels. */
    data class Failed(val reason: Reason, val table: StatementTable? = null) : StatementRead

    enum class Reason {
        /** A PDF the saved password doesn't open. */
        Locked,

        /** Excel's format from before 2007, or an Excel file with a password. */
        OldExcel,

        /** A photo or a scan, which the phone can't read by itself. */
        Picture,

        /** A scan in a PDF with a password, which Android can't draw. */
        LockedPicture,

        /** More photos than can be read together. */
        TooManyPages,
        TooLarge,

        /** Damaged, or a kind of file no statement comes in. */
        Unknown
    }
}

/** Far more than years of transactions; a file with more is no statement. */
internal const val MAX_ROWS = 20_000
internal const val MAX_COLUMNS = 60

/** As many characters as Excel itself allows; the rest of a longer cell is left out. */
internal const val MAX_CELL_CHARS = 32_767

/**
 * The row the first transaction is on, going by a date and an amount beside each other. Excel keeps
 * `400.00` as `400`, so the dated rows just above, or all when none is surer, need only a number.
 */
internal fun StatementTable.firstDatedRow(): Int {
    fun hasDateAnd(row: List<String>, isAmount: (String) -> Boolean) =
        row.any(::isDay) && row.any { !isDay(it) && isAmount(it) }

    fun mayBeOne(row: List<String>) = hasDateAnd(row) { parseMoney(it) != null }
    val sure = rows.indexOfFirst { hasDateAnd(it, ::isPrintedAmount) }
    if (sure < 0) return rows.indexOfFirst(::mayBeOne)
    return (sure downTo 1).firstOrNull { !mayBeOne(rows[it - 1]) } ?: 0
}

private val DECIMALS = Regex(".*\\.\\d{2}\\D*")

/** An amount beyond doubt, as a whole number may be a reference or a branch. */
internal fun isPrintedAmount(text: String): Boolean {
    val money = parseMoney(text) ?: return false
    return money.currency != null || DECIMALS.matches(text.visible())
}

/** The likeliest title row when none is recognized: the fullest of the rows just over the first dated one. */
internal fun StatementTable.likelyTitles(): List<String>? {
    val first = firstDatedRow()
    if (first <= 0) return null
    return rows.subList(maxOf(0, first - TITLE_ROWS), first)
        .filter { row -> row.none { isDay(it) || isPrintedAmount(it) } }
        .maxByOrNull { row -> row.count { it.isNotBlank() } }
        ?.takeIf { row -> row.count { it.isNotBlank() } >= MIN_TITLES }
}

/** The title row, recognized or likely. */
fun StatementTable.titles(): List<String>? =
    rows.firstOrNull { headerIn(it) != null } ?: likelyTitles()

private const val TITLE_ROWS = 4
private const val MIN_TITLES = 3
private const val SHAPES = 8

/**
 * How the table is built, to report a statement that can't be read: its titles, and the shape of
 * the first transactions with every digit as 9 and every letter as x. Nothing above the titles, where
 * names and account numbers are.
 */
fun StatementTable.describeLayout(): String {
    val titles = titles()
    val first = maxOf(firstDatedRow(), 0)
    return buildString {
        titles?.let { appendLine(it.joinToString(" | ") { title -> title.visible().shape(false) }) }
        rows.drop(first).take(SHAPES).forEach { row ->
            appendLine(row.joinToString(" | ") { it.visible().shape(true) })
        }
    }.trim()
}

private fun String.shape(hideLetters: Boolean): String = map {
    when {
        it.isDigit() -> '9'
        hideLetters && it.isLetter() -> 'x'
        else -> it
    }
}.joinToString("")
