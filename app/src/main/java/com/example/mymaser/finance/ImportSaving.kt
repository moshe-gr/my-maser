package com.example.mymaser.finance

import com.example.mymaser.finance.data.FinanceDao
import com.example.mymaser.finance.data.FundLink
import com.example.mymaser.finance.data.SavedBatch
import com.example.mymaser.finance.data.SavedImport
import com.example.mymaser.finance.data.SavedLoans
import com.example.mymaser.finance.data.SavedPayslip
import com.example.mymaser.finance.data.SavedStatement
import com.example.mymaser.finance.data.Statement
import com.example.mymaser.finance.data.StatementLayout
import com.example.mymaser.finance.domain.following
import com.example.mymaser.finance.domain.withDeposits
import com.example.mymaser.finance.domain.withOwners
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

    is StatementImport.PayslipReview -> {
        var saved: SavedPayslip? = null
        changeIf({ true }) {
            var moved = emptyList<Pair<FundLink, FundLink>>()
            saved = withLinksFollowing({ moved = it }) { savePayslip(shown, dataVersion) }
                ?.copy(movedLinks = moved)
            saved != null
        }
        saved
    }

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

/** Takes back what [saved] tells of. Returns whether there was anything to. */
internal suspend fun FinanceDao.takeBack(saved: SavedImport, dataVersion: () -> Int): Boolean =
    when (saved) {
        is SavedBatch -> saved.imports.asReversed().count { takeBack(it, dataVersion) } > 0

        is SavedPayslip -> withLinksFollowing {
            undoPayslip(saved, dataVersion).also { isUndone ->
                if (isUndone) replaceLinks(fundLinks().putBack(saved.movedLinks))
            }
        }

        else -> undoImport(saved, dataVersion)
    }

/** By the payslips alone it can't be told: these may be of a person who has others there too. */
private fun List<FundLink>.putBack(moved: List<Pair<FundLink, FundLink>>): List<FundLink> {
    val said = map { it.copy(holdingId = null) }.toSet()
    // One that the user changed since stays, and so does what was said since of the one it was.
    return map { link ->
        val before = moved.firstOrNull { it.second == link }?.first
        before?.takeIf { it.copy(holdingId = null) !in said } ?: link
    }
}

private suspend fun FinanceDao.replaceLinks(links: List<FundLink>) {
    deleteFundLinks()
    saveFundLinks(links)
}

/**
 * For [work] that may leave payslips with another person: what the user said of their deposits goes
 * by that too. It has to be in one transaction with it. [onMoved] gets each that went along, as it was
 * and as it is now.
 */
internal suspend fun <T> FinanceDao.withLinksFollowing(
    onMoved: (List<Pair<FundLink, FundLink>>) -> Unit = {},
    work: suspend () -> T
): T {
    suspend fun shown() = withDeposits(withOwners(payslips()), payDeposits())
    val before = shown()
    val result = work()
    val links = fundLinks()
    val followed = links.following(before, shown())
    if (followed != links) {
        replaceLinks(followed)
        onMoved(links.zip(followed).filter { [was, now] -> was != now })
    }
    return result
}

/** A statement tells by its own day that there's something to back up. */
internal val SavedImport.hasNoDay: Boolean get() = this is SavedLoans || this is SavedPayslip
