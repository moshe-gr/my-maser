package com.example.mymaser.history

import kotlinx.coroutines.flow.Flow

class HistoryRepository(private val dao: HistoryDao) {

    fun observeHistory(): Flow<List<History>> = dao.observeAll()

    suspend fun getAll(): List<History> = dao.getAll()

    /** Adds [entries] in one transaction and returns their ids in order. */
    suspend fun insertAll(entries: List<History>): List<Int> =
        dao.insertAll(entries).map { it.toInt() }

    suspend fun update(history: History) = dao.update(history)

    suspend fun updateAll(entries: List<History>) = dao.updateAll(entries)

    suspend fun delete(history: History) = dao.delete(history)

    suspend fun deleteAll(entries: List<History>) = dao.deleteAll(entries)

    suspend fun setTaxCredit(ids: List<Int>, taxCredit: Boolean) = dao.setTaxCredit(ids, taxCredit)
}
