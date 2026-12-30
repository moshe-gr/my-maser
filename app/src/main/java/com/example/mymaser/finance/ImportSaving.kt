package com.example.mymaser.finance

import com.example.mymaser.finance.data.FinanceDao
import com.example.mymaser.finance.data.SavedImport
import com.example.mymaser.finance.data.SavedLoans
import com.example.mymaser.finance.data.SavedPayslip
import com.example.mymaser.finance.data.SavedStatement
import com.example.mymaser.finance.data.Statement
import com.example.mymaser.finance.data.StatementLayout
import com.example.mymaser.finance.domain.withDeposits
import java.time.LocalDate

/**
 * Saves what a review shows as the user left it. Null when something is missing in it, or the data
 * isn't as it was when it was shown, and then nothing is saved.
 */
internal suspend fun FinanceDao.saveShown(
    shown: StatementImport,
    today: LocalDate,
    dataVersion: () -> Int
): SavedImport? = when (shown) {
    is StatementImport.Review -> saveStatement(shown, today, dataVersion)

    is StatementImport.LoanReview -> shown.updates(holdings(), today)
        ?.let { saveLoans(it, shown.dataVersion, dataVersion) }

    is StatementImport.SavingReview -> shown.draft.toUpdate(holdings())
        ?.let { saveLoans(listOf(it), shown.dataVersion, dataVersion) }

    is StatementImport.PayslipReview -> savePayslip(shown, dataVersion)

    else -> null
}

private suspend fun FinanceDao.saveStatement(
    shown: StatementImport.Review,
    today: LocalDate,
    dataVersion: () -> Int
): SavedStatement? {
    val rows = shown.parsed.rows
    val layout = shown.columns?.let { columns ->
        shown.parsed.layout?.let { StatementLayout(it, shown.parsed.kind, columns.toText()) }
    }
    return saveStatement(
        account = shown.account,
        statement = Statement(
            accountId = shown.account.id,
            firstDay =
                listOfNotNull(shown.extras?.from, rows.minOfOrNull { it.day }).minOrNull() ?: today,
            lastDay =
                listOfNotNull(shown.extras?.to, rows.maxOfOrNull { it.day }).maxOrNull() ?: today,
            closingBalance = shown.parsed.closing,
            closingCurrency = shown.parsed.balanceCurrency,
            documentHash = shown.documentHash,
            importedOn = today
        ),
        txns = shown.chosen.map { it.toTxn() },
        layout = layout,
        comparedWith = shown.comparedWith,
        chosenIn = shown.dataVersion,
        more = shown.extras?.moreIn(shown.account.currency).orEmpty(),
        moreOfTxns = shown.moreOfChosen,
        dataVersion = dataVersion
    )
}

private suspend fun FinanceDao.savePayslip(
    shown: StatementImport.PayslipReview,
    dataVersion: () -> Int
): SavedPayslip? = shown.toSave(withDeposits(payslips(), emptyList()))?.let { [one, replaces] ->
    // A file says nothing of what a bot's document gave the one it replaces, so that stays.
    val more = shown.more.takeIf { shown.isData }
    savePayslip(one.payslip, one.deposits, replaces, shown.dataVersion, more, dataVersion)
}

/** A statement tells by its own day that there's something to back up. */
internal val SavedImport.hasNoDay: Boolean get() = this is SavedLoans || this is SavedPayslip
