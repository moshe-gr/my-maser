package com.example.mymaser.finance.statement

import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset

private val HEBREW_WINDOWS: Charset = Charset.forName("windows-1255")

/** UTF-8 when it's valid as that, else the encoding older Hebrew Windows software writes. */
internal fun decodeText(bytes: ByteArray): String {
    val marked = when {
        bytes.startsWith(0xFF, 0xFE) -> Charsets.UTF_16LE
        bytes.startsWith(0xFE, 0xFF) -> Charsets.UTF_16BE
        else -> null
    }
    val text = if (marked != null) {
        String(bytes, marked)
    } else {
        try {
            Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString()
        } catch (_: CharacterCodingException) {
            String(bytes, HEBREW_WINDOWS)
        }
    }
    return text.removePrefix("\uFEFF")
}

internal fun ByteArray.startsWith(vararg start: Int): Boolean =
    size >= start.size && start.indices.all { this[it] == start[it].toByte() }

private const val SEPARATORS = ",;\t"

/** Rows of a file with separated values, quoted where a value holds the separator itself. */
internal fun readCsv(text: String): StatementTable =
    StatementTable(separated(text, separatorOf(text), MAX_ROWS))

/** How well a separator suits a file, by its first rows. */
private class Fit(rows: List<List<String>>) {
    private val titlesAt = rows.indexOfFirst { headerIn(it) != null }
    private val columns = rows.getOrNull(titlesAt)?.let(::headerIn).orEmpty()

    /** Column titles say more than any number of dates and balances written over a table. */
    val hasTitles = titlesAt >= 0
    val transactions = rows.withIndex().count { [index, row] ->
        (row.any(::isDate) && row.any { !isDate(it) && isPrintedAmount(it) }) ||
            (index > titlesAt && isUnderTitles(row))
    }

    /** Its column tells that a whole number is an amount. */
    private fun isUnderTitles(row: List<String>): Boolean {
        fun has(columns: Set<StatementColumn>, isOne: (String) -> Boolean) =
            this.columns.any { [index, column] ->
                column in columns && row.getOrNull(index)?.let(isOne) == true
            }
        return has(setOf(StatementColumn.Date), ::isDate) &&
            has(MONEY_COLUMNS) { parseMoney(it) != null }
    }

    private val usual = rows.map { it.size }.filter { it > 1 }.groupingBy { it }.eachCount()
        .maxWithOrNull(compareBy({ it.value }, { it.key }))
    val alike = usual?.value ?: 0
    val width = usual?.key ?: 0
}

/**
 * The one that makes the most sense of the rows, or else gives the most of them as many columns as
 * each other: values may hold the others, and so may what's written over the table.
 */
private fun separatorOf(text: String): Char =
    SEPARATORS.associateWith { Fit(separated(text, it, SAMPLE_ROWS)) }
        .maxWith(
            compareBy(
                { it.value.hasTitles },
                { it.value.transactions },
                { it.value.alike },
                { it.value.width }
            )
        ).key

private fun separated(text: String, separator: Char, maxRows: Int): List<List<String>> {
    val rows = mutableListOf<List<String>>()
    var row = mutableListOf<String>()
    val cell = StringBuilder()
    var quoted = false

    fun endCell() {
        if (row.size < MAX_COLUMNS) row += cell.toString().trim()
        cell.clear()
    }

    fun endRow() {
        endCell()
        rows += row
        row = mutableListOf()
    }

    var at = 0
    while (at < text.length && rows.size <= maxRows) {
        val char = text[at]
        when {
            quoted && char == '"' && text.getOrNull(at + 1) == '"' -> {
                cell.append('"')
                at++
            }

            quoted && char == '"' -> quoted = false

            quoted -> cell.append(char)

            // Only at a value's start: ש"ח and סה"כ hold a quote of their own.
            char == '"' && cell.isBlank() -> {
                cell.clear()
                quoted = true
            }

            char == separator -> endCell()

            char == '\n' -> endRow()

            char != '\r' -> cell.append(char)
        }
        at++
    }
    if (cell.isNotEmpty() || row.isNotEmpty()) endRow()
    return rows
}

private const val SAMPLE_ROWS = 50

/** A tag has few attributes; without a limit, one with endless quotes would overflow the stack. */
private val TAG = Regex(
    "<(/?)([a-zA-Z][a-zA-Z0-9]*)((?:\"[^\"]*+\"|'[^']*+'|[^<>\"']++){0,200}+)>"
)
private val UNSEEN_START = Regex("<!--|<(script|style|head)\\b", RegexOption.IGNORE_CASE)
private val UNSEEN_ENDS = listOf("script", "style", "head")
    .associateWith { Regex("</$it\\s*>", RegexOption.IGNORE_CASE) } + ("" to Regex("-->"))
private val SPAN = Regex("colspan\\s*=\\s*[\"']?(\\d{1,2})", RegexOption.IGNORE_CASE)
private val ENTITY = Regex("&(#\\d{1,7}|#[xX][0-9a-fA-F]{1,6}|[a-zA-Z]{2,8});")
private val WHITESPACE = Regex("\\s+")

/** [html] without what a browser doesn't show. What never ends is left in. */
private fun withoutUnseen(html: String): String = buildString {
    // Looked for only once, or a page of nothing but starts would take minutes.
    val endless = mutableSetOf<String>()
    var at = 0
    var start = UNSEEN_START.find(html)
    while (start != null) {
        val name = start.groupValues[1].lowercase()
        val inside = start.range.last + 1
        val end = if (name in endless) null else UNSEEN_ENDS.getValue(name).find(html, inside)
        if (end == null) {
            endless += name
        } else {
            append(html, at, start.range.first).append(' ')
            at = end.range.last + 1
        }
        start = UNSEEN_START.find(html, maxOf(at, inside))
    }
    append(html, at, html.length)
}

/**
 * The table rows of a web page, which is what some banks' `.xls` files really are. Nothing in it is
 * run or fetched; it's only read as text.
 */
internal fun readHtmlTables(html: String): StatementTable {
    val page = withoutUnseen(html)
    val rows = mutableListOf<List<String>>()
    var row: MutableList<String>? = null
    var cell: StringBuilder? = null
    var span = 1
    var at = 0

    fun endCell() {
        val text = cell ?: return
        row?.let {
            it += text.toString().withoutEntities().replace(WHITESPACE, " ").trim()
            repeat(span - 1) { _ -> if (it.size < MAX_COLUMNS) it += "" }
        }
        cell = null
    }

    fun endRow() {
        endCell()
        row?.let { if (it.isNotEmpty()) rows += it }
        row = null
    }

    for (tag in TAG.findAll(page)) {
        cell?.append(page, at, tag.range.first)
        at = tag.range.last + 1
        if (rows.size > MAX_ROWS) break
        val isEnd = tag.groupValues[1].isNotEmpty()
        when (tag.groupValues[2].lowercase()) {
            "tr" -> {
                endRow()
                if (!isEnd) row = mutableListOf()
            }

            "td", "th" -> {
                endCell()
                if (!isEnd && (row?.size ?: MAX_COLUMNS) < MAX_COLUMNS) {
                    cell = StringBuilder()
                    span = SPAN.find(tag.groupValues[3])?.groupValues?.get(1)?.toInt() ?: 1
                }
            }

            "table" -> if (isEnd) endRow()

            "br", "p", "div" -> cell?.append(' ')
        }
    }
    endRow()
    return StatementTable(rows)
}

private val ENTITIES = mapOf(
    "amp" to "&",
    "lt" to "<",
    "gt" to ">",
    "quot" to "\"",
    "apos" to "'",
    "nbsp" to " ",
    "rlm" to "",
    "lrm" to "",
    "minus" to "−"
)

private fun String.withoutEntities(): String = replace(ENTITY) {
    val name = it.groupValues[1]
    val code = when {
        name.startsWith("#x", ignoreCase = true) -> name.drop(2).toIntOrNull(16)
        name.startsWith("#") -> name.drop(1).toIntOrNull()
        else -> return@replace ENTITIES[name.lowercase()] ?: it.value
    }
    if (code != null && Character.isValidCodePoint(code)) String(Character.toChars(code)) else ""
}
