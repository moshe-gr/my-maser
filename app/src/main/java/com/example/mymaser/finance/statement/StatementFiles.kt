package com.example.mymaser.finance.statement

import com.example.mymaser.document.PdfGlyph
import com.example.mymaser.document.PdfOpen
import com.example.mymaser.document.PdfUnlocker
import com.example.mymaser.document.UNREADABLE_CELL
import com.example.mymaser.document.cellsOf
import com.example.mymaser.finance.paper.findLoans
import com.example.mymaser.finance.paper.isLoanPaper
import com.example.mymaser.finance.paper.loanPages
import com.example.mymaser.finance.paper.paperOf
import com.example.mymaser.finance.scan.MAX_SCAN_PAGES

/**
 * Reads a statement into rows, on the phone alone. What it is goes by its first bytes, as banks name
 * web pages and text files `.xls` too.
 */
fun readStatementFile(
    bytes: ByteArray,
    unlocker: PdfUnlocker,
    passwords: List<String>
): StatementRead = when {
    bytes.startsWith(0x50, 0x4B, 0x03, 0x04) -> readSpreadsheet(bytes)

    isPdf(bytes) -> readPdf(bytes, unlocker, passwords)

    bytes.startsWith(0xD0, 0xCF, 0x11, 0xE0) ->
        StatementRead.Failed(StatementRead.Reason.OldExcel)

    isPicture(bytes) -> StatementRead.Failed(StatementRead.Reason.Picture)

    else -> readText(bytes)
}

internal fun isPdf(bytes: ByteArray): Boolean = bytes.startsWith(0x25, 0x50, 0x44, 0x46)

private fun isPicture(bytes: ByteArray): Boolean = bytes.startsWith(0xFF, 0xD8, 0xFF) ||
    bytes.startsWith(0x89, 0x50, 0x4E, 0x47) || bytes.startsWith(0x47, 0x49, 0x46) ||
    // HEIC and WebP name themselves after a length.
    (
        bytes.size > 12 &&
            String(bytes, 4, 8, Charsets.ISO_8859_1).let { "ftyp" in it || "WEBP" in it }
        )

/** Readers stop just past [MAX_ROWS]; leaving the rest out must not look like a whole file. */
private fun StatementTable.orUnknown(): StatementRead = when {
    rows.size > MAX_ROWS -> StatementRead.Failed(StatementRead.Reason.TooLarge)

    hasCells -> StatementRead.Table(this)

    else -> StatementRead.Failed(
        StatementRead.Reason.Unknown,
        takeIf { rows.any { row -> row.any(String::isNotBlank) } }
    )
}

private fun readSpreadsheet(bytes: ByteArray): StatementRead = try {
    readXlsx(bytes).orUnknown()
} catch (e: SpreadsheetException) {
    StatementRead.Failed(
        if (e.isTooLarge) StatementRead.Reason.TooLarge else StatementRead.Reason.Unknown
    )
}

private fun readPdf(
    bytes: ByteArray,
    unlocker: PdfUnlocker,
    passwords: List<String>
): StatementRead {
    val opened = unlocker.open(bytes, passwords)
    val content = when (opened) {
        PdfOpen.Locked -> return StatementRead.Failed(StatementRead.Reason.Locked)
        is PdfOpen.NotLocked -> unlocker.read(bytes)
        PdfOpen.NoText -> null
        is PdfOpen.Text -> opened
    }
    // Some of its transactions would be missing.
    if (content?.isCut == true) return StatementRead.Failed(StatementRead.Reason.TooLarge)
    val unread = content?.unread.orEmpty()
    // A loan's report has pages of explanations, so it's still read, saying which page is missing.
    val cells = content?.takeUnless { it.isPartial && unread.isEmpty() }
        ?.let { cellsOf(it.glyphs) }.orEmpty()
        .takeUnless { unread.isNotEmpty() && paperOf(it).findLoans() == null }.orEmpty()
    // With hardly any text, the pages are pictures.
    if (cells.size < MIN_PDF_CELLS) {
        return StatementRead.Failed(
            if (opened is PdfOpen.NotLocked) {
                StatementRead.Reason.Picture
            } else {
                StatementRead.Reason.LockedPicture
            }
        )
    }
    // Android can't draw one with a password.
    val pages = if (opened is PdfOpen.NotLocked) opened.pages else 0
    val paper = paperOf(cells)
    return pdfTable(cells).copy(
        printed = paper,
        emptyPages = unread,
        pdfPages = pages,
        loanPages = if (pages > MAX_SCAN_PAGES && paper.isLoanPaper()) {
            loanPages(cells)
        } else {
            emptyList()
        }
    ).orUnknown()
}

/** The table that the phone read off [pages] pictures, or null when they hold hardly any text. */
internal fun pictureTable(glyphs: List<PdfGlyph>, pages: Int): StatementTable? {
    val cells = cellsOf(glyphs)
    if (cells.count { it.text != UNREADABLE_CELL } < MIN_PDF_CELLS) return null
    val read = cells.filter { cell -> cell.text.any(Char::isLetterOrDigit) }.map { it.page }.toSet()
    val together = together(cells)
    return pdfTable(together.cells, together.frames).copy(
        isFromPictures = true,
        mayOverlap = pages > 1,
        isReadOnPhone = true,
        emptyPages = (0 until pages).filter { it !in read }.map { it + 1 },
        printed = paperOf(together.cells, together.frames)
    )
}

private const val MIN_PDF_CELLS = 10
private const val CONTROL_SAMPLE = 1_000

private fun readText(bytes: ByteArray): StatementRead {
    val text = decodeText(bytes)
    if (text.take(CONTROL_SAMPLE).any { it == '\u0000' }) {
        return StatementRead.Failed(StatementRead.Reason.Unknown)
    }
    val isPage = text.contains("<table", ignoreCase = true)
    return (if (isPage) readHtmlTables(text) else readCsv(text)).orUnknown()
}
