package com.example.mymaser.finance

import android.database.sqlite.SQLiteException
import android.util.Log
import com.example.mymaser.finance.data.FinanceAccess
import com.example.mymaser.finance.data.FinanceDao
import com.example.mymaser.finance.data.FinanceStore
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
