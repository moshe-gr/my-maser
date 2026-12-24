package com.example.mymaser.finance.statement

import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Test

private val DAY = LocalDate.of(2026, 12, 1)

private fun row(description: String, reference: String = "", installment: Installment? = null) =
    StatementRow(DAY, -1000, "ILS", description, reference = reference, installment = installment)

private fun known(id: Long, description: String, reference: String = "", installment: Int? = null) =
    KnownRow(id, DAY, -1000, "ILS", description, null, reference, installment)

private fun states(rows: List<StatementRow>, stored: List<KnownRow>) =
    mergeStatement(rows, stored).map { it.state }

class StatementMergeTest {
    @Test
    fun twoEqualPurchasesBothStay() {
        assertEquals(
            listOf(RowState.New, RowState.New),
            states(listOf(row("קפה"), row("קפה")), emptyList())
        )
        assertEquals(
            listOf(RowState.Known, RowState.New),
            states(listOf(row("קפה"), row("קפה")), listOf(known(1, "קפה")))
        )
    }

    @Test
    fun importingAgainAddsNothing() {
        assertEquals(
            listOf(RowState.Known, RowState.Known),
            states(listOf(row("קפה"), row("קפה")), listOf(known(1, "קפה"), known(2, "קפה")))
        )
    }

    @Test
    fun theReferenceMatchesAnotherSpelling() {
        val stored = listOf(known(1, "חשמל", "77"))
        assertEquals(listOf(RowState.Known), states(listOf(row("חברת החשמל", "77")), stored))
        assertEquals(listOf(RowState.New), states(listOf(row("חשמל", "78")), stored))
    }

    @Test
    fun anotherDescriptionIsAskedAbout() {
        assertEquals(
            listOf(RowState.Unsure),
            states(listOf(row("חברת החשמל")), listOf(known(1, "חשמל")))
        )
    }

    @Test
    fun theNextInstallmentIsNew() {
        assertEquals(
            listOf(RowState.New),
            states(listOf(row("רהיטים", "", Installment(3, 12))), listOf(known(1, "רהיטים", "", 2)))
        )
    }
}
