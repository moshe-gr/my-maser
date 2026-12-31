package com.example.mymaser.finance

import android.database.SQLException
import android.net.Uri
import com.example.mymaser.finance.data.Account
import com.example.mymaser.finance.data.BackupRead
import com.example.mymaser.finance.data.BalancePoint
import com.example.mymaser.finance.data.DocumentDetail
import com.example.mymaser.finance.data.FinanceAccess
import com.example.mymaser.finance.data.FinanceDao
import com.example.mymaser.finance.data.FinanceData
import com.example.mymaser.finance.data.FinanceDb
import com.example.mymaser.finance.data.FinanceSnapshot
import com.example.mymaser.finance.data.FundLink
import com.example.mymaser.finance.data.Holding
import com.example.mymaser.finance.data.LoanDetails
import com.example.mymaser.finance.data.LoanPayment
import com.example.mymaser.finance.data.LoanPlan
import com.example.mymaser.finance.data.LoanTerms
import com.example.mymaser.finance.data.LoanUpdate
import com.example.mymaser.finance.data.PayDeposit
import com.example.mymaser.finance.data.Payslip
import com.example.mymaser.finance.data.SavedImport
import com.example.mymaser.finance.data.SavedLoans
import com.example.mymaser.finance.data.SavedPayslip
import com.example.mymaser.finance.data.SavedStatement
import com.example.mymaser.finance.data.ShopRule
import com.example.mymaser.finance.data.Statement
import com.example.mymaser.finance.data.StatementLayout
import com.example.mymaser.finance.data.Txn
import java.lang.reflect.Proxy
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map

internal val NO_FINANCES = FinanceSnapshot(
    emptyList(),
    emptyList(),
    emptyList(),
    emptyList(),
    emptyList(),
    emptyList(),
    emptyList(),
    emptyList(),
    emptyList(),
    emptyList()
)

private val NOTHING_ELSE = Proxy.newProxyInstance(
    FinanceDao::class.java.classLoader,
    arrayOf(FinanceDao::class.java)
) { _, method, _ -> error("Not used: ${method.name}") } as FinanceDao

/** Accounts and what's in them, in memory. What's done in several steps is the real one's. */
private class DaoInMemory(
    private val data: MutableStateFlow<FinanceSnapshot>,
    private val refuses: (FinanceSnapshot) -> Boolean,
    private val refusesPayslip: (Payslip) -> Boolean
) : FinanceDao by NOTHING_ELSE {
    private var lastId = 0L

    private val now get() = data.value

    private fun <T> observe(part: (FinanceSnapshot) -> T): Flow<T> = data.map(part)

    override fun observeAccounts() = observe { it.accounts }

    override fun observeStatements() = observe { it.statements }

    override fun observeTxns() = observe { it.txns }

    override fun observeRules() = observe { it.rules }

    override fun observeBudgets() = observe { it.budgets }

    override fun observeGoals() = observe { it.goals }

    override fun observeHoldings() = observe { it.holdings }

    override suspend fun holdings() = now.holdings

    override fun observeBalances() = observe { it.balances }

    override fun observeLoanTerms() = observe { it.loanTerms }

    override fun observeLoanPlans() = observe { it.loanPlans }

    override fun observeLoanPayments() = observe { it.loanPayments }

    override fun observeLoanDetails() = observe { it.loanDetails }

    override fun observePayslips() = observe { it.payslips }

    override fun observePayDeposits() = observe { it.payDeposits }

    override fun observeFundLinks() = observe { it.fundLinks }

    override suspend fun fundLinks() = now.fundLinks

    override suspend fun saveFundLinks(links: List<FundLink>) {
        val keys = links.map { it.copy(holdingId = null) }
        data.value = now.copy(
            fundLinks = now.fundLinks.filterNot { it.copy(holdingId = null) in keys } + links
        )
    }

    override suspend fun deleteFundLinks() {
        data.value = now.copy(fundLinks = emptyList())
    }

    override suspend fun describeHoldings(
        ids: Set<Long>,
        owner: String?,
        institution: String?,
        partOf: String?
    ) {
        data.value = now.copy(
            holdings = now.holdings.map {
                if (it.id !in ids) return@map it
                it.copy(
                    owner = owner ?: it.owner,
                    institution = institution ?: it.institution,
                    partOf = partOf ?: it.partOf
                )
            }
        )
    }

    override fun observeMortgages() = observe { all ->
        all.documentDetails.filter { it.holdingId != null && it.field == "mortgage" }
    }

    override suspend fun setPayslipOwner(ids: Set<Long>, owner: String) {
        data.value = now.copy(
            payslips = now.payslips.map { if (it.id in ids) it.copy(owner = owner) else it }
        )
    }

    override suspend fun accounts() = now.accounts

    override suspend fun statements() = now.statements

    override suspend fun txnsOf(accountId: Long) = now.txns.filter { it.accountId == accountId }

    override suspend fun txnIdsOf(accountId: Long) = txnsOf(accountId).map { it.id }

    override suspend fun countAccounts(id: Long) = now.accounts.count { it.id == id }

    override suspend fun layout(key: String): StatementLayout? = null

    override suspend fun rules(): List<ShopRule> = now.rules

    override suspend fun insertAccount(account: Account): Long {
        data.value = now.copy(accounts = now.accounts + account.copy(id = ++lastId))
        return lastId
    }

    override suspend fun insertStatement(statement: Statement): Long {
        data.value = now.copy(statements = now.statements + statement.copy(id = ++lastId))
        return lastId
    }

    override suspend fun insertTxns(txns: List<Txn>): List<Long> {
        val added = txns.map { it.copy(id = ++lastId) }
        data.value = now.copy(txns = now.txns + added)
        return added.map { it.id }
    }

    override suspend fun insertMore(details: List<DocumentDetail>) {
        data.value = now.copy(
            documentDetails = now.documentDetails + details.map { it.copy(id = ++lastId) }
        )
    }

    override suspend fun deleteStatement(id: Long, documentHash: String): Int {
        val [gone, left] =
            now.statements.partition { it.id == id && it.documentHash == documentHash }
        if (gone.isEmpty()) return 0
        val txns = now.txns.filter { it.statementId == id }
        val txnIds = txns.map { it.id }.toSet()
        data.value = now.copy(
            statements = left,
            txns = now.txns - txns.toSet(),
            documentDetails =
                now.documentDetails.filterNot { it.statementId == id || it.txnId in txnIds }
        )
        return gone.size
    }

    override suspend fun deleteAccountIfEmpty(id: Long) {
        if (now.statements.any { it.accountId == id }) return
        data.value = now.copy(accounts = now.accounts.filterNot { it.id == id })
    }

    override suspend fun saveStatement(
        account: Account,
        statement: Statement,
        txns: List<Txn>,
        layout: StatementLayout?,
        comparedWith: Set<Long>,
        chosenIn: Int,
        more: List<DocumentDetail>,
        moreOfTxns: Map<Int, List<DocumentDetail>>,
        dataVersion: () -> Int
    ) = super.saveStatement(
        account,
        statement,
        txns,
        layout,
        comparedWith,
        chosenIn,
        more,
        moreOfTxns,
        dataVersion
    )

    override suspend fun undo(saved: SavedStatement, dataVersion: () -> Int) =
        super.undo(saved, dataVersion)

    override suspend fun balances() = now.balances

    override suspend fun holding(id: Long) = now.holdings.firstOrNull { it.id == id }

    override suspend fun balancesOf(id: Long) = now.balances.filter { it.holdingId == id }

    override suspend fun loanTermsOf(id: Long) = now.loanTerms.firstOrNull { it.holdingId == id }

    override suspend fun loanPlanOf(id: Long) = now.loanPlans.firstOrNull { it.holdingId == id }

    override suspend fun loanPaymentsOf(id: Long) = now.loanPayments.filter { it.holdingId == id }

    override suspend fun loanDetailsOf(id: Long) =
        now.loanDetails.firstOrNull { it.holdingId == id }

    override suspend fun moreOfHolding(holdingId: Long) =
        now.documentDetails.filter { it.holdingId == holdingId }

    override suspend fun insertHolding(holding: Holding): Long {
        data.value = now.copy(holdings = now.holdings + holding.copy(id = ++lastId))
        return lastId
    }

    override suspend fun updateHolding(holding: Holding) {
        data.value =
            now.copy(holdings = now.holdings.map { if (it.id == holding.id) holding else it })
    }

    override suspend fun saveBalances(balances: List<BalancePoint>) {
        val days = balances.map { it.holdingId to it.day }.toSet()
        val kept = now.balances.filterNot { (it.holdingId to it.day) in days }
        // As in the database, the last of a day is the one that stays.
        val added = balances.associateBy { it.holdingId to it.day }.values
        data.value = now.copy(balances = (kept + added).sortedBy { it.day })
    }

    override suspend fun saveLoanTerms(terms: List<LoanTerms>) {
        val ids = terms.map { it.holdingId }
        data.value =
            now.copy(loanTerms = now.loanTerms.filterNot { it.holdingId in ids } + terms)
    }

    override suspend fun saveLoanDetails(details: List<LoanDetails>) {
        val ids = details.map { it.holdingId }
        data.value =
            now.copy(loanDetails = now.loanDetails.filterNot { it.holdingId in ids } + details)
    }

    override suspend fun insertLoanPlans(plans: List<LoanPlan>) {
        data.value = now.copy(loanPlans = now.loanPlans + plans)
    }

    override suspend fun insertLoanPayments(payments: List<LoanPayment>) {
        data.value = now.copy(loanPayments = now.loanPayments + payments)
    }

    override suspend fun deleteLoanPlan(holdingId: Long) {
        data.value = now.copy(
            loanPlans = now.loanPlans.filterNot { it.holdingId == holdingId },
            loanPayments = now.loanPayments.filterNot { it.holdingId == holdingId }
        )
    }

    override suspend fun deleteLoanTerms(holdingId: Long) {
        data.value = now.copy(loanTerms = now.loanTerms.filterNot { it.holdingId == holdingId })
    }

    override suspend fun deleteLoanDetails(holdingId: Long) {
        data.value =
            now.copy(loanDetails = now.loanDetails.filterNot { it.holdingId == holdingId })
    }

    override suspend fun deleteBalancesOf(holdingId: Long) {
        data.value = now.copy(balances = now.balances.filterNot { it.holdingId == holdingId })
    }

    override suspend fun deleteMoreOfHolding(holdingId: Long) {
        data.value = now.copy(
            documentDetails = now.documentDetails.filterNot { it.holdingId == holdingId }
        )
    }

    override suspend fun deleteHolding(id: Long) {
        deleteLoanPlan(id)
        deleteLoanTerms(id)
        deleteLoanDetails(id)
        deleteBalancesOf(id)
        deleteMoreOfHolding(id)
        data.value = now.copy(holdings = now.holdings.filterNot { it.id == id })
    }

    override suspend fun loanState(id: Long) = super.loanState(id)

    override suspend fun saveMoreOfHolding(
        id: Long,
        more: List<DocumentDetail>,
        said: Set<String>
    ) = super.saveMoreOfHolding(id, more, said)

    override suspend fun saveLoans(
        loans: List<LoanUpdate>,
        matchedIn: Int,
        dataVersion: () -> Int
    ): SavedLoans? {
        val before = now
        val saved = super.saveLoans(loans, matchedIn, dataVersion)
        if (!refuses(now)) return saved
        data.value = before
        throw SQLException()
    }

    override suspend fun undoLoans(saved: SavedLoans, dataVersion: () -> Int) =
        super.undoLoans(saved, dataVersion)

    override suspend fun payslips() = now.payslips

    override suspend fun payDeposits() = now.payDeposits

    override suspend fun payslip(id: Long) = now.payslips.firstOrNull { it.id == id }

    override suspend fun payDepositsOf(payslipId: Long) =
        now.payDeposits.filter { it.payslipId == payslipId }

    override suspend fun moreOfPayslip(payslipId: Long) =
        now.documentDetails.filter { it.payslipId == payslipId }

    override suspend fun insertPayslip(payslip: Payslip): Long {
        val id = if (payslip.id == 0L) ++lastId else payslip.id
        data.value = now.copy(payslips = now.payslips + payslip.copy(id = id))
        return id
    }

    override suspend fun insertPayDeposits(deposits: List<PayDeposit>) {
        data.value =
            now.copy(payDeposits = now.payDeposits + deposits.map { it.copy(id = ++lastId) })
    }

    override suspend fun deletePayslip(id: Long) {
        data.value = now.copy(
            payslips = now.payslips.filterNot { it.id == id },
            payDeposits = now.payDeposits.filterNot { it.payslipId == id },
            documentDetails = now.documentDetails.filterNot { it.payslipId == id }
        )
    }

    override suspend fun savePayslip(
        payslip: Payslip,
        deposits: List<PayDeposit>,
        replaces: Long?,
        chosenIn: Int,
        more: List<DocumentDetail>?,
        dataVersion: () -> Int
    ): SavedPayslip? {
        if (refusesPayslip(payslip)) throw SQLException()
        return super.savePayslip(payslip, deposits, replaces, chosenIn, more, dataVersion)
    }

    override suspend fun undoPayslip(saved: SavedPayslip, dataVersion: () -> Int) =
        super.undoPayslip(saved, dataVersion)

    override suspend fun undoImport(saved: SavedImport, dataVersion: () -> Int) =
        super.undoImport(saved, dataVersion)

    override suspend fun changeIf(
        isCurrent: () -> Boolean,
        change: suspend (FinanceDao) -> Boolean
    ) = super.changeIf(isCurrent, change)
}

/** Finances in memory, open from the start. */
internal class FakeFinance : FinanceData {
    private val data = MutableStateFlow(NO_FINANCES)

    /** Loans and savings that break a rule of the database, so nothing of them is saved. */
    var refuses: (FinanceSnapshot) -> Boolean = { false }

    /** The same for a payslip. */
    var refusesPayslip: (Payslip) -> Boolean = { false }
    private val dao = DaoInMemory(data, { refuses(it) }, { refusesPayslip(it) })

    /** What's stored now. */
    val stored get() = data.value

    /** The phone's storage is full. */
    var fails = false

    override var dataVersion = 0

    override val access = MutableStateFlow<FinanceAccess?>(
        FinanceAccess.Ready(
            object : FinanceDb() {
                override fun dao(): FinanceDao = if (fails) throw SQLException() else dao

                override suspend fun clearAllTables() = error("Not used")
            }
        )
    )

    override suspend fun open() = Unit

    override fun isOpen(db: FinanceDb) = true

    override suspend fun readFailed(db: FinanceDb, e: SQLException) = throw e

    override suspend fun export(target: Uri, password: String) = error("Not used")

    override suspend fun readBackup(source: Uri, password: String): BackupRead = error("Not used")

    override suspend fun restore(snapshot: FinanceSnapshot): Boolean {
        if (fails) return false
        dataVersion++
        data.value = snapshot
        return true
    }

    override suspend fun deleteAll() {
        restore(NO_FINANCES)
    }
}
