package com.example.mymaser.finance

import com.example.mymaser.finance.data.Account
import com.example.mymaser.finance.data.StatementLayout
import com.example.mymaser.finance.data.Txn
import com.example.mymaser.finance.statement.ColumnMap
import com.example.mymaser.finance.statement.KnownRow
import com.example.mymaser.finance.statement.MergedRow
import com.example.mymaser.finance.statement.ParsedStatement
import com.example.mymaser.finance.statement.RowState
import com.example.mymaser.finance.statement.StatementColumn
import com.example.mymaser.finance.statement.StatementKind
import com.example.mymaser.finance.statement.StatementRead
import com.example.mymaser.finance.statement.StatementTable
import java.time.LocalDate

/** Where importing a statement stands. */
sealed interface StatementImport {
    data object Idle : StatementImport

    data object Reading : StatementImport

    /** [layout] describes a table no transactions were found in, without what it says. */
    data class Failed(val reason: StatementRead.Reason, val layout: String? = null) :
        StatementImport

    /** The columns aren't known, so the user says which is which. */
    data class Columns(
        val table: StatementTable,
        val documentHash: String,
        val columns: ColumnMap,
        val kind: StatementKind
    ) : StatementImport

    data class Review(
        val table: StatementTable,
        val documentHash: String,
        val parsed: ParsedStatement,
        val rows: List<MergedRow>,
        val accounts: List<Account>,
        /** One of [accounts], or a new one while its id is 0. */
        val account: Account,
        /** Columns the user pointed out, to remember once saved. */
        val columns: ColumnMap?,
        /** The day this very file was imported before. */
        val importedBefore: LocalDate?,
        /** Unsure rows the user wants, by their place in [rows]. */
        val added: Set<Int> = emptySet(),
        val isSaving: Boolean = false
    ) : StatementImport {
        val isNewAccount: Boolean get() = account.id == 0L

        fun count(state: RowState): Int = rows.count { it.state == state }

        /** What saving adds. */
        val chosen: List<MergedRow>
            get() = rows.filterIndexed { index, row ->
                row.state == RowState.New || (row.state == RowState.Unsure && index in added)
            }
    }
}

internal fun Txn.toKnown() = KnownRow(
    id = id,
    day = day,
    amount = amount,
    currency = currency,
    description = description,
    chargeDay = chargeDay,
    reference = reference,
    installment = installment
)

internal fun MergedRow.toTxn() = Txn(
    accountId = 0,
    statementId = 0,
    day = row.day,
    chargeDay = row.chargeDay,
    amount = row.amount,
    currency = row.currency,
    originalAmount = row.originalAmount,
    originalCurrency = row.originalCurrency,
    description = row.description,
    details = row.details,
    reference = row.reference,
    installment = row.installment?.number,
    installments = row.installment?.of,
    balance = row.balance
)

/** As stored in [StatementLayout.columns]: `0:Date,2:Description`. */
internal fun ColumnMap.toText(): String =
    entries.sortedBy { it.key }.joinToString(",") { [index, column] -> "$index:${column.name}" }

/** Columns this version doesn't know are left out. */
internal fun columnsFromText(text: String): ColumnMap = text.split(",").mapNotNull { part ->
    val index = part.substringBefore(":").toIntOrNull() ?: return@mapNotNull null
    val name = part.substringAfter(":", "")
    StatementColumn.entries.firstOrNull { it.name == name }?.let { index to it }
}.toMap()
