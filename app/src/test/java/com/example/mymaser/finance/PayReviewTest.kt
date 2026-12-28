package com.example.mymaser.finance

import com.example.mymaser.finance.data.DepositKind
import com.example.mymaser.finance.data.PayslipWithDeposits
import com.example.mymaser.finance.domain.Deposited
import com.example.mymaser.finance.domain.Plans
import com.example.mymaser.finance.domain.payYears
import com.example.mymaser.finance.domain.withDeposits
import com.example.mymaser.finance.paper.PayTotals
import com.example.mymaser.finance.paper.ReadDeposit
import com.example.mymaser.finance.paper.ReadPayslip
import com.example.mymaser.finance.statement.StatementTable
import java.time.LocalDate
import java.time.YearMonth
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private val DRAFT = PayslipDraft(
    employer = "Example Works",
    month = YearMonth.of(2026, 11),
    currency = "ILS",
    gross = "10000",
    net = "7650",
    incomeTax = "1000",
    nationalInsurance = "300",
    healthTax = "200",
    deposits = listOf(
        DepositDraft(DepositKind.Pension, "Fund", "600", "650", "833"),
        DepositDraft(DepositKind.StudyFund, "", "250", "750")
    )
)

private fun kept(id: Long, draft: PayslipDraft = DRAFT): PayslipWithDeposits =
    draft.toPayslip()!!.let { it.copy(payslip = it.payslip.copy(id = id)) }

private fun review(draft: PayslipDraft = DRAFT) =
    StatementImport.PayslipReview(StatementTable(emptyList()), "", draft)

class PayReviewTest {

    @Test
    fun `it's checked by the payslip's own totals, as the user corrects it`() {
        val totals = PayTotals(deductions = 235_000, taxes = 150_000, funds = 85_000)
        assertEquals(
            mapOf(PayCheck.Net to 0L, PayCheck.Taxes to 0L, PayCheck.Funds to 0L),
            DRAFT.checkedBy(totals)
        )
        val wrong = DRAFT.copy(net = "7651", incomeTax = "1010", deposits = emptyList())
        assertEquals(
            mapOf(PayCheck.Net to 100L, PayCheck.Taxes to 1_000L, PayCheck.Funds to 85_000L),
            wrong.checkedBy(totals)
        )
        // The funds may be a part of what must be deducted.
        assertEquals(
            mapOf(PayCheck.Taxes to 0L),
            DRAFT.checkedBy(PayTotals(taxes = 235_000))
        )
        // Without one of the taxes their sum tells nothing.
        assertTrue(DRAFT.copy(healthTax = "").checkedBy(PayTotals(taxes = 150_000)).isEmpty())
    }

    @Test
    fun `what's missing or isn't an amount can't be saved, but a tax may be unknown`() {
        assertNotNull(DRAFT.copy(healthTax = "", deposits = emptyList()).toPayslip())
        assertNull(DRAFT.copy(healthTax = "", month = null).toPayslip())
        assertNull(DRAFT.copy(employer = " ").toPayslip())
        assertNull(DRAFT.copy(net = "").toPayslip())
        assertNull(DRAFT.copy(gross = "0").toPayslip())
        // All of it may have been taken off.
        assertEquals(0L, DRAFT.copy(net = "0").toPayslip()?.payslip?.net)
        assertNull(DRAFT.copy(net = "-1").toPayslip())
        assertNull(DRAFT.copy(incomeTax = "-").toPayslip())
        assertNull(DRAFT.copy(deposits = listOf(DepositDraft(employee = "1.2.3"))).toPayslip())
        assertEquals(-4_000L, DRAFT.copy(incomeTax = "-40").toPayslip()?.payslip?.incomeTax)
        assertTrue(DRAFT.copy(deposits = listOf(DepositDraft())).toPayslip()!!.deposits.isEmpty())
    }

    @Test
    fun `what was read becomes a draft, without a month that's still ahead`() {
        val read = ReadPayslip(
            employer = "Example Works",
            month = YearMonth.of(2027, 1),
            currency = null,
            gross = 1_000_000,
            net = null,
            incomeTax = 100_050,
            nationalInsurance = null,
            healthTax = null,
            deposits = listOf(ReadDeposit(DepositKind.Pension, "Fund", 60_000, null, 83_300)),
            totals = PayTotals()
        )
        val draft = read.toDraft("ILS", LocalDate.of(2026, 12, 15))
        assertNull(draft.month)
        assertEquals(
            listOf("10000", "", "1000.50"),
            listOf(draft.gross, draft.net, draft.incomeTax)
        )
        assertEquals(DepositDraft(DepositKind.Pension, "Fund", "600", "", "833"), draft.deposits[0])
        assertEquals(DRAFT, kept(1).toDraft())
    }

    @Test
    fun `a deposit with an amount that wasn't read is saved only once the user checked it`() {
        val read = ReadPayslip(
            employer = "Example Works",
            month = YearMonth.of(2026, 11),
            currency = "ILS",
            gross = 1_000_000,
            net = 765_000,
            incomeTax = null,
            nationalInsurance = null,
            healthTax = null,
            deposits = listOf(
                ReadDeposit(DepositKind.Pension, "Fund", 60_000, null, null, isUnclear = true),
                ReadDeposit(DepositKind.StudyFund, "", 25_000, 75_000, null)
            ),
            totals = PayTotals()
        )
        val draft = read.toDraft("ILS", LocalDate.of(2026, 12, 15))
        assertEquals(listOf(true, false), draft.deposits.map { it.isUnread })
        assertNull(draft.toPayslip())
        val [unread, other] = draft.deposits
        val typed = unread.copy(employer = "650")
        assertNull(draft.copy(deposits = listOf(typed, other)).toPayslip())
        val checked = draft.copy(deposits = listOf(typed.copy(isUnread = false), other))
        assertEquals(listOf(65_000L, 75_000L), checked.toPayslip()?.deposits?.map { it.employer })
        assertEquals(1, draft.copy(deposits = listOf(other)).toPayslip()?.deposits?.size)
    }

    @Test
    fun `of two in one month the user says whether to replace or keep both`() {
        val others = listOf(kept(4, DRAFT.copy(month = YearMonth.of(2026, 10))))
        assertEquals(null, review().toSave(others)!!.replaces)
        val same = others + kept(5)
        assertNull(review().toSave(same))
        assertEquals(5L, review().copy(replaces = 5).toSave(same)!!.replaces)
        assertEquals(null, review().copy(isAnother = true).toSave(same)!!.replaces)
        // The employer's name may have been corrected before it was saved.
        assertNull(review(DRAFT.copy(employer = "Works")).toSave(same))
        val named = DRAFT.copy(employer = "Works Ltd.", net = "7000")
        assertNull(review(named).toSave(listOf(kept(5, DRAFT.copy(employer = "works ltd")))))
        assertNotNull(review(named).toSave(same))
        assertNotNull(review(DRAFT.copy(employer = "Works", currency = "USD")).toSave(same))
        // Deleted since, or of a month that was corrected.
        assertNull(review().copy(replaces = 9).toSave(same))
        val corrected = review(DRAFT.copy(month = YearMonth.of(2026, 9))).copy(replaces = 5)
        assertNull(corrected.toSave(same)!!.replaces)
    }

    @Test
    fun `a year sums its payslips, apart from another currency's`() {
        val october = DRAFT.copy(month = YearMonth.of(2026, 10), healthTax = "")
        val years = payYears(
            listOf(
                kept(1, october),
                kept(2),
                kept(3, DRAFT.copy(currency = "USD")),
                kept(4, DRAFT.copy(month = YearMonth.of(2025, 12), deposits = emptyList()))
            )
        )
        assertEquals(
            listOf(2026 to "ILS", 2026 to "USD", 2025 to "ILS"),
            years.map { it.year to it.currency }
        )
        val year = years.first()
        assertEquals(listOf(2L, 1L), year.payslips.map { it.payslip.id })
        assertEquals(2_000_000L to 1_530_000L, year.gross to year.net)
        assertEquals(200_000L to 20_000L, year.incomeTax to year.healthTax)
        assertTrue(year.hasMissingTaxes)
        assertFalse(years.last().hasMissingTaxes)
        assertEquals(Deposited(120_000, 130_000, 166_600), year.deposited(DepositKind.Pension))
        assertNull(years.last().deposited(DepositKind.Pension))
    }

    @Test
    fun `payslips are something to back up, each with its own deposits`() {
        assertTrue(Plans(payslips = listOf(kept(1))).hasAny)
        val [one, two] = listOf(kept(1), kept(2))
        val deposits = (one.deposits + two.deposits.take(1)).mapIndexed { index, it ->
            it.copy(payslipId = if (index < one.deposits.size) 1 else 2)
        }
        val joined = withDeposits(listOf(one.payslip, two.payslip), deposits)
        assertEquals(listOf(2, 1), joined.map { it.deposits.size })
    }

    @Test
    fun `only what the user changed is lost by reading it again`() {
        assertFalse(review().isEdited)
        val replacing = review().replacing(5)
        assertTrue(replacing.isEdited)
        assertEquals(5L to false, replacing.replaces to replacing.isAnother)
        val same = review().copy(replaces = 5)
        assertFalse(same.replacing(5).isEdited)
        val another = replacing.replacing(null)
        assertTrue(another.isEdited)
        assertEquals(null to true, another.replaces to another.isAnother)
        val changed = review().changing { it.copy(net = "1") }
        assertEquals(true to "1", changed.isEdited to changed.draft.net)
    }

    @Test
    fun `taxes that come to money back agree with a total below zero`() {
        val back = DRAFT.copy(incomeTax = "-400", nationalInsurance = "20", healthTax = "10")
        assertEquals(0L, back.checkedBy(PayTotals(taxes = -37_000))[PayCheck.Taxes])
    }
}
