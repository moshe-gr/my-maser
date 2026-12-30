package com.example.mymaser.gui.viewmodels

import android.app.Application
import android.content.Intent
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.example.mymaser.ai.gemini.AiError
import com.example.mymaser.ai.gemini.AiInput
import com.example.mymaser.ai.gemini.AiResult
import com.example.mymaser.ai.quickadd.QuickAdd
import com.example.mymaser.ai.quickadd.fromPatterns
import com.example.mymaser.ai.quickadd.notePatterns
import com.example.mymaser.ai.quickadd.parseQuickAdd
import com.example.mymaser.ai.quickadd.withNote
import com.example.mymaser.ai.reading.AiClient
import com.example.mymaser.ai.reading.DocumentImporter
import com.example.mymaser.ai.reading.DocumentOpener
import com.example.mymaser.ai.reading.ExtractedEntry
import com.example.mymaser.ai.reading.GeminiAiClient
import com.example.mymaser.ai.reading.LockedPdfOpener
import com.example.mymaser.ai.reading.ReadDocuments
import com.example.mymaser.ai.reading.entriesFromJson
import com.example.mymaser.ai.reading.leavingOut
import com.example.mymaser.ai.reading.noteForModel
import com.example.mymaser.ai.reading.readFiles
import com.example.mymaser.ai.reading.readShare
import com.example.mymaser.ai.reading.toExtracted
import com.example.mymaser.ai.reading.updateLearnedLayouts
import com.example.mymaser.ai.review.ReviewEntry
import com.example.mymaser.ai.review.aliasesFrom
import com.example.mymaser.ai.review.formPrefill
import com.example.mymaser.ai.review.nameAliasesFlow
import com.example.mymaser.ai.review.names
import com.example.mymaser.ai.review.prepareReview
import com.example.mymaser.ai.review.rememberNameAliases
import com.example.mymaser.core.WhileShown
import com.example.mymaser.core.mainScope
import com.example.mymaser.core.runChange
import com.example.mymaser.data.HistoryDb
import com.example.mymaser.data.HistoryRepository
import com.example.mymaser.data.PendingImport
import com.example.mymaser.data.PendingImportDao
import com.example.mymaser.document.LayoutLesson
import com.example.mymaser.document.ReadingBoard
import com.example.mymaser.document.ReadingProgress
import com.example.mymaser.document.ReadingStep
import com.example.mymaser.document.SentToGemini
import com.example.mymaser.document.after
import com.example.mymaser.history.EntryWarning
import com.example.mymaser.history.NewEntry
import com.example.mymaser.history.Prefill
import com.example.mymaser.mailbox.Mailbox
import com.example.mymaser.mailbox.MuseItems
import com.example.mymaser.mailbox.OpenedItem
import com.example.mymaser.mailbox.originOf
import com.example.mymaser.preferences.aiEnabledFlow
import com.example.mymaser.preferences.displayCurrencyFlow
import com.example.mymaser.preferences.maserBasisFlow
import com.example.mymaser.records.Notice
import com.example.mymaser.records.Notices
import com.example.mymaser.records.RecordChanges
import com.example.mymaser.records.RecordsSource
import com.example.mymaser.records.save
import java.time.LocalDate
import java.time.ZonedDateTime
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

sealed interface ImportState {
    data object Idle : ImportState

    /** How far it is, is in [ImportViewModel.progress]. */
    data object Reading : ImportState

    /**
     * [emailIds] are the emails these entries came from, marked done once the user saves. With
     * [canUseGemini], what the phone read itself can be sent to Gemini instead. After a [failure]
     * Gemini hasn't read the rest, or hasn't read it again.
     */
    data class Review(
        val entries: List<ReviewEntry>,
        val skipped: Int,
        val emailIds: List<String> = emptyList(),
        val locked: Int = 0,
        val canUseGemini: Boolean = false,
        val failure: AiError? = null
    ) : ImportState

    /** [locked] PDFs couldn't be opened with the saved password. */
    data class Empty(val skipped: Int, val locked: Int = 0) : ImportState

    data class Failed(val error: AiError) : ImportState

    /**
     * [count] of the documents look like bank or card statements. Nothing was sent; the user
     * chooses between Finances and going on.
     */
    data class Statement(val count: Int) : ImportState

    /**
     * The phone couldn't check all of [count] files, so they may be statements too. Nothing was
     * sent; the user chooses between sending them whole and going on without them.
     */
    data class Unchecked(val count: Int) : ImportState
}

/**
 * A document to go on with in Finances, and whether Gemini was already given it here. [museItem] is
 * what Muse sent it as, while that isn't settled.
 */
data class ForFinances(
    val file: AiInput.File,
    val wasSent: Boolean = false,
    val museItem: String? = null
)

/**
 * [count] of the documents under review are payslips, whose other details can be kept in Finances.
 * It opens them once the review is closed, if the user [isWanted].
 */
data class PayslipOffer(val count: Int, val isWanted: Boolean = false)

val AiError.canRetry: Boolean
    get() = this == AiError.Network || this == AiError.Failed || this == AiError.QuotaExceeded ||
        this == AiError.Busy

/**
 * What Gemini failing with [error] leaves to review: what was shown [before] it was asked to read
 * that again, or else what was read [onPhone] beside what it couldn't read.
 */
internal fun afterFailure(
    error: AiError,
    before: ImportState.Review?,
    onPhone: ImportState.Review?
): ImportState = (before ?: onPhone)?.copy(canUseGemini = false, failure = error)
    ?: ImportState.Failed(error)

/**
 * What the user already said about documents, for when they're read again: with [readHere] off
 * Gemini reads even what the phone can, and those [allowed] are no statements or may be sent all
 * the same. [sendWhole] are files the phone couldn't check that may be sent as they are, and
 * [cleared] are pictures it did, so they aren't read again.
 * [before] is the review to go back to if that fails. [keepPayslips] is what they said of a
 * [PayslipOffer].
 */
internal data class ReadOptions(
    val readHere: Boolean = true,
    val allowed: Set<AiInput.File> = emptySet(),
    val before: ImportState.Review? = null,
    val sendWhole: Set<AiInput.File> = emptySet(),
    val keepPayslips: Boolean = false,
    val cleared: Set<AiInput.File> = emptySet()
) {
    /** Only of those [statements] they were asked about. */
    fun anyway(statements: List<AiInput.File>) = copy(allowed = allowed + statements)

    fun clearing(files: Set<AiInput.File>) = copy(cleared = cleared + files)

    fun withWhole(files: List<AiInput.File>) = copy(sendWhole = sendWhole + files)

    fun withGemini(shown: ImportState.Review?) = copy(readHere = false, before = shown)
}

private val DOCUMENT_STEPS = listOf(ReadingStep.Open, ReadingStep.Compare)
private val TEXT_STEPS = listOf(ReadingStep.Gemini, ReadingStep.Compare)

/** Reads shared, scanned or picked documents into entries for the review sheet. */
class ImportViewModel internal constructor(
    private val app: Application,
    private val history: HistoryRepository,
    private val pendingImports: PendingImportDao,
    private val source: RecordsSource,
    private val changes: RecordChanges,
    private val notices: Notices,
    private val client: AiClient,
    private val documents: DocumentOpener,
    private val muse: MuseItems,
    scope: CoroutineScope
) : ViewModel(scope) {

    /** Emails the daily Gmail check found entries in, not yet reviewed. */
    val pendingEmails: StateFlow<List<PendingImport>> = pendingImports.observePending()
        .stateIn(viewModelScope, WhileShown, emptyList())
    private val importer = DocumentImporter(
        object : AiClient {
            override suspend fun extract(inputs: List<AiInput>): AiResult<String> {
                sending()
                return client.extract(inputs)
            }
        }
    ) { app.aiEnabledFlow().first() }

    private val _state = MutableStateFlow<ImportState>(ImportState.Idle)
    val state: StateFlow<ImportState> = _state.asStateFlow()

    private val board = ReadingBoard()

    /** How far the reading is, while the [state] is that something is being read. */
    val progress: StateFlow<ReadingProgress?> = board.progress
    private var reading: ReadingBoard.Reading? = null

    private val _prefills = MutableSharedFlow<Prefill>(extraBufferCapacity = 1)

    /** A single quick-add result, to open in the entry form. */
    val prefills: SharedFlow<Prefill> = _prefills.asSharedFlow()

    /** Known before the screens that need it open, or they'd first say that it's off. */
    val aiEnabled: StateFlow<Boolean> = app.aiEnabledFlow()
        .stateIn(viewModelScope, SharingStarted.Eagerly, false)

    /**
     * A failed read to run again, of a quick-add note or of documents; [locked] PDFs were already
     * left out of [documents]. With the same [options], nothing is asked about twice.
     */
    private class Retry(
        val documents: ReadDocuments,
        val locked: Int,
        val note: String?,
        val options: ReadOptions,
        /** Already opened, so they're no longer among [documents] as files. */
        val payslips: List<AiInput.File>
    )

    /** What Muse sent the document on screen as, to be settled once anything of it is saved. */
    private var museItem: String? = null

    /** Kept only while a retryable failure is on screen. */
    private var pendingRetry: Retry? = null

    /** What the phone read by itself, kept while its review is open. */
    private var readOnPhone: Read? = null
    private var job: Job? = null

    /** What was given, and how it was read. */
    private class Read(val documents: ReadDocuments, val options: ReadOptions)

    /** What was given, and what the user is asked about: [statements] first, then [unchecked]. */
    private class Held(
        val read: Read,
        val statements: List<AiInput.File>,
        val unchecked: List<AiInput.File>
    )

    private var held: Held? = null

    /** What Gemini was given of the documents on screen. */
    private var sentFiles: Set<AiInput.File> = emptySet()

    /** What's added to those once the next request goes out. */
    private var filesToSend: Set<AiInput.File> = emptySet()

    private fun List<AiInput.File>.forFinances() =
        map { ForFinances(it, it in sentFiles, museItem) }

    /** The payslips among what was read, kept while their review is open. */
    private var payslips: List<AiInput.File> = emptyList()
    private val _payslipOffer = MutableStateFlow<PayslipOffer?>(null)

    /** Null while there are no payslips to offer. */
    val payslipOffer: StateFlow<PayslipOffer?> = _payslipOffer.asStateFlow()

    fun keepPayslips(isWanted: Boolean) {
        _payslipOffer.value = _payslipOffer.value?.copy(isWanted = isWanted)
    }

    /** Those the user wants in Finances. */
    private fun takePayslips(): List<ForFinances> {
        if (!arePayslipsWanted) return emptyList()
        return payslips.forFinances().also { offerPayslips(emptyList()) }
    }

    private fun offerPayslips(found: List<AiInput.File>, isWanted: Boolean = false) {
        payslips = found
        _payslipOffer.value =
            if (found.isEmpty()) null else PayslipOffer(found.size, isWanted)
    }

    fun readShare(intent: Intent) = read { readShare(app, intent) }

    fun readUris(uris: List<Uri>) {
        if (uris.isNotEmpty()) read { readFiles(app, uris) }
    }

    internal fun read(load: suspend () -> ReadDocuments) = start(load = load)

    /** Reads a file that Muse sent, which the user said is about income or a donation. */
    fun readFromMuse(id: String) {
        start {
            val item = muse.items.value?.firstOrNull { it.id == id }
            val file = item?.let { muse.open(it) } as? OpenedItem.File
            val input = file?.mimeType?.let { AiInput.File(file.bytes, it) }
            ReadDocuments(
                listOfNotNull(input),
                skipped = if (input == null) 1 else 0,
                name = file?.name
            )
        }
        museItem = id
    }

    /** Reads a typed or spoken note offline when possible or its wording is known, else with the model. */
    fun quickAdd(text: String) {
        val note = text.trim()
        if (note.isEmpty()) return
        viewModelScope.launch {
            val entries = history.observeHistory().first()
            val incomes = entries.names(isDonation = false)
            val donations = entries.names(isDonation = true)
            val today = LocalDate.now()
            val names = incomes + donations
            val read = parseQuickAdd(note, incomes, donations, today)
            val readAs = (read as? QuickAdd.Parsed)?.prefill
            when (val local = fromPatterns(note, app.notePatterns(), names, today) ?: read) {
                is QuickAdd.Parsed ->
                    // The form saves entries as of now, so one from another day goes to the review.
                    if (local.date == null) {
                        _prefills.emit(local.prefill.withNote(note, names, today, readAs))
                    } else {
                        review(local.prefill, local.date)
                    }

                QuickAdd.NeedsAi -> start(note = note) {
                    ReadDocuments(
                        listOf(AiInput.Text(noteForModel(note, today), isReady = true)),
                        skipped = 0
                    )
                }
            }
        }
    }

    private fun review(prefill: Prefill, date: LocalDate) {
        val amount = prefill.amount ?: return
        clear()
        museItem = null
        job = viewModelScope.launch {
            val entry = ExtractedEntry(
                isDonation = prefill.isDonation,
                name = prefill.name,
                amount = amount,
                currency = prefill.currency ?: app.displayCurrencyFlow().first(),
                date = date
            )
            _state.value = ImportState.Review(prepare(listOf(entry)), skipped = 0)
        }
    }

    fun retry() {
        val retry = pendingRetry ?: return
        val options = retry.options.copy(keepPayslips = arePayslipsWanted)
        start(retry.note, retry.locked, options, retry.payslips, isAgain = true) {
            retry.documents
        }
    }

    /** The user doubts what the phone read, so a layout it learned for that is dropped too. */
    fun readWithGemini() {
        val read = readOnPhone ?: return
        val shown = _state.value as? ImportState.Review
        val doubted = shown?.entries.orEmpty()
            .filter { it.entry.onPhone }.mapNotNull { it.entry.layout }
            .map { LayoutLesson(it, wasRight = false, wasOnPhone = true) }
        learn(doubted)
        val options = read.options.withGemini(shown).copy(keepPayslips = arePayslipsWanted)
        start(options = options, isAgain = true) { read.documents }
    }

    private val arePayslipsWanted get() = _payslipOffer.value?.isWanted == true

    /** Hands over the statements for Finances, and goes on with the other documents, if any. */
    fun takeStatements(): List<ForFinances> {
        val asked = held ?: return emptyList()
        val taken = asked.statements.forFinances()
        goOn(asked.read.without(asked.statements), asked.unchecked - asked.statements.toSet())
        return taken
    }

    /** The user says they're no statements, or wants them read anyway. */
    fun readStatementsAnyway() {
        val asked = held ?: return
        val read = asked.read
        goOn(Read(read.documents, read.options.anyway(asked.statements)), asked.unchecked)
    }

    /** The user agrees to send all of the files the phone couldn't check. */
    fun sendUnchecked() {
        val asked = held ?: return
        val read = asked.read
        goOn(Read(read.documents, read.options.withWhole(asked.unchecked)))
    }

    /** Goes on with the other documents, if any. */
    fun skipUnchecked() {
        val asked = held ?: return
        goOn(asked.read.without(asked.unchecked))
    }

    private fun Read.without(files: List<AiInput.File>): Read {
        val left = documents.inputs.leavingOut(files)
        return Read(
            documents.copy(inputs = left, files = left.count { it is AiInput.File }),
            options
        )
    }

    /** Reads what's left to read, once the user was asked about those still [unchecked]. */
    private fun goOn(read: Read, unchecked: List<AiInput.File> = emptyList()) {
        when {
            // A message that came with nothing but files left out is about them.
            read.documents.inputs.none { it is AiInput.File } -> dismiss()

            unchecked.isNotEmpty() -> askUnchecked(Held(read, emptyList(), unchecked))

            // Read again with Gemini, some of it may have been sent before the question.
            else -> start(options = read.options, isAgain = true) { read.documents }
        }
    }

    private fun askUnchecked(asked: Held) {
        held = asked
        _state.value = ImportState.Unchecked(asked.unchecked.size)
    }

    private fun learn(lessons: List<LayoutLesson>) {
        if (lessons.isEmpty()) return
        runChange { app.updateLearnedLayouts { it.after(lessons) } }
    }

    fun reviewEmails() {
        val emails = pendingEmails.value
        if (emails.isEmpty()) return
        clear()
        museItem = null
        job = viewModelScope.launch {
            val read = emails.flatMap { email ->
                entriesFromJson(email.entriesJson).map { it to email.messageId }
            }
            _state.value = ImportState.Review(
                entries = prepare(read.map { it.first })
                    .zip(read) { entry, [_, emailId] -> entry.copy(emailId = emailId) },
                skipped = 0,
                emailIds = emails.map { it.messageId }
            )
        }
    }

    fun dismissEmails() {
        val ids = pendingEmails.value.map { it.messageId }
        runChange { pendingImports.markDone(ids) }
    }

    fun check(entry: NewEntry): EntryWarning? = source.check(entry)

    /**
     * Saves the [entries] the user chose and closes the review. The emails they came from are marked
     * reviewed together with saving them. Names the user gave in place of the document's are used
     * for that source from now on, and so is how the document was laid out. Returns the payslips the
     * user wants in Finances. Does nothing once the review is closed, as after a double tap.
     */
    fun saveReview(entries: List<NewEntry>): List<ForFinances> {
        val review = _state.value as? ImportState.Review ?: return emptyList()
        val origin = museItem?.let { muse.originOf(listOf(it)) }
        val app = app
        val lessons = entries.mapNotNull { it.lesson }
        changes.save(
            entries,
            notices,
            Notice.EntriesSaved(entries.size),
            review.emailIds,
            origin
        ) {
            app.rememberNameAliases(aliasesFrom(entries, app.nameAliasesFlow().first()))
            if (lessons.isNotEmpty()) app.updateLearnedLayouts { it.after(lessons) }
        }
        museItem = null
        return closeReview()
    }

    /** Closes the review, and returns the payslips the user wants in Finances. */
    fun closeReview(): List<ForFinances> = takePayslips().also { dismiss() }

    fun dismiss() {
        clear()
        museItem = null
        board.stop()
        _state.value = ImportState.Idle
    }

    /** From here on something of it isn't only on the phone any more. */
    private fun sending() {
        sentFiles += filesToSend
        reading?.change {
            val isText = it.isNote || it.documents == 0
            it.sending(if (isText) SentToGemini.Text else SentToGemini.Documents)
        }
    }

    /** Stops what's running, and lets go of the documents kept to read again. */
    private fun clear() {
        job?.cancel()
        pendingRetry = null
        readOnPhone = null
        held = null
        sentFiles = emptySet()
        filesToSend = emptySet()
        offerPayslips(emptyList())
    }

    /**
     * A single entry read from a quick-add [note] opens in the form instead of the review. With
     * [isAgain] it's of the documents on screen, whose payslips may be asked for before it's done,
     * and which may have been sent already.
     */
    private fun start(
        note: String? = null,
        lockedBefore: Int = 0,
        options: ReadOptions = ReadOptions(),
        payslipsBefore: List<AiInput.File> = emptyList(),
        isAgain: Boolean = false,
        load: suspend () -> ReadDocuments
    ) {
        val offered = if (isAgain) payslips else emptyList()
        if (!isAgain) museItem = null
        val sentBefore = if (isAgain) sentFiles else emptySet()
        val sent = board.progress.value?.sent?.takeIf { isAgain } ?: SentToGemini.Nothing
        clear()
        sentFiles = sentBefore
        offerPayslips(offered, options.keepPayslips)
        val steps = if (note == null) DOCUMENT_STEPS else TEXT_STEPS
        val reading = board.start(ReadingProgress(steps, isNote = note != null, sent = sent))
        this.reading = reading
        _state.value = ImportState.Reading
        job = viewModelScope.launch {
            val loaded = load()
            reading.change {
                val shown = it.copy(name = loaded.name, documents = loaded.files)
                if (loaded.files == 0) shown.startingOver(TEXT_STEPS) else shown
            }
            val opened = documents.openRedacted(
                loaded.inputs,
                options.readHere,
                options.allowed,
                options.sendWhole,
                checkPictures = true,
                cleared = options.cleared,
                // What's only a picture is for Gemini to read, unless it's held back.
                onPictures = { share ->
                    reading.change {
                        it.adding(ReadingStep.CheckPictures, ReadingStep.Gemini)
                            .reading(ReadingStep.CheckPictures, share)
                    }
                }
            )
            val read = Read(loaded, options.clearing(opened.cleared))
            val asked = Held(read, opened.statements, opened.unchecked)
            if (opened.statements.isNotEmpty()) {
                held = asked
                _state.value = ImportState.Statement(opened.statements.size)
                return@launch
            }
            if (opened.unchecked.isNotEmpty()) {
                askUnchecked(asked)
                return@launch
            }
            val documents = ReadDocuments(
                opened.inputs,
                loaded.skipped + opened.unreadable,
                loaded.entries + opened.entries,
                opened.page ?: loaded.page,
                loaded.name,
                loaded.files
            )
            val locked = lockedBefore + opened.locked
            val payslips = payslipsBefore + opened.payslips
            offerPayslips(payslips, options.keepPayslips)
            if (documents.inputs.isEmpty()) reading.change { it.at(ReadingStep.Compare) }
            val basis = app.maserBasisFlow().first()
            val currency = app.displayCurrencyFlow().first()
            val onPhone = documents.entries
                .toExtracted(basis, currency, LocalDate.now(), onPhone = true)
            // Not after a failed read, when the files the phone read aren't at hand any more.
            val canUseGemini = opened.entries.isNotEmpty() && app.aiEnabledFlow().first()
            if (canUseGemini) readOnPhone = read

            suspend fun review(entries: List<ExtractedEntry>) = ImportState.Review(
                entries = prepare(entries),
                skipped = documents.skipped,
                locked = locked,
                canUseGemini = canUseGemini
            )
            if (documents.inputs.isEmpty() && onPhone.isNotEmpty()) {
                _state.value = review(onPhone)
                return@launch
            }
            if (documents.inputs.isEmpty()) {
                _state.value = ImportState.Empty(documents.skipped, locked)
                return@launch
            }
            filesToSend =
                loaded.inputs.filterIsInstance<AiInput.File>().toSet() - opened.onPhone
            val result = importer.read(
                inputs = documents.inputs,
                basis = basis,
                fallbackCurrency = currency,
                page = documents.page
            )
            reading.change { it.at(ReadingStep.Compare) }
            val found = (result as? AiResult.Success)?.value?.let { onPhone + it }.orEmpty()
            val single = found.singleOrNull()
            if (note != null && single != null) {
                val stored = history.observeHistory().first()
                val aliases = app.nameAliasesFlow().first()
                val names = stored.map { it.name.trim() }.distinct()
                val prefill = withContext(Dispatchers.Default) {
                    formPrefill(single, stored, aliases, ZonedDateTime.now())
                }
                if (prefill != null) {
                    _state.value = ImportState.Idle
                    val today = LocalDate.now()
                    _prefills.emit(prefill.withNote(note, names, today, readAs = null, currency))
                    return@launch
                }
            }
            _state.value = when (result) {
                is AiResult.Error -> {
                    if (result.reason.canRetry) {
                        pendingRetry = Retry(documents, locked, note, read.options, payslips)
                    }
                    val shown = if (onPhone.isEmpty()) null else review(onPhone)
                    afterFailure(result.reason, options.before, shown)
                }

                is AiResult.Success ->
                    if (found.isEmpty()) {
                        ImportState.Empty(documents.skipped, locked)
                    } else {
                        review(found)
                    }
            }
        }
    }

    private suspend fun prepare(entries: List<ExtractedEntry>): List<ReviewEntry> {
        val stored = history.observeHistory().first()
        val aliases = app.nameAliasesFlow().first()
        return withContext(Dispatchers.Default) {
            prepareReview(entries, stored, aliases, ZonedDateTime.now())
        }
    }

    companion object {
        val Factory = viewModelFactory {
            initializer {
                val app = checkNotNull(this[APPLICATION_KEY])
                val db = HistoryDb.getInstance(app)
                ImportViewModel(
                    app,
                    HistoryRepository(db.getHistoryDao()),
                    db.getPendingImportDao(),
                    RecordsSource.getInstance(app),
                    RecordChanges.getInstance(app),
                    Notices.instance,
                    GeminiAiClient.getInstance(app),
                    LockedPdfOpener(app),
                    Mailbox.getInstance(app),
                    mainScope()
                )
            }
        }
    }
}
