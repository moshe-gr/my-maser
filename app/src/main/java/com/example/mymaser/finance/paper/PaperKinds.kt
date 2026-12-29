package com.example.mymaser.finance.paper

import com.example.mymaser.finance.statement.StatementColumn
import com.example.mymaser.finance.statement.StatementTable
import com.example.mymaser.finance.statement.firstDatedRow
import com.example.mymaser.finance.statement.headerIn

/**
 * What [table] is as far as it can be told, or a statement. A statement may list payments of a loan,
 * so with a title row of transactions and any under it, only a schedule is taken for a loan's. One
 * that can't be read is too, or its payments would be taken for transactions. Numbers that agree as
 * a loan's do by chance don't make one of an account, whose titles say what went out and came in.
 */
fun paperKindOf(table: StatementTable): PaperKind {
    val titles = table.rows.mapNotNull(::headerIn)
    val hasTxns = titles.isNotEmpty() && table.firstDatedRow() >= 0
    val isAccount = hasTxns && titles.any { row -> row.values.any { it in ACCOUNT_COLUMNS } }
    // It may tell of a loan that's paid back out of the pay, so it comes first.
    if (!hasTxns && isPayslip(table.paper)) return PaperKind.Payslip
    val hasSchedule =
        if (isAccount) table.paper.hasTitledSchedule() else table.paper.hasSchedule()
    val isLoan = hasSchedule || (!hasTxns && table.paper.findLoans() != null)
    return if (isLoan) PaperKind.Loan else PaperKind.Statement
}

private val ACCOUNT_COLUMNS = setOf(StatementColumn.Debit, StatementColumn.Credit)

/** The same for a [table] that wasn't understood, where what it's about is enough to go by. */
internal fun likelyKindOf(table: StatementTable): PaperKind {
    val kind = paperKindOf(table)
    return if (kind == PaperKind.Statement && table.paper.isLoanPaper()) PaperKind.Loan else kind
}
