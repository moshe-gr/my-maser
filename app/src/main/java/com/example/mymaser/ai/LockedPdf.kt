package com.example.mymaser.ai

import android.content.Context
import com.example.mymaser.finance.statement.looksLikeStatement
import com.example.mymaser.settings.learnedLayouts
import com.example.mymaser.settings.maserBasisFlow
import com.example.mymaser.settings.pdfPasswords
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

/** What opening a PDF on the phone gave. */
sealed interface PdfOpen {
    /** Also a file that can't be opened at all. [isLong] when it has over [MAX_READ_PAGES]. */
    data class NotLocked(val isLong: Boolean = false) : PdfOpen

    data object Locked : PdfOpen

    /** Opened with a password but holds no text, as a scan doesn't. */
    data object NoText : PdfOpen

    /**
     * [glyphs] say where the text is printed, for [readKnownDocument]. With [isPartial], a page or
     * more couldn't be read, and what they say isn't here. With [isCut] there are more pages than
     * are read.
     */
    data class Text(
        val text: String,
        val glyphs: List<PdfGlyph> = emptyList(),
        val isPartial: Boolean = false,
        val isCut: Boolean = false
    ) : PdfOpen
}

fun interface PdfUnlocker {
    fun open(bytes: ByteArray, passwords: List<String>): PdfOpen

    /** What's in a PDF that isn't locked, or null when it holds no text, as a scan doesn't. */
    fun read(bytes: ByteArray): PdfOpen.Text? = null
}

/**
 * Inputs ready to send, with locked PDFs replaced by their redacted text or left out. [entries] were
 * read on the phone, from documents that aren't in [inputs] any more. [page] is what's printed on
 * the PDF in [inputs] when it's the only file there. [statements] are bank and card statements, kept
 * out of [inputs] as they must not be sent unless the user says so. Neither must those [unchecked],
 * which may be statements too: the phone couldn't read all of what would be sent. A file may be in
 * both, when a page that could be read is a statement's. [partlyRead] of the [unreadable] are locked
 * PDFs that may be as well, but can't be sent whatever the user says, as Gemini can't open them.
 * [payslips] are among those that were read, on the phone or to be sent.
 */
data class Unlocked(
    val inputs: List<AiInput>,
    val locked: Int,
    val unreadable: Int,
    val entries: List<DocumentEntry> = emptyList(),
    val page: List<PdfCell>? = null,
    val statements: List<AiInput.File> = emptyList(),
    val unchecked: List<AiInput.File> = emptyList(),
    val partlyRead: Int = 0,
    val payslips: List<AiInput.File> = emptyList()
)

/** For imports and the Gmail check, whose payslips and receipts are short. */
const val MAX_PDF_TEXT_CHARS = 20_000

/**
 * For PDFs that aren't locked, which may be a long statement. Far more than any payslip or receipt,
 * so entries aren't lost to the cut, and still within what Gemini takes at once.
 */
const val MAX_OPEN_PDF_TEXT_CHARS = 200_000

/**
 * The chat compares whole documents, such as a year's statement, so far more is kept. It's for all
 * the locked PDFs in a conversation together, since every request sends their text again.
 */
const val MAX_CHAT_PDF_TEXT_CHARS = 200_000

/** Far more than any payslip, receipt or yearly report; a whole book would take minutes to read. */
internal const val MAX_READ_PAGES = 200

internal const val PDF_TEXT_CUT =
    "\n(This PDF's text is too long; the rest of it is missing here.)"

/** Control characters never appear in a row in real text; digits read as glyph numbers become them. */
private val GLYPH_NUMBERS = Regex("[\\u0001-\\u0008\\u000B\\u000C\\u000E-\\u001F]{4,}")

/** PDF text that came out as glyph numbers instead of letters; it can't be read, nor redacted. */
fun isGarbled(text: String): Boolean = GLYPH_NUMBERS.containsMatchIn(text)

/**
 * Opens locked PDFs among [inputs]; other inputs pass through unchanged. With [redactAll], message
 * text and PDFs that aren't locked are sent as redacted text too, and PDFs that [readKnownDocument]
 * or one of the learned [layouts] can read aren't sent at all, unless [readHere] is off. Photos and
 * scans can only be read as they are. The Tax Authority's report is always sent as its table alone.
 * Bank and card statements are held back, unless the user said to go on with [allowStatements]. So
 * are PDFs that would be sent though the phone couldn't check all of them, unless they're among
 * [sendWhole]: those the user agreed to send as they are, so they aren't read again. A message that
 * came with a file held back, or with one that stays locked, is left out too, see [leavingOut].
 */
fun unlockPdfs(
    given: List<AiInput>,
    unlocker: PdfUnlocker,
    passwords: List<String>,
    maxChars: Int = MAX_PDF_TEXT_CHARS,
    redactAll: Boolean = false,
    readHere: Boolean = redactAll,
    layouts: List<LearnedLayout> = emptyList(),
    allowStatements: Boolean = false,
    sendWhole: Set<AiInput.File> = emptySet()
): Unlocked {
    val opened = given.filterIsInstance<AiInput.File>().filter { it.mimeType == MIME_PDF }
        .associateWith {
            val result = unlocker.open(it.bytes, passwords)
            OpenedPdf(result, it, unlocker, redactAll, isAgreed = it in sendWhole)
        }
    val unchecked = opened.filterValues { it.isUnchecked }.keys
    val statements = if (allowStatements) {
        emptySet()
    } else {
        opened.filterValues { it.isStatement(layouts) }.keys
    }
    val partlyRead = opened.filterValues { it.isPartlyRead }.keys - statements
    // Nobody can tell what's in one that stays locked, so its message waits for the password too.
    val locked = opened.filterValues { it.result == PdfOpen.Locked }.keys
    val held = unchecked + statements + partlyRead + locked
    val pdfs = opened - held
    val inputs = given.leavingOut(held)
    val known = if (readHere) readOnPhone(inputs, pdfs, layouts) else emptyMap()

    fun openText(file: AiInput.File, pdf: OpenedPdf): AiInput {
        val text = pdf.text ?: return file
        val others = passwords.filter { it.length >= MIN_OTHER_PASSWORD_LENGTH }
        val redacted = redactPdfText(text, others, MAX_OPEN_PDF_TEXT_CHARS)
        return AiInput.Text(OPEN_PDF_HEADER + redacted, isReady = true)
    }

    val ready = inputs.mapNotNull { input ->
        if (input is AiInput.Text && redactAll && !input.isReady) {
            // It came with the documents, so it's about what they already gave.
            if (known.isNotEmpty()) return@mapNotNull null
            return@mapNotNull AiInput.Text(redactMessage(input.text, passwords), isReady = true)
        }
        val pdf = pdfs[input] ?: return@mapNotNull input
        if (input in known) return@mapNotNull null
        val report = pdf.cells?.let(::readTaxReport)
        if (report != null) return@mapNotNull AiInput.Text(report.asText(), isReady = true)
        when (pdf.result) {
            is PdfOpen.NotLocked ->
                if (redactAll) openText(input as AiInput.File, pdf) else input

            PdfOpen.Locked, PdfOpen.NoText -> null

            is PdfOpen.Text -> AiInput.Text(
                LOCKED_PDF_HEADER + redactPdfText(pdf.result.text, passwords, maxChars),
                isReady = true
            )
        }
    }
    val sentFile = inputs.filterIsInstance<AiInput.File>().filterNot { it in known }.singleOrNull()
    return Unlocked(
        inputs = ready,
        locked = locked.size,
        unreadable = pdfs.values.count { it.result == PdfOpen.NoText } + partlyRead.size,
        entries = known.values.flatten(),
        // Kept while the model reads, which their glyphs aren't needed for.
        page = if (redactAll) {
            pdfs[sentFile]?.cells?.map { it.copy(glyphs = emptyList()) }
        } else {
            null
        },
        statements = statements.toList(),
        unchecked = unchecked.toList(),
        partlyRead = partlyRead.size,
        payslips = pdfs.filterValues { it.cells?.let(::looksLikePayslip) == true }.keys.toList()
    )
}

/** Without [files], nor any message that came with them, as it may be about them. */
internal fun List<AiInput>.leavingOut(files: Collection<AiInput.File>): List<AiInput> =
    if (files.isEmpty()) this else filterNot { it in files || (it is AiInput.Text && !it.isReady) }

/** More than a scanner's own stamp or a page number adds to pages that are pictures. */
private const val MAX_STAMP_LETTERS = 200

/**
 * Whether [text] is too little to be what the page says, so the page must be a scan. A stamp
 * repeated on every page counts once.
 */
private fun isOnlyStamp(text: String): Boolean = !mayHoldAmount(text) &&
    text.lines().map { it.trim() }.distinct()
        .sumOf { it.count(Char::isLetter) } < MAX_STAMP_LETTERS

/**
 * [content] is what the PDF holds, whether it was locked or not; null when it's nothing that can be
 * read, or there's no use in reading it. Laying a long PDF out takes a while, so it's done once and
 * only when asked for. [isAgreed] when the user said to send it as it is.
 */
private class OpenedPdf(
    val result: PdfOpen,
    file: AiInput.File,
    unlocker: PdfUnlocker,
    private val redactAll: Boolean,
    private val isAgreed: Boolean
) {
    /** With [redactAll] a long PDF may go as the text that was read, else it's sent whole anyway. */
    private val isWorthReading = !isAgreed && (redactAll || !isLong)
    private val isLong get() = result is PdfOpen.NotLocked && result.isLong
    val content: PdfOpen.Text? by lazy {
        when (result) {
            is PdfOpen.NotLocked -> if (isWorthReading) unlocker.read(file.bytes) else null
            is PdfOpen.Text -> result
            PdfOpen.Locked, PdfOpen.NoText -> null
        }
    }
    val cells: List<PdfCell>? by lazy { content?.let { cellsOf(it.glyphs) } }

    /** What its pages say, or null when they're pictures, or can't be read. */
    val text: String? by lazy { content?.text?.takeUnless(::isOnlyStamp) }

    /**
     * Whether it may hold a statement the phone couldn't see. The part that could be read isn't
     * sent alone either, as entries on the rest would be lost.
     */
    val isUnchecked: Boolean
        get() = result is PdfOpen.NotLocked && !isAgreed &&
            (content?.isPartial == true || (isLong && (!redactAll || text == null)))

    /** Locked, with a page that couldn't be read. The rest of it would pass for all of it. */
    val isPartlyRead: Boolean get() = result is PdfOpen.Text && result.isPartial

    /**
     * Goes by all of the pages, as a statement may come after any number of others. A document the
     * phone knows may have a table of payments too, but that says nothing of the pages after it.
     */
    fun isStatement(layouts: List<LearnedLayout>): Boolean {
        val shown = cells ?: return false
        if (!looksLikeStatement(shown)) return false
        // Only the report's table is sent then, whatever else is in the file.
        if (readTaxReport(shown) != null && !isUnchecked) return false
        val isKnown = readKnownDocument(shown) != null ||
            readLearnedDocument(shown, layouts) != null
        if (!isKnown) return true
        val known = knownPages(shown, layouts)
        return looksLikeStatement(shown.filterNot { it.page in known })
    }
}

/**
 * The entries of each of [pdfs] that the phone can read by itself. A message may be about any of
 * the documents it came with, and the model needs both to tell one donation from two. So with a
 * message it's all of the documents or none, and none when it states an amount, even one of theirs:
 * another donation may be as much, and there's no end to the ways to tell of one.
 */
private fun readOnPhone(
    inputs: List<AiInput>,
    pdfs: Map<AiInput.File, OpenedPdf>,
    layouts: List<LearnedLayout>
): Map<AiInput.File, List<DocumentEntry>> {
    val known = buildMap {
        pdfs.forEach { [file, pdf] ->
            val cells = pdf.cells ?: return@forEach
            val entries = readKnownDocument(cells)
                ?: readLearnedDocument(cells, layouts)?.let(::listOf)
            if (entries != null) put(file, entries)
        }
    }
    val messages = inputs.filterIsInstance<AiInput.Text>()
    if (messages.isEmpty() || known.isEmpty()) return known
    val receipts = known.values.flatten().mapNotNull { it.receipt?.toDoubleOrNull() }
    val coversAll = inputs.all { it is AiInput.Text || it in known } &&
        messages.all { statesNoAmount(it.text, receipts) }
    return if (coversAll) known else emptyMap()
}

private const val LOCKED_PDF_HEADER =
    "Text of a password-protected PDF, read on the user's phone:\n"

private const val OPEN_PDF_HEADER = "Text of a PDF, read on the user's phone:\n"

/** How much of a locked PDF's own text [sent] holds, or null when it's any other text. */
internal fun lockedPdfChars(sent: String): Int? = sent.takeIf { it.startsWith(LOCKED_PDF_HEADER) }
    ?.removePrefix(LOCKED_PDF_HEADER)?.removeSuffix(PDF_TEXT_CUT)?.length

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
            return PdfOpen.NotLocked(isLong = pages > MAX_READ_PAGES)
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

/** What one page of a PDF says; [text] is null when most of it couldn't be read. */
internal class PdfPage(val text: String?, val glyphs: List<PdfGlyph>) {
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
    return PdfOpen.Text(text + note, readable.flatMap { it.glyphs }, isPartial, isCut)
}

/** Reads page by page, so one that can't be read is noticed and the others are still read. */
private class PageStripper : PDFTextStripper() {
    private val pages = mutableListOf<PdfPage>()
    private var glyphs = mutableListOf<PdfGlyph>()

    /** How many characters the page prints, also those whose font doesn't say what they are. */
    private var printed = 0
    private val writer = StringWriter()

    init {
        sortByPosition = true
        endPage = MAX_READ_PAGES
    }

    fun read(document: PDDocument): List<PdfPage> {
        writeText(document, writer)
        return pages
    }

    override fun processPage(page: PDPage) {
        if (currentPageNo > endPage) return
        glyphs = mutableListOf()
        printed = 0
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
        pages += PdfPage(if (isRead) writer.toString() else null, glyphs)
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

/** Opens PDFs with the passwords saved in Settings, off the main thread. */
class LockedPdfOpener(private val context: Context) {

    private val unlocker by lazy { PdfBoxUnlocker(context) }

    /** Keeps at most [maxChars] of each PDF's text. */
    suspend fun open(
        inputs: List<AiInput>,
        maxChars: Int = MAX_PDF_TEXT_CHARS,
        allowStatements: Boolean = false,
        sendWhole: Set<AiInput.File> = emptySet()
    ): Unlocked {
        if (inputs.none { it is AiInput.File && it.mimeType == MIME_PDF }) {
            return Unlocked(
                inputs,
                0,
                0
            )
        }
        val passwords = context.pdfPasswords()
        return withContext(Dispatchers.Default) {
            unlockPdfs(
                inputs,
                unlocker,
                passwords,
                maxChars,
                allowStatements = allowStatements,
                sendWhole = sendWhole
            )
        }
    }

    /**
     * For imports and the Gmail check, which only need amounts, names and dates: message text and
     * every PDF that has text are redacted as well. With [readHere] off, documents the phone could
     * read are sent too.
     */
    suspend fun openRedacted(
        inputs: List<AiInput>,
        readHere: Boolean = true,
        allowStatements: Boolean = false,
        sendWhole: Set<AiInput.File> = emptySet()
    ): Unlocked {
        val passwords = context.pdfPasswords()
        val basis = context.maserBasisFlow().first()
        val layouts = context.learnedLayouts().filter { it.suits(basis) }
        return withContext(Dispatchers.Default) {
            unlockPdfs(
                inputs,
                unlocker,
                passwords,
                redactAll = true,
                readHere = readHere,
                layouts = layouts,
                allowStatements = allowStatements,
                sendWhole = sendWhole
            )
        }
    }
}
