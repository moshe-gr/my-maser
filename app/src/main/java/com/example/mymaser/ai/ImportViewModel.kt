package com.example.mymaser.ai

import android.app.Application
import android.content.Intent
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.mymaser.gmail.PendingImport
import com.example.mymaser.history.HistoryDb
import com.example.mymaser.history.HistoryRepository
import com.example.mymaser.history.NewEntry
import com.example.mymaser.history.Prefill
import com.example.mymaser.settings.aiEnabledFlow
import com.example.mymaser.settings.displayCurrencyFlow
import com.example.mymaser.settings.maserBasisFlow
import com.example.mymaser.settings.nameAliasesFlow
import com.example.mymaser.settings.rememberNameAliases
import java.time.LocalDate
import java.time.ZonedDateTime
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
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

    data object Reading : ImportState

    /** [emailIds] are the emails these entries came from, marked done once the user saves. */
    data class Review(
        val entries: List<ReviewEntry>,
        val skipped: Int,
        val emailIds: List<String> = emptyList(),
        val locked: Int = 0
    ) : ImportState

    /** [locked] PDFs couldn't be opened with the saved password. */
    data class Empty(val skipped: Int, val locked: Int = 0) : ImportState

    data class Failed(val error: AiError) : ImportState
}

val AiError.canRetry: Boolean
    get() = this == AiError.Network || this == AiError.Failed || this == AiError.QuotaExceeded ||
        this == AiError.Busy

/** Reads shared, scanned or picked documents into entries for the review sheet. */
class ImportViewModel(application: Application) : AndroidViewModel(application) {

    private val app = application
    private val history = HistoryRepository(HistoryDb.getInstance(application).getHistoryDao())
    private val pendingImports = HistoryDb.getInstance(application).getPendingImportDao()

    /** Emails the daily Gmail check found entries in, not yet reviewed. */
    val pendingEmails: StateFlow<List<PendingImport>> = pendingImports.observePending()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), emptyList())
    private val importer = DocumentImporter(GeminiAiClient.getInstance(application)) {
        application.aiEnabledFlow().first()
    }
    private val pdfs = LockedPdfOpener(application)

    private val _state = MutableStateFlow<ImportState>(ImportState.Idle)
    val state: StateFlow<ImportState> = _state.asStateFlow()

    private val _prefills = MutableSharedFlow<Prefill>(extraBufferCapacity = 1)

    /** A single quick-add result, to open in the entry form. */
    val prefills: SharedFlow<Prefill> = _prefills.asSharedFlow()

    val aiEnabled: StateFlow<Boolean> = application.aiEnabledFlow()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), false)

    /**
     * A failed read to run again, of a quick-add note or of documents; [locked] PDFs were already
     * left out of [documents].
     */
    private class Retry(val documents: ReadDocuments, val locked: Int, val isNote: Boolean)

    /** Kept only while a retryable failure is on screen. */
    private var pendingRetry: Retry? = null
    private var job: Job? = null

    fun readShare(intent: Intent) = start { readShare(app, intent) }

    fun readUris(uris: List<Uri>) {
        if (uris.isNotEmpty()) start { readFiles(app, uris) }
    }

    /** Reads a typed or spoken note offline when possible, else with the model. */
    fun quickAdd(text: String) {
        val note = text.trim()
        if (note.isEmpty()) return
        viewModelScope.launch {
            val known = knownNamesOf(history.observeHistory().first())
            val today = LocalDate.now()
            when (val local = parseQuickAdd(note, known.incomes, known.donations, today)) {
                is QuickAdd.Parsed ->
                    // The form saves entries as of now, so one from another day goes to the review.
                    if (local.date == null) {
                        _prefills.emit(local.prefill)
                    } else {
                        review(local.prefill, local.date)
                    }

                QuickAdd.NeedsAi -> start(isNote = true) {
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
        job?.cancel()
        pendingRetry = null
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
        start(retry.isNote, retry.locked) { retry.documents }
    }

    fun reviewEmails() {
        val emails = pendingEmails.value
        if (emails.isEmpty()) return
        job?.cancel()
        job = viewModelScope.launch {
            _state.value = ImportState.Review(
                entries = prepare(emails.flatMap { entriesFromJson(it.entriesJson) }),
                skipped = 0,
                emailIds = emails.map { it.messageId }
            )
        }
    }

    fun dismissEmails() {
        val ids = pendingEmails.value.map { it.messageId }
        runChange { pendingImports.markDone(ids) }
    }

    /**
     * Closes the sheet after the user saved, and returns the emails the entries came from, to be
     * marked reviewed together with saving them. Names the user gave in place of the document's
     * are used for that source from now on.
     */
    fun finishReview(saved: List<NewEntry>): List<String> {
        val ids = (_state.value as? ImportState.Review)?.emailIds.orEmpty()
        runChange { app.rememberNameAliases(aliasesFrom(saved, app.nameAliasesFlow().first())) }
        dismiss()
        return ids
    }

    /** Runs past ViewModel teardown so a started change always lands. */
    private fun runChange(change: suspend () -> Unit) {
        viewModelScope.launch { withContext(NonCancellable) { change() } }
    }

    fun dismiss() {
        job?.cancel()
        pendingRetry = null
        _state.value = ImportState.Idle
    }

    /** A single entry read from a quick-add note opens in the form instead of the review. */
    private fun start(
        isNote: Boolean = false,
        lockedBefore: Int = 0,
        load: suspend () -> ReadDocuments
    ) {
        job?.cancel()
        pendingRetry = null
        _state.value = ImportState.Reading
        job = viewModelScope.launch {
            val loaded = load()
            val opened = pdfs.openRedacted(loaded.inputs)
            val documents = ReadDocuments(
                opened.inputs,
                loaded.skipped + opened.unreadable,
                loaded.entries + opened.entries
            )
            val locked = lockedBefore + opened.locked
            val basis = app.maserBasisFlow().first()
            val currency = app.displayCurrencyFlow().first()
            val readHere = documents.entries.toExtracted(basis, currency, LocalDate.now())
            if (documents.inputs.isEmpty() && readHere.isNotEmpty()) {
                _state.value =
                    ImportState.Review(prepare(readHere), documents.skipped, locked = locked)
                return@launch
            }
            if (documents.inputs.isEmpty()) {
                _state.value = ImportState.Empty(documents.skipped, locked)
                return@launch
            }
            val result = importer.read(
                inputs = documents.inputs,
                basis = basis,
                fallbackCurrency = currency,
                knownNames = if (isNote) {
                    KnownNames.NONE
                } else {
                    knownNamesOf(history.observeHistory().first())
                }
            )
            val found =
                (result as? AiResult.Success)?.value?.let { prepare(readHere + it) }.orEmpty()
            // The form saves entries as of now and without a receipt number, so one from another day
            // or with a number goes to the review instead.
            val single = found.singleOrNull()?.entry?.takeIf {
                (it.date == null || it.date == LocalDate.now()) && it.receipt == null
            }
            if (isNote && single != null) {
                _state.value = ImportState.Idle
                _prefills.emit(
                    Prefill(
                        single.name,
                        single.amount,
                        single.currency,
                        single.isDonation,
                        taxCredit = single.taxCredit
                    )
                )
                return@launch
            }
            _state.value = when (result) {
                is AiResult.Error -> {
                    if (result.reason.canRetry) {
                        pendingRetry =
                            Retry(documents, locked, isNote)
                    }
                    if (readHere.isEmpty() || result.reason.canRetry) {
                        ImportState.Failed(result.reason)
                    } else {
                        // Trying again wouldn't help, but what the phone read itself still counts.
                        val unread = documents.skipped + documents.inputs.size
                        ImportState.Review(prepare(readHere), unread, locked = locked)
                    }
                }

                is AiResult.Success ->
                    if (found.isEmpty()) {
                        ImportState.Empty(documents.skipped, locked)
                    } else {
                        ImportState.Review(found, documents.skipped, locked = locked)
                    }
            }
        }
    }

    private suspend fun prepare(entries: List<ExtractedEntry>): List<ReviewEntry> = prepareReview(
        entries = entries,
        history = history.observeHistory().first(),
        aliases = app.nameAliasesFlow().first(),
        now = ZonedDateTime.now()
    )

    private companion object {
        const val STOP_TIMEOUT_MS = 5_000L
    }
}
