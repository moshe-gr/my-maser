package com.example.mymaser.finance

import android.app.Application
import android.content.Intent
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.mymaser.dataStore
import com.example.mymaser.finance.data.Account
import com.example.mymaser.finance.data.BackupRead
import com.example.mymaser.finance.data.FinanceAccess
import com.example.mymaser.finance.data.FinanceDao
import com.example.mymaser.finance.data.FinanceStore
import com.example.mymaser.finance.data.SavedStatement
import com.example.mymaser.finance.data.Statement
import com.example.mymaser.finance.data.Txn
import com.example.mymaser.finance.domain.AccountSummary
import com.example.mymaser.finance.domain.SearchableTxn
import com.example.mymaser.finance.domain.shouldSuggestBackup
import com.example.mymaser.finance.domain.summarize
import com.example.mymaser.settings.SettingsKeys
import java.time.LocalDate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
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

/** The accounts and transactions, importing statements into them, and their backup. */
class FinanceViewModel(application: Application) : AndroidViewModel(application) {

    private val app = application
    private val store = FinanceStore.getInstance(application)
    val access: StateFlow<FinanceAccess?> = store.access

    private val statements: Flow<List<Statement>?> = store.observe { it.observeStatements() }

    private val allTxns: StateFlow<List<Txn>?> = store.observe { it.observeTxns() }.whileShown()

    /** Newest first; null until read. */
    val txns: StateFlow<List<SearchableTxn>?> = allTxns.map { it?.map(::SearchableTxn) }
        .flowOn(Dispatchers.Default).whileShown()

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

    val suggestBackup: StateFlow<Boolean> = combine(
        statements,
        app.dataStore.data.map {
            it.day(SettingsKeys.FINANCE_CHANGED_DAY) to it.day(SettingsKeys.FINANCE_BACKED_UP_DAY)
        }.distinctUntilChanged()
    ) { statements, [changedOn, backedUpOn] ->
        shouldSuggestBackup(statements.orEmpty(), changedOn, backedUpOn, LocalDate.now())
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), false)

    /** The statements being imported. */
    val importer = StatementImporter(application, store, viewModelScope, ::runChange)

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

    fun importUris(uris: List<Uri>) = importer.add(uris.map { { readStatement(app, it) } })

    fun importFiles(files: List<StatementFile>) = importer.add(files.map { { it } })

    /** Does nothing once a backup was restored, which may have a statement of the same id. */
    fun undoImport(saved: SavedStatement) = changeIf { it.undo(saved, store::dataVersion) }

    // Accounts and transactions.

    fun renameAccount(account: Account, name: String) =
        change { it.updateAccount(account.copy(name = name)) }

    fun deleteAccount(account: Account) = change { it.deleteAccount(account.id) }

    fun setNote(txn: Txn, note: String) = change { it.setNote(txn.id, note.trim()) }

    /** For all but an import, whose statement has its own day. */
    private fun change(change: suspend (FinanceDao) -> Unit) = changeIf {
        change(it)
        true
    }

    /** The same for a [change] that says whether there was anything to change. */
    private fun changeIf(change: suspend (FinanceDao) -> Boolean) = runChange {
        if (store.save(change) != true) return@runChange
        app.dataStore.edit {
            it[SettingsKeys.FINANCE_CHANGED_DAY] = LocalDate.now().toEpochDay()
        }
        importer.refresh()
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

    /** An import that waits stays, and one being saved is let finish first. */
    fun restore(backup: BackupRead.Read) = backUp {
        if (importer.isSaving) return@backUp BackupWork.Restored(isDone = false)
        val isDone = store.restore(backup.snapshot)
        if (isDone) importer.dataReplaced()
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
        runChange {
            store.deleteAll()
            app.dataStore.edit {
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
