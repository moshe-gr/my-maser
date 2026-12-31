package com.example.mymaser.finance

import com.example.mymaser.currency.RateTable
import com.example.mymaser.finance.data.BalancePoint
import com.example.mymaser.finance.data.DepositKind
import com.example.mymaser.finance.data.DocumentDetail
import com.example.mymaser.finance.data.FinanceAccess
import com.example.mymaser.finance.data.FundLink
import com.example.mymaser.finance.data.Holding
import com.example.mymaser.finance.data.HoldingKind
import com.example.mymaser.finance.data.PayDeposit
import com.example.mymaser.finance.data.Payslip
import com.example.mymaser.finance.domain.DepositSource
import com.example.mymaser.finance.domain.Money
import com.example.mymaser.finance.domain.alikeOf
import java.time.LocalDate
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

class PlanKeeperTest {
    private val finance = FakeFinance()
    private val dao get() = (finance.access.value as FinanceAccess.Ready).db.dao()
    private val keeper =
        PlanKeeper(
            finance,
            flowOf(Money(emptyList(), emptyList(), emptyList(), "ILS", RateTable(emptyList())))
        ) { change ->
            runBlocking { change(dao) }
        }

    private fun plans() = runBlocking { keeper.plans.filterNotNull().first() }

    private fun payslip(id: Long, month: Int, owner: String? = null) =
        Payslip(id, "Work", LocalDate.of(2026, month, 1), "ILS", 900, 700, owner = owner)

    private fun fill(vararg payslips: Payslip) =
        runBlocking { finance.restore(NO_FINANCES.copy(payslips = payslips.toList())) }

    private fun owners() = plans().payslips.associate { it.payslip.id to it.payslip.owner }

    private fun setOwner(id: Long, owner: String, onlyThis: Boolean) {
        val all = plans().payslips
        val payslip = all.first { it.payslip.id == id }.payslip
        keeper.setPayslipOwner(payslip, owner, alikeOf(payslip, all), onlyThis)
    }

    @Test
    fun `what a document says is shown and isn't stored`() {
        val holding = Holding(1, HoldingKind.Mortgage, "Bank · Prime", "ILS")
        runBlocking {
            finance.restore(
                NO_FINANCES.copy(
                    holdings = listOf(holding),
                    balances = listOf(BalancePoint(1, LocalDate.of(2026, 12, 1), 500)),
                    documentDetails =
                        listOf(DocumentDetail(holdingId = 1, field = "mortgage", value = "Home"))
                )
            )
        }
        assertEquals(
            holding.copy(institution = "Bank", partOf = "Home"),
            plans().holdings.single()
        )
        assertEquals(listOf(holding), finance.stored.holdings)
    }

    @Test
    fun `whose the pay is goes for the employer's other payslips, and for later ones`() {
        fill(payslip(1, 10), payslip(2, 11))
        setOwner(1, "Dana", onlyThis = false)
        assertEquals(mapOf(1L to "Dana", 2L to "Dana"), owners())
        val later = finance.stored.payslips + payslip(3, 12)
        fill(*later.toTypedArray())
        assertEquals("Dana", owners()[3])
        // And back.
        setOwner(3, "", onlyThis = false)
        assertEquals(mapOf(1L to null, 2L to null, 3L to null), owners())
    }

    @Test
    fun `one payslip's person leaves the others as they were`() {
        fill(payslip(1, 10), payslip(2, 11))
        setOwner(1, "Dana", onlyThis = true)
        assertEquals(mapOf(1L to "Dana", 2L to null), owners())

        fill(payslip(1, 10, "Dana"), payslip(2, 11), payslip(3, 11))
        setOwner(3, "Avi", onlyThis = true)
        assertEquals(mapOf(1L to "Dana", 2L to "Dana", 3L to "Avi"), owners())
    }

    /** Two funds without a name in common with the deposits, so only the user's word tells. */
    private val funds = listOf(1L, 2L).map { Holding(it, HoldingKind.Pension, "Fund $it", "ILS") }

    /** With a deposit in each of [payslips], and what the user said of them. */
    private fun fillPaid(payslips: List<Payslip>, vararg links: FundLink) = runBlocking {
        finance.restore(
            NO_FINANCES.copy(
                holdings = funds,
                balances = funds.map { BalancePoint(it.id, LocalDate.of(2026, 12, 1), 500) },
                payslips = payslips,
                payDeposits = payslips.map {
                    PayDeposit(it.id, it.id, DepositKind.Pension, "", 10, 20, 5)
                },
                fundLinks = links.toList()
            )
        )
    }

    private fun link(owner: String, fund: Long?) =
        FundLink(DepositKind.Pension, "", "work", owner, fund)

    /** The fund that each payslip's deposit goes into, by the payslip's id. */
    private fun fundsOfPayslips() = plans().let { plans ->
        plans.payslips.associate { [payslip, deposits] ->
            payslip.id to plans.fundOf(DepositSource(payslip, deposits.single()))?.id
        }
    }

    @Test
    fun `what was said of the deposits stays when their person is set, renamed or cleared`() {
        fillPaid(listOf(payslip(1, 10), payslip(2, 11)), link("", 2))
        listOf("Dana", "Dana Levi", "", "Dana").forEach { owner ->
            setOwner(1, owner, onlyThis = false)
            assertEquals(owner, mapOf<Long, Long?>(1L to 2, 2L to 2), fundsOfPayslips())
            assertEquals(listOf(link(owner.lowercase(), 2)), finance.stored.fundLinks)
        }
        // So does that they go into none of those here.
        fillPaid(listOf(payslip(1, 10, "Dana")), link("dana", null))
        setOwner(1, "Dana Levi", onlyThis = true)
        assertEquals(listOf(link("dana levi", null)), finance.stored.fundLinks)
    }

    @Test
    fun `what was said of the deposits stays with those that are left when one is another's`() {
        fillPaid(listOf(payslip(1, 10), payslip(2, 11), payslip(3, 11)), link("", 2))
        setOwner(3, "Avi", onlyThis = true)
        assertEquals(mapOf(1L to 2L, 2L to 2L, 3L to null), fundsOfPayslips())
        // Once the others have a person too, it's of theirs.
        setOwner(1, "Dana", onlyThis = false)
        assertEquals(mapOf(1L to 2L, 2L to 2L, 3L to null), fundsOfPayslips())
        assertEquals(listOf(link("dana", 2)), finance.stored.fundLinks)
    }

    @Test
    fun `what was said of a person's deposits goes before what comes with others`() {
        fillPaid(
            listOf(payslip(1, 10, "Dana"), payslip(2, 11, "Avi")),
            link("dana", 1),
            link("avi", 2)
        )
        setOwner(2, "Dana", onlyThis = false)
        assertEquals(mapOf<Long, Long?>(1L to 1, 2L to 1), fundsOfPayslips())
    }

    @Test
    fun `what was said of the deposits stays when a deleted payslip tells whose they are`() {
        // With Avi's gone, the one that nothing was said of is taken for Dana's.
        fillPaid(
            listOf(payslip(1, 9, "Dana"), payslip(2, 10, "Avi"), payslip(3, 11)),
            link("", 2)
        )
        keeper.deletePayslip(2)
        assertEquals("Dana", owners()[3])
        assertEquals(2L, fundsOfPayslips()[3])
    }
}
