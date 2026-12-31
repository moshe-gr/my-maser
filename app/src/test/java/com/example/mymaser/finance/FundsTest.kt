package com.example.mymaser.finance

import com.example.mymaser.finance.data.BalancePoint
import com.example.mymaser.finance.data.DepositKind
import com.example.mymaser.finance.data.FundLink
import com.example.mymaser.finance.data.Holding
import com.example.mymaser.finance.data.HoldingKind
import com.example.mymaser.finance.data.PayDeposit
import com.example.mymaser.finance.data.Payslip
import com.example.mymaser.finance.data.PayslipWithDeposits
import com.example.mymaser.finance.domain.DepositSource
import com.example.mymaser.finance.domain.Plans
import com.example.mymaser.finance.domain.fundsOf
import com.example.mymaser.finance.domain.paymentsOf
import com.example.mymaser.finance.domain.sourcesFor
import com.example.mymaser.finance.domain.worthOf
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

private val TODAY = LocalDate.of(2026, 12, 15)

class FundsTest {

    private fun slip(
        fund: String = "",
        month: Int = 11,
        employer: String = "Work",
        owner: String? = null,
        currency: String = "ILS"
    ) = PayslipWithDeposits(
        Payslip(
            month.toLong(),
            employer,
            LocalDate.of(2026, month, 1),
            currency,
            900,
            700,
            owner = owner
        ),
        listOf(PayDeposit(0, month.toLong(), DepositKind.Pension, fund, 10, 20, 5))
    )

    private fun fund(
        id: Long,
        name: String,
        company: String? = null,
        owner: String? = null,
        kind: HoldingKind = HoldingKind.Pension
    ) = Holding(id, kind, name, "ILS", null, owner, company)

    private val PayslipWithDeposits.source get() = DepositSource(payslip, deposits.single())

    private fun fundOf(
        slip: PayslipWithDeposits,
        vararg funds: Holding,
        others: List<PayslipWithDeposits> = emptyList(),
        links: List<FundLink> = emptyList()
    ): Long? = fundsOf(others + slip, funds.toList(), links)[slip.source]

    @Test
    fun `a fund is known by its name or its company`() {
        val funds = arrayOf(fund(1, "Alpha Pension"), fund(2, "My pension", "Beta"))
        assertEquals(1L, fundOf(slip("alpha"), *funds))
        assertEquals(2L, fundOf(slip("Beta Pension Ltd."), *funds))
        assertNull(fundOf(slip("Gamma"), *funds))
        assertNull(fundOf(slip(""), *funds))
        // Both may be the one.
        assertNull(fundOf(slip("Alpha"), funds[0], fund(3, "Alpha Extra")))
    }

    @Test
    fun `the only fund there may be is the one`() {
        val only = fund(1, "My pension")
        assertEquals(1L, fundOf(slip(), only, fund(2, "Study", kind = HoldingKind.StudyFund)))
        assertEquals(1L, fundOf(slip("Gamma"), only))
        // Another job, after the first one.
        val before = slip(month = 5, employer = "Former")
        assertEquals(1L, fundOf(slip(), only, others = listOf(before)))
    }

    @Test
    fun `one fund isn't taken to be of all when there are likely two`() {
        val only = fund(1, "My pension")
        assertNull(fundOf(slip("Gamma"), only, others = listOf(slip("Delta", month = 5))))
        // Two jobs at once.
        assertNull(fundOf(slip(), only, others = listOf(slip(employer = "Other"))))
    }

    @Test
    fun `a fund isn't another person's, nor in another currency`() {
        assertNull(fundOf(slip(owner = "Avi"), fund(1, "Fund", owner = "Dana")))
        assertEquals(1L, fundOf(slip(owner = "dana"), fund(1, "Fund", owner = "Dana")))
        assertNull(fundOf(slip(currency = "USD"), fund(1, "Fund")))
        assertEquals(
            2L,
            fundOf(
                slip(owner = "Avi"),
                fund(1, "One", owner = "Dana"),
                fund(2, "Two", owner = "Avi")
            )
        )
    }

    @Test
    fun `a name that only says what kind of fund it is tells nothing`() {
        val funds = arrayOf(fund(1, "פנסיה", "מגדל"), fund(2, "קרן ותיקה", "מנורה"))
        assertNull(fundOf(slip("הראל פנסיה"), *funds))
        assertEquals(1L, fundOf(slip("מגדל פנסיה"), *funds))
        assertNull(fundOf(slip("Gamma Pension Fund"), fund(1, "Pension fund"), fund(2, "Beta")))
        // Nor does one in a payslip, unless a fund is called just that.
        assertNull(fundOf(slip("Pension"), fund(1, "Alpha Pension"), fund(2, "Beta")))
        assertEquals(1L, fundOf(slip("Pension"), fund(1, "Pension"), fund(2, "Beta")))
    }

    @Test
    fun `the user's word on deposits in one currency isn't of those in another`() {
        val dollars = fund(1, "One").copy(currency = "USD")
        val funds = arrayOf(dollars, fund(2, "Two"), fund(3, "Three"))
        val shekels = slip()
        val links = listOf(shekels.source.linkedTo(2), slip(currency = "USD").source.linkedTo(null))
        assertEquals(2, links.distinctBy { it.copy(holdingId = null) }.size)
        assertEquals(2L, fundOf(shekels, *funds, links = links))
        assertNull(fundOf(slip(currency = "USD"), *funds, links = links))
    }

    @Test
    fun `the user's word on one person's deposits isn't of another's`() {
        val funds = arrayOf(fund(1, "One"), fund(2, "Two"))
        val nobodys = slip()
        val avis = slip(owner = "Avi")
        val links = listOf(nobodys.source.linkedTo(2))
        assertEquals(2L, fundOf(nobodys, *funds, others = listOf(avis), links = links))
        assertNull(fundOf(avis, *funds, others = listOf(nobodys), links = links))
    }

    @Test
    fun `the user's word goes before a name`() {
        val funds = arrayOf(fund(1, "Alpha"), fund(2, "Beta"))
        val slip = slip("Alpha")
        assertEquals(2L, fundOf(slip, *funds, links = listOf(slip.source.linkedTo(2))))
        assertNull(fundOf(slip, *funds, links = listOf(slip.source.linkedTo(null))))
        val owned = slip("Alpha", owner = "Dana")
        assertEquals(2L, fundOf(owned, *funds, links = listOf(owned.source.linkedTo(2))))
        // Of a fund that turned out to be another person's.
        val other = arrayOf(funds[0], funds[1].copy(owner = "Avi"))
        assertEquals(1L, fundOf(owned, *other, links = listOf(owned.source.linkedTo(2))))
    }

    @Test
    fun `a page of a fund asks about all that may go into it, and lists what does`() {
        val fund = fund(1, "Alpha", company = "Alpha House", owner = "Dana")
        val plans = Plans(
            worth = worthOf(
                emptyList(),
                emptyList(),
                listOf(fund, fund(2, "Beta")),
                listOf(BalancePoint(1, TODAY, 5), BalancePoint(2, TODAY, 5)),
                TODAY
            ),
            payslips = listOf(slip("Alpha", 10), slip("Alpha", 11), slip("Gamma", 9))
        )
        val [known, unknown] = plans.sourcesFor(fund)
        assertEquals(1L to 11, known.holding?.id to known.month.monthValue)
        assertEquals("Gamma" to null, unknown.fund to unknown.holding)
        assertEquals(35L, unknown.amount)

        val payments = paymentsOf(plans, TODAY)
        assertEquals(listOf(null, 1L, 1L), payments.map { it.holdingId })
        assertEquals("Dana" to "Alpha House", payments.last().let { it.owner to it.institution })
    }
}
