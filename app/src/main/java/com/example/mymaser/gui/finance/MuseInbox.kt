package com.example.mymaser.gui.finance

import android.app.Application
import android.util.Log
import com.example.mymaser.R
import com.example.mymaser.ai.review.ReviewEntry
import com.example.mymaser.ai.review.aliasesFrom
import com.example.mymaser.ai.review.nameAliasesFlow
import com.example.mymaser.ai.review.prepareReview
import com.example.mymaser.ai.review.rememberNameAliases
import com.example.mymaser.core.WhileShown
import com.example.mymaser.data.HistoryRepository
import com.example.mymaser.document.BotDocumentRead
import com.example.mymaser.document.BotDocumentType
import com.example.mymaser.document.DocumentFormat
import com.example.mymaser.finance.BatchState
import com.example.mymaser.finance.BotEntry
import com.example.mymaser.finance.BotSummary
import com.example.mymaser.finance.ChangeKeeper
import com.example.mymaser.finance.Kept
import com.example.mymaser.finance.StatementFile
import com.example.mymaser.finance.StatementImport
import com.example.mymaser.finance.ask
import com.example.mymaser.finance.batchState
import com.example.mymaser.finance.data.FinanceAccess
import com.example.mymaser.finance.data.FinanceData
import com.example.mymaser.finance.data.SavedBatch
import com.example.mymaser.finance.data.SavedImport
import com.example.mymaser.finance.domain.withDeposits
import com.example.mymaser.finance.hasNoDay
import com.example.mymaser.finance.hashOf
import com.example.mymaser.finance.observe
import com.example.mymaser.finance.reviewOf
import com.example.mymaser.finance.save
import com.example.mymaser.finance.saveShown
import com.example.mymaser.finance.summary
import com.example.mymaser.finance.takeBack
import com.example.mymaser.finance.toEntries
import com.example.mymaser.history.NewEntry
import com.example.mymaser.mailbox.Collected
import com.example.mymaser.mailbox.MuseItems
import com.example.mymaser.mailbox.MuseQuestion
import com.example.mymaser.mailbox.MuseRequest
import com.example.mymaser.mailbox.OpenedItem
import com.example.mymaser.mailbox.WaitingItem
import com.example.mymaser.mailbox.originOf
import com.example.mymaser.preferences.maserBasisFlow
import com.example.mymaser.records.Notice
import com.example.mymaser.records.Notices
import com.example.mymaser.records.RecordChanges
import com.example.mymaser.records.save
import java.time.LocalDate
import java.time.ZonedDateTime
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

private const val TAG = "MyMaserInbox"

/** Of entries, whole documents of them. The others come in the next review. */
private const val MAX_REVIEWED = 400

/** What one thing from Muse is, once it's opened. */
internal sealed interface LineContent {
    data class Document(val summary: BotSummary, val state: BatchState) : LineContent

    /** [canBeEntries] of what the reader of receipts takes. */
    data class File(val name: String, val bytes: Int, val canBeEntries: Boolean) : LineContent

    /** Of a newer version than this app knows. */
    data object Newer : LineContent

    /** It breaks the format's rules, or can't be opened at all. */
    data object Unusable : LineContent
}

internal data class InboxLine(val id: String, val content: LineContent) {
    val isReady: Boolean
        get() = content is LineContent.Document && content.state == BatchState.Ready
}

/** Income and donations, together as they're reviewed that way: how many each item has. */
internal data class InboxEntries(val counts: Map<String, Int>) {
    val count: Int get() = counts.values.sum()
    val ids: List<String> get() = counts.keys.toList()
}

/** [unopened] wait too, but the phone couldn't open them now. */
internal data class InboxState(
    val entries: InboxEntries?,
    val lines: List<InboxLine>,
    val unopened: Set<String> = emptySet()
) {
    val ready: Int get() = lines.count { it.isReady }
    val isEmpty: Boolean get() = entries == null && lines.isEmpty()
    val ids: List<String> get() = entries?.ids.orEmpty() + lines.map { it.id }

    /** Only what of it is still [waiting], as all of it takes a while to be looked at again. */
    fun of(waiting: Set<String>) = InboxState(
        entries?.counts?.filterKeys { it in waiting }?.takeIf { it.isNotEmpty() }
            ?.let(::InboxEntries),
        lines.filter { it.id in waiting },
        unopened intersect waiting
    )
}

/** One opened and checked: what it says is let go of again once its line is made. */
private sealed interface Opened {
    class Document(val read: BotDocumentRead.Read, val bytes: ByteArray) : Opened

    class File(val file: OpenedItem.File) : Opened

    data object Newer : Opened

    data object Unusable : Opened

    /** It was settled meanwhile, or the keystore doesn't answer now. */
    data object Gone : Opened
}

/**
 * What Muse sent, for the user to review and save. Each document is opened only for as long as it's
 * needed, one after the other, as there may be many. [runChange] runs what must not stop halfway.
 */
class MuseInbox internal constructor(
    private val app: Application,
    private val mailbox: MuseItems,
    private val store: FinanceData,
    private val records: HistoryRepository,
    private val changes: RecordChanges,
    private val keeper: ChangeKeeper,
    private val notices: Notices,
    private val scope: CoroutineScope,
    /** Opens the item with that id. Null for what isn't there to open any more. */
    private val import: (String, suspend () -> StatementFile?) -> Unit,
    private val noteChange: suspend () -> Unit,
    private val runChange: (suspend () -> Unit) -> Unit,
    loadFormat: () -> DocumentFormat,
    private val today: () -> LocalDate = LocalDate::now
) {
    private val format by lazy(loadFormat)

    /** Anything a line is compared with. */
    private val dataChanges: Flow<Unit?> = store.observe { dao ->
        combine(
            dao.observeTxns(),
            dao.observeStatements(),
            dao.observeBalances(),
            dao.observeHoldings(),
            dao.observePayslips()
        ) { _ -> }
    }

    private val _isSaving = MutableStateFlow(false)

    /** Those that are ready are being saved. */
    val isSaving: StateFlow<Boolean> = _isSaving.asStateFlow()

    /** By item. A file says the same each time, and it's big to open again whenever data changes. */
    private val fileLines = mutableMapOf<String, LineContent.File>()

    /** Not while saving, as each one that's saved would have it start anew. */
    @OptIn(ExperimentalCoroutinesApi::class)
    private val looked: Flow<InboxState> = combine(
        mailbox.items.filterNotNull(),
        dataChanges.filterNotNull(),
        _isSaving
    ) { items, _, isSaving -> items.takeUnless { isSaving } }
        .mapLatest { items -> items?.let { look(it) } }
        .filterNotNull()

    /** Null until everything was opened and compared. */
    internal val state: StateFlow<InboxState?> =
        combine(looked, mailbox.items.filterNotNull()) { state, items ->
            state.of(items.mapTo(HashSet()) { it.id })
        }.stateIn(scope, WhileShown, null)

    private val _check = MutableStateFlow<Collected?>(null)

    /** How asking the mailbox went, while the screen is open. */
    internal val check: StateFlow<Collected?> = _check.asStateFlow()
    private val _isChecking = MutableStateFlow(false)
    val isChecking: StateFlow<Boolean> = _isChecking.asStateFlow()

    private class EntriesReview(val entries: List<ReviewEntry>, val ids: List<String>)

    private var underReview: EntriesReview? = null
    private var preparing: Job? = null
    private val _entriesReview = MutableStateFlow<List<ReviewEntry>?>(null)

    /** Income and donations the user is looking over before any is added to the records. */
    val entriesReview: StateFlow<List<ReviewEntry>?> = _entriesReview.asStateFlow()

    /** What was told is old by the time the screen is opened again. */
    fun closed() {
        _check.value = null
    }

    fun checkNow() {
        if (_isChecking.value) return
        _isChecking.value = true
        _check.value = null
        scope.launch {
            try {
                _check.value = mailbox.collect()
            } finally {
                _isChecking.value = false
            }
        }
    }

    private suspend fun look(items: List<WaitingItem>): InboxState {
        val today = today()
        val kept = kept()
        val entries = mutableMapOf<String, Int>()
        val unopened = mutableSetOf<String>()
        fileLines.keys.retainAll(items.mapTo(HashSet()) { it.id })
        val lines = items.mapNotNull { item ->
            fileLines[item.id]?.let { return@mapNotNull InboxLine(item.id, it) }
            val content = when (val opened = opened(item, today)) {
                is Opened.Document -> if (opened.read.type == BotDocumentType.Entries) {
                    entries[item.id] = entriesOf(opened.read, today).size
                    null
                } else {
                    lineOf(opened, kept, today)
                }

                is Opened.File -> with(opened.file) {
                    LineContent.File(name, bytes.size, canBeEntries = mimeType != null)
                }.also { fileLines[item.id] = it }

                Opened.Newer -> LineContent.Newer

                Opened.Unusable -> LineContent.Unusable

                Opened.Gone -> {
                    unopened += item.id
                    null
                }
            }
            content?.let { InboxLine(item.id, it) }
        }
        return InboxState(
            InboxEntries(entries).takeIf { entries.isNotEmpty() },
            lines,
            unopened
        )
    }

    private suspend fun lineOf(opened: Opened.Document, kept: Kept, today: LocalDate): LineContent {
        val review = reviewOf(opened, today)
        return withContext(Dispatchers.Default) {
            review.summary()?.let { LineContent.Document(it, review.batchState(kept, today)) }
                ?: LineContent.Unusable
        }
    }

    private suspend fun reviewOf(opened: Opened.Document, today: LocalDate): StatementImport =
        store.reviewOf(opened.read, hashOf(listOf(opened.bytes)), today)

    private suspend fun kept(): Kept = store.ask {
        Kept(it.holdings(), it.balances(), withDeposits(it.payslips(), it.payDeposits()))
    }

    /** Checked again here, whatever the mailbox let through. */
    private suspend fun opened(item: WaitingItem, today: LocalDate): Opened =
        when (val opened = mailbox.open(item)) {
            null -> Opened.Gone

            OpenedItem.Broken -> Opened.Unusable

            is OpenedItem.File -> Opened.File(opened)

            is OpenedItem.Document -> withContext(Dispatchers.Default) {
                when (val read = format.read(opened.bytes, today)) {
                    is BotDocumentRead.Read -> Opened.Document(read, opened.bytes)

                    BotDocumentRead.Newer -> Opened.Newer

                    BotDocumentRead.Unreadable -> Opened.Unusable

                    is BotDocumentRead.Refused -> {
                        val codes = read.problems.map { it.code }.distinct()
                        Log.w(TAG, "Refused a document: $codes")
                        Opened.Unusable
                    }
                }
            }
        }

    private fun itemOf(id: String): WaitingItem? = mailbox.items.value?.firstOrNull { it.id == id }

    /** Opens one in the review for its kind, the same as for a file. */
    fun review(id: String) {
        val item = itemOf(id) ?: return
        import(id) {
            when (val opened = opened(item, today())) {
                is Opened.Document -> StatementFile(
                    listOf(opened.bytes),
                    name = null,
                    itemId = id,
                    document = opened.read
                )

                is Opened.File ->
                    StatementFile(listOf(opened.file.bytes), opened.file.name, itemId = id)

                else -> null
            }
        }
    }

    /** Without those that were settled since they were shown, as after a second tap. */
    private fun List<String>.stillWaiting(): List<String> {
        val waiting = mailbox.items.value.orEmpty().mapTo(HashSet()) { it.id }
        return filter { it in waiting }
    }

    /**
     * Saves all that's ready, each compared again right before it, as one saved before it may have
     * changed what it's compared with. One undo takes back all of them.
     */
    fun saveReady() {
        val ids =
            state.value?.lines.orEmpty().filter { it.isReady }.map { it.id }.stillWaiting()
        if (ids.isEmpty() || _isSaving.value) return
        _isSaving.value = true
        runChange {
            try {
                saveAll(ids)
            } finally {
                _isSaving.value = false
            }
        }
    }

    private suspend fun saveAll(ids: List<String>) {
        val today = today()
        val all = mutableListOf<Pair<String, SavedImport>>()
        for (id in ids) {
            val review = whileOpen { readyReview(id, today) } ?: continue
            // One that the database refuses doesn't hold up those after it.
            mailbox.originOf(listOf(id)).saveOnce({ it != null }) {
                store.save { listOfNotNull(it.saveShown(review, today, store::dataVersion)) }
                    ?.singleOrNull()
            }?.let { all += id to it }
        }
        if (all.any { it.second.hasNoDay }) noteChange()
        // A backup restored meanwhile, in another window, took the place of those before it.
        val [saved, lost] = all.partition { it.second.dataVersion == store.dataVersion }
        Log.i(TAG, "Saved ${saved.size} of ${ids.size}")
        val left = ids.stillWaiting().size + lost.size
        if (saved.isNotEmpty()) {
            val batch = SavedBatch(saved.map { it.second }, store.dataVersion)
            val keeper = keeper
            val version = store::dataVersion
            val back = bringingBack(saved.map { it.first })
            notices.post(Notice.BatchSaved(saved.size, left)) {
                keeper.keep(affectsImports = true, whenDone = back) {
                    it.takeBack(batch, version)
                }
            }
        } else {
            notices.post(
                when {
                    lost.isNotEmpty() -> Notice.StatementChanged
                    left == 0 -> Notice.NoLongerWaiting
                    else -> Notice.StatementNotSaved
                }
            )
        }
        mailbox.bringBack(lost.map { it.first })
    }

    /** What [id] is reviewed as, unless the user has to look at it. */
    private suspend fun readyReview(id: String, today: LocalDate): StatementImport? {
        val opened = itemOf(id)?.let { opened(it, today) } as? Opened.Document ?: return null
        val review = reviewOf(opened, today)
        val kept = kept()
        return withContext(Dispatchers.Default) {
            review.takeIf { it.batchState(kept, today) == BatchState.Ready }
        }
    }

    /** Null if the data is closed meanwhile, or [work] would wait until it's open again. */
    private suspend fun <T> whileOpen(work: suspend () -> T?): T? = merge<T?>(
        store.access.filter { it !is FinanceAccess.Ready }.map { null },
        flow { emit(work()) }
    ).first()

    /** For an undo, which may come once this is gone, so it holds on to nothing of it. */
    internal fun bringingBack(ids: List<String>): () -> Unit {
        val changes = changes
        val mailbox = mailbox
        return { changes.start { mailbox.bringBack(ids) } }
    }

    /** The user doesn't want those that were [shown]. */
    fun dismiss(shown: List<String>) {
        runChange {
            mailbox.deciding.withLock {
                val ids = shown.stillWaiting()
                if (ids.isEmpty()) return@withLock
                mailbox.settle(ids)
                notices.post(Notice.Dismissed(ids.size), bringingBack(ids))
            }
        }
    }

    // The maser records, which only the user adds to.

    fun reviewEntries() {
        val ids = state.value?.entries?.ids.orEmpty().stillWaiting()
        if (ids.isEmpty()) return
        closeEntries()
        preparing = scope.launch {
            val today = today()
            // One that can't be opened now isn't settled with those the user is shown.
            val opened = mutableListOf<Pair<String, List<BotEntry>>>()
            var count = 0
            for (item in ids.mapNotNull(::itemOf)) {
                val document = opened(item, today) as? Opened.Document ?: continue
                val entries = entriesOf(document.read, today)
                count += entries.size
                if (opened.isNotEmpty() && count > MAX_REVIEWED) break
                opened += item.id to entries
            }
            val found = opened.flatMap { it.second }
            val aliases = app.nameAliasesFlow().first()
            val stored = records.getAll()
            val review = withContext(Dispatchers.Default) {
                prepareReview(found.map { it.entry }, stored, aliases, ZonedDateTime.now())
                    .zip(found) { entry, from -> entry.copy(note = from.note) }
            }
            underReview = EntriesReview(review, opened.map { it.first })
            _entriesReview.value = review
        }
    }

    fun closeEntries() {
        preparing?.cancel()
        underReview = null
        _entriesReview.value = null
    }

    /** Adds the [entries] the user chose, once even if it's tapped twice, and settles all of them. */
    fun saveEntries(entries: List<NewEntry>) {
        val ids = underReview?.ids ?: return
        closeEntries()
        val app = app
        val notice = Notice.EntriesSaved(entries.size)
        changes.save(entries, notices, notice, origin = mailbox.originOf(ids)) {
            app.rememberNameAliases(aliasesFrom(entries, app.nameAliasesFlow().first()))
        }
    }

    // What Muse is asked for.

    private val _asking = MutableStateFlow(AskWork())
    val asking: StateFlow<AskWork> = _asking.asStateFlow()

    /** Of the question being sent, so that sending it again after a failure isn't another one. */
    private var asked: Pair<MuseQuestion, String>? = null

    /** The opening of the page that the last question was sent from. */
    private var page = Any()

    fun ask(question: MuseQuestion) {
        if (_asking.value.isSending || !question.canBeSent) return
        val id = asked?.takeIf { it.first == question }?.second ?: UUID.randomUUID().toString()
        asked = question to id
        _asking.value = AskWork(isSending = true)
        val page = page
        runChange {
            val problem = mailbox.ask(id, question)
            if (problem == null && asked?.second == id) asked = null
            if (page === this.page) {
                _asking.value = AskWork(problem = problem, isSent = problem == null)
            } else if (problem != null) {
                // Its page was left, so the inbox tells.
                _check.value = Collected(0, problem)
            }
        }
    }

    /** The page is opened, or closed after its question was sent. It isn't told of an earlier one. */
    fun askAnew() {
        page = Any()
        _asking.value = AskWork()
    }

    fun cancel(request: MuseRequest) = runChange {
        _check.value = mailbox.cancel(request)?.let { Collected(0, it) }
    }

    val status = mailbox.status
    val requests = mailbox.requests

    /** How many things wait, without opening any. Null until it's known. */
    val waiting: StateFlow<List<WaitingItem>?> = mailbox.items

    private suspend fun entriesOf(read: BotDocumentRead.Read, today: LocalDate): List<BotEntry> {
        val basis = app.maserBasisFlow().first()
        return withContext(Dispatchers.Default) {
            read.fields.toEntries(basis, today) {
                app.getString(R.string.inbox_organisation_number, it)
            }
        }
    }
}
