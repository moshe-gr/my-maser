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
    fun aNumberCutShortDoesNotTellTwoAccountsApart() {
        val transfer = "העברה לחשבון •••8901"
        assertEquals(
            listOf(RowState.Unsure),
            states(listOf(row(transfer)), listOf(known(1, transfer)))
        )
        // Its reference does.
        assertEquals(
            listOf(RowState.Known),
            states(listOf(row(transfer, "77")), listOf(known(1, transfer, "77")))
        )
        // A reference cut short can only tell that they differ.
        val cut = listOf(known(1, "העברה", "•••8901"))
        assertEquals(listOf(RowState.Known), states(listOf(row("העברה", "•••8901")), cut))
        assertEquals(listOf(RowState.Unsure), states(listOf(row("זיכוי", "•••8901")), cut))
        assertEquals(listOf(RowState.New), states(listOf(row("העברה", "•••8902")), cut))
        // So can one with more written after it, or cut short in one kind of file only.
        val named = listOf(known(1, "Transfer", "account •••7890 transfer 55"))
        listOf(
            "account •••7890 transfer 55" to RowState.Known,
            "account •••7891 transfer 55" to RowState.New,
            "account: •••7890 transfer 55" to RowState.Known,
            "account: •••7891 transfer 55" to RowState.New,
            "account •••7890 transfer 56" to RowState.New,
            "1234567890 / 55" to RowState.Known,
            "1234567891 / 55" to RowState.New,
            "1234567890 / 56" to RowState.New,
            "Transfer 1234567890 / 55" to RowState.Known,
            "1234567890 fee 55" to RowState.Unsure
        ).forEach { [reference, state] ->
            assertEquals(
                reference,
                listOf(state),
                states(listOf(row("Transfer", reference)), named)
            )
        }
    }

    @Test
    fun theNextInstallmentIsNew() {
        assertEquals(
            listOf(RowState.New),
            states(listOf(row("רהיטים", "", Installment(3, 12))), listOf(known(1, "רהיטים", "", 2)))
        )
    }

    @Test
    fun aRowLeavesTheOnlyMatchOfAnotherToIt() {
        val [second, third] = listOf(2, 3).map { LocalDate.of(2026, 12, it) }
        val stored = listOf(known(1, "קפה").copy(chargeDay = second))
            .let { it + known(2, "קפה").copy(chargeDay = third) }
        val rows = listOf(row("קפה"), row("קפה").copy(chargeDay = second))
        listOf(rows, rows.reversed()).forEach {
            assertEquals(listOf(RowState.Known, RowState.Known), states(it, stored))
        }
        // A third has none left, whichever place it's in.
        assertEquals(1, states(rows + row("קפה"), stored).count { it == RowState.New })
        assertEquals(1, states(listOf(row("קפה")) + rows, stored).count { it == RowState.New })
    }

    @Test
    fun aSureMatchIsNotPutInDoubtForAnother() {
        val stored = listOf(known(1, "קפה"), known(2, "תה"))
        assertEquals(
            listOf(RowState.Known, RowState.Unsure),
            states(listOf(row("קפה"), row("מאפה")), stored)
        )
        // Another reference can't be the second row's, and the first is as sure as it was.
        val other = listOf(known(1, "קפה"), known(2, "תה", "77"))
        assertEquals(
            listOf(RowState.Known, RowState.New),
            states(listOf(row("קפה"), row("מאפה", "78")), other)
        )
    }

    @Test
    fun aReferenceStoredWholeMatchesOneCutShort() {
        val stored = listOf(known(1, "Transfer", "1234567890 / 55"))
        listOf(
            "account •••7890 transfer 55" to RowState.Known,
            "account •••7891 transfer 55" to RowState.New,
            "account •••7890 transfer 56" to RowState.New
        ).forEach { [reference, state] ->
            assertEquals(
                reference,
                listOf(state),
                states(listOf(row("Transfer", reference)), stored)
            )
        }
    }

    @Test
    fun anAccountIsTheSameHoweverItIsPrinted() {
        val cut = "חשבון •••7890"
        listOf("12/345/67890", "12-345-67890", "1234567890").forEach { whole ->
            listOf(whole to cut, cut to whole).forEach { [reference, other] ->
                assertEquals(
                    "$reference, $other",
                    listOf(RowState.Known),
                    states(listOf(row("העברה", reference)), listOf(known(1, "העברה", other)))
                )
            }
        }
        val other = listOf(known(1, "העברה", "12/345/67891"))
        assertEquals(listOf(RowState.New), states(listOf(row("העברה", cut)), other))
    }

    @Test
    fun aReferenceIsTheSameWithoutItsZerosAndDashes() {
        assertEquals(
            listOf(RowState.Known, RowState.Known),
            states(
                listOf(row("חשמל", "0012345"), row("גז", "12-345 67")),
                listOf(known(1, "חשמל", "12345"), known(2, "גז", "1234567"))
            )
        )
    }

    @Test
    fun anotherChargeDayIsAnotherPurchase() {
        val charged = LocalDate.of(2026, 12, 2)
        val stored = listOf(known(1, "רהיטים").copy(chargeDay = charged))
        val row = row("רהיטים")
        assertEquals(listOf(RowState.Known), states(listOf(row.copy(chargeDay = charged)), stored))
        assertEquals(
            listOf(RowState.New),
            states(listOf(row.copy(chargeDay = charged.plusMonths(1))), stored)
        )
    }

    @Test
    fun theSameReferenceIsMatchedFirst() {
        val merged = mergeStatement(
            listOf(row("קפה", "77")),
            listOf(known(1, "קפה"), known(2, "קפה", "77"))
        )
        assertEquals(2L, merged.single().known?.id)
    }
}
