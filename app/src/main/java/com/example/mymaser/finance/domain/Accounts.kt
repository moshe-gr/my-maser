package com.example.mymaser.finance.domain

import com.example.mymaser.finance.data.Account
import com.example.mymaser.finance.data.Statement
import com.example.mymaser.finance.data.Txn
import com.example.mymaser.finance.statement.ParsedStatement
import java.time.LocalDate
import java.time.temporal.ChronoUnit

/** An account with where it stood on [asOf], the last day its statements reach. */
data class AccountSummary(
    val account: Account,
    val asOf: LocalDate?,
    /** Null when its latest statement prints none, as a card's. */
    val balance: Long?,
    val txns: Int
)

fun summarize(
    accounts: List<Account>,
    statements: List<Statement>,
    txns: List<Txn>
): List<AccountSummary> {
    val statementsOf = statements.groupBy { it.accountId }
    val counts = txns.groupingBy { it.accountId }.eachCount()
    return accounts.map { account ->
        // Of two that end on one day, the later import is the fuller one.
        val latest = statementsOf[account.id].orEmpty()
            .maxWithOrNull(compareBy({ it.lastDay }, { it.id }))
        AccountSummary(account, latest?.lastDay, latest?.closingBalance, counts[account.id] ?: 0)
    }
}

/**
 * The account [parsed] surely belongs to: the same kind with the same last digits. Null leaves the
 * user to choose, as adding to another account would mix the two.
 */
fun accountFor(parsed: ParsedStatement, accounts: List<Account>): Account? {
    val digits = parsed.lastDigits ?: return null
    return accounts.singleOrNull { it.kind == parsed.kind && it.lastDigits == digits }
}

private const val BACKUP_EVERY_DAYS = 30

/**
 * Whether to suggest a backup: there's something no backup has, and the last one is a month old.
 * It's the only copy, as Android never backs this data up.
 */
fun shouldSuggestBackup(
    statements: List<Statement>,
    backedUpOn: LocalDate?,
    today: LocalDate
): Boolean {
    val lastImport = statements.maxOfOrNull { it.importedOn } ?: return false
    if (backedUpOn == null) return true
    return !lastImport.isBefore(backedUpOn) &&
        ChronoUnit.DAYS.between(backedUpOn, today) >= BACKUP_EVERY_DAYS
}
