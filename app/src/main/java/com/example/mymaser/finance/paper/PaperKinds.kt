package com.example.mymaser.finance.paper

import com.example.mymaser.finance.statement.StatementTable
import com.example.mymaser.finance.statement.firstDatedRow
import com.example.mymaser.finance.statement.headerIn

/**
 * What [table] is as far as it can be told, or a statement. A statement may list payments of a loan,
 * so with a title row of transactions and any under it, only a schedule is taken for a loan's.
 */
fun paperKindOf(table: StatementTable): PaperKind {
    val loans = readLoans(table.paper) ?: return PaperKind.Statement
    val isStatement = loans.kind != LoanPaperKind.Schedule &&
        table.rows.any { headerIn(it) != null } && table.firstDatedRow() >= 0
    return if (isStatement) PaperKind.Statement else PaperKind.Loan
}
