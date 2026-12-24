package com.example.mymaser.finance.statement

import com.example.mymaser.history.nameKey
import java.time.LocalDate

/** What's needed of a stored transaction to tell whether a statement lists it again. */
data class KnownRow(
    val id: Long,
    val day: LocalDate,
    val amount: Long,
    val currency: String,
    val description: String,
    val chargeDay: LocalDate? = null,
    val reference: String = "",
    val installment: Int? = null
)

enum class RowState {
    New,

    /** Already stored from an earlier statement. */
    Known,

    /** The same day and amount as a stored one that nothing else matches, but described differently. */
    Unsure
}

data class MergedRow(val row: StatementRow, val state: RowState, val known: KnownRow? = null)

/**
 * Tells which of [rows] are already [stored] for the same account, as statements overlap. Each
 * stored transaction stands for one row at most, so two equal purchases on one day both stay, and
 * importing a statement again adds nothing.
 */
fun mergeStatement(rows: List<StatementRow>, stored: List<KnownRow>): List<MergedRow> {
    val left = stored.groupByTo(mutableMapOf()) { Triple(it.day, it.amount, it.currency) }
    val states = arrayOfNulls<MergedRow>(rows.size)

    fun settle(state: RowState, isSame: (StatementRow, KnownRow) -> Boolean) {
        rows.forEachIndexed { index, row ->
            if (states[index] != null) return@forEachIndexed
            val candidates = left[Triple(row.day, row.amount, row.currency)].orEmpty()
            val match = candidates.firstOrNull { row.mayBe(it) && isSame(row, it) }
                ?: return@forEachIndexed
            left.getValue(Triple(row.day, row.amount, row.currency)) -= match
            states[index] = MergedRow(row, state, match)
        }
    }
    settle(RowState.Known) { row, known ->
        row.reference.isNotEmpty() && row.reference == known.reference &&
            nameKey(row.description) == nameKey(known.description)
    }
    settle(RowState.Known) { row, known ->
        nameKey(row.description) == nameKey(known.description)
    }
    // Another kind of file may cut a description short, or write it otherwise.
    settle(RowState.Known) { row, known ->
        row.reference.isNotEmpty() && row.reference == known.reference
    }
    settle(RowState.Unsure) { _, _ -> true }
    return rows.mapIndexed { index, row -> states[index] ?: MergedRow(row, RowState.New) }
}

/** False when both say something about themselves that can't be true of one transaction. */
private fun StatementRow.mayBe(known: KnownRow): Boolean {
    fun <T : Any> agree(mine: T?, other: T?) = mine == null || other == null || mine == other
    return agree(chargeDay, known.chargeDay) && agree(installment?.number, known.installment) &&
        agree(reference.ifEmpty { null }, known.reference.ifEmpty { null })
}
