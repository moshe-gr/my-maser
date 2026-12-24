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
import com.tom_roush.pdfbox.pdmodel.encryption.InvalidPasswordException
import com.tom_roush.pdfbox.text.PDFTextStripper
import com.tom_roush.pdfbox.text.TextPosition
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

/** What opening a PDF on the phone gave. */
sealed interface PdfOpen {
    data object NotLocked : PdfOpen

    data object Locked : PdfOpen

    /** Opened with a password but holds no readable text, e.g. a scan or a damaged file. */
    data object NoText : PdfOpen

    /** [glyphs] say where the text is printed, for [readKnownDocument]. */
    data class Text(val text: String, val glyphs: List<PdfGlyph> = emptyList()) : PdfOpen
}

fun interface PdfUnlocker {
    fun open(bytes: ByteArray, passwords: List<String>): PdfOpen

    /** What's in a PDF that isn't locked, or null when it holds no readable text. */
    fun read(bytes: ByteArray): PdfOpen.Text? = null

    /** Whether a PDF that isn't locked has more pages than [read] goes over. */
    fun isTooLong(bytes: ByteArray): Boolean = false
}

/**
 * Inputs ready to send, with locked PDFs replaced by their redacted text or left out. [entries] were
 * read on the phone, from documents that aren't in [inputs] any more. [page] is what's printed on
 * the PDF in [inputs] when it's the only file there. [statements] are bank and card statements, kept
 * out of [inputs] as they must not be sent unless the user says so. Neither must those [tooLong] to
 * tell what's on every page.
 */
data class Unlocked(
    val inputs: List<AiInput>,
    val locked: Int,
    val unreadable: Int,
    val entries: List<DocumentEntry> = emptyList(),
    val page: List<PdfCell>? = null,
    val statements: List<AiInput.File> = emptyList(),
    val tooLong: List<AiInput.File> = emptyList()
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
 * are PDFs that would be sent whole and are too long to look for one in.
 */
fun unlockPdfs(
    given: List<AiInput>,
    unlocker: PdfUnlocker,
    passwords: List<String>,
    maxChars: Int = MAX_PDF_TEXT_CHARS,
    redactAll: Boolean = false,
    readHere: Boolean = redactAll,
    layouts: List<LearnedLayout> = emptyList(),
    allowStatements: Boolean = false
): Unlocked {
    val opened = given.filterIsInstance<AiInput.File>().filter { it.mimeType == MIME_PDF }
        .associateWith { OpenedPdf(unlocker.open(it.bytes, passwords), it, unlocker) }
    val tooLong = if (allowStatements) {
        emptySet()
    } else {
        opened.filter { [file, pdf] ->
            val isSentWhole = pdf.result == PdfOpen.NotLocked && !(redactAll && pdf.text != null)
            isSentWhole && unlocker.isTooLong(file.bytes)
        }.keys
    }
    val statements = if (allowStatements) {
        emptySet()
    } else {
        (opened - tooLong).filterValues { it.isStatement(layouts) }.keys
    }
    val inputs = given - tooLong - statements
    val pdfs = opened - tooLong - statements
    val known = if (readHere) readOnPhone(inputs, pdfs, layouts) else emptyMap()

    fun openText(file: AiInput.File, pdf: OpenedPdf): AiInput {
        val text = pdf.text ?: return file
        val others = passwords.filter { it.length >= MIN_OTHER_PASSWORD_LENGTH }
        val redacted = redactPdfText(text, others, MAX_OPEN_PDF_TEXT_CHARS)
        return AiInput.Text(OPEN_PDF_HEADER + redacted, isReady = true)
    }

    val ready = inputs.mapNotNull { input ->
        if (input is AiInput.Text && redactAll && !input.isReady) {
            // It came with the documents, so it's about what they already gave, or one held back.
            if (known.isNotEmpty() || tooLong.isNotEmpty()) return@mapNotNull null
            return@mapNotNull AiInput.Text(redactMessage(input.text, passwords), isReady = true)
        }
        val pdf = pdfs[input] ?: return@mapNotNull input
        if (input in known) return@mapNotNull null
        val report = pdf.cells?.let(::readTaxReport)
        if (report != null) return@mapNotNull AiInput.Text(report.asText(), isReady = true)
        when (pdf.result) {
            PdfOpen.NotLocked ->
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
        locked = pdfs.values.count { it.result == PdfOpen.Locked },
        unreadable = pdfs.values.count { it.result == PdfOpen.NoText },
        entries = known.values.flatten(),
        page = if (redactAll) pdfs[sentFile]?.cells else null,
        statements = statements.toList(),
        tooLong = tooLong.toList()
    )
}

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
 * [content] is what the PDF holds, whether it was locked or not; null when it can't be read. Laying
 * a long PDF out takes a while, so it's done once and only when asked for.
 */
private class OpenedPdf(val result: PdfOpen, file: AiInput.File, unlocker: PdfUnlocker) {
    val content: PdfOpen.Text? by lazy {
        if (result == PdfOpen.NotLocked) unlocker.read(file.bytes) else result as? PdfOpen.Text
    }
    val cells: List<PdfCell>? by lazy { content?.let { cellsOf(it.glyphs) } }

    /** What its pages say, or null when they're pictures, or can't be read. */
    val text: String? by lazy { content?.text?.takeUnless(::isOnlyStamp) }

    /**
     * Goes by all of the pages, as a statement may come after any number of others. A document the
     * phone knows may have a table of payments too, but that says nothing of the pages after it.
     */
    fun isStatement(layouts: List<LearnedLayout>): Boolean {
        val shown = cells ?: return false
        // Only the table of the Tax Authority's report is ever sent, whatever else is in the file.
        if (!looksLikeStatement(shown) || readTaxReport(shown) != null) return false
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
            PDDocument.load(bytes).close()
            return PdfOpen.NotLocked
        } catch (_: InvalidPasswordException) {
            // Needs a password; tried below.
        } catch (_: IOException) {
            return PdfOpen.NotLocked
        } catch (_: RuntimeException) {
            return PdfOpen.NotLocked
        }
        for (password in passwords) {
            val content = try {
                readContent(bytes, password)
            } catch (_: InvalidPasswordException) {
                continue
            } catch (_: IOException) {
                return PdfOpen.NoText
            } catch (_: RuntimeException) {
                return PdfOpen.NoText
            }
            return content ?: PdfOpen.NoText
        }
        return PdfOpen.Locked
    }

    override fun read(bytes: ByteArray): PdfOpen.Text? = try {
        readContent(bytes, password = "")
    } catch (_: IOException) {
        null
    } catch (_: RuntimeException) {
        null
    }

    override fun isTooLong(bytes: ByteArray): Boolean = try {
        PDDocument.load(bytes).use { it.numberOfPages > MAX_READ_PAGES }
    } catch (_: IOException) {
        false
    } catch (_: RuntimeException) {
        false
    }

    private fun readContent(bytes: ByteArray, password: String): PdfOpen.Text? =
        readText(bytes, password).let {
            if (isGarbled(it.text)) readText(bytes, password, trustUnicodeMaps = false) else it
        }.takeUnless { it.text.isBlank() || isGarbled(it.text) }

    /**
     * Some payroll software writes the fonts' ToUnicode maps wrongly. Without [trustUnicodeMaps]
     * they're dropped, and PDFBox falls back to the character table inside each embedded font.
     */
    private fun readText(
        bytes: ByteArray,
        password: String,
        trustUnicodeMaps: Boolean = true
    ): PdfOpen.Text = PDDocument.load(bytes, password).use { document ->
        if (!trustUnicodeMaps) {
            document.document.getObjectsByType(COSName.FONT)
                .mapNotNull { it.`object` as? COSDictionary }
                .filter { it.getCOSName(COSName.SUBTYPE) == COSName.TYPE0 }
                .forEach { it.removeItem(COSName.TO_UNICODE) }
        }
        val stripper = GlyphStripper().apply { endPage = MAX_READ_PAGES }
        val text = stripper.getText(document)
        val isCut = document.numberOfPages > MAX_READ_PAGES && text.isNotBlank()
        PdfOpen.Text(if (isCut) text + PDF_TEXT_CUT else text, stripper.glyphs)
    }
}

/** Also keeps where each character is printed. */
private class GlyphStripper : PDFTextStripper() {
    val glyphs = mutableListOf<PdfGlyph>()

    init {
        sortByPosition = true
    }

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
        allowStatements: Boolean = false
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
            unlockPdfs(inputs, unlocker, passwords, maxChars, allowStatements = allowStatements)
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
        allowStatements: Boolean = false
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
                allowStatements = allowStatements
            )
        }
    }
}
