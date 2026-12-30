package com.example.mymaser.finance

import android.database.SQLException
import android.net.Uri
import com.example.mymaser.finance.data.Account
import com.example.mymaser.finance.data.BackupRead
import com.example.mymaser.finance.data.DocumentDetail
import com.example.mymaser.finance.data.FinanceAccess
import com.example.mymaser.finance.data.FinanceDao
import com.example.mymaser.finance.data.FinanceData
import com.example.mymaser.finance.data.FinanceDb
import com.example.mymaser.finance.data.FinanceSnapshot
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
private class DaoInMemory(private val data: MutableStateFlow<FinanceSnapshot>) :
    FinanceDao by NOTHING_ELSE {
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
        data.value =
            now.copy(statements = left, txns = now.txns.filterNot { it.statementId == id })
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
        more: List<DocumentDetail>,
        moreOfTxns: Map<Int, List<DocumentDetail>>,
        dataVersion: () -> Int
    ) = super.saveStatement(
        account,
        statement,
        txns,
        layout,
        comparedWith,
        more,
        moreOfTxns,
        dataVersion
    )

    override suspend fun undo(saved: SavedStatement, dataVersion: () -> Int) =
        super.undo(saved, dataVersion)

    override suspend fun changeIf(
        isCurrent: () -> Boolean,
        change: suspend (FinanceDao) -> Boolean
    ) = super.changeIf(isCurrent, change)
}

/** Finances in memory, open from the start. */
internal class FakeFinance : FinanceData {
    private val data = MutableStateFlow(NO_FINANCES)
    private val dao = DaoInMemory(data)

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
