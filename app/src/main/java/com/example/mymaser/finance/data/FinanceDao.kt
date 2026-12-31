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
    val loanTerms: List<LoanTerms>,
    val loanPlans: List<LoanPlan> = emptyList(),
    val loanPayments: List<LoanPayment> = emptyList(),
    val payslips: List<Payslip> = emptyList(),
    val payDeposits: List<PayDeposit> = emptyList(),
    val loanDetails: List<LoanDetails> = emptyList(),
    val documentDetails: List<DocumentDetail> = emptyList(),
    val fundLinks: List<FundLink> = emptyList()
) {
    /** Whether it has anything but accounts and what's in them. */
    val hasPlans
        get() = budgets.isNotEmpty() || goals.isNotEmpty() || holdings.isNotEmpty() ||
            payslips.isNotEmpty()
}

/** What an import added, to undo it while the data is still of [dataVersion]. */
sealed interface SavedImport {
    val dataVersion: Int
}

data class SavedStatement(
    val statementId: Long,
    val documentHash: String,
    val newAccountId: Long?,
    val txns: Int,
    override val dataVersion: Int
) : SavedImport

/** A loan, or anything else that's owed or owned, with all that's kept of it. */
data class LoanState(
    val holding: Holding,
    val balances: List<BalancePoint>,
    val terms: LoanTerms?,
    val plan: LoanPlan?,
    val payments: List<LoanPayment>,
    val details: LoanDetails?,
    val more: List<DocumentDetail> = emptyList()
)

/** What a paper says of a loan, which is new while [holding] has no id. */
data class LoanUpdate(
    val holding: Holding,
    val balance: BalancePoint,
    /** Null leaves those it had. */
    val terms: LoanTerms? = null,
    /** Null leaves the one it had, with its payments. */
    val plan: LoanPlan? = null,
    val payments: List<LoanPayment> = emptyList(),
    /** Null leaves those it had, and so does what they don't say. */
    val details: LoanDetails? = null,
    /** What it came to on other days. */
    val history: List<BalancePoint> = emptyList(),
    /** Those of the same kind take the place of what it had. */
    val more: List<DocumentDetail> = emptyList(),
    /**
     * All the fields and lists a bot's document has. Those not in [more] are in the other tables
     * now, so what was only shown of them before is out of date.
     */
    val said: Set<String> = emptySet()
)

/** [before] is how the loans that were there already were. */
data class SavedLoans(
    val newIds: List<Long>,
    val before: List<LoanState>,
    override val dataVersion: Int,
    /** They're savings, or anything else that's owned. */
    val areOwned: Boolean = false
) : SavedImport {
    val count: Int get() = newIds.size + before.size
}

data class PayslipWithDeposits(val payslip: Payslip, val deposits: List<PayDeposit>)

/**
 * [replaced] is the one it took the place of, which had [replacedMore] beside it. [movedLinks] are
 * those that went along to another person with it, each as it was and as it is since.
 */
data class SavedPayslip(
    val id: Long,
    val replaced: PayslipWithDeposits?,
    override val dataVersion: Int,
    val replacedMore: List<DocumentDetail> = emptyList(),
    val movedLinks: List<Pair<FundLink, FundLink>> = emptyList()
) : SavedImport

/** Several saved together, in this order, to be undone together. */
data class SavedBatch(val imports: List<SavedImport>, override val dataVersion: Int) : SavedImport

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

    @Query("SELECT * FROM LoanPlan")
    fun observeLoanPlans(): Flow<List<LoanPlan>>

    @Query("SELECT * FROM LoanPayment ORDER BY holdingId, day")
    fun observeLoanPayments(): Flow<List<LoanPayment>>

    @Query("SELECT * FROM LoanDetails")
    fun observeLoanDetails(): Flow<List<LoanDetails>>

    @Query("SELECT * FROM Payslip ORDER BY month DESC, id DESC")
    fun observePayslips(): Flow<List<Payslip>>

    @Query("SELECT * FROM PayDeposit ORDER BY id")
    fun observePayDeposits(): Flow<List<PayDeposit>>

    @Query("SELECT * FROM FundLink")
    fun observeFundLinks(): Flow<List<FundLink>>

    @Query("SELECT * FROM FundLink ORDER BY kind, fund, employer, owner, currency")
    suspend fun fundLinks(): List<FundLink>

    /** One of the same deposits is replaced. */
    @Upsert
    suspend fun saveFundLinks(links: List<FundLink>)

    @Query("DELETE FROM FundLink")
    suspend fun deleteFundLinks()

    /** The mortgages that documents say tracks are of. */
    @Query(
        "SELECT * FROM DocumentDetail WHERE holdingId IS NOT NULL AND section = '' " +
            "AND field = 'mortgage' ORDER BY id"
    )
    fun observeMortgages(): Flow<List<DocumentDetail>>

    @Query("SELECT * FROM DocumentDetail WHERE txnId = :txnId ORDER BY id")
    fun observeMoreOfTxn(txnId: Long): Flow<List<DocumentDetail>>

    @Query("SELECT * FROM DocumentDetail WHERE holdingId = :holdingId ORDER BY id")
    fun observeMoreOfHolding(holdingId: Long): Flow<List<DocumentDetail>>

    @Query("SELECT * FROM DocumentDetail WHERE payslipId = :payslipId ORDER BY id")
    fun observeMoreOfPayslip(payslipId: Long): Flow<List<DocumentDetail>>

    /** Of the latest statement, as earlier ones tell of a limit or a charge that's past. */
    @Query(
        "SELECT * FROM DocumentDetail WHERE statementId = (SELECT id FROM Statement " +
            "WHERE accountId = :accountId ORDER BY lastDay DESC, id DESC LIMIT 1) ORDER BY id"
    )
    fun observeMoreOfAccount(accountId: Long): Flow<List<DocumentDetail>>

    @Query("SELECT * FROM DocumentDetail ORDER BY id")
    suspend fun documentDetails(): List<DocumentDetail>

    @Query("SELECT * FROM DocumentDetail WHERE holdingId = :holdingId ORDER BY id")
    suspend fun moreOfHolding(holdingId: Long): List<DocumentDetail>

    @Query("SELECT * FROM DocumentDetail WHERE payslipId = :payslipId ORDER BY id")
    suspend fun moreOfPayslip(payslipId: Long): List<DocumentDetail>

    @Insert
    suspend fun insertMore(details: List<DocumentDetail>)

    @Query("DELETE FROM DocumentDetail WHERE holdingId = :holdingId")
    suspend fun deleteMoreOfHolding(holdingId: Long)

    @Query("SELECT * FROM LoanPlan ORDER BY holdingId")
    suspend fun loanPlans(): List<LoanPlan>

    @Query("SELECT * FROM LoanPayment ORDER BY holdingId, day")
    suspend fun loanPayments(): List<LoanPayment>

    @Query("SELECT * FROM LoanDetails ORDER BY holdingId")
    suspend fun loanDetails(): List<LoanDetails>

    @Query("SELECT * FROM Payslip ORDER BY id")
    suspend fun payslips(): List<Payslip>

    @Query("SELECT * FROM PayDeposit ORDER BY id")
    suspend fun payDeposits(): List<PayDeposit>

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
    suspend fun insertTxns(txns: List<Txn>): List<Long>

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

    /** What's null stays as it is. */
    @Query(
        "UPDATE Holding SET owner = COALESCE(:owner, owner), " +
            "institution = COALESCE(:institution, institution), " +
            "partOf = COALESCE(:partOf, partOf) WHERE id IN (:ids)"
    )
    suspend fun describeHoldings(
        ids: Set<Long>,
        owner: String?,
        institution: String?,
        partOf: String?
    )

    @Query("UPDATE Payslip SET owner = :owner WHERE id IN (:ids)")
    suspend fun setPayslipOwner(ids: Set<Long>, owner: String)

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

    @Upsert
    suspend fun saveLoanDetails(details: List<LoanDetails>)

    @Query("DELETE FROM LoanDetails WHERE holdingId = :holdingId")
    suspend fun deleteLoanDetails(holdingId: Long)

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

    @Query("SELECT * FROM Holding WHERE id = :id")
    suspend fun holding(id: Long): Holding?

    @Query("SELECT * FROM BalancePoint WHERE holdingId = :id")
    suspend fun balancesOf(id: Long): List<BalancePoint>

    @Query("SELECT * FROM LoanTerms WHERE holdingId = :id")
    suspend fun loanTermsOf(id: Long): LoanTerms?

    @Query("SELECT * FROM LoanPlan WHERE holdingId = :id")
    suspend fun loanPlanOf(id: Long): LoanPlan?

    @Query("SELECT * FROM LoanPayment WHERE holdingId = :id")
    suspend fun loanPaymentsOf(id: Long): List<LoanPayment>

    @Query("SELECT * FROM LoanDetails WHERE holdingId = :id")
    suspend fun loanDetailsOf(id: Long): LoanDetails?

    @Update
    suspend fun updateHolding(holding: Holding)

    @Insert
    suspend fun insertLoanPlans(plans: List<LoanPlan>)

    @Insert
    suspend fun insertLoanPayments(payments: List<LoanPayment>)

    /** Its payments go with it. */
    @Query("DELETE FROM LoanPlan WHERE holdingId = :holdingId")
    suspend fun deleteLoanPlan(holdingId: Long)

    @Query("DELETE FROM BalancePoint WHERE holdingId = :holdingId")
    suspend fun deleteBalancesOf(holdingId: Long)

    /** Null when it was deleted. */
    @Transaction
    suspend fun loanState(id: Long): LoanState? = holding(id)?.let {
        LoanState(
            it,
            balancesOf(id),
            loanTermsOf(id),
            loanPlanOf(id),
            loanPaymentsOf(id),
            loanDetailsOf(id),
            moreOfHolding(id)
        )
    }

    /** What isn't a list is replaced one by one, and a list as a whole. See [LoanUpdate.said]. */
    @Transaction
    suspend fun saveMoreOfHolding(
        id: Long,
        more: List<DocumentDetail>,
        said: Set<String> = emptySet()
    ) {
        if (more.isEmpty() && said.isEmpty()) return
        val replaced = said + more.map { it.section.ifEmpty { it.field } }
        val kept = moreOfHolding(id).filterNot { it.section.ifEmpty { it.field } in replaced }
        deleteMoreOfHolding(id)
        insertMore(kept + more.map { it.copy(id = 0, holdingId = id) })
    }

    /**
     * Saves what a paper says of [loans], all or nothing. Null, with nothing saved, when one that
     * was there isn't any more, or when they were matched with other data than there is now, where
     * the same ids are others'. The ids the rows refer to each other by are filled in here.
     */
    @Transaction
    suspend fun saveLoans(
        loans: List<LoanUpdate>,
        matchedIn: Int,
        dataVersion: () -> Int
    ): SavedLoans? {
        if (dataVersion() != matchedIn) return null
        val before = loans.filter { it.holding.id != 0L }
            .map { loanState(it.holding.id) ?: return null }
        val newIds = mutableListOf<Long>()
        loans.forEach { loan ->
            val id = if (loan.holding.id == 0L) {
                insertHolding(loan.holding).also { newIds += it }
            } else {
                updateHolding(loan.holding)
                loan.holding.id
            }
            // Of other days only what isn't known is added: nobody was shown what it would replace.
            val known = balancesOf(id).map { it.day }.toSet()
            val history = loan.history.filter { it.day !in known }
            // The balance it's all about comes last, so it's the one that counts for its day.
            saveBalances((history + loan.balance).map { it.copy(holdingId = id) })
            loan.terms?.let { saveLoanTerms(listOf(it.copy(holdingId = id))) }
            loan.plan?.let { plan ->
                deleteLoanPlan(id)
                insertLoanPlans(listOf(plan.copy(holdingId = id)))
                insertLoanPayments(loan.payments.map { it.copy(holdingId = id) })
            }
            loan.details?.let {
                saveLoanDetails(listOf(it.copy(holdingId = id).over(loanDetailsOf(id))))
            }
            saveMoreOfHolding(id, loan.more, loan.said)
        }
        return SavedLoans(
            newIds,
            before,
            dataVersion(),
            areOwned = loans.none { it.holding.kind.isOwed }
        )
    }

    /** Takes back what [saved] tells of, the last first. Returns whether there was anything to. */
    @Transaction
    suspend fun undoImport(saved: SavedImport, dataVersion: () -> Int): Boolean = when (saved) {
        is SavedStatement -> undo(saved, dataVersion)
        is SavedLoans -> undoLoans(saved, dataVersion)
        is SavedPayslip -> undoPayslip(saved, dataVersion)
        is SavedBatch -> saved.imports.asReversed().count { undoImport(it, dataVersion) } > 0
    }

    /** Returns whether it was undone, as [undo] does. A loan deleted since stays so. */
    @Transaction
    suspend fun undoLoans(saved: SavedLoans, dataVersion: () -> Int): Boolean {
        if (dataVersion() != saved.dataVersion) return false
        saved.newIds.forEach { deleteHolding(it) }
        saved.before.forEach { state ->
            val id = state.holding.id
            val now = holding(id) ?: return@forEach
            // An import never says a person or a mortgage, and a bank only where there was none, so
            // the rest is the user's word, even if said since.
            updateHolding(
                state.holding.copy(
                    owner = now.owner,
                    institution = state.holding.institution?.let { now.institution },
                    partOf = now.partOf
                )
            )
            deleteBalancesOf(id)
            saveBalances(state.balances)
            deleteLoanTerms(id)
            saveLoanTerms(listOfNotNull(state.terms))
            deleteLoanPlan(id)
            insertLoanPlans(listOfNotNull(state.plan))
            insertLoanPayments(state.payments)
            deleteLoanDetails(id)
            saveLoanDetails(listOfNotNull(state.details))
            deleteMoreOfHolding(id)
            insertMore(state.more)
        }
        return true
    }

    @Query("SELECT * FROM Payslip WHERE id = :id")
    suspend fun payslip(id: Long): Payslip?

    @Query("SELECT * FROM PayDeposit WHERE payslipId = :payslipId ORDER BY id")
    suspend fun payDepositsOf(payslipId: Long): List<PayDeposit>

    @Insert
    suspend fun insertPayslip(payslip: Payslip): Long

    @Insert
    suspend fun insertPayslips(payslips: List<Payslip>)

    @Insert
    suspend fun insertPayDeposits(deposits: List<PayDeposit>)

    /** Its deposits go with it. */
    @Query("DELETE FROM Payslip WHERE id = :id")
    suspend fun deletePayslip(id: Long)

    /**
     * Saves [payslip] with its [deposits], in place of the one with the id [replaces]. Null, with
     * nothing saved, when that one isn't there any more, or when it was chosen in other data than
     * there is now, where the same id is another's. Without [more], what that one had is kept, and
     * so is whose it is.
     */
    @Transaction
    suspend fun savePayslip(
        payslip: Payslip,
        deposits: List<PayDeposit>,
        replaces: Long?,
        chosenIn: Int,
        more: List<DocumentDetail>? = null,
        dataVersion: () -> Int
    ): SavedPayslip? {
        if (dataVersion() != chosenIn) return null
        val replaced = replaces?.let {
            PayslipWithDeposits(payslip(it) ?: return null, payDepositsOf(it))
        }
        val before = replaces?.let { moreOfPayslip(it) }.orEmpty()
        replaces?.let { deletePayslip(it) }
        val owner = payslip.owner ?: replaced?.payslip?.owner
        val id = insertPayslip(payslip.copy(id = replaces ?: 0, owner = owner))
        insertPayDeposits(deposits.map { it.copy(id = 0, payslipId = id) })
        insertMore((more ?: before).map { it.copy(id = 0, payslipId = id) })
        return SavedPayslip(id, replaced, dataVersion(), before)
    }

    @Transaction
    suspend fun undoPayslip(saved: SavedPayslip, dataVersion: () -> Int): Boolean {
        if (dataVersion() != saved.dataVersion) return false
        val now = payslip(saved.id) ?: return false
        deletePayslip(saved.id)
        saved.replaced?.let {
            // Whose it is was kept by the import, so another one is the user's word since.
            insertPayslip(it.payslip.copy(owner = now.owner))
            insertPayDeposits(it.deposits)
            insertMore(saved.replacedMore)
        }
        return true
    }

    /** Without [terms] or [details], those it had are forgotten. */
    @Transaction
    suspend fun changeHolding(id: Long, name: String, terms: LoanTerms?, details: LoanDetails?) {
        renameHolding(id, name)
        if (terms == null) deleteLoanTerms(id) else saveLoanTerms(listOf(terms))
        if (details == null) deleteLoanDetails(id) else saveLoanDetails(listOf(details))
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
     * it changes with the others when the user changes their mind. [otherKeys] are the same name
     * written otherwise, so what was taught about those gives way.
     */
    @Transaction
    suspend fun chooseCategory(
        id: Long,
        category: String,
        ruleKey: String?,
        otherKeys: List<String> = emptyList()
    ) {
        setCategory(id, category.takeIf { ruleKey == null })
        if (ruleKey == null) return
        otherKeys.forEach { forgetCategory(it) }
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

    /** Those linked to one of the [kept] entries stay so. */
    @Query(
        "UPDATE Txn SET maserEntry = NULL, isNotMaser = 0 WHERE id IN (:ids) " +
            "AND (maserEntry IS NULL OR maserEntry NOT IN (:kept))"
    )
    suspend fun undecideMaser(ids: Set<Long>, kept: Set<Int>)

    /** Returns whether it was undone, as [undo] does. */
    @Transaction
    suspend fun undecideMaser(
        decided: DecidedTxns,
        kept: Set<Int>,
        dataVersion: () -> Int
    ): Boolean {
        if (dataVersion() != decided.dataVersion) return false
        undecideMaser(decided.ids, kept)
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

    @Query("DELETE FROM Payslip")
    suspend fun deletePayslips()

    /**
     * Saves a statement with its [txns] to [account], which is new when it has no id yet, all or
     * nothing. The ids the rows refer to each other by are filled in here.
     *
     * [txns] were picked by comparing with the account's transactions of ids [comparedWith]. If
     * those aren't the ones here any more, as after an undo, nothing is saved and this is null. So
     * it is when [account] was chosen in other data than there is now, where the same ids may be
     * others'. [dataVersion] is asked while nothing else can change the data.
     *
     * [more] is what else the statement says, and [moreOfTxns] the same for each of [txns] by its
     * place.
     */
    @Transaction
    suspend fun saveStatement(
        account: Account,
        statement: Statement,
        txns: List<Txn>,
        layout: StatementLayout?,
        comparedWith: Set<Long>,
        chosenIn: Int,
        more: List<DocumentDetail> = emptyList(),
        moreOfTxns: Map<Int, List<DocumentDetail>> = emptyMap(),
        dataVersion: () -> Int
    ): SavedStatement? {
        if (dataVersion() != chosenIn) return null
        val isNew = account.id == 0L
        val isStale = !isNew &&
            (countAccounts(account.id) == 0 || txnIdsOf(account.id).toSet() != comparedWith)
        if (isStale) return null
        val accountId = if (isNew) insertAccount(account) else account.id
        val statementId = insertStatement(statement.copy(accountId = accountId))
        val ids =
            insertTxns(txns.map { it.copy(accountId = accountId, statementId = statementId) })
        insertMore(more.map { it.copy(statementId = statementId) })
        insertMore(moreOfTxns.flatMap { [at, own] -> own.map { it.copy(txnId = ids[at]) } })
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
        loanTerms = loanTerms(),
        loanPlans = loanPlans(),
        loanPayments = loanPayments(),
        payslips = payslips(),
        payDeposits = payDeposits(),
        loanDetails = loanDetails(),
        documentDetails = documentDetails(),
        fundLinks = fundLinks()
    )

    /** Puts [snapshot] in place of everything here, or changes nothing if it doesn't fit. */
    @Transaction
    suspend fun replaceAll(snapshot: FinanceSnapshot) {
        deleteAccounts()
        deleteLayouts()
        deleteRules()
        deleteBudgets()
        deleteGoals()
        // Those of no holding wouldn't go with one.
        deleteFundLinks()
        deleteHoldings()
        deletePayslips()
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
        insertLoanPlans(snapshot.loanPlans)
        insertLoanPayments(snapshot.loanPayments)
        saveLoanDetails(snapshot.loanDetails)
        insertPayslips(snapshot.payslips)
        insertPayDeposits(snapshot.payDeposits)
        insertMore(snapshot.documentDetails)
        saveFundLinks(snapshot.fundLinks)
    }
}
