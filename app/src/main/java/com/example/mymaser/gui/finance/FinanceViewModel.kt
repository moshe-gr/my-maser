package com.example.mymaser.gui.finance

import android.app.Application
import android.content.Intent
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.datastore.preferences.core.Preferences
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.mymaser.ai.ReviewEntry
import com.example.mymaser.ai.nameAliasesFlow
import com.example.mymaser.ai.names
import com.example.mymaser.core.dataStore
import com.example.mymaser.data.CurrencyRepository
import com.example.mymaser.data.HistoryDb
import com.example.mymaser.data.HistoryRepository
import com.example.mymaser.finance.ChangeKeeper
import com.example.mymaser.finance.MaserGaps
import com.example.mymaser.finance.PlanKeeper
import com.example.mymaser.finance.StatementFile
import com.example.mymaser.finance.StatementImporter
import com.example.mymaser.finance.ask
import com.example.mymaser.finance.data.Account
import com.example.mymaser.finance.data.BackupRead
import com.example.mymaser.finance.data.DecidedTxns
import com.example.mymaser.finance.data.FinanceAccess
import com.example.mymaser.finance.data.FinanceDao
import com.example.mymaser.finance.data.FinanceStore
import com.example.mymaser.finance.data.SavedImport
import com.example.mymaser.finance.data.SavedLoans
import com.example.mymaser.finance.data.SavedPayslip
import com.example.mymaser.finance.data.SavedStatement
import com.example.mymaser.finance.data.ShopRule
import com.example.mymaser.finance.data.Statement
import com.example.mymaser.finance.data.Txn
import com.example.mymaser.finance.domain.AccountSummary
import com.example.mymaser.finance.domain.Category
import com.example.mymaser.finance.domain.DonationNames
import com.example.mymaser.finance.domain.Money
import com.example.mymaser.finance.domain.Plans
import com.example.mymaser.finance.domain.SearchableTxn
import com.example.mymaser.finance.domain.SortedTxn
import com.example.mymaser.finance.domain.mainCurrency
import com.example.mymaser.finance.domain.ruleKey
import com.example.mymaser.finance.domain.saysNoName
import com.example.mymaser.finance.domain.shopKey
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
import com.example.mymaser.finance.toReview
import com.example.mymaser.finance.withoutLostEntries
import com.example.mymaser.history.History
import com.example.mymaser.history.NewEntry
import com.example.mymaser.preferences.MaserBasis
import com.example.mymaser.preferences.SettingsKeys
import com.example.mymaser.preferences.aiEnabledFlow
import com.example.mymaser.preferences.displayCurrencyFlow
import com.example.mymaser.preferences.maserBasisFlow
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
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

private const val STOP_TIMEOUT_MS = 5_000L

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
class FinanceViewModel(application: Application) : AndroidViewModel(application) {

    private val app = application
    private val store = FinanceStore.getInstance(application)
    val access: StateFlow<FinanceAccess?> = store.access

    private val statements: Flow<List<Statement>?> = store.observe { it.observeStatements() }

    private val allTxns: StateFlow<List<Txn>?> = store.observe { it.observeTxns() }.whileShown()

    private val rules: Flow<List<ShopRule>?> = store.observe { it.observeRules() }

    private val records = HistoryRepository(HistoryDb.getInstance(app).getHistoryDao())
    private val history: Flow<List<History>> = records.observeHistory()
    private val currencies = CurrencyRepository.getInstance(app)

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
        currencies.rates,
        app.displayCurrencyFlow()
    ) { stored, names, rates, chosen ->
        if (stored == null) return@combine null
        val [accounts, statements, txns, rules] = stored
        val sorted = sortTxns(accounts, statements, txns, rules, names::isIn)
        Money(sorted, accounts, statements, mainCurrency(sorted, chosen), rates)
    }.flowOn(Dispatchers.Default).whileShown()

    /** Newest first; null until read. */
    val txns: StateFlow<List<SearchableTxn>?> = money.map { it?.sorted?.map(::SearchableTxn) }
        .flowOn(Dispatchers.Default).whileShown()

    /** Null until read, and then it isn't known whether a salary needs its payslip. */
    val maserBasis: StateFlow<MaserBasis?> = app.maserBasisFlow()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), null)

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

    private val keeper = ChangeKeeper.getInstance(application)

    /** Whether something couldn't be saved, until the user tries it again or gives it up. */
    val hasUnsaved: StateFlow<Boolean> = keeper.hasUnsaved

    val planner = PlanKeeper(store, money, ::changePlans)

    /** Null until read. */
    val plans: StateFlow<Plans?> = planner.plans.flowOn(Dispatchers.Default).whileShown()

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
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), false)

    /** Whether photos and scans may be sent to be read; null until known. */
    val isAiOn: StateFlow<Boolean?> = app.aiEnabledFlow()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), null)

    /** The statements being imported. */
    val importer = StatementImporter(application, store, viewModelScope, ::runChange)

    init {
        viewModelScope.launch { keeper.importsAffected.collect { importer.refresh() } }
    }

    private val _backup = MutableStateFlow<BackupWork>(BackupWork.Idle)
    val backup: StateFlow<BackupWork> = _backup.asStateFlow()

    val backupDraft = BackupDraft()

    private fun <T> Flow<T?>.whileShown(): StateFlow<T?> =
        stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), null)

    fun open() {
        viewModelScope.launch { store.open() }
    }

    /** Takes a share of spreadsheets, or leaves any other to [otherwise]. */
    fun takeShare(intent: Intent, otherwise: () -> Unit) {
        viewModelScope.launch {
            if (intent.isSpreadsheetShare(app)) {
                importer.add(sharedStatements(app, intent))
            } else {
                otherwise()
            }
        }
    }

    fun importUris(uris: List<Uri>) {
        viewModelScope.launch { importer.add(pickedStatements(app, uris)) }
    }

    /** Takes what the document scanner made, at once, so it's deleted without waiting its turn. */
    fun importScan(uri: Uri) {
        viewModelScope.launch {
            val scan = readScan(app, uri)
            importer.add(listOf { scan })
        }
    }

    fun importFiles(files: List<StatementFile>) = importer.add(files.map { { it } })

    /** Does nothing once a backup was restored, which may have a statement of the same id. */
    fun undoImport(saved: SavedImport) = changeIf { dao, version ->
        when (saved) {
            is SavedStatement -> dao.undo(saved, version)
            is SavedLoans -> dao.undoLoans(saved, version)
            is SavedPayslip -> dao.undoPayslip(saved, version)
        }
    }

    // Accounts and transactions.

    fun renameAccount(account: Account, name: String) =
        change { it.updateAccount(account.copy(name = name)) }

    fun deleteAccount(account: Account) = change { it.deleteAccount(account.id) }

    /** With [always], for all of that name now and later; those the user set one by one stay. */
    fun setCategory(sorted: SortedTxn, category: Category, always: Boolean) = change { dao ->
        val key = sorted.txn.ruleKey(sorted.kind).takeIf { always }
        dao.chooseCategory(sorted.txn.id, category.name, key)
    }

    /** Takes back the user's own choice for it, or else the one for all of its name. */
    fun letAppDecide(sorted: SortedTxn) = change { dao ->
        if (sorted.txn.category != null) {
            dao.setCategory(sorted.txn.id, null)
        } else {
            sorted.txn.ruleKey(sorted.kind)?.let { dao.forgetCategory(it) }
        }
    }

    /** Rates are of days and currencies only; nothing of the transactions is sent. */
    fun loadRates(used: Set<String>, since: LocalDate) {
        if (used.size < 2) return
        viewModelScope.launch { currencies.ensureRates(used, since) }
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

    /** Closes the review once the user confirmed it, and returns the transactions it was of. */
    fun finishMaserReview(): DecidedTxns {
        val reviewed = _maserReview.value.orEmpty().mapNotNull { it.sourceId }.toSet()
        closeMaserReview()
        return DecidedTxns(reviewed, reviewedVersion)
    }

    /**
     * Remembers the entry that was added for each of the [reviewed] transactions, and that the rest
     * aren't for maser. The names the user gave stay here, as names in the app's settings are in
     * Google's backup. Does nothing once a backup was restored.
     */
    fun rememberMaser(reviewed: DecidedTxns, added: List<Pair<NewEntry, History>>) {
        val entries = added.mapNotNull { [entry, saved] -> entry.sourceId?.let { it to saved } }
            .toMap()
        val names = money.value?.sorted.orEmpty().mapNotNull { one ->
            val saved = entries[one.txn.id] ?: return@mapNotNull null
            // One transfer's name would be put on the next, to someone else.
            if (saysNoName(shopKey(one.txn.description))) return@mapNotNull null
            one.txn.ruleKey(one.kind)?.let { it to saved.name }
        }.toMap()
        val ids = entries.mapValues { it.value.id }
        changeIf { dao, version -> dao.decideMaser(reviewed, ids, names, version) }
    }

    /** The user says none of [txns] are for the records. */
    fun ignoreForMaser(txns: List<SortedTxn>): DecidedTxns {
        val ids = txns.map { it.txn.id }.toSet()
        val decided = DecidedTxns(ids, store.dataVersion)
        changeIf { dao, version -> dao.decideMaser(decided, emptyMap(), emptyMap(), version) }
        return decided
    }

    /** Does nothing once a backup was restored, whose transactions may have the same ids. */
    fun undoMaser(decided: DecidedTxns) =
        changeIf { dao, version -> dao.undecideMaser(decided, version) }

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
        if (importer.isSaving) return@backUp BackupWork.Restored(isDone = false)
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

    /** Runs past ViewModel teardown so a started change always lands. */
    private fun runChange(change: suspend () -> Unit) {
        viewModelScope.launch { withContext(NonCancellable) { change() } }
    }
}

private fun Preferences.day(key: Preferences.Key<Long>): LocalDate? =
    this[key]?.let(LocalDate::ofEpochDay)
