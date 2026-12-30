package com.example.mymaser.finance

import android.app.Application
import android.os.SystemClock
import android.util.Log
import com.example.mymaser.ai.gemini.AiResult
import com.example.mymaser.ai.reading.GeminiTableReader
import com.example.mymaser.ai.reading.PictureContent
import com.example.mymaser.core.dataStore
import com.example.mymaser.document.PdfBoxUnlocker
import com.example.mymaser.document.ReadingProgress
import com.example.mymaser.document.ReadingStep
import com.example.mymaser.document.SentToGemini
import com.example.mymaser.finance.data.Account
import com.example.mymaser.finance.data.FinanceDao
import com.example.mymaser.finance.data.FinanceData
import com.example.mymaser.finance.data.SavedImport
import com.example.mymaser.finance.data.Statement
import com.example.mymaser.finance.data.StatementLayout
import com.example.mymaser.finance.domain.accountFor
import com.example.mymaser.finance.domain.withDeposits
import com.example.mymaser.finance.paper.LoanPaperKind
import com.example.mymaser.finance.paper.PaperKind
import com.example.mymaser.finance.paper.PayTotals
import com.example.mymaser.finance.paper.describe
import com.example.mymaser.finance.paper.likelyKindOf
import com.example.mymaser.finance.paper.paperKindOf
import com.example.mymaser.finance.paper.readLoans
import com.example.mymaser.finance.paper.readPayslip
import com.example.mymaser.finance.scan.MAX_SCAN_PAGES
import com.example.mymaser.finance.scan.PageCover
import com.example.mymaser.finance.scan.ScanPage
import com.example.mymaser.finance.scan.ScannedPages
import com.example.mymaser.finance.scan.covered
import com.example.mymaser.finance.scan.readPages
import com.example.mymaser.finance.scan.scanPages
import com.example.mymaser.finance.statement.ColumnMap
import com.example.mymaser.finance.statement.StatementKind
import com.example.mymaser.finance.statement.StatementRead
import com.example.mymaser.finance.statement.StatementTable
import com.example.mymaser.finance.statement.chooseColumns
import com.example.mymaser.finance.statement.describeLayout
import com.example.mymaser.finance.statement.firstDatedRow
import com.example.mymaser.finance.statement.headerIn
import com.example.mymaser.finance.statement.isMostlyUnread
import com.example.mymaser.finance.statement.layoutKey
import com.example.mymaser.finance.statement.ofPages
import com.example.mymaser.finance.statement.parseStatement
import com.example.mymaser.finance.statement.readStatementFile
import com.example.mymaser.finance.statement.titles
import com.example.mymaser.preferences.SettingsKeys
import com.example.mymaser.preferences.aiEnabledFlow
import com.example.mymaser.preferences.displayCurrencyFlow
import com.example.mymaser.preferences.pdfPasswords
import com.example.mymaser.records.SaveOrigin
import java.security.MessageDigest
import java.time.LocalDate
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

private const val TAG = "MyMaserFinance"
private const val SAMPLES = 3

private val PaperKind.content: PictureContent
    get() = when (this) {
        PaperKind.Statement -> PictureContent.Transactions
        PaperKind.Loan, PaperKind.Payslip -> PictureContent.Labels
    }

/** How saving what was imported went. */
sealed interface ImportSaved {
    /** [saved] is what was added, to undo it. [itemId] is what Muse sent it as. */
    data class Done(val saved: SavedImport, val itemId: String? = null) : ImportSaved

    /** The data isn't as the review saw it. Nothing was saved, and it stays open. */
    data object Changed : ImportSaved

    data object Failed : ImportSaved

    /** What Muse sent was saved or dismissed in another window. Nothing was saved. */
    data object NoLongerWaiting : ImportSaved
}

/** The [pages] of a picture, or why there are none, and the [table] the phone read off them. */
private data class PhoneRead(val pages: StatementImport, val table: StatementTable?)

/** What was read already, taken for something else or with the columns the user chose. */
private val AGAIN_STEPS = listOf(ReadingStep.FindDetails, ReadingStep.Compare)

private val SENDING_STEPS = listOf(
    ReadingStep.PreparePages,
    ReadingStep.Gemini,
    ReadingStep.CheckAnswer,
    ReadingStep.Compare
)

/**
 * Takes files through to the database, one after the other: reading, asking about columns when they
 * aren't known, and a review. [originOf] is what Muse sent as an id, to save it once. [runChange]
 * runs what must not stop halfway.
 */
class StatementImporter internal constructor(
    private val app: Application,
    private val store: FinanceData,
    scope: CoroutineScope,
    private val originOf: (itemId: String) -> SaveOrigin? = { null },
    private val runChange: (suspend () -> Unit) -> Unit
) {
    private val unlocker by lazy { PdfBoxUnlocker(app) }
    private val pictureReader by lazy { GeminiTableReader(app) }
    private val queue = StatementQueue(scope, ::read)

    val state: StateFlow<StatementImport> = queue.state

    /** How far the reading is, while the [state] is that something is being read. */
    val progress: StateFlow<ReadingProgress?> = queue.progress

    private val _openImport = MutableStateFlow(false)

    /** Whether a statement came that the import screen should open for. */
    val openImport: StateFlow<Boolean> = _openImport.asStateFlow()

    internal val isSaving: Boolean get() = state.value.isBeingSaved

    /**
     * What the phone reads off a picture. It takes long, so it isn't read again when other work on
     * the document starts over.
     */
    private val phoneReading = KeptWork<PhoneRead>(scope)

    /** The pages of what's on screen, when it's what the phone read off them. */
    private var readOnPhone: StatementImport.Covering? = null

    /** The PDF on screen, whose pages are drawn only if Gemini is to read them. */
    private var shownPdf: ShownPdf? = null

    /** [kind] is what it most likely is, or what the user said it is. */
    private class ShownPdf(val file: StatementFile, val documentHash: String, val kind: PaperKind)

    private val review get() = state.value as? StatementImport.Review

    fun opened() {
        _openImport.value = false
    }

    /** What's on screen stays there; more files wait their turn after it. */
    internal fun add(loads: List<suspend () -> StatementFile?>) {
        if (loads.isEmpty()) return
        _openImport.value = true
        queue.add(loads)
    }

    /** Opens what Muse sent as [itemId], which is only shown again if it's here already. */
    internal fun add(itemId: String, load: suspend () -> StatementFile?) {
        _openImport.value = true
        queue.add(listOf(load), itemId)
    }

    /** Leaves this statement, and goes on to the next one if there is one. */
    fun skip() {
        // Saving goes on to the next by itself.
        if (!isSaving) next()
    }

    private fun next() {
        forgetPages()
        queue.next()
    }

    internal fun clear() {
        forgetPages()
        queue.clear()
    }

    /** The pages take a lot of memory, so nothing holds them here once they aren't needed. */
    private fun forgetPages() {
        phoneReading.forget()
        readOnPhone = null
        shownPdf = null
    }

    private suspend fun read(file: StatementFile): StatementImport {
        file.document?.let {
            at(ReadingStep.Compare)
            return store.reviewOf(it, hashOf(file.parts), LocalDate.now())
        }
        val passwords = app.pdfPasswords()
        // Before anything is compared with the data, so that it's never newer than that.
        val dataVersion = store.dataVersion
        val [read, hash] = withContext(Dispatchers.Default) {
            readStatementFile(file.bytes, unlocker, passwords) to hashOf(file.parts)
        }
        return when (read) {
            is StatementRead.Table -> {
                at(ReadingStep.FindDetails)
                val source = PaperSource(read.table, hash)
                val kind = withContext(Dispatchers.Default) { paperKindOf(read.table) }
                readAs(kind, source).orPagesOf(file, source, dataVersion)
            }

            is StatementRead.Failed -> when {
                read.reason == StatementRead.Reason.Picture -> readPicture(file, hash)

                read.table == null -> StatementImport.Failed(read.reason)

                else -> {
                    at(ReadingStep.FindDetails)
                    val source = PaperSource(read.table, hash)
                    readLabels(source, read.reason).orPagesOf(file, source, dataVersion)
                }
            }
        }
    }

    private fun at(step: ReadingStep) = queue.reading?.change { it.at(step) }

    /**
     * What the phone read, or when it doesn't understand the PDF in [file], its pages to cover, as
     * for a photo. So one laid out like no other can still be read, by Gemini. While that's off,
     * what there is comes first, and the pages when the user asks for them.
     */
    private suspend fun StatementImport.orPagesOf(
        file: StatementFile,
        source: PaperSource,
        dataVersion: Int
    ): StatementImport {
        if (!source.table.canBeCovered) return this
        val kind = withContext(Dispatchers.Default) { likelyKindOf(source.table) }
        shownPdf = ShownPdf(file, source.documentHash, kind)
        if (isUnderstoodAs(kind) || !isAiOn()) return this
        val pages = drawn(file, source.documentHash) ?: return withoutPages()
        // Of a letter that nothing was read from, there's still a form of its kind to fill in.
        val shown = if (paperKind == kind) this else readAs(kind, source)
        return pages.ofUnknownPdf(shown, kind, source, dataVersion)
            .orChoosing(source.table.loanPages)
    }

    /** A letter has no table, and may still say what a loan comes to. */
    private suspend fun readLabels(
        source: PaperSource,
        reason: StatementRead.Reason
    ): StatementImport {
        val kind = withContext(Dispatchers.Default) { paperKindOf(source.table) }
        if (kind != PaperKind.Statement) return readAs(kind, source)
        val layout = withContext(Dispatchers.Default) { source.table.paper.describe() }
        return StatementImport.Failed(reason, layout, source)
    }

    private suspend fun readAs(kind: PaperKind, source: PaperSource): StatementImport =
        when (kind) {
            PaperKind.Statement -> understand(source.table, source.documentHash)
            PaperKind.Loan -> reviewLoans(source)
            PaperKind.Payslip -> reviewPayslip(source)
        }

    /** The user says that it's something else than what it was taken for. */
    fun readAs(kind: PaperKind) {
        val source = state.value.source ?: return
        shownPdf = shownPdf?.let { ShownPdf(it.file, it.documentHash, kind) }
        queue.run(steps = AGAIN_STEPS) { readAs(kind, source) }
    }

    private suspend fun reviewLoans(source: PaperSource): StatementImport {
        val currency = app.displayCurrencyFlow().first()
        // Before asking for the loans, so that it's never newer than they are.
        val dataVersion = store.dataVersion
        val holdings = store.ask { it.holdings() }
        // By the time it's read, the file on screen may be the next one.
        val reading = queue.reading
        return withContext(Dispatchers.Default) {
            val today = LocalDate.now()
            val read = readLoans(source.table.paper)?.comparedOn(today)
            Log.i(TAG, "Read ${read?.loans?.size ?: 0} loans")
            reading?.change { it.at(ReadingStep.Compare) }
            StatementImport.LoanReview(
                table = source.table,
                documentHash = source.documentHash,
                kind = read?.kind ?: LoanPaperKind.Balance,
                loans = read?.toDrafts(currency, holdings, today)
                    ?: listOf(LoanDraft(currency = currency)),
                total = read?.total,
                missing = read?.missing ?: 0,
                hasOtherSchedule = read?.hasOtherSchedule == true,
                hasOtherBalances = read?.hasOtherBalances == true,
                layout = if (read == null) source.table.paper.describe() else null,
                dataVersion = dataVersion
            )
        }
    }

    /** The same loans among those the data holds now. */
    private suspend fun matchedAgain(shown: StatementImport.LoanReview): StatementImport {
        val dataVersion = store.dataVersion
        val holdings = store.ask { it.holdings() }
        // Something may have been corrected meanwhile. If it's being saved too, that is refused, as
        // it goes by the data that's gone, and only what's on screen then is given back.
        val now = state.value as? StatementImport.LoanReview ?: shown
        return now.copy(
            loans = now.loans.matchedWith(holdings, comesAlone = now.isData),
            dataVersion = dataVersion,
            isSaving = false
        )
    }

    fun chooseLoanPaper(kind: LoanPaperKind) = updateLoans { it.choosing(kind) }

    fun changeLoan(index: Int, change: (LoanDraft) -> LoanDraft) =
        updateLoans { it.changing(index, change) }

    fun addLoan() = updateLoans { it.adding() }

    private fun updateLoans(change: (StatementImport.LoanReview) -> StatementImport.LoanReview) =
        queue.update { if (it is StatementImport.LoanReview && !it.isSaving) change(it) else it }

    private suspend fun reviewPayslip(source: PaperSource): StatementImport {
        val currency = app.displayCurrencyFlow().first()
        val dataVersion = store.dataVersion
        return withContext(Dispatchers.Default) {
            val read = readPayslip(source.table.paper)
            Log.i(TAG, "Read ${if (read == null) "no" else "a"} payslip")
            StatementImport.PayslipReview(
                table = source.table,
                documentHash = source.documentHash,
                draft =
                    read?.toDraft(currency, LocalDate.now()) ?: PayslipDraft(currency = currency),
                totals = read?.totals ?: PayTotals(),
                hasMore = read?.hasMore == true,
                layout = if (read == null) source.table.paper.describe() else null,
                dataVersion = dataVersion
            )
        }
    }

    fun changePayslip(change: (PayslipDraft) -> PayslipDraft) =
        updatePayslip { it.changing(change) }

    fun replacePayslip(id: Long?) = updatePayslip { it.replacing(id) }

    /** The one to replace was of data that's gone, so the user chooses among those there are now. */
    private fun askedAgain(shown: StatementImport.PayslipReview) =
        shown.copy(replaces = null, isAnother = false, dataVersion = store.dataVersion)

    private fun updatePayslip(
        change: (StatementImport.PayslipReview) -> StatementImport.PayslipReview
    ) = queue.update { if (it is StatementImport.PayslipReview && !it.isSaving) change(it) else it }

    /**
     * The phone reads it first, by itself. Only when it doesn't understand it, or the user isn't
     * content with that, are the pages covered to be sent.
     */
    private suspend fun readPicture(file: StatementFile, documentHash: String): StatementImport {
        queue.reading?.change { it.adding(ReadingStep.ReadPages) }
        val [pages, table] = phoneReading.of(documentHash) {
            val pages = askToCover(file, documentHash)
            PhoneRead(pages, readOnPhone(pages))
        }
        return understood(pages, table)
    }

    /** What to show for the pages of a picture, which the phone read into [table], if it could. */
    private suspend fun understood(
        pages: StatementImport,
        table: StatementTable?
    ): StatementImport {
        if (pages !is StatementImport.Covering) return pages
        if (pages.pages.isEmpty()) return pages.orChoosing()
        if (table == null) return pages.orRead(null)
        at(ReadingStep.FindDetails)
        val kind = withContext(Dispatchers.Default) { paperKindOf(table) }
        val source = PaperSource(table, pages.documentHash)
        return readOnPhoneAs(pages.copy(kind = kind, source = source))
    }

    /** Null also when there are no pages to read yet, as the user has to choose them. */
    private suspend fun readOnPhone(asked: StatementImport): StatementTable? {
        if (asked !is StatementImport.Covering || asked.pages.isEmpty()) return null
        val start = SystemClock.elapsedRealtime()
        // Of this file, also when the next one's turn comes meanwhile.
        val reading = queue.reading
        val table = readPages(app.assets, asked.pages) { share ->
            reading?.change { it.reading(ReadingStep.ReadPages, share) }
        }
        val seconds = (SystemClock.elapsedRealtime() - start) / 1000f
        Log.i(TAG, "Read ${asked.pages.size} pages on the phone in $seconds s")
        return table?.ofPages(asked.numbers, asked.pagesInAll)
    }

    /** What the phone read off [pages] as their kind, or the pages again when that isn't it. */
    private suspend fun readOnPhoneAs(pages: StatementImport.Covering): StatementImport {
        val dataVersion = store.dataVersion
        val read = pages.source?.let { readAs(pages.kind, it) }
        // More may have been covered meanwhile.
        val now = state.value as? StatementImport.Covering ?: pages
        val shown = now.orRead(read, dataVersion)
        if (shown !is StatementImport.Covering) readOnPhone = now
        return shown
    }

    /** Covers the pages the phone read, for Gemini to read them instead. */
    fun useGemini() {
        shownPdf?.let { pdf ->
            if (readOnPhone == null) return useGemini(pdf)
        }
        val asked = readOnPhone?.insteadOf(state.value, store.dataVersion) ?: return
        // From here on they're only in what's on screen.
        forgetPages()
        queue.run(meanwhile = asked) { asked }
    }

    /** Its pages are drawn first, and what the phone read stays when they can't be. */
    private fun useGemini(pdf: ShownPdf) {
        val shown = state.value
        val source = shown.source?.takeIf { it.documentHash == pdf.documentHash } ?: return
        if (shown is StatementImport.Review && shown.isComparing) return
        val dataVersion = store.dataVersion
        queue.run(steps = listOf(ReadingStep.DrawPages)) {
            val asked = drawn(pdf.file, pdf.documentHash)?.copy(isPdf = true)
                ?.insteadOf(shown, dataVersion, pdf.kind)
            when (asked?.kind) {
                null -> shown.withoutPages()

                shown.paperKind -> asked.orChoosing(source.table.loanPages)

                // As when they're offered at once, there's a form of its kind to fill in.
                else -> asked.copy(source = source, before = readAs(asked.kind, source))
                    .orChoosing(source.table.loanPages)
            }
        }
    }

    /**
     * The pages of a PDF, which isn't needed itself after this, or none of them when there are too
     * many; null when they can't be drawn.
     */
    private suspend fun drawn(file: StatementFile, documentHash: String) =
        (askToCover(file, documentHash) as? StatementImport.Covering).also {
            // While they're being chosen, the user may still go back to what the phone read of it.
            if (it?.pdf == null) shownPdf = null
        }

    /** One of a PDF with too many pages, by its [number] in it. */
    fun choosePage(number: Int, isChosen: Boolean) = queue.update {
        if (it is StatementImport.Choosing) it.choosing(number, isChosen) else it
    }

    /** Goes on with the pages the user chose. Those of a scan, the phone tries to read first. */
    fun useChosen() {
        val choice = state.value as? StatementImport.Choosing ?: return
        val numbers = choice.chosen.sorted().ifEmpty { return }
        if (!choice.isForPhone) {
            queue.run(steps = listOf(ReadingStep.DrawPages)) { drawn(choice, numbers) }
            return
        }
        queue.run(steps = listOf(ReadingStep.ReadPages) + AGAIN_STEPS) {
            val [pages, table] = phoneReading.of("${choice.asked.documentHash} $numbers") {
                val pages = drawn(choice, numbers)
                PhoneRead(pages, readOnPhone(pages))
            }
            // Another time it may work.
            if (pages !is StatementImport.Covering) phoneReading.forget()
            understood(choice.withCovers(pages, numbers), table)
        }
    }

    private suspend fun drawn(
        choice: StatementImport.Choosing,
        numbers: List<Int>
    ): StatementImport {
        val pages = choice.asked.pagesAt(numbers) { missing ->
            val scanned = withContext(Dispatchers.Default) {
                scanPages(listOf(choice.pdf), numbers = missing) { ensureActive() }
            }
            (scanned as? ScannedPages.Pages)?.pages
        } ?: return choice.copy(isUnreadable = true)
        // The pages hold the PDF from here on.
        shownPdf = null
        return choice.asked.having(pages, numbers)
    }

    /** The user wants other pages of a long PDF than the ones chosen before. */
    fun chooseAgain() {
        val choice = (state.value as? StatementImport.Covering)?.choosingAgain() ?: return
        queue.run(meanwhile = choice) { choice }
    }

    /** Leaves the pages unsent, for what the phone read off them, or the choice of others. */
    fun backToPhone() {
        val now = state.value
        val asked = (now as? StatementImport.Choosing)?.asked
            ?: now as? StatementImport.Covering ?: return
        if (now is StatementImport.Choosing && asked.pages.isNotEmpty()) {
            queue.run(meanwhile = asked) { asked }
            return
        }
        val shown = asked.before ?: return
        readOnPhone = asked.copy(before = null).takeIf { it.pages.isNotEmpty() }
        when (shown) {
            is StatementImport.Review -> compareAgain(shown) {
                if (asked.dataVersion == store.dataVersion) it else inNewData(it)
            }

            is StatementImport.LoanReview -> queue.run(meanwhile = shown) {
                if (shown.dataVersion == store.dataVersion) shown else matchedAgain(shown)
            }

            is StatementImport.PayslipReview -> queue.run(meanwhile = shown) {
                if (shown.dataVersion == store.dataVersion) shown else askedAgain(shown)
            }

            else -> queue.run(meanwhile = shown) { shown }
        }
    }

    private suspend fun askToCover(file: StatementFile, documentHash: String): StatementImport {
        if (file.photos > MAX_SCAN_PAGES) {
            return StatementImport.Failed(StatementRead.Reason.TooManyPages)
        }
        val scanned = withContext(Dispatchers.Default) {
            scanPages(file.parts, areShrunk = file.photos > 0) { ensureActive() }
        }
        return when (scanned) {
            is ScannedPages.Pages -> StatementImport.Covering(scanned.pages, documentHash)

            // The user chooses some of them first.
            is ScannedPages.TooMany -> StatementImport.Covering(
                emptyList(),
                documentHash,
                pagesInAll = scanned.pages,
                pdf = file.bytes
            )

            ScannedPages.Unreadable -> StatementImport.Failed(StatementRead.Reason.Picture)
        }
    }

    fun cover(page: Int, cover: PageCover) = queue.update {
        if (it is StatementImport.Covering) it.covering(page, cover) else it
    }

    fun uncover(page: Int) = queue.update {
        if (it is StatementImport.Covering) it.uncovering(page) else it
    }

    fun showPage(page: Int) = queue.update {
        if (it is StatementImport.Covering) it.showing(page) else it
    }

    /** A page that's left out isn't sent. */
    fun leaveOut(page: Int, isLeftOut: Boolean) = queue.update {
        if (it is StatementImport.Covering) it.skipping(page, isLeftOut) else it
    }

    fun leaveOutOthers(page: Int) = queue.update {
        if (it is StatementImport.Covering) it.keepingOnly(page) else it
    }

    /** The phone may have read it well, and only taken it for something else. */
    fun choosePageKind(kind: PaperKind) {
        val shown = state.value as? StatementImport.Covering ?: return
        if (kind == shown.kind) return
        val asked = shown.copy(kind = kind)
        queue.run(meanwhile = asked) {
            if (asked.source == null) asked else readOnPhoneAs(asked)
        }
    }

    /**
     * Sends the covered pages to Gemini, once, after the user said so, but for those they left out.
     * Nothing else in Finances is ever sent.
     */
    fun sendPages() {
        val asked = (state.value as? StatementImport.Covering)?.takeIf { it.canBeSent } ?: return
        forgetPages()
        queue.runOnce(
            meanwhile = StatementImport.ReadingPictures,
            steps = SENDING_STEPS,
            ask = { askGemini(asked) },
            then = { reply ->
                when (reply) {
                    is AiResult.Error -> asked.afterProblem(reply.reason)

                    is AiResult.Success -> {
                        at(ReadingStep.CheckAnswer)
                        asked.orSent(
                            readAs(asked.kind, PaperSource(reply.value, asked.documentHash))
                        )
                    }
                }
            }
        )
    }

    private suspend fun askGemini(asked: StatementImport.Covering): AiResult<StatementTable> =
        readCovered(asked, ::isAiOn, ScanPage::covered) { pictures ->
            Log.i(TAG, "Sending ${pictures.size} covered pages")
            queue.reading?.change { it.sending(SentToGemini.CoveredPages) }
            pictureReader.read(pictures, asked.kind.content, ::isAiOn)
        }

    private suspend fun isAiOn(): Boolean = app.aiEnabledFlow().first()

    /** Goes on with a statement that was read into [table]. */
    private suspend fun understand(table: StatementTable, hash: String): StatementImport {
        // Finding them goes over the whole table.
        val key = withContext(Dispatchers.Default) { table.titles()?.let(::layoutKey) }
        val known = key?.let { store.ask { dao -> dao.layout(it) } }
        val currency = app.displayCurrencyFlow().first()
        val [columns, kind, isAsking] = withContext(Dispatchers.Default) {
            chooseColumns(
                table,
                LocalDate.now(),
                currency,
                known?.columns?.let(::columnsFromText),
                known?.kind,
                checkActive = { ensureActive() }
            )
        }
        return if (isAsking) {
            askForColumns(table, hash, columns, kind ?: StatementKind.Bank)
        } else {
            review(table, hash, columns, kind)
        }
    }

    private suspend fun askForColumns(
        table: StatementTable,
        documentHash: String,
        columns: ColumnMap?,
        kind: StatementKind,
        hasMinusForOut: Boolean? = null,
        isEdited: Boolean = false
    ): StatementImport = withContext(Dispatchers.Default) {
        val titles = table.titles().orEmpty()
        StatementImport.Columns(
            table = table,
            documentHash = documentHash,
            columns = columns ?: headerIn(titles).orEmpty(),
            kind = kind,
            titles = titles,
            samples = table.rows.drop(maxOf(table.firstDatedRow(), 0)).take(SAMPLES),
            hasMinusForOut = hasMinusForOut,
            isEdited = isEdited
        )
    }

    /** What the user chose so far, kept here so turning the phone doesn't lose it. */
    fun chooseColumns(columns: ColumnMap, kind: StatementKind) = queue.update {
        if (it is StatementImport.Columns) it.choosing(columns, kind) else it
    }

    /** The user said which column is which. */
    fun useColumns() {
        val asked = state.value as? StatementImport.Columns ?: return
        queue.run(steps = AGAIN_STEPS) {
            review(
                asked.table,
                asked.documentHash,
                asked.columns,
                asked.kind,
                asked.hasMinusForOut,
                asked.isEdited
            )
        }
    }

    /** The user says something was read from the wrong column. */
    fun fixColumns() {
        val shown = review?.takeIf { !it.isSaving && !it.isComparing } ?: return
        queue.run(steps = listOf(ReadingStep.FindDetails)) {
            askForColumns(
                shown.table,
                shown.documentHash,
                shown.columns,
                shown.parsed.kind,
                shown.hasMinusForOut,
                shown.isEdited
            )
        }
    }

    private suspend fun review(
        table: StatementTable,
        documentHash: String,
        columns: ColumnMap?,
        kind: StatementKind?,
        hasMinusForOut: Boolean? = null,
        isEdited: Boolean = false
    ): StatementImport {
        val currency = app.displayCurrencyFlow().first()
        val parsed = withContext(Dispatchers.Default) {
            parseStatement(table, LocalDate.now(), currency, kind, columns, hasMinusForOut)
        }
        if (parsed == null || parsed.rows.isEmpty()) {
            Log.i(TAG, "No transactions in ${table.rows.size} rows")
            val layout = withContext(Dispatchers.Default) {
                if (table.titles() == null) table.paper.describe() else table.describeLayout()
            }
            val source = PaperSource(table, documentHash)
            return StatementImport.Failed(StatementRead.Reason.Unknown, layout, source)
        }
        Log.i(TAG, "Read ${parsed.rows.size} transactions, ${parsed.unread.size} unread")
        // Before the accounts are read, so that it's never newer than they are.
        val dataVersion = store.dataVersion
        val accounts = store.ask { it.accounts() }
        val layout = if (parsed.isMostlyUnread) {
            withContext(Dispatchers.Default) { table.describeLayout() }
        } else {
            null
        }
        return compare(
            StatementImport.Review(
                table = table,
                documentHash = documentHash,
                parsed = parsed,
                rows = emptyList(),
                accounts = accounts,
                account = accountFor(parsed, accounts) ?: newAccount(parsed),
                dataVersion = dataVersion,
                columns = columns,
                hasMinusForOut = hasMinusForOut,
                importedBefore = null,
                layout = layout,
                isEdited = isEdited
            )
        )
    }

    /** [shown] beside what the data holds now. A new account's name may be typed meanwhile. */
    private suspend fun compare(shown: StatementImport.Review): StatementImport.Review {
        at(ReadingStep.Compare)
        val compared = store.compared(shown)
            .let { it.copy(isEdited = it.isEdited || review?.isEdited == true) }
        val name = review?.takeIf { it.isNewAccount }?.account?.name
        if (!compared.isNewAccount || name == null) return compared
        return compared.copy(account = compared.account.copy(name = name))
    }

    private fun compareAgain(
        shown: StatementImport.Review,
        change: suspend (StatementImport.Review) -> StatementImport.Review = { it }
    ) = queue.run(meanwhile = shown.copy(isComparing = true)) { compare(change(shown)) }

    /** The one to add to is found again, as the accounts are others now, even under the same ids. */
    private suspend fun inNewData(shown: StatementImport.Review): StatementImport.Review {
        val dataVersion = store.dataVersion
        return shown.withAccountAmong(store.ask { it.accounts() }).copy(dataVersion = dataVersion)
    }

    /**
     * After something was undone or deleted, which may have been what the review compared with. Work
     * still going on starts over rather than give way, as it may hold what the user just answered.
     */
    internal fun refresh() {
        if (!queue.startOver()) review?.takeIf { !it.isSaving }?.let(::compareAgain)
    }

    /** After all of the data was replaced. */
    internal fun dataReplaced() {
        val isGoingOn = queue.startOver {
            if (it is StatementImport.Review) compare(inNewData(it)) else it
        }
        if (isGoingOn) return
        review?.takeIf { !it.isSaving }?.let { compareAgain(it, ::inNewData) }
        updatePayslip(::askedAgain)
        when (val shown = state.value) {
            is StatementImport.LoanReview -> if (!shown.isSaving) {
                queue.run(meanwhile = shown) { matchedAgain(shown) }
            }

            is StatementImport.SavingReview -> if (!shown.isSaving) {
                queue.run(meanwhile = shown) { matchedAgain(shown) }
            }

            else -> Unit
        }
    }

    /** The user says whether a card's minus means a purchase, rather than money back. */
    fun setSigns(hasMinusForOut: Boolean) {
        val shown = review?.takeIf { !it.isSaving && !it.isComparing } ?: return
        if (hasMinusForOut == shown.parsed.hasMinusForOut) {
            updateReview { it.saying(hasMinusForOut) }
            return
        }
        compareAgain(shown) {
            val currency = app.displayCurrencyFlow().first()
            // There's nothing behind data to read again.
            val parsed = if (it.isData) {
                it.parsed.turnedAround()
            } else {
                withContext(Dispatchers.Default) {
                    parseStatement(
                        it.table,
                        LocalDate.now(),
                        currency,
                        it.parsed.kind,
                        it.columns,
                        hasMinusForOut
                    )
                }
            }
            // The rows are others now, so what was ticked among them isn't.
            if (parsed == null) {
                it
            } else {
                it.saying(hasMinusForOut).copy(parsed = parsed, added = emptySet())
            }
        }
    }

    /** Null is a new account. */
    fun chooseAccount(account: Account?) {
        // Those shown may be of data that was just replaced.
        val shown = review?.takeIf { !it.isSaving && !it.isComparing } ?: return
        compareAgain(shown.addingTo(account ?: newAccount(shown.parsed)))
    }

    fun nameAccount(name: String) = updateReview { it.naming(name) }

    fun setAdded(index: Int, isAdded: Boolean) = updateReview {
        if (it.isComparing) it else it.adding(index, isAdded)
    }

    private fun updateReview(change: (StatementImport.Review) -> StatementImport.Review) =
        queue.update { if (it is StatementImport.Review && !it.isSaving) change(it) else it }

    /** Saves the statement under [accountName] if its account is new, and goes on to the next. */
    fun save(accountName: String, onSaved: (ImportSaved) -> Unit) {
        val shown = review?.takeIf { it.canSave } ?: return
        val saving = shown.copy(isSaving = true)
        queue.update { saving }
        saveShown(saving, onSaved, giveBack = { isChanged ->
            when {
                // Another window may have replaced the data.
                shown.dataVersion != store.dataVersion -> compareAgain(shown, ::inNewData)

                isChanged -> compareAgain(shown)

                else -> queue.update { shown }
            }
        }, shown = shown.copy(account = shown.account.copy(name = accountName)))
    }

    /** Saves the loans the user left in, and goes on to the next. */
    fun saveLoans(onSaved: (ImportSaved) -> Unit) {
        val shown = state.value as? StatementImport.LoanReview ?: return
        if (shown.isSaving) return
        val saving = shown.copy(isSaving = true)
        queue.update { saving }
        saveShown(saving, onSaved, giveBack = {
            // Another window may have replaced the data.
            if (shown.dataVersion == store.dataVersion) {
                queue.update { shown }
            } else {
                queue.run(meanwhile = shown) { matchedAgain(shown) }
            }
        })
    }

    /** Saves something saved, and goes on to the next. */
    fun saveSaving(onSaved: (ImportSaved) -> Unit) {
        val shown = state.value as? StatementImport.SavingReview ?: return
        if (shown.isSaving) return
        val saving = shown.copy(isSaving = true)
        queue.update { saving }
        saveShown(saving, onSaved, giveBack = {
            if (shown.dataVersion == store.dataVersion) {
                queue.update { shown }
            } else {
                queue.run(meanwhile = shown) { matchedAgain(shown) }
            }
        })
    }

    fun changeSaving(change: (SavingDraft) -> SavingDraft) = queue.update {
        if (it is StatementImport.SavingReview && !it.isSaving) it.changing(change) else it
    }

    /** The same one among those the data holds now, with what was corrected meanwhile. */
    private suspend fun matchedAgain(shown: StatementImport.SavingReview): StatementImport {
        val dataVersion = store.dataVersion
        val holdings = store.ask { it.holdings() }
        val now = state.value as? StatementImport.SavingReview ?: shown
        return now.matchedAgain(holdings, dataVersion)
    }

    /** Saves the payslip, and goes on to the next. */
    fun savePayslip(onSaved: (ImportSaved) -> Unit) {
        val shown = state.value as? StatementImport.PayslipReview ?: return
        if (shown.isSaving) return
        val saving = shown.copy(isSaving = true)
        queue.update { saving }
        saveShown(saving, onSaved, giveBack = {
            // Another window may have replaced the data.
            val isSameData = shown.dataVersion == store.dataVersion
            queue.update { if (isSameData) shown else askedAgain(shown) }
        })
    }

    private suspend fun noteChange() = app.dataStore.noteDays {
        it[SettingsKeys.FINANCE_CHANGED_DAY] = LocalDate.now().toEpochDay()
    }

    /**
     * Goes on to the next once what's on screen as [saving] is saved, or shows it again by
     * [giveBack]. [shown] is what to save of it.
     */
    private fun saveShown(
        saving: StatementImport,
        onSaved: (ImportSaved) -> Unit,
        giveBack: (isChanged: Boolean) -> Unit,
        shown: StatementImport = saving
    ) = runChange {
        val itemId = queue.itemId
        val origin = itemId?.let(originOf)
        val save: suspend () -> ImportSaved = {
            store.save { dao ->
                dao.saveShown(shown, LocalDate.now(), store::dataVersion)
                    ?.let { ImportSaved.Done(it, itemId) } ?: ImportSaved.Changed
            } ?: ImportSaved.Failed
        }
        val result = if (origin == null) {
            save()
        } else {
            origin.saveOnce({ it is ImportSaved.Done }, save) ?: ImportSaved.NoLongerWaiting
        }
        if (result is ImportSaved.Done) {
            if (result.saved.hasNoDay) noteChange()
            // A backup restored meanwhile, in another window, took its place, so it still waits.
            if (result.saved.dataVersion != store.dataVersion) origin?.bringBack()
        }
        // Everything may have been deleted meanwhile, with the import.
        if (state.value === saving) {
            if (result is ImportSaved.Done || result == ImportSaved.NoLongerWaiting) {
                next()
            } else {
                giveBack(result == ImportSaved.Changed)
            }
        }
        onSaved(result)
    }
}
