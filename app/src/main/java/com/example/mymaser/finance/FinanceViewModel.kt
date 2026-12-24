package com.example.mymaser.finance

import android.app.Application
import android.content.Intent
import android.database.sqlite.SQLiteException
import android.net.Uri
import android.util.Log
import androidx.datastore.preferences.core.edit
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.mymaser.ai.PdfBoxUnlocker
import com.example.mymaser.dataStore
import com.example.mymaser.finance.data.Account
import com.example.mymaser.finance.data.BackupRead
import com.example.mymaser.finance.data.FinanceAccess
import com.example.mymaser.finance.data.FinanceDao
import com.example.mymaser.finance.data.FinanceStore
import com.example.mymaser.finance.data.SavedStatement
import com.example.mymaser.finance.data.Statement
import com.example.mymaser.finance.data.StatementLayout
import com.example.mymaser.finance.data.Txn
import com.example.mymaser.finance.domain.AccountSummary
import com.example.mymaser.finance.domain.accountFor
import com.example.mymaser.finance.domain.shouldSuggestBackup
import com.example.mymaser.finance.domain.summarize
import com.example.mymaser.finance.statement.ColumnMap
import com.example.mymaser.finance.statement.ParsedStatement
import com.example.mymaser.finance.statement.StatementKind
import com.example.mymaser.finance.statement.StatementRead
import com.example.mymaser.finance.statement.StatementTable
import com.example.mymaser.finance.statement.describeLayout
import com.example.mymaser.finance.statement.headerIn
import com.example.mymaser.finance.statement.layoutKey
import com.example.mymaser.finance.statement.mergeStatement
import com.example.mymaser.finance.statement.parseStatement
import com.example.mymaser.finance.statement.readStatementFile
import com.example.mymaser.finance.statement.titles
import com.example.mymaser.settings.SettingsKeys
import com.example.mymaser.settings.displayCurrencyFlow
import com.example.mymaser.settings.pdfPasswords
import java.security.MessageDigest
import java.time.LocalDate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val TAG = "MyMaserFinance"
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

/** The accounts and transactions, importing statements into them, and their backup. */
@OptIn(ExperimentalCoroutinesApi::class)
class FinanceViewModel(application: Application) : AndroidViewModel(application) {

    private val app = application
    private val store = FinanceStore.getInstance(application)
    private val unlocker by lazy { PdfBoxUnlocker(application) }

    val access: StateFlow<FinanceAccess?> = store.access

    private val statements: Flow<List<Statement>?> = observe { it.observeStatements() }

    /** Newest first; null until read. */
    val txns: StateFlow<List<Txn>?> = observe { it.observeTxns() }.whileShown()

    val accounts: StateFlow<List<AccountSummary>?> =
        combine(observe { it.observeAccounts() }, statements, txns) { accounts, statements, txns ->
            if (accounts == null || statements == null || txns == null) {
                null
            } else {
                summarize(accounts, statements, txns)
            }
        }.flowOn(Dispatchers.Default).whileShown()

    val suggestBackup: StateFlow<Boolean> = combine(
        statements,
        app.dataStore.data.map { it[SettingsKeys.FINANCE_BACKED_UP_DAY] }
    ) { statements, day ->
        shouldSuggestBackup(
            statements.orEmpty(),
            day?.let(LocalDate::ofEpochDay),
            LocalDate.now()
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), false)

    private val _import = MutableStateFlow<StatementImport>(StatementImport.Idle)
    val import: StateFlow<StatementImport> = _import.asStateFlow()

    private val _openImport = MutableStateFlow(false)

    /** Whether a statement came that the import screen should open for. */
    val openImport: StateFlow<Boolean> = _openImport.asStateFlow()

    private val _backup = MutableStateFlow<BackupWork>(BackupWork.Idle)
    val backup: StateFlow<BackupWork> = _backup.asStateFlow()

    /** Files after the one on screen; null for one that couldn't be read. */
    private val waiting = ArrayDeque<StatementFile?>()
    private var job: Job? = null

    /** Null while the data isn't open. Reading stops when it's closed to be deleted. */
    private fun <T> observe(query: (FinanceDao) -> Flow<T>): Flow<T?> =
        store.access.flatMapLatest { access ->
            val db = (access as? FinanceAccess.Ready)?.db ?: return@flatMapLatest flowOf(null)
            query(db.dao()).map<T, T?> { it }.catch { e ->
                if ((store.access.value as? FinanceAccess.Ready)?.db === db) throw e
            }
        }

    private fun <T> Flow<T?>.whileShown(): StateFlow<T?> =
        stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), null)

    fun open() {
        viewModelScope.launch { store.open() }
    }

    private suspend fun dao(): FinanceDao? {
        store.open()
        return (store.access.value as? FinanceAccess.Ready)?.db?.dao()
    }

    // Importing a statement.

    fun importShare(intent: Intent) = take { sharedStatements(app, intent) }

    fun importUris(uris: List<Uri>) {
        if (uris.isNotEmpty()) take { uris.map { readStatement(app, it) } }
    }

    fun importFiles(files: List<StatementFile>) {
        if (files.isNotEmpty()) take { files }
    }

    fun importOpened() {
        _openImport.value = false
    }

    /** What's on screen stays there; more files wait their turn after it. */
    private fun take(load: suspend () -> List<StatementFile?>) {
        _openImport.value = true
        val isBusy = _import.value != StatementImport.Idle
        if (!isBusy) _import.value = StatementImport.Reading
        val loading = viewModelScope.launch {
            waiting += load()
            if (!isBusy) next()
        }
        if (!isBusy) job = loading
    }

    /** Leaves this statement, and goes on to the next one if there is one. */
    fun skip() {
        // Saving goes on to the next by itself.
        if ((_import.value as? StatementImport.Review)?.isSaving == true) return
        job?.cancel()
        next()
    }

    private fun next() {
        if (waiting.isEmpty()) {
            _import.value = StatementImport.Idle
            return
        }
        val file = waiting.removeFirst()
        _import.value = StatementImport.Reading
        job = viewModelScope.launch {
            if (file == null) {
                _import.value = StatementImport.Failed(StatementRead.Reason.Unknown)
                return@launch
            }
            read(file)
        }
    }

    private suspend fun read(file: StatementFile) {
        val passwords = app.pdfPasswords()
        val [read, hash] = withContext(Dispatchers.Default) {
            readStatementFile(file.bytes, unlocker, passwords) to
                MessageDigest.getInstance("SHA-256").digest(file.bytes)
                    .joinToString("") { "%02x".format(it) }
        }
        when (read) {
            is StatementRead.Failed -> _import.value = StatementImport.Failed(read.reason)

            is StatementRead.Table -> {
                val titles = read.table.titles()
                val known = titles?.let { dao()?.layout(layoutKey(it)) }
                val columns = known?.columns?.let(::columnsFromText)
                if (known == null && titles?.let(::headerIn) == null) {
                    _import.value = StatementImport.Columns(
                        read.table,
                        hash,
                        columns = emptyMap(),
                        kind = StatementKind.Bank
                    )
                } else {
                    review(read.table, hash, columns, known?.kind)
                }
            }
        }
    }

    /** The user said which column is which. */
    fun setColumns(columns: ColumnMap, kind: StatementKind) {
        val asked = _import.value as? StatementImport.Columns ?: return
        _import.value = StatementImport.Reading
        job = viewModelScope.launch { review(asked.table, asked.documentHash, columns, kind) }
    }

    /** The user says something was read from the wrong column. */
    fun fixColumns() {
        val shown = _import.value as? StatementImport.Review ?: return
        val columns = shown.columns ?: shown.table.titles()?.let(::headerIn).orEmpty()
        _import.value =
            StatementImport.Columns(shown.table, shown.documentHash, columns, shown.parsed.kind)
    }

    private suspend fun review(
        table: StatementTable,
        documentHash: String,
        columns: ColumnMap?,
        kind: StatementKind?
    ) {
        val dao = dao()
        if (dao == null) {
            // The screen says why instead of the import.
            _import.value = StatementImport.Idle
            return
        }
        val currency = app.displayCurrencyFlow().first()
        val parsed = withContext(Dispatchers.Default) {
            parseStatement(table, LocalDate.now(), currency, kind, columns)
        }
        if (parsed == null || parsed.rows.isEmpty()) {
            Log.i(TAG, "No transactions in ${table.rows.size} rows")
            _import.value =
                StatementImport.Failed(StatementRead.Reason.Unknown, table.describeLayout())
            return
        }
        Log.i(TAG, "Read ${parsed.rows.size} transactions, ${parsed.unread.size} unread")
        val accounts = dao.accounts()
        val before = dao.statements().filter { it.documentHash == documentHash }
            .maxOfOrNull { it.importedOn }
        val account = accountFor(parsed, accounts) ?: newAccount(parsed)
        _import.value = StatementImport.Review(
            table = table,
            documentHash = documentHash,
            parsed = parsed,
            rows = merge(dao, parsed, account),
            accounts = accounts,
            account = account,
            columns = columns,
            importedBefore = before
        )
    }

    private fun newAccount(parsed: ParsedStatement) = Account(
        kind = parsed.kind,
        name = parsed.institution.orEmpty(),
        lastDigits = parsed.lastDigits,
        currency = parsed.rows.groupingBy { it.currency }.eachCount().maxBy { it.value }.key
    )

    private suspend fun merge(dao: FinanceDao, parsed: ParsedStatement, account: Account) =
        withContext(Dispatchers.Default) {
            val stored = if (account.id == 0L) emptyList() else dao.txnsOf(account.id)
            mergeStatement(parsed.rows, stored.map { it.toKnown() })
        }

    /** Null is a new account. */
    fun chooseAccount(account: Account?) {
        val shown = _import.value as? StatementImport.Review ?: return
        if (shown.isSaving) return
        job?.cancel()
        job = viewModelScope.launch {
            val dao = dao() ?: return@launch
            val chosen = account ?: newAccount(shown.parsed)
            val rows = merge(dao, shown.parsed, chosen)
            _import.value = shown.copy(account = chosen, rows = rows, added = emptySet())
        }
    }

    fun nameAccount(name: String) = updateReview {
        if (it.isNewAccount) it.copy(account = it.account.copy(name = name)) else it
    }

    fun setAdded(index: Int, isAdded: Boolean) = updateReview {
        it.copy(added = if (isAdded) it.added + index else it.added - index)
    }

    private fun updateReview(change: (StatementImport.Review) -> StatementImport.Review) =
        _import.update { if (it is StatementImport.Review && !it.isSaving) change(it) else it }

    /**
     * Saves the statement under [accountName] if its account is new, and goes on to the next file.
     * [onSaved] gets what was added, to undo it, or null when it couldn't be saved.
     */
    fun saveImport(accountName: String, onSaved: (SavedStatement?) -> Unit) {
        val shown = _import.value as? StatementImport.Review ?: return
        if (shown.isSaving) return
        _import.value = shown.copy(isSaving = true)
        val rows = shown.parsed.rows
        val statement = Statement(
            accountId = shown.account.id,
            firstDay = rows.minOf { it.day },
            lastDay = rows.maxOf { it.day },
            closingBalance = shown.parsed.closing,
            documentHash = shown.documentHash,
            importedOn = LocalDate.now()
        )
        val layout = shown.columns?.let { columns ->
            shown.parsed.layout?.let { StatementLayout(it, shown.parsed.kind, columns.toText()) }
        }
        runChange {
            val saved = trySave { dao ->
                dao.saveStatement(
                    account = shown.account.copy(name = accountName),
                    statement = statement,
                    txns = shown.chosen.map { it.toTxn() },
                    layout = layout
                )
            }
            if (saved == null) _import.value = shown else next()
            onSaved(saved)
        }
    }

    fun undoImport(saved: SavedStatement) = change { it.undo(saved) }

    // Accounts and transactions.

    fun renameAccount(account: Account, name: String) =
        change { it.updateAccount(account.copy(name = name)) }

    fun deleteAccount(account: Account) = change { it.deleteAccount(account.id) }

    fun setNote(txn: Txn, note: String) = change { it.setNote(txn.id, note.trim()) }

    private fun change(change: suspend (FinanceDao) -> Unit) = runChange { trySave(change) }

    /** Null when the phone's storage is full or failing; everything stays as it was. */
    private suspend fun <T : Any> trySave(save: suspend (FinanceDao) -> T): T? {
        val dao = dao() ?: return null
        return try {
            save(dao)
        } catch (e: SQLiteException) {
            Log.w(TAG, "Couldn't save: ${e.javaClass.simpleName}")
            null
        }
    }

    // Backup and deletion.

    fun export(target: Uri, password: String) = backUp {
        val isDone = store.export(target, password)
        if (isDone) {
            app.dataStore.edit {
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

    fun restore(backup: BackupRead.Read) =
        backUp { BackupWork.Restored(store.restore(backup.snapshot)) }

    fun backupDone() {
        _backup.value = BackupWork.Idle
    }

    private fun backUp(work: suspend () -> BackupWork) {
        if (_backup.value == BackupWork.Working) return
        _backup.value = BackupWork.Working
        runChange { _backup.value = work() }
    }

    fun deleteAll() {
        job?.cancel()
        waiting.clear()
        _import.value = StatementImport.Idle
        runChange {
            store.deleteAll()
            app.dataStore.edit { it.remove(SettingsKeys.FINANCE_BACKED_UP_DAY) }
        }
    }

    /** Runs past ViewModel teardown so a started change always lands. */
    private fun runChange(change: suspend () -> Unit) {
        viewModelScope.launch { withContext(NonCancellable) { change() } }
    }
}
