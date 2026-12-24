package com.example.mymaser.finance.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

/** Everything in the database, for a backup. A new table must be added here too. */
data class FinanceSnapshot(
    val accounts: List<Account>,
    val statements: List<Statement>,
    val txns: List<Txn>,
    val layouts: List<StatementLayout>,
    val rules: List<ShopRule>
)

/** What an import added, to undo it while the data is still of [dataVersion]. */
data class SavedStatement(
    val statementId: Long,
    val documentHash: String,
    val newAccountId: Long?,
    val txns: Int,
    val dataVersion: Int
)

/** Those the user decided about for the maser records, to undo it while the data is the same. */
data class DecidedTxns(val ids: Set<Long>, val dataVersion: Int)

@Dao
interface FinanceDao {

    @Query("SELECT * FROM Account ORDER BY id")
    fun observeAccounts(): Flow<List<Account>>

    @Query("SELECT * FROM Statement")
    fun observeStatements(): Flow<List<Statement>>

    @Query("SELECT * FROM Txn ORDER BY day DESC, id")
    fun observeTxns(): Flow<List<Txn>>

    @Query("SELECT * FROM ShopRule")
    fun observeRules(): Flow<List<ShopRule>>

    @Query("SELECT * FROM Account ORDER BY id")
    suspend fun accounts(): List<Account>

    @Query("SELECT * FROM Statement ORDER BY id")
    suspend fun statements(): List<Statement>

    @Query("SELECT * FROM Txn ORDER BY id")
    suspend fun txns(): List<Txn>

    @Query("SELECT * FROM Txn WHERE accountId = :accountId")
    suspend fun txnsOf(accountId: Long): List<Txn>

    @Query("SELECT id FROM Txn WHERE accountId = :accountId")
    suspend fun txnIdsOf(accountId: Long): List<Long>

    @Query("SELECT COUNT(*) FROM Account WHERE id = :id")
    suspend fun countAccounts(id: Long): Int

    @Query("SELECT * FROM StatementLayout")
    suspend fun layouts(): List<StatementLayout>

    @Query("SELECT * FROM StatementLayout WHERE `key` = :key")
    suspend fun layout(key: String): StatementLayout?

    @Query("SELECT * FROM ShopRule")
    suspend fun rules(): List<ShopRule>

    @Query("SELECT * FROM ShopRule WHERE `key` = :key")
    suspend fun rule(key: String): ShopRule?

    @Insert
    suspend fun insertAccount(account: Account): Long

    @Insert
    suspend fun insertStatement(statement: Statement): Long

    @Insert
    suspend fun insertAccounts(accounts: List<Account>)

    @Insert
    suspend fun insertStatements(statements: List<Statement>)

    @Insert
    suspend fun insertTxns(txns: List<Txn>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun saveLayouts(layouts: List<StatementLayout>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun saveRules(rules: List<ShopRule>)

    @Update
    suspend fun updateAccount(account: Account)

    @Query("UPDATE Txn SET note = :note WHERE id = :id")
    suspend fun setNote(id: Long, note: String)

    @Query("UPDATE Txn SET category = :category WHERE id = :id")
    suspend fun setCategory(id: Long, category: String?)

    /**
     * For all transactions of [ruleKey] when it's given. This one then goes by the rule as well, so
     * it changes with the others when the user changes their mind.
     */
    @Transaction
    suspend fun chooseCategory(id: Long, category: String, ruleKey: String?) {
        setCategory(id, category.takeIf { ruleKey == null })
        if (ruleKey == null) return
        saveRules(listOf((rule(ruleKey) ?: ShopRule(ruleKey)).copy(category = category)))
    }

    /** Takes back what the user taught about the category of all of a name. */
    @Transaction
    suspend fun forgetCategory(ruleKey: String) {
        rule(ruleKey)?.let { saveRules(listOf(it.copy(category = null))) }
    }

    @Query("UPDATE Txn SET maserEntry = :entry, isNotMaser = :isNotMaser WHERE id = :id")
    suspend fun setMaser(id: Long, entry: Int?, isNotMaser: Boolean)

    /**
     * [added] are the entries added for transactions, by their id, and [others] those that aren't
     * for maser. [names] are what the user called them, by their `ruleKey`.
     */
    @Transaction
    suspend fun decideMaser(
        added: Map<Long, Int>,
        others: Set<Long>,
        names: Map<String, String> = emptyMap()
    ) {
        added.forEach { [id, entry] -> setMaser(id, entry, isNotMaser = false) }
        others.forEach { setMaser(it, entry = null, isNotMaser = true) }
        saveRules(
            names.map { [key, name] -> (rule(key) ?: ShopRule(key)).copy(maserName = name) }
        )
    }

    /** What of [decided] has no entry [added] isn't for maser. Returns whether it was saved. */
    @Transaction
    suspend fun decideMaser(
        decided: DecidedTxns,
        added: Map<Long, Int>,
        names: Map<String, String>,
        dataVersion: () -> Int
    ): Boolean {
        if (dataVersion() != decided.dataVersion) return false
        decideMaser(added, decided.ids - added.keys, names)
        return true
    }

    @Query("UPDATE Txn SET maserEntry = NULL, isNotMaser = 0 WHERE id IN (:ids)")
    suspend fun undecideMaser(ids: Set<Long>)

    /** Returns whether it was undone, as [undo] does. */
    @Transaction
    suspend fun undecideMaser(decided: DecidedTxns, dataVersion: () -> Int): Boolean {
        if (dataVersion() != decided.dataVersion) return false
        undecideMaser(decided.ids)
        return true
    }

    /** Its statements and transactions go with it. */
    @Query("DELETE FROM Account WHERE id = :id")
    suspend fun deleteAccount(id: Long)

    /** How many were deleted, as [id] alone may be another statement's after a restore. */
    @Query("DELETE FROM Statement WHERE id = :id AND documentHash = :documentHash")
    suspend fun deleteStatement(id: Long, documentHash: String): Int

    @Query("DELETE FROM Account")
    suspend fun deleteAccounts()

    @Query("DELETE FROM StatementLayout")
    suspend fun deleteLayouts()

    @Query("DELETE FROM ShopRule")
    suspend fun deleteRules()

    /**
     * Saves a statement with its [txns] to [account], which is new when it has no id yet, all or
     * nothing. The ids the rows refer to each other by are filled in here.
     *
     * [txns] were picked by comparing with the account's transactions of ids [comparedWith]. If
     * those aren't the ones here any more, as after an undo, nothing is saved and this is null.
     * [dataVersion] is asked while nothing else can change the data.
     */
    @Transaction
    suspend fun saveStatement(
        account: Account,
        statement: Statement,
        txns: List<Txn>,
        layout: StatementLayout?,
        comparedWith: Set<Long> = emptySet(),
        dataVersion: () -> Int
    ): SavedStatement? {
        val isNew = account.id == 0L
        val isStale = !isNew &&
            (countAccounts(account.id) == 0 || txnIdsOf(account.id).toSet() != comparedWith)
        if (isStale) return null
        val accountId = if (isNew) insertAccount(account) else account.id
        val statementId = insertStatement(statement.copy(accountId = accountId))
        insertTxns(txns.map { it.copy(accountId = accountId, statementId = statementId) })
        layout?.let { saveLayouts(listOf(it)) }
        return SavedStatement(
            statementId = statementId,
            documentHash = statement.documentHash,
            newAccountId = accountId.takeIf { isNew },
            txns = txns.size,
            dataVersion = dataVersion()
        )
    }

    @Query(
        "DELETE FROM Account WHERE id = :id AND id NOT IN (SELECT accountId FROM Statement)"
    )
    suspend fun deleteAccountIfEmpty(id: Long)

    /**
     * The account it made stays when another statement was added to it meanwhile. Returns whether
     * it was there to undo: not once all of the data was replaced, which [dataVersion] tells.
     */
    @Transaction
    suspend fun undo(saved: SavedStatement, dataVersion: () -> Int): Boolean {
        if (dataVersion() != saved.dataVersion) return false
        if (deleteStatement(saved.statementId, saved.documentHash) == 0) return false
        saved.newAccountId?.let { deleteAccountIfEmpty(it) }
        return true
    }

    @Transaction
    suspend fun snapshot(): FinanceSnapshot =
        FinanceSnapshot(accounts(), statements(), txns(), layouts(), rules())

    /** Puts [snapshot] in place of everything here, or changes nothing if it doesn't fit. */
    @Transaction
    suspend fun replaceAll(snapshot: FinanceSnapshot) {
        deleteAccounts()
        deleteLayouts()
        deleteRules()
        insertAccounts(snapshot.accounts)
        insertStatements(snapshot.statements)
        insertTxns(snapshot.txns)
        saveLayouts(snapshot.layouts)
        saveRules(snapshot.rules)
    }
}
