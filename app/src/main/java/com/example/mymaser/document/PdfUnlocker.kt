package com.example.mymaser.document

import android.content.Context
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.contentstream.operator.Operator
import com.tom_roush.pdfbox.contentstream.operator.OperatorName
import com.tom_roush.pdfbox.cos.COSArray
import com.tom_roush.pdfbox.cos.COSBase
import com.tom_roush.pdfbox.cos.COSDictionary
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.encryption.InvalidPasswordException
import com.tom_roush.pdfbox.pdmodel.font.PDFont
import com.tom_roush.pdfbox.text.PDFTextStripper
import com.tom_roush.pdfbox.text.TextPosition
import com.tom_roush.pdfbox.util.Matrix
import com.tom_roush.pdfbox.util.Vector
import java.io.IOException
import java.io.StringWriter

/** What opening a PDF on the phone gave. */
sealed interface PdfOpen {
    /**
     * Also a file that can't be opened at all, with no [pages]. [isLong] when it has over
     * [MAX_READ_PAGES].
     */
    data class NotLocked(val isLong: Boolean = false, val pages: Int = 0) : PdfOpen

    data object Locked : PdfOpen

    /** Opened with a password but holds no text, as a scan doesn't. */
    data object NoText : PdfOpen

    /**
     * [glyphs] say where the text is printed, to read known documents by. With [isPartial], a page or
     * more couldn't be read, and what they say isn't here. With [isCut] there are more pages than
     * are read. [pictured] is what each page that shows a picture or lines says beside them, if
     * anything. [unread] are the pages, from 1 on, that couldn't be read, as far as it's known.
     */
    data class Text(
        val text: String,
        val glyphs: List<PdfGlyph> = emptyList(),
        val isPartial: Boolean = false,
        val isCut: Boolean = false,
        val pictured: List<String> = emptyList(),
        val unread: List<Int> = emptyList()
    ) : PdfOpen
}

fun interface PdfUnlocker {
    fun open(bytes: ByteArray, passwords: List<String>): PdfOpen

    /** What's in a PDF that isn't locked, or null when it holds no text, as a scan doesn't. */
    fun read(bytes: ByteArray): PdfOpen.Text? = null
}

/** Far more than any payslip, receipt or yearly report; a whole book would take minutes to read. */
internal const val MAX_READ_PAGES = 200

internal const val PDF_TEXT_CUT =
    "\n(This PDF's text is too long; the rest of it is missing here.)"

/** Control characters never appear in a row in real text; digits read as glyph numbers become them. */
private val GLYPH_NUMBERS = Regex("[\\u0001-\\u0008\\u000B\\u000C\\u000E-\\u001F]{4,}")

/** PDF text that came out as glyph numbers instead of letters; it can't be read, nor redacted. */
fun isGarbled(text: String): Boolean = GLYPH_NUMBERS.containsMatchIn(text)

/**
 * Reads locked PDFs with PDFBox, so only their text, never the file, is sent on. PDFBox also
 * throws unchecked exceptions on damaged files.
 */
class PdfBoxUnlocker(context: Context) : PdfUnlocker {

    init {
        PDFBoxResourceLoader.init(context.applicationContext)
    }

    override fun open(bytes: ByteArray, passwords: List<String>): PdfOpen {
        try {
            val pages = PDDocument.load(bytes).use { it.numberOfPages }
            return PdfOpen.NotLocked(isLong = pages > MAX_READ_PAGES, pages)
        } catch (_: InvalidPasswordException) {
            // Needs a password; tried below.
        } catch (_: IOException) {
            return PdfOpen.NotLocked()
        } catch (_: RuntimeException) {
            return PdfOpen.NotLocked()
        }
        for (password in passwords) {
            val content = try {
                readContent(bytes, password)
            } catch (_: InvalidPasswordException) {
                continue
            } catch (_: IOException) {
                UNREAD
            } catch (_: RuntimeException) {
                UNREAD
            }
            return content ?: PdfOpen.NoText
        }
        return PdfOpen.Locked
    }

    override fun read(bytes: ByteArray): PdfOpen.Text? = try {
        readContent(bytes, password = "")
    } catch (_: IOException) {
        UNREAD
    } catch (_: RuntimeException) {
        UNREAD
    }

    private fun readContent(bytes: ByteArray, password: String): PdfOpen.Text? =
        PDDocument.load(bytes, password).use { document ->
            // Damaged files may open with none of their pages.
            if (document.numberOfPages == 0) return UNREAD
            val pages = PageStripper().read(document)
            val hasGarbled = pages.any { it.text != null && isGarbled(it.text) }
            val again = if (hasGarbled) readByFonts(bytes, password) else pages
            joinPages(pages, again, isCut = document.numberOfPages > MAX_READ_PAGES)
        }

    /**
     * Some payroll software writes the fonts' ToUnicode maps wrongly. Without them PDFBox falls
     * back to the character table inside each embedded font.
     */
    private fun readByFonts(bytes: ByteArray, password: String): List<PdfPage> =
        PDDocument.load(bytes, password).use { document ->
            document.document.getObjectsByType(COSName.FONT)
                .mapNotNull { it.`object` as? COSDictionary }
                .filter { it.getCOSName(COSName.SUBTYPE) == COSName.TYPE0 }
                .forEach { it.removeItem(COSName.TO_UNICODE) }
            PageStripper().read(document)
        }

    private companion object {
        val UNREAD = PdfOpen.Text("", isPartial = true)
    }
}

/**
 * What one page of a PDF says; [text] is null when most of it couldn't be read. With [isPictured]
 * it shows a picture or lines too, or anything at all if it has no text.
 */
internal class PdfPage(
    val text: String?,
    val glyphs: List<PdfGlyph>,
    val isPictured: Boolean = false,
    /** Which page it is, from 1 on; null for what isn't one of them. */
    val number: Int? = null
) {
    val isReadable get() = text != null && !isGarbled(text)
}

/**
 * A PDF's [pages] put together, with those read [again] another way in their place where that
 * worked. Null when no page holds any text and all could be read; [isCut] when there are more pages.
 */
internal fun joinPages(
    pages: List<PdfPage>,
    again: List<PdfPage>,
    isCut: Boolean = false
): PdfOpen.Text? {
    val best = pages.zip(again) { first, second ->
        if (second.isReadable) second else first
    }
    val readable = best.filter { it.isReadable }
    val text = readable.joinToString("") { it.text.orEmpty() }
    val isPartial = readable.size < best.size
    if (text.isBlank() && !isPartial) return null
    val note = if (isCut && text.isNotBlank()) PDF_TEXT_CUT else ""
    val pictured = readable.filter { it.isPictured }.map { it.text.orEmpty() }
    return PdfOpen.Text(
        text + note,
        readable.flatMap { it.glyphs },
        isPartial,
        isCut,
        pictured,
        unread = best.filterNot { it.isReadable }.mapNotNull { it.number }
    )
}

/** What fills or draws lines. Letters may be drawn like that too, and then they aren't text. */
private val PAINTING = setOf(
    OperatorName.FILL_NON_ZERO,
    OperatorName.LEGACY_FILL_NON_ZERO,
    OperatorName.FILL_EVEN_ODD,
    OperatorName.FILL_NON_ZERO_AND_STROKE,
    OperatorName.FILL_EVEN_ODD_AND_STROKE,
    OperatorName.CLOSE_FILL_NON_ZERO_AND_STROKE,
    OperatorName.CLOSE_FILL_EVEN_ODD_AND_STROKE,
    OperatorName.STROKE_PATH,
    OperatorName.CLOSE_AND_STROKE,
    OperatorName.SHADING_FILL
)

/** Whether something, such as a picture, was laid on the page without being a part of it. */
private val PDPage.hasNotes: Boolean
    get() {
        val notes = cosObject.getDictionaryObject(COSName.ANNOTS) as? COSArray
        return notes != null && notes.size() > 0
    }

/** Reads page by page, so one that can't be read is noticed and the others are still read. */
private class PageStripper : PDFTextStripper() {
    private val pages = mutableListOf<PdfPage>()
    private var glyphs = mutableListOf<PdfGlyph>()

    /** How many characters the page prints, also those whose font doesn't say what they are. */
    private var printed = 0
    private var hasPicture = false
    private var isPainted = false
    private val writer = StringWriter()

    init {
        sortByPosition = true
        endPage = MAX_READ_PAGES
    }

    fun read(document: PDDocument): List<PdfPage> {
        writeText(document, writer)
        // One with nothing of its own is passed over, and may still have a picture laid on it.
        val isCovered = document.pages.any { !it.hasContents() && it.hasNotes }
        return if (isCovered) pages + PdfPage("", emptyList(), isPictured = true) else pages
    }

    override fun processPage(page: PDPage) {
        if (currentPageNo > endPage) return
        glyphs = mutableListOf()
        printed = 0
        hasPicture = false
        isPainted = false
        writer.buffer.setLength(0)
        val isRead = try {
            super.processPage(page)
            // PDFBox leaves out what it has no letter for, so the page would look like a scan.
            glyphs.size * 2 >= printed
        } catch (_: IOException) {
            false
        } catch (_: RuntimeException) {
            false
        }
        val text = if (isRead) writer.toString() else null
        val isCovered = page.hasNotes && text.isNullOrBlank()
        pages += PdfPage(text, glyphs, hasPicture || isPainted || isCovered, currentPageNo)
    }

    /** Pictures and lines are told of here too, though only text is read. */
    override fun processOperator(operator: Operator, operands: List<COSBase>) {
        when (operator.name) {
            OperatorName.BEGIN_INLINE_IMAGE -> hasPicture = true

            OperatorName.DRAW_OBJECT -> {
                val name = operands.firstOrNull() as? COSName
                if (name != null && resources?.isImageXObject(name) == true) hasPicture = true
            }

            in PAINTING -> isPainted = true
        }
        super.processOperator(operator, operands)
    }

    override fun showGlyph(
        textRenderingMatrix: Matrix,
        font: PDFont,
        code: Int,
        unicode: String?,
        displacement: Vector
    ) {
        printed++
        super.showGlyph(textRenderingMatrix, font, code, unicode, displacement)
    }

    /** Also keeps where each character is printed. */
    override fun processTextPosition(text: TextPosition) {
        glyphs += PdfGlyph(
            page = currentPageNo,
            x = text.xDirAdj,
            y = text.yDirAdj,
            width = text.widthDirAdj,
            text = text.unicode.orEmpty()
        )
        super.processTextPosition(text)
    }
}
