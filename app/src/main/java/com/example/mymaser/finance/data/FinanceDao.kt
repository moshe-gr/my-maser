package com.example.mymaser.finance.data

import androidx.room3.Dao
import androidx.room3.Insert
import androidx.room3.OnConflictStrategy
import androidx.room3.Query
import androidx.room3.Transaction
import androidx.room3.Update
import androidx.room3.Upsert
import java.time.LocalDate
import kotlinx.coroutines.flow.Flow

/** Everything in the database, for a backup. A new table must be added here too. */
data class FinanceSnapshot(
    val accounts: List<Account>,
    val statements: List<Statement>,
    val txns: List<Txn>,
    val layouts: List<StatementLayout>,
    val rules: List<ShopRule>,
    val budgets: List<Budget>,
    val goals: List<Goal>,
    val holdings: List<Holding>,
    val balances: List<BalancePoint>,
    val loanTerms: List<LoanTerms>
) {
    /** Whether it has anything the user typed in, rather than imported. */
    val hasPlans get() = budgets.isNotEmpty() || goals.isNotEmpty() || holdings.isNotEmpty()
}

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

    @Query("SELECT * FROM Budget")
    fun observeBudgets(): Flow<List<Budget>>

    @Query("SELECT * FROM Goal ORDER BY id")
    fun observeGoals(): Flow<List<Goal>>

    @Query("SELECT * FROM Holding ORDER BY id")
    fun observeHoldings(): Flow<List<Holding>>

    @Query("SELECT * FROM BalancePoint ORDER BY day")
    fun observeBalances(): Flow<List<BalancePoint>>

    @Query("SELECT * FROM LoanTerms")
    fun observeLoanTerms(): Flow<List<LoanTerms>>

    @Query("SELECT * FROM Budget")
    suspend fun budgets(): List<Budget>

    @Query("SELECT * FROM Goal ORDER BY id")
    suspend fun goals(): List<Goal>

    @Query("SELECT * FROM Holding ORDER BY id")
    suspend fun holdings(): List<Holding>

    @Query("SELECT * FROM BalancePoint ORDER BY holdingId, day")
    suspend fun balances(): List<BalancePoint>

    @Query("SELECT * FROM LoanTerms")
    suspend fun loanTerms(): List<LoanTerms>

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

    @Upsert
    suspend fun saveBudgets(budgets: List<Budget>)

    @Query("DELETE FROM Budget WHERE category = :category")
    suspend fun deleteBudget(category: String)

    @Upsert
    suspend fun saveGoals(goals: List<Goal>)

    @Query("UPDATE Goal SET saved = saved + :amount WHERE id = :id")
    suspend fun addToGoal(id: Long, amount: Long)

    @Query("DELETE FROM Goal WHERE id = :id")
    suspend fun deleteGoal(id: Long)

    @Insert
    suspend fun insertHolding(holding: Holding): Long

    @Insert
    suspend fun insertHoldings(holdings: List<Holding>)

    @Query("UPDATE Holding SET name = :name WHERE id = :id")
    suspend fun renameHolding(id: Long, name: String)

    /** One of the same day is corrected. */
    @Upsert
    suspend fun saveBalances(balances: List<BalancePoint>)

    /** The last one stays, as a holding without any would be on no page. */
    @Query(
        "DELETE FROM BalancePoint WHERE holdingId = :holdingId AND day = :day " +
            "AND (SELECT COUNT(*) FROM BalancePoint WHERE holdingId = :holdingId) > 1"
    )
    suspend fun deleteBalance(holdingId: Long, day: LocalDate)

    @Upsert
    suspend fun saveLoanTerms(terms: List<LoanTerms>)

    @Query("DELETE FROM LoanTerms WHERE holdingId = :holdingId")
    suspend fun deleteLoanTerms(holdingId: Long)

    /** Its balances and terms go with it. */
    @Query("DELETE FROM Holding WHERE id = :id")
    suspend fun deleteHolding(id: Long)

    /** Fills in the new id where [balance] and [terms] refer to [holding]. */
    @Transaction
    suspend fun addHolding(holding: Holding, balance: BalancePoint, terms: LoanTerms?) {
        val id = insertHolding(holding)
        saveBalances(listOf(balance.copy(holdingId = id)))
        saveLoanTerms(listOfNotNull(terms?.copy(holdingId = id)))
    }

    /** Without [terms], those it had are forgotten. */
    @Transaction
    suspend fun changeHolding(id: Long, name: String, terms: LoanTerms?) {
        renameHolding(id, name)
        if (terms == null) deleteLoanTerms(id) else saveLoanTerms(listOf(terms))
    }

    /** Asks [isCurrent] in the same transaction, so nothing can replace the data in between. */
    @Transaction
    suspend fun changeIf(
        isCurrent: () -> Boolean,
        change: suspend (FinanceDao) -> Boolean
    ): Boolean = isCurrent() && change(this)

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

    @Query("DELETE FROM Budget")
    suspend fun deleteBudgets()

    @Query("DELETE FROM Goal")
    suspend fun deleteGoals()

    @Query("DELETE FROM Holding")
    suspend fun deleteHoldings()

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
    suspend fun snapshot(): FinanceSnapshot = FinanceSnapshot(
        accounts = accounts(),
        statements = statements(),
        txns = txns(),
        layouts = layouts(),
        rules = rules(),
        budgets = budgets(),
        goals = goals(),
        holdings = holdings(),
        balances = balances(),
        loanTerms = loanTerms()
    )

    /** Puts [snapshot] in place of everything here, or changes nothing if it doesn't fit. */
    @Transaction
    suspend fun replaceAll(snapshot: FinanceSnapshot) {
        deleteAccounts()
        deleteLayouts()
        deleteRules()
        deleteBudgets()
        deleteGoals()
        deleteHoldings()
        insertAccounts(snapshot.accounts)
        insertStatements(snapshot.statements)
        insertTxns(snapshot.txns)
        saveLayouts(snapshot.layouts)
        saveRules(snapshot.rules)
        saveBudgets(snapshot.budgets)
        saveGoals(snapshot.goals)
        insertHoldings(snapshot.holdings)
        saveBalances(snapshot.balances)
        saveLoanTerms(snapshot.loanTerms)
    }
}
