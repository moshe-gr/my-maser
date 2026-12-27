package com.example.mymaser.finance.statement

import com.example.mymaser.core.readAtMost
import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.StringReader
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import java.util.zip.ZipInputStream
import javax.xml.parsers.ParserConfigurationException
import javax.xml.parsers.SAXParserFactory
import org.xml.sax.Attributes
import org.xml.sax.InputSource
import org.xml.sax.SAXException
import org.xml.sax.ext.DefaultHandler2

/** Thrown for a file that isn't the spreadsheet it claims to be, or is too big to be a statement. */
internal class SpreadsheetException(val isTooLarge: Boolean, message: String) :
    IOException(message)

/** Unpacked, all parts together. A tiny file can be made to unpack into gigabytes. */
private const val MAX_UNPACKED_BYTES = 64 * 1024 * 1024
private const val MAX_PARTS = 2_000

private val SHEET = Regex("xl/worksheets/sheet(\\d+)\\.xml")
private const val SHARED_STRINGS = "xl/sharedStrings.xml"
private const val STYLES = "xl/styles.xml"
private const val WORKBOOK = "xl/workbook.xml"

/**
 * The rows of every sheet of an `.xlsx` file, one sheet after the other. Reads only cell values:
 * no formulas, links, macros or anything outside the file. Dates come out as `yyyy-MM-dd`.
 */
internal fun readXlsx(bytes: ByteArray): StatementTable {
    val parts = unpack(bytes)
    val shared =
        SharedStrings().also { handler -> parts[SHARED_STRINGS]?.let { parse(it, handler) } }
    val styles = Styles().also { handler -> parts[STYLES]?.let { parse(it, handler) } }
    val workbook = Workbook().also { handler -> parts[WORKBOOK]?.let { parse(it, handler) } }
    val rows = mutableListOf<List<String>>()
    parts.keys.mapNotNull {
        SHEET.matchEntire(it)
    }.sortedBy { it.groupValues[1].toIntOrNull() ?: Int.MAX_VALUE }
        .forEach { sheet ->
            val handler = Sheet(shared.strings, styles.dateStyles, workbook.startsIn1904, rows)
            parse(parts.getValue(sheet.value), handler)
        }
    return StatementTable(rows)
}

private fun unpack(bytes: ByteArray): Map<String, ByteArray> = try {
    val parts = mutableMapOf<String, ByteArray>()
    var left = MAX_UNPACKED_BYTES
    var seen = 0
    ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
        while (true) {
            val entry = zip.nextEntry ?: break
            if (++seen > MAX_PARTS) throw SpreadsheetException(true, "Too many parts")
            val name = entry.name.removePrefix("/")
            // The rest isn't kept, but skipping it unpacks it too.
            val content = readAtMost(zip, left)
                ?: throw SpreadsheetException(true, "Unpacks to too much")
            left -= content.size
            if (SHEET.matches(name) || name in setOf(SHARED_STRINGS, STYLES, WORKBOOK)) {
                parts[name] = content
            }
        }
    }
    parts
} catch (e: SpreadsheetException) {
    throw e
} catch (e: IOException) {
    throw SpreadsheetException(false, "Not a readable zip: ${e.javaClass.simpleName}")
} catch (e: IllegalArgumentException) {
    // A part's name that isn't valid text.
    throw SpreadsheetException(false, "Not a readable zip: ${e.javaClass.simpleName}")
}

private fun parse(xml: ByteArray, handler: PlainXml) {
    try {
        val reader = SAXParserFactory.newInstance().apply { isNamespaceAware = true }
            .newSAXParser().xmlReader
        reader.contentHandler = handler
        reader.errorHandler = handler
        reader.entityResolver = handler
        reader.setProperty("http://xml.org/sax/properties/lexical-handler", handler)
        reader.parse(InputSource(ByteArrayInputStream(xml)))
    } catch (e: SAXException) {
        (e.cause as? SpreadsheetException ?: e.exception as? SpreadsheetException)?.let { throw it }
        throw SpreadsheetException(false, "Unreadable part: ${e.javaClass.simpleName}")
    } catch (e: IOException) {
        // Bytes that aren't valid text.
        throw SpreadsheetException(false, "Unreadable part: ${e.javaClass.simpleName}")
    } catch (e: ParserConfigurationException) {
        throw SpreadsheetException(false, "No XML reader: ${e.javaClass.simpleName}")
    }
}

/**
 * Refuses anything that could make the parser fetch a file or an address, or grow without end:
 * spreadsheets never declare a document type, which all of that needs.
 */
private abstract class PlainXml : DefaultHandler2() {
    protected val text = StringBuilder()

    final override fun startDTD(name: String?, publicId: String?, systemId: String?): Unit =
        throw SAXException("A document type isn't allowed")

    final override fun resolveEntity(publicId: String?, systemId: String?): InputSource =
        InputSource(StringReader(""))

    final override fun resolveEntity(
        name: String?,
        publicId: String?,
        baseURI: String?,
        systemId: String?
    ): InputSource = InputSource(StringReader(""))

    override fun characters(ch: CharArray, start: Int, length: Int) {
        text.appendRange(ch, start, start + length)
    }
}

private class SharedStrings : PlainXml() {
    val strings = mutableListOf<String>()
    private val current = StringBuilder()
    private var inPhonetic = false

    override fun startElement(uri: String?, name: String, qName: String?, atts: Attributes?) {
        when (name) {
            "si" -> current.clear()
            "rPh" -> inPhonetic = true
            "t" -> text.clear()
        }
    }

    override fun endElement(uri: String?, name: String, qName: String?) {
        when (name) {
            "t" -> if (!inPhonetic) current.append(text)
            "rPh" -> inPhonetic = false
            "si" -> strings += current.take(MAX_CELL_CHARS).toString()
        }
    }
}

/** Number formats Excel has built in for days, not for times alone. */
private val BUILT_IN_DATES = (14..17).toSet() + 22

/** What in a number format is text shown as it is, a color or a language, not a day or a month. */
private val FORMAT_TEXT = Regex("\"[^\"]*\"|\\[[^]]*]|\\\\.")

/** Which cell styles show their number as a date, which is all that tells one from an amount. */
private class Styles : PlainXml() {
    val dateStyles = mutableSetOf<Int>()
    private val dateFormats = BUILT_IN_DATES.toMutableSet()
    private var inCellStyles = false
    private var index = 0

    override fun startElement(uri: String?, name: String, qName: String?, atts: Attributes) {
        when (name) {
            "numFmt" -> {
                val code = atts.getValue("formatCode").orEmpty().replace(FORMAT_TEXT, "")
                val id = atts.getValue("numFmtId")?.toIntOrNull() ?: return
                if (code.any { it in "dDyY" }) dateFormats += id else dateFormats -= id
            }

            "cellXfs" -> inCellStyles = true

            "xf" -> if (inCellStyles) {
                if (atts.getValue("numFmtId")?.toIntOrNull() in dateFormats) dateStyles += index
                index++
            }
        }
    }

    override fun endElement(uri: String?, name: String, qName: String?) {
        if (name == "cellXfs") inCellStyles = false
    }
}

private class Workbook : PlainXml() {
    var startsIn1904 = false
        private set

    override fun startElement(uri: String?, name: String, qName: String?, atts: Attributes) {
        if (name == "workbookPr") {
            startsIn1904 = atts.getValue("date1904") in setOf("1", "true")
        }
    }
}

private val CELL_COLUMN = Regex("^[A-Z]{1,3}")

/** Day 0 of Excel's calendar, which counts a February 29, 1900 that never was. */
private val EXCEL_START = LocalDate.of(1899, 12, 30)
private val EXCEL_START_1904 = LocalDate.of(1904, 1, 1)
private const val MAX_EXCEL_DAY = 100_000.0

/** Past this, a digit is only what binary fractions leave behind. */
private const val NUMBER_DIGITS = 6

/** More digits than any number Excel holds. `1E999999999` would take a gigabyte to write out. */
private const val MAX_SCALE = 400

private class Sheet(
    private val shared: List<String>,
    private val dateStyles: Set<Int>,
    private val startsIn1904: Boolean,
    private val rows: MutableList<List<String>>
) : PlainXml() {
    private var cells = mutableListOf<String>()
    private var column = 0
    private var type = ""
    private var isDate = false
    private var value = ""

    override fun startElement(uri: String?, name: String, qName: String?, atts: Attributes) {
        when (name) {
            "row" -> cells = mutableListOf()

            "c" -> {
                column = atts.getValue("r")?.let(::columnIndex) ?: cells.size
                type = atts.getValue("t").orEmpty()
                isDate = atts.getValue("s")?.toIntOrNull() in dateStyles
                value = ""
            }

            "v", "t" -> text.clear()
        }
    }

    override fun endElement(uri: String?, name: String, qName: String?) {
        when (name) {
            "v" -> value = text.take(MAX_CELL_CHARS).toString()

            "t" -> value = (value + text).take(MAX_CELL_CHARS)

            "c" -> if (column < MAX_COLUMNS) {
                while (cells.size <= column) cells += ""
                cells[column] = shown()
            }

            "row" -> {
                if (rows.size == MAX_ROWS) {
                    throw SAXException(SpreadsheetException(true, "Too many rows"))
                }
                rows += cells
            }
        }
    }

    private fun shown(): String = when (type) {
        "s" -> value.toIntOrNull()?.let(shared::getOrNull).orEmpty()
        "", "n" -> number()
        "e", "b" -> ""
        else -> value
    }

    private fun number(): String {
        val number = value.toBigDecimalOrNull()?.takeIf { it.scale() in -MAX_SCALE..MAX_SCALE }
            ?: return value
        val day = number.toDouble()
        if (isDate && day >= 1 && day < MAX_EXCEL_DAY) {
            val start = if (startsIn1904) EXCEL_START_1904 else EXCEL_START
            return start.plusDays(day.toLong()).toString()
        }
        return number.plain()
    }

    private fun BigDecimal.plain(): String {
        val rounded = if (scale() > NUMBER_DIGITS) {
            setScale(NUMBER_DIGITS, RoundingMode.HALF_EVEN)
        } else {
            this
        }
        return rounded.stripTrailingZeros().toPlainString()
    }
}

/** `C5` is column 2. */
private fun columnIndex(cell: String): Int? =
    CELL_COLUMN.find(cell)?.value?.fold(0) { index, letter -> index * 26 + (letter - 'A' + 1) }
        ?.minus(1)
