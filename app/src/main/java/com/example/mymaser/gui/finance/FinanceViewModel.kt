package com.example.mymaser.gui.finance

import android.app.Application
import android.content.Intent
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.datastore.preferences.core.Preferences
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.example.mymaser.ai.review.ReviewEntry
import com.example.mymaser.ai.review.nameAliasesFlow
import com.example.mymaser.ai.review.names
import com.example.mymaser.core.WhileShown
import com.example.mymaser.core.dataStore
import com.example.mymaser.core.mainScope
import com.example.mymaser.core.runChange
import com.example.mymaser.currency.RateTable
import com.example.mymaser.data.CurrencyRepository
import com.example.mymaser.data.HistoryDb
import com.example.mymaser.data.HistoryRepository
import com.example.mymaser.document.DocumentFormat
import com.example.mymaser.document.documentFormat
import com.example.mymaser.finance.ChangeKeeper
import com.example.mymaser.finance.ImportSaved
import com.example.mymaser.finance.MaserGaps
import com.example.mymaser.finance.MaserLinker
import com.example.mymaser.finance.PlanKeeper
import com.example.mymaser.finance.StatementFile
import com.example.mymaser.finance.StatementImport
import com.example.mymaser.finance.StatementImporter
import com.example.mymaser.finance.ask
import com.example.mymaser.finance.data.Account
import com.example.mymaser.finance.data.BackupRead
import com.example.mymaser.finance.data.DecidedTxns
import com.example.mymaser.finance.data.DocumentDetail
import com.example.mymaser.finance.data.FinanceAccess
import com.example.mymaser.finance.data.FinanceDao
import com.example.mymaser.finance.data.FinanceData
import com.example.mymaser.finance.data.FinanceStore
import com.example.mymaser.finance.data.SavedBatch
import com.example.mymaser.finance.data.SavedLoans
import com.example.mymaser.finance.data.SavedPayslip
import com.example.mymaser.finance.data.SavedStatement
import com.example.mymaser.finance.data.ShopRule
import com.example.mymaser.finance.data.Statement
import com.example.mymaser.finance.data.Txn
import com.example.mymaser.finance.days
import com.example.mymaser.finance.domain.AccountSummary
import com.example.mymaser.finance.domain.Category
import com.example.mymaser.finance.domain.DonationNames
import com.example.mymaser.finance.domain.Money
import com.example.mymaser.finance.domain.Payment
import com.example.mymaser.finance.domain.Plans
import com.example.mymaser.finance.domain.SearchablePayment
import com.example.mymaser.finance.domain.SearchableTxn
import com.example.mymaser.finance.domain.SortedTxn
import com.example.mymaser.finance.domain.inBank
import com.example.mymaser.finance.domain.mainCurrency
import com.example.mymaser.finance.domain.paymentsOf
import com.example.mymaser.finance.domain.ruleKeys
import com.example.mymaser.finance.domain.searchable
import com.example.mymaser.finance.domain.shouldSuggestBackup
import com.example.mymaser.finance.domain.sortTxns
import com.example.mymaser.finance.domain.summarize
import com.example.mymaser.finance.findMaserGaps
import com.example.mymaser.finance.isSpreadsheetShare
import com.example.mymaser.finance.noteDays
import com.example.mymaser.finance.observe
import com.example.mymaser.finance.pickedStatements
import com.example.mymaser.finance.readScan
import com.example.mymaser.finance.sharedStatements
import com.example.mymaser.finance.takeBack
import com.example.mymaser.finance.toReview
import com.example.mymaser.finance.withoutLostEntries
import com.example.mymaser.history.EntryWarning
import com.example.mymaser.history.History
import com.example.mymaser.history.NewEntry
import com.example.mymaser.mailbox.Mailbox
import com.example.mymaser.mailbox.MuseItems
import com.example.mymaser.mailbox.originOf
import com.example.mymaser.preferences.MaserBasis
import com.example.mymaser.preferences.SettingsKeys
import com.example.mymaser.preferences.aiEnabledFlow
import com.example.mymaser.preferences.displayCurrencyFlow
import com.example.mymaser.preferences.maserBasisFlow
import com.example.mymaser.records.Notice
import com.example.mymaser.records.Notices
import com.example.mymaser.records.RecordChanges
import com.example.mymaser.records.RecordsSource
import com.example.mymaser.records.sayKept
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** A backup read whole and waiting for the user to say it may replace what's here. */
sealed interface BackupWork {
    data object Idle : BackupWork

    data object Working : BackupWork

    data class Exported(val isDone: Boolean) : BackupWork

    data class ReadyToRestore(val backup: BackupRead.Read) : BackupWork

    /** Why the backup can't be used. */
    data class Refused(val reason: BackupRead) : BackupWork

    data class Restored(val isDone: Boolean) : BackupWork
}

/**
 * The password and file of a backup while the user is choosing them. Kept here, in memory only, as
 * the file picker may outlive the screen that opened it.
 */
class BackupDraft {
    var password by mutableStateOf("")
    var source by mutableStateOf<Uri?>(null)

    fun clear() {
        password = ""
        source = null
    }
}

private data class Stored(
    val accounts: List<Account>,
    val statements: List<Statement>,
    val txns: List<Txn>,
    val rules: List<ShopRule>
)

/** The accounts and transactions, importing statements into them, and their backup. */
class FinanceViewModel internal constructor(
    private val app: Application,
    private val store: FinanceData,
    private val records: HistoryRepository,
    private val source: RecordsSource,
    private val changes: RecordChanges,
    private val keeper: ChangeKeeper,
    private val notices: Notices,
    rates: Flow<RateTable>,
    /** Downloads what's missing for those currencies since that day. */
    private val ensureRates: suspend (Set<String>, LocalDate) -> Unit,
    mailbox: MuseItems,
    loadFormat: () -> DocumentFormat,
    scope: CoroutineScope,
    /** For what Muse sent. */
    today: () -> LocalDate = LocalDate::now
) : ViewModel(scope) {

    val access: StateFlow<FinanceAccess?> = store.access

    private val statements: Flow<List<Statement>?> = store.observe { it.observeStatements() }

    private val allTxns: StateFlow<List<Txn>?> = store.observe { it.observeTxns() }.whileShown()

    private val rules: Flow<List<ShopRule>?> = store.observe { it.observeRules() }

    private val linker = MaserLinker(changes, keeper, store::dataVersion)
    private val history: Flow<List<History>> = records.observeHistory()

    /** What every transaction is for, and what each month comes to; null until read. */
    val money: StateFlow<Money?> = combine(
        combine(store.observe { it.observeAccounts() }, statements, allTxns, rules) {
                accounts,
                statements,
                txns,
                rules
            ->
            if (accounts == null || statements == null || txns == null || rules == null) {
                null
            } else {
                Stored(accounts, statements, txns, rules)
            }
        },
        history.map { it.names(isDonation = true) }.distinctUntilChanged().map(::DonationNames),
        rates,
        app.displayCurrencyFlow()
    ) { stored, names, rates, chosen ->
        if (stored == null) return@combine null
        val [accounts, statements, txns, rules] = stored
        val sorted = sortTxns(accounts, statements, txns, rules, names::isIn)
        Money(sorted, accounts, statements, mainCurrency(sorted, chosen), rates)
    }.flowOn(Dispatchers.Default).whileShown()

    /** Newest first; null until read. */
    val txns: StateFlow<List<SearchableTxn>?> = money.map { it?.searchable() }
        .flowOn(Dispatchers.Default).whileShown()

    /** Null until read, and then it isn't known whether a salary needs its payslip. */
    val maserBasis: StateFlow<MaserBasis?> = app.maserBasisFlow()
        .stateIn(viewModelScope, WhileShown, null)

    /** What the maser records may be missing; null until read. */
    val maserGaps: StateFlow<MaserGaps?> =
        combine(money, history, app.maserBasisFlow()) { money, history, basis ->
            money?.let {
                val zone = ZoneId.systemDefault()
                findMaserGaps(it.sorted, history, basis, LocalDate.now(zone), zone)
            }
        }.flowOn(Dispatchers.Default).whileShown()

    private val _maserReview = MutableStateFlow<List<ReviewEntry>?>(null)
    private var preparingReview: Job? = null

    /** Of the data the review was made from, as a backup's transactions may have the same ids. */
    private var reviewedVersion = 0

    /** Transactions the user is looking over before any is added to the maser records. */
    val maserReview: StateFlow<List<ReviewEntry>?> = _maserReview.asStateFlow()

    val accounts: StateFlow<List<AccountSummary>?> =
        combine(store.observe { it.observeAccounts() }, statements, allTxns) {
                accounts,
                statements,
                txns
            ->
            if (accounts == null || statements == null || txns == null) {
                null
            } else {
                summarize(accounts, statements, txns)
            }
        }.flowOn(Dispatchers.Default).whileShown()

    /** Whether something couldn't be saved, until the user tries it again or gives it up. */
    val hasUnsaved: StateFlow<Boolean> = keeper.hasUnsaved

    val planner = PlanKeeper(store, money, ::changePlans)

    /** Null until read. */
    val plans: StateFlow<Plans?> = planner.plans.flowOn(Dispatchers.Default).whileShown()

    /** Of the loans and into the funds; there may be thousands. */
    val payments: StateFlow<List<SearchablePayment>?> =
        combine(money, plans, days()) { money, plans, today ->
            if (money == null || plans == null) return@combine null
            money.searchable(money.inBank(paymentsOf(plans, today), plans, today), today)
        }.flowOn(Dispatchers.Default).whileShown()

    /** What loans a transaction paid, by its id; null until read. */
    val paidLoans: StateFlow<Map<Long, List<Payment>>?> = payments.map { all ->
        all?.mapNotNull { one -> one.payment.inBank?.txn?.let { it.id to one.payment } }
            ?.groupBy({ it.first }, { it.second })
    }.flowOn(Dispatchers.Default).whileShown()

    val suggestBackup: StateFlow<Boolean> = combine(
        statements,
        plans,
        app.dataStore.data.map {
            it.day(SettingsKeys.FINANCE_CHANGED_DAY) to it.day(SettingsKeys.FINANCE_BACKED_UP_DAY)
        }.distinctUntilChanged()
    ) { statements, plans, [changedOn, backedUpOn] ->
        shouldSuggestBackup(
            statements.orEmpty(),
            changedOn,
            backedUpOn,
            LocalDate.now(),
            hasPlans = plans?.hasAny == true
        )
    }.stateIn(viewModelScope, WhileShown, false)

    /** Whether photos and scans may be sent to be read; null until known. */
    val isAiOn: StateFlow<Boolean?> = app.aiEnabledFlow()
        .stateIn(viewModelScope, WhileShown, null)

    /** The statements being imported. */
    val importer = StatementImporter(
        app,
        store,
        viewModelScope,
        originOf = { mailbox.originOf(listOf(it)) },
        runChange = ::runChange
    )

    /** What Muse sent. */
    val inbox = MuseInbox(
        app,
        mailbox,
        store,
        records,
        changes,
        keeper,
        notices,
        viewModelScope,
        import = { itemId, load ->
            _openLoans.value = false
            importer.add(itemId, load)
        },
        noteChange = {
            app.dataStore.noteDays {
                it[SettingsKeys.FINANCE_CHANGED_DAY] = LocalDate.now().toEpochDay()
            }
        },
        runChange = ::runChange,
        loadFormat = loadFormat,
        today = today
    )

    init {
        viewModelScope.launch { keeper.importsAffected.collect { importer.refresh() } }
    }

    private val _backup = MutableStateFlow<BackupWork>(BackupWork.Idle)
    val backup: StateFlow<BackupWork> = _backup.asStateFlow()

    val backupDraft = BackupDraft()

    private fun <T> Flow<T?>.whileShown(): StateFlow<T?> = stateIn(viewModelScope, WhileShown, null)

    fun open() {
        viewModelScope.launch { store.open() }
    }

    /** Takes a share of spreadsheets, or leaves any other to [otherwise]. */
    fun takeShare(intent: Intent, otherwise: () -> Unit) {
        viewModelScope.launch {
            if (intent.isSpreadsheetShare(app)) {
                add(sharedStatements(app, intent))
            } else {
                otherwise()
            }
        }
    }

    fun importUris(uris: List<Uri>) {
        viewModelScope.launch { add(pickedStatements(app, uris)) }
    }

    /** Takes what the document scanner made, at once, so it's deleted without waiting its turn. */
    fun importScan(uri: Uri) {
        viewModelScope.launch {
            val scan = readScan(app, uri)
            add(listOf { scan })
        }
    }

    fun importFiles(files: List<StatementFile>) = add(files.map { { it } })

    /** What's new is what the user wants to see, and no longer the loans saved before it. */
    private fun add(files: List<suspend () -> StatementFile?>) {
        if (files.isNotEmpty()) _openLoans.value = false
        importer.add(files)
    }

    private val _openLoans = MutableStateFlow(false)

    /** Loans were just saved and nothing else is read, so their page is to be opened. */
    val openLoans: StateFlow<Boolean> = _openLoans.asStateFlow()

    fun loansOpened() {
        _openLoans.value = false
    }

    /** Says how saving an import went, and offers to undo it. */
    fun importSaved(result: ImportSaved) = when (result) {
        ImportSaved.Changed -> notices.post(Notice.StatementChanged)

        ImportSaved.Failed -> notices.post(Notice.StatementNotSaved)

        ImportSaved.NoLongerWaiting -> notices.post(Notice.NoLongerWaiting)

        is ImportSaved.Done -> if (result.saved.dataVersion == store.dataVersion) {
            saidAsSaved(result)
        } else {
            // A backup restored since, in another window, took its place.
            notices.post(Notice.StatementChanged)
        }
    }

    private fun saidAsSaved(result: ImportSaved.Done) {
        val saved = result.saved
        val notice = when (saved) {
            is SavedStatement -> Notice.StatementSaved(saved.txns)

            is SavedLoans ->
                if (saved.areOwned) Notice.SavingSaved else Notice.LoansSaved(saved.count)

            is SavedPayslip -> Notice.PayslipSaved

            is SavedBatch -> Notice.BatchSaved(saved.imports.size, left = 0)
        }
        // From the inbox, the rest of it is what's next.
        val isLoan = saved is SavedLoans && !saved.areOwned && result.itemId == null
        if (isLoan && importer.state.value == StatementImport.Idle) _openLoans.value = true
        val bringBack = result.itemId?.let { inbox.bringingBack(listOf(it)) } ?: {}
        val keeper = keeper
        val version = store::dataVersion
        notices.post(notice) {
            // Does nothing once a backup was restored, which may have a statement of the same id.
            // Saved again before that's done, it would be undone too.
            keeper.keep(affectsImports = true, whenDone = bringBack) {
                it.takeBack(saved, version)
            }
        }
    }

    /** What a document said beside what the app goes by, of the thing that [query] asks for. */
    fun more(query: (FinanceDao) -> Flow<List<DocumentDetail>>): Flow<List<DocumentDetail>> =
        store.observe(query).map { it.orEmpty() }

    // Accounts and transactions.

    fun renameAccount(account: Account, name: String) =
        change { it.updateAccount(account.copy(name = name)) }

    fun deleteAccount(account: Account) = change { it.deleteAccount(account.id) }

    /** With [always], for all of that name now and later; those the user set one by one stay. */
    fun setCategory(sorted: SortedTxn, category: Category, always: Boolean) = change { dao ->
        val keys = if (always) sorted.txn.ruleKeys(sorted.kind) else emptyList()
        dao.chooseCategory(sorted.txn.id, category.name, keys.firstOrNull(), keys.drop(1))
    }

    /** Takes back the user's own choice for it, or else the one for all of its name. */
    fun letAppDecide(sorted: SortedTxn) = change { dao ->
        if (sorted.txn.category != null) {
            dao.setCategory(sorted.txn.id, null)
        } else {
            sorted.txn.ruleKeys(sorted.kind).forEach { dao.forgetCategory(it) }
        }
    }

    /** Rates are of days and currencies only; nothing of the transactions is sent. */
    fun loadRates(used: Set<String>, since: LocalDate) {
        if (used.size < 2) return
        viewModelScope.launch { ensureRates(used, since) }
    }

    // The maser records, which only the user adds to.

    fun reviewForMaser(txns: List<SortedTxn>) {
        if (txns.isEmpty()) return
        closeMaserReview()
        val version = store.dataVersion
        preparingReview = viewModelScope.launch {
            val rules = store.ask { it.rules() }
            val aliases = app.nameAliasesFlow().first()
            val stored = records.getAll()
            val taken = maserGaps.value?.entries.orEmpty()
            val review = withContext(Dispatchers.Default) {
                toReview(txns, rules, aliases, stored, ZonedDateTime.now(), taken)
            }
            if (store.dataVersion != version) return@launch
            reviewedVersion = version
            _maserReview.value = review
        }
    }

    fun closeMaserReview() {
        preparingReview?.cancel()
        _maserReview.value = null
    }

    fun check(entry: NewEntry): EntryWarning? = source.check(entry)

    /**
     * Adds the [entries] the user confirmed, for the transactions under review, once even if it's
     * tapped twice.
     */
    fun saveMaserReview(entries: List<NewEntry>) {
        val review = _maserReview.value ?: return
        val reviewed = DecidedTxns(review.mapNotNull { it.sourceId }.toSet(), reviewedVersion)
        val all = money.value?.sorted.orEmpty()
        val linker = linker
        val notices = notices
        closeMaserReview()
        changes.start {
            val saved = linker.add(entries, reviewed, all)
            notices.post(Notice.EntriesSaved(entries.size)) {
                start { notices.sayKept(linker.undo(saved, reviewed)) }
            }
        }
    }

    /** The user says none of [txns] are for the records. */
    fun ignoreForMaser(txns: List<SortedTxn>) {
        val linker = linker
        val decided = DecidedTxns(txns.map { it.txn.id }.toSet(), store.dataVersion)
        linker.ignore(decided)
        notices.post(Notice.NotForMaser) { linker.undoIgnore(decided) }
    }

    fun setNote(txn: Txn, note: String) = change { it.setNote(txn.id, note.trim()) }

    private fun change(change: suspend (FinanceDao) -> Unit) = changeIf { dao, _ ->
        change(dao)
        true
    }

    /**
     * The same for a [change] that says whether there was anything to change. It's given what tells
     * the version of the data, as it may wait for longer than this ViewModel is there.
     */
    private fun changeIf(change: suspend (FinanceDao, dataVersion: () -> Int) -> Boolean) {
        val version = store::dataVersion
        keeper.keep(affectsImports = true) { change(it, version) }
    }

    /**
     * An import that's being read isn't started over: only a loan's paper goes by the plans, and
     * what it's matched with is looked for again when it's saved.
     */
    private fun changePlans(change: suspend (FinanceDao) -> Unit) =
        keeper.keep(affectsImports = false) {
            change(it)
            true
        }

    fun retryUnsaved() = keeper.retry()

    fun giveUpUnsaved() = keeper.giveUp()

    // Backup and deletion.

    fun export(target: Uri, password: String) = backUp {
        val isDone = store.export(target, password)
        if (isDone) {
            app.dataStore.noteDays {
                it[SettingsKeys.FINANCE_BACKED_UP_DAY] = LocalDate.now().toEpochDay()
            }
        }
        BackupWork.Exported(isDone)
    }

    fun readBackup(source: Uri, password: String) = backUp {
        when (val read = store.readBackup(source, password)) {
            is BackupRead.Read -> BackupWork.ReadyToRestore(read)
            else -> BackupWork.Refused(read)
        }
    }

    /** An import that waits stays, and one being saved is let finish first. */
    fun restore(backup: BackupRead.Read) = backUp {
        if (importer.isSaving || inbox.isSaving.value) {
            return@backUp BackupWork.Restored(isDone = false)
        }
        val history = records.getAll()
        val snapshot = withContext(Dispatchers.Default) {
            withoutLostEntries(backup.snapshot, history, ZoneId.systemDefault())
        }
        val isDone = store.restore(snapshot)
        if (isDone) {
            closeMaserReview()
            importer.dataReplaced()
        }
        BackupWork.Restored(isDone)
    }

    fun backupDone() {
        _backup.value = BackupWork.Idle
    }

    private fun backUp(work: suspend () -> BackupWork) {
        if (_backup.value == BackupWork.Working) return
        _backup.value = BackupWork.Working
        runChange { _backup.value = work() }
    }

    fun deleteAll() {
        importer.clear()
        closeMaserReview()
        runChange {
            store.deleteAll()
            app.dataStore.noteDays {
                it.remove(SettingsKeys.FINANCE_BACKED_UP_DAY)
                it.remove(SettingsKeys.FINANCE_CHANGED_DAY)
            }
        }
    }

    companion object {
        val Factory = viewModelFactory {
            initializer {
                val app = checkNotNull(this[APPLICATION_KEY])
                val currencies = CurrencyRepository.getInstance(app)
                FinanceViewModel(
                    app,
                    FinanceStore.getInstance(app),
                    HistoryRepository(HistoryDb.getInstance(app).getHistoryDao()),
                    RecordsSource.getInstance(app),
                    RecordChanges.getInstance(app),
                    ChangeKeeper.getInstance(app),
                    Notices.instance,
                    currencies.rates,
                    ensureRates = { used, since -> currencies.ensureRates(used, since) },
                    Mailbox.getInstance(app),
                    loadFormat = app::documentFormat,
                    mainScope()
                )
            }
        }
    }
}

private fun Preferences.day(key: Preferences.Key<Long>): LocalDate? =
    this[key]?.let(LocalDate::ofEpochDay)
