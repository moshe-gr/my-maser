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

    fun add(char: Char) {
        if (cell.length < MAX_CELL_CHARS) cell.append(char)
    }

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
                add('"')
                at++
            }

            quoted && char == '"' -> quoted = false

            quoted -> add(char)

            // Only at a value's start: ש"ח and סה"כ hold a quote of their own.
            char == '"' && cell.isBlank() -> {
                cell.clear()
                quoted = true
            }

            char == separator -> endCell()

            char == '\n' -> endRow()

            char != '\r' -> add(char)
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
private val SPAN = Regex("colspan\\s*=\\s*[\"']?(\\d{1,2})", RegexOption.IGNORE_CASE)
private val ENTITY = Regex("&(#\\d{1,7}|#[xX][0-9a-fA-F]{1,6}|[a-zA-Z]{2,8});")
private val WHITESPACE = Regex("\\s+")

/** Where the part that [name] opened before [from] ends, null when it never does. */
private fun endOfUnseen(html: String, name: String, from: Int): Int? {
    val ending = if (name.isEmpty()) "--" else "</$name"
    var at = html.indexOf(ending, from, ignoreCase = true)
    while (at >= 0) {
        var end = at + ending.length
        while (name.isNotEmpty() && html.getOrNull(end)?.isWhitespace() == true) end++
        if (html.getOrNull(end) == '>') return end + 1
        at = html.indexOf(ending, at + 1, ignoreCase = true)
    }
    return null
}

/**
 * [html] without what a browser doesn't show. What never ends is left in. One matcher goes over all
 * of the page, as on Android each new one, or one told where to start, copies the page first.
 */
private fun withoutUnseen(html: String): String = buildString {
    // Looked for only once, or a page of nothing but starts would take minutes.
    val endless = mutableSetOf<String>()
    var at = 0
    val starts = UNSEEN_START.toPattern().matcher(html)
    while (starts.find()) {
        if (starts.start() < at) continue
        val name = starts.group(1).orEmpty().lowercase()
        val end = if (name in endless) null else endOfUnseen(html, name, starts.end())
        if (end == null) {
            endless += name
        } else {
            append(html, at, starts.start()).append(' ')
            at = end
        }
    }
    append(html, at, html.length)
}

/** Adds the part of [text] given, as far as the cell has room for it. */
private fun StringBuilder.appendCut(text: CharSequence, from: Int = 0, to: Int = text.length) {
    append(text, from, minOf(to, from + MAX_CELL_CHARS - length))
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

    // One matcher for all of them, as in [withoutUnseen].
    val tag = TAG.toPattern().matcher(page)
    while (tag.find()) {
        cell?.appendCut(page, at, tag.start())
        at = tag.end()
        if (rows.size > MAX_ROWS) break
        val isEnd = !tag.group(1).isNullOrEmpty()
        when (tag.group(2).orEmpty().lowercase()) {
            "tr" -> {
                endRow()
                if (!isEnd) row = mutableListOf()
            }

            "td", "th" -> {
                endCell()
                if (!isEnd && (row?.size ?: MAX_COLUMNS) < MAX_COLUMNS) {
                    cell = StringBuilder()
                    span = SPAN.find(tag.group(3).orEmpty())?.groupValues?.get(1)?.toInt() ?: 1
                }
            }

            "table" -> if (isEnd) endRow()

            "br", "p", "div" -> cell?.appendCut(" ")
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
