package com.example.mymaser.data

import androidx.room3.Dao
import androidx.room3.Entity
import androidx.room3.Insert
import androidx.room3.OnConflictStrategy
import androidx.room3.PrimaryKey
import androidx.room3.Query
import kotlinx.coroutines.flow.Flow

/**
 * One email the importer already looked at, keyed by Gmail's message id so it's never read twice.
 * [entriesJson] holds what was found, see [com.example.mymaser.ai.reading.entriesToJson].
 */
@Entity
data class PendingImport(
    @PrimaryKey val messageId: String,
    /** Always empty; the column only stays so the database version doesn't have to change. */
    val subject: String = "",
    val entriesJson: String,
    val createdAt: Long,
    val status: String
) {
    companion object {
        /** Found entries the user hasn't reviewed yet. */
        const val PENDING = "pending"

        /** Nothing to add, or already reviewed. */
        const val DONE = "done"

        /** The AI couldn't read it once; tried again on the next run, then given up. */
        const val RETRY = "retry"
    }
}

@Dao
interface PendingImportDao : PendingImportStore {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    override suspend fun insert(item: PendingImport)

    @Query(
        "SELECT messageId FROM PendingImport WHERE messageId IN (:ids) AND status != '${PendingImport.RETRY}'"
    )
    override suspend fun knownIds(ids: List<String>): List<String>

    @Query(
        "SELECT messageId FROM PendingImport WHERE messageId IN (:ids) AND status = '${PendingImport.RETRY}'"
    )
    override suspend fun retryIds(ids: List<String>): List<String>

    @Query(
        "SELECT * FROM PendingImport WHERE status = '${PendingImport.PENDING}' ORDER BY createdAt"
    )
    fun observePending(): Flow<List<PendingImport>>

    @Query("SELECT COUNT(*) FROM PendingImport WHERE status = '${PendingImport.PENDING}'")
    suspend fun countPending(): Int

    /** Forgets settled emails from before [before], which must be older than the search looks back. */
    @Query(
        "DELETE FROM PendingImport WHERE status != '${PendingImport.PENDING}' AND createdAt < :before"
    )
    suspend fun deleteSettled(before: Long)

    /** Subjects were stored by earlier versions and never used. */
    @Query("UPDATE PendingImport SET subject = '' WHERE subject != ''")
    suspend fun clearSubjects()

    @Query("UPDATE PendingImport SET status = '${PendingImport.DONE}' WHERE messageId IN (:ids)")
    suspend fun markDone(ids: List<String>)

    /** Offers reviewed emails again, when saving their entries was undone. */
    @Query("UPDATE PendingImport SET status = '${PendingImport.PENDING}' WHERE messageId IN (:ids)")
    suspend fun markPending(ids: List<String>)
}

/** What the importer needs to store; [PendingImportDao] in the app. */
interface PendingImportStore {
    /** Ids already settled, so not read again; emails waiting for a retry aren't among them. */
    suspend fun knownIds(ids: List<String>): List<String>

    suspend fun retryIds(ids: List<String>): List<String>

    /** Adds the email, or replaces its retry record. */
    suspend fun insert(item: PendingImport)
}
