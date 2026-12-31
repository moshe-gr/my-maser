package com.example.mymaser.finance

import com.example.mymaser.document.BotDocumentRead
import com.example.mymaser.document.BotDocumentType
import com.example.mymaser.finance.data.Account
import com.example.mymaser.finance.data.FinanceData
import com.example.mymaser.finance.data.Holding
import com.example.mymaser.finance.domain.accountFor
import com.example.mymaser.finance.statement.ParsedStatement
import com.example.mymaser.finance.statement.StatementKind
import com.example.mymaser.finance.statement.StatementTable
import java.security.MessageDigest
import java.time.LocalDate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** There's nothing behind it to be read again, or as something else. */
private val SENT = StatementTable(emptyList(), isData = true)

internal fun hashOf(parts: List<ByteArray>): String {
    val digest = MessageDigest.getInstance("SHA-256")
    parts.forEach(digest::update)
    return digest.digest().joinToString("") { "%02x".format(it) }
}

/**
 * The review of a [document] a bot sent, beside what the data holds now: the same one a file of its
 * kind gets, so all of the same checks are made. Not of `entries`, which aren't for Finances.
 */
internal suspend fun FinanceData.reviewOf(
    document: BotDocumentRead.Read,
    documentHash: String,
    today: LocalDate
): StatementImport {
    // Before anything is compared with the data, so that it's never newer than that.
    val dataVersion = dataVersion
    return when (document.type) {
        BotDocumentType.Statement -> {
            val [parsed, extras] =
                withContext(Dispatchers.Default) { document.fields.toStatement() }
            val accounts = ask { it.accounts() }
            compared(
                StatementImport.Review(
                    table = SENT,
                    documentHash = documentHash,
                    parsed = parsed,
                    rows = emptyList(),
                    accounts = accounts,
                    account = parsed.surelyOf(accounts) ?: newAccount(parsed),
                    dataVersion = dataVersion,
                    columns = null,
                    importedBefore = null,
                    extras = extras
                )
            )
        }

        BotDocumentType.Payslip -> {
            withContext(Dispatchers.Default) {
                val [read, more] = document.fields.toPayslip()
                StatementImport.PayslipReview(
                    table = SENT,
                    documentHash = documentHash,
                    draft = read.toDraft(read.currency.orEmpty(), today),
                    totals = read.totals,
                    more = more,
                    dataVersion = dataVersion
                )
            }
        }

        BotDocumentType.Loan -> {
            val holdings = ask { it.holdings() }
            withContext(Dispatchers.Default) {
                val [read, more] = document.fields.toLoans()
                val compared = read.comparedOn(today)
                StatementImport.LoanReview(
                    table = SENT,
                    documentHash = documentHash,
                    kind = read.kind,
                    loans = compared.toDrafts(read.currency.orEmpty(), holdings, today)
                        .map { it.copy(more = more, said = document.fields.keys) }
                        .matchedWith(holdings, comesAlone = true),
                    hasOtherBalances = compared.hasOtherBalances,
                    dataVersion = dataVersion
                )
            }
        }

        BotDocumentType.Saving -> {
            val holdings = ask { it.holdings() }
            withContext(Dispatchers.Default) {
                StatementImport.SavingReview(
                    documentHash = documentHash,
                    draft = document.fields.toSaving().toDraft(holdings),
                    dataVersion = dataVersion
                )
            }
        }

        BotDocumentType.Entries -> error("Entries are reviewed for the maser records")
    }
}

/** A bank's accounts in other currencies often have the same number, and a card's has all of them. */
private fun ParsedStatement.surelyOf(accounts: List<Account>): Account? {
    val currency = balanceCurrency ?: newAccount(this).currency
    return accountFor(
        this,
        accounts.filter { kind == StatementKind.Card || it.currency == currency }
    )
}

/** [shown] beside what the data holds now. */
internal suspend fun FinanceData.compared(shown: StatementImport.Review): StatementImport.Review {
    val accounts = ask { it.accounts() }
    val account = shown.accountAmong(accounts)
    val statements = ask { it.statements() }
    val stored = if (account.id == 0L) emptyList() else ask { it.txnsOf(account.id) }
    return withContext(Dispatchers.Default) {
        shown.comparedAgain(accounts, account, statements, stored)
    }
}

/** The same one among those the data holds now, whose ids are others. */
internal fun StatementImport.SavingReview.matchedAgain(holdings: List<Holding>, dataVersion: Int) =
    copy(draft = draft.matchedWith(holdings), dataVersion = dataVersion, isSaving = false)
