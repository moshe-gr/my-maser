package com.example.mymaser.history

import androidx.room3.Dao
import androidx.room3.Delete
import androidx.room3.Insert
import androidx.room3.OnConflictStrategy
import androidx.room3.Query
import androidx.room3.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface HistoryDao {

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(entries: List<History>): List<Long>

    @Delete
    suspend fun delete(history: History)

    @Delete
    suspend fun deleteAll(entries: List<History>)

    @Update
    suspend fun update(history: History)

    @Update
    suspend fun updateAll(entries: List<History>)

    @Query("SELECT * FROM History ORDER BY timeStamp DESC")
    fun observeAll(): Flow<List<History>>

    @Query("SELECT * FROM History ORDER BY timeStamp DESC")
    suspend fun getAll(): List<History>

    @Query("UPDATE History SET taxCredit = :taxCredit WHERE id IN (:ids)")
    suspend fun setTaxCredit(ids: List<Int>, taxCredit: Boolean)

    @Query("UPDATE History SET currency = :currency")
    suspend fun setCurrencyForAll(currency: String)
}
