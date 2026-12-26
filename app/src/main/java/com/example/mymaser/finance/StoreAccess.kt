package com.example.mymaser.finance

import android.database.sqlite.SQLiteConstraintException
import android.database.sqlite.SQLiteException
import android.util.Log
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import com.example.mymaser.finance.data.FinanceAccess
import com.example.mymaser.finance.data.FinanceDao
import com.example.mymaser.finance.data.FinanceStore
import java.io.IOException
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map

private const val TAG = "MyMaserFinance"

/** Null while the data isn't open. Reading stops when it's closed to be deleted. */
@OptIn(ExperimentalCoroutinesApi::class)
internal fun <T> FinanceStore.observe(query: (FinanceDao) -> Flow<T>): Flow<T?> =
    access.flatMapLatest { access ->
        val db = (access as? FinanceAccess.Ready)?.db ?: return@flatMapLatest flowOf(null)
        query(db.dao()).map<T, T?> { it }.catch { e ->
            if (!isOpen(db)) return@catch
            if (e is SQLiteException) readFailed(db, e) else throw e
        }
    }

/** Reads once the data is open; until then the screen says why it isn't, in place of this. */
internal suspend fun <T> FinanceStore.ask(query: suspend (FinanceDao) -> T): T {
    open()
    while (true) {
        val db = access.filterIsInstance<FinanceAccess.Ready>().first().db
        try {
            return query(db.dao())
        } catch (e: SQLiteException) {
            readFailed(db, e)
        } catch (e: IllegalStateException) {
            // Closed while reading, to be deleted.
            if (e is CancellationException || isOpen(db)) throw e
        }
    }
}

/** Null when the phone's storage is full or failing; everything stays as it was. */
internal suspend fun <T : Any> FinanceStore.save(save: suspend (FinanceDao) -> T): T? {
    open()
    val db = (access.value as? FinanceAccess.Ready)?.db ?: return null
    return try {
        save(db.dao())
    } catch (e: SQLiteException) {
        Log.w(TAG, "Couldn't save: ${e.javaClass.simpleName}")
        null
    } catch (e: IllegalStateException) {
        if (e is CancellationException || isOpen(db)) throw e
        null
    }
}

/**
 * The same for a [change] of the user's, made when the data was of [version]. False when there's
 * nothing to change, as all of it was replaced or what it's for is gone.
 */
internal suspend fun FinanceStore.saveChange(
    version: Int,
    change: suspend (FinanceDao) -> Boolean
): Boolean? {
    val isSaved = save { dao ->
        try {
            dao.changeIf({ dataVersion == version }, change)
        } catch (e: SQLiteConstraintException) {
            // It would be refused each time, and hold up all that was changed after it.
            Log.w(TAG, "Couldn't change: ${e.javaClass.simpleName}")
            false
        }
    }
    return if (dataVersion == version) isSaved else false
}

/** For what only tells when to suggest a backup: on a full phone it's left as it was. */
internal suspend fun DataStore<Preferences>.noteDays(change: (MutablePreferences) -> Unit) {
    try {
        edit { change(it) }
    } catch (e: IOException) {
        Log.w(TAG, "Couldn't note the day: ${e.javaClass.simpleName}")
    }
}
