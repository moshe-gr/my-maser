package com.example.mymaser.finance

import com.example.mymaser.currency.RateTable
import com.example.mymaser.finance.data.BalancePoint
import com.example.mymaser.finance.data.DepositKind
import com.example.mymaser.finance.data.DocumentDetail
import com.example.mymaser.finance.data.FinanceAccess
import com.example.mymaser.finance.data.FinanceDao
import com.example.mymaser.finance.data.FundLink
import com.example.mymaser.finance.data.Holding
import com.example.mymaser.finance.data.HoldingKind
import com.example.mymaser.finance.data.LoanUpdate
import com.example.mymaser.finance.data.PayDeposit
import com.example.mymaser.finance.data.Payslip
import com.example.mymaser.finance.data.SavedBatch
import com.example.mymaser.finance.data.SavedImport
import com.example.mymaser.finance.domain.DepositSource
import com.example.mymaser.finance.domain.HoldingAbout
import com.example.mymaser.finance.domain.Money
import com.example.mymaser.finance.domain.alikeOf
import com.example.mymaser.finance.statement.StatementTable
import java.time.LocalDate
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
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
        FundLink(DepositKind.Pension, "", "work", owner, "ILS", fund)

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

    /** The payslip with this [id] again, from another employer. */
    private fun importAsOther(id: Long): SavedImport = runBlocking {
        val draft = plans().payslips.first { it.payslip.id == id }.toDraft()
        val review = StatementImport.PayslipReview(
            StatementTable(emptyList()),
            "",
            draft.copy(employer = "Other"),
            replaces = id,
            dataVersion = finance.dataVersion
        )
        dao.saveShown(review, LocalDate.now(), finance::dataVersion)!!
    }

    @Test
    fun `undoing an import gives the deposits back what was said of them`() {
        fun fill() = fillPaid(
            listOf(payslip(1, 8, "Dana"), payslip(2, 9, "Avi"), payslip(3, 10)),
            link("", 2)
        )
        fill()
        val saved = importAsOther(2)
        // It's taken for Dana's now, who has another one there as well.
        assertEquals(listOf(link("dana", 2)), finance.stored.fundLinks)
        val batch = SavedBatch(listOf(saved), finance.dataVersion)
        runBlocking { dao.takeBack(batch, finance::dataVersion) }
        assertEquals(listOf(link("", 2)), finance.stored.fundLinks)
        // What the user said since stays.
        fill()
        val again = importAsOther(2)
        keeper.linkFund(link("dana", 1))
        runBlocking { dao.takeBack(again, finance::dataVersion) }
        assertEquals(listOf(link("dana", 1)), finance.stored.fundLinks)
        // So does whose it is, once the user confirmed what it was taken for.
        fill()
        val last = importAsOther(2)
        setOwner(3, "Dana", onlyThis = true)
        runBlocking { dao.takeBack(last, finance::dataVersion) }
        assertEquals(listOf(link("dana", 2)), finance.stored.fundLinks)
        assertEquals(2L, fundsOfPayslips()[3])
    }

    @Test
    fun `what an import adds to is read in one change with saving it`() {
        fillTracks(track(1, "Dana"))
        var isInChange = false
        val watched = object : FinanceDao by dao {
            override suspend fun holdings(): List<Holding> {
                assertTrue(isInChange)
                return dao.holdings()
            }

            override suspend fun changeIf(
                isCurrent: () -> Boolean,
                change: suspend (FinanceDao) -> Boolean
            ): Boolean {
                isInChange = true
                return (isCurrent() && change(this)).also { isInChange = false }
            }
        }
        val fund = SavingDraft(
            name = "Fund",
            currency = "ILS",
            balance = "400",
            day = LocalDate.of(2026, 12, 2)
        )
        val review = StatementImport.SavingReview("", fund, dataVersion = finance.dataVersion)
        runBlocking { watched.saveShown(review, LocalDate.now(), finance::dataVersion)!! }
        assertEquals(listOf("Track 1", "Fund"), finance.stored.holdings.map { it.name })
    }

    @Test
    fun `whose a payslip is stays when an import before it is undone`() {
        listOf("Avi", "").forEach { owner ->
            fillPaid(listOf(payslip(1, 9, "Dana")))
            val saved = importAsOther(1)
            setOwner(1, owner, onlyThis = true)
            runBlocking { dao.takeBack(saved, finance::dataVersion) }
            assertEquals(payslip(1, 9, owner), finance.stored.payslips.single())
        }
    }

    @Test
    fun `what was said of the deposits stays when an import tells another employer`() {
        // The one that nothing was said of is taken for Dana's only by the other.
        fillPaid(listOf(payslip(1, 8), payslip(2, 9, "Dana")), link("dana", 2))
        val before = finance.stored
        val saved = importAsOther(2)
        assertEquals(mapOf(1L to null, 2L to "Dana"), owners())
        assertEquals(2L, fundsOfPayslips()[1])
        runBlocking { dao.takeBack(saved, finance::dataVersion) }
        assertEquals(before.fundLinks, finance.stored.fundLinks)
        assertEquals(mapOf<Long, Long?>(1L to 2, 2L to 2), fundsOfPayslips())
    }

    /** A track of one mortgage. */
    private fun track(id: Long, owner: String?) =
        Holding(id, HoldingKind.Mortgage, "Track $id", "ILS", owner = owner, partOf = "Home")

    private fun fillTracks(vararg tracks: Holding) = runBlocking {
        val balances = tracks.map { BalancePoint(it.id, LocalDate.of(2026, 12, 1), 500) }
        finance.restore(NO_FINANCES.copy(holdings = tracks.toList(), balances = balances))
    }

    private fun trackOwners() = finance.stored.holdings.associate { it.id to it.owner }

    @Test
    fun `a track that the user said is nobody's stays so when another's bank is changed`() {
        fillTracks(track(1, "Dana"), track(2, ""), track(3, null))
        val shown = plans().holdings.first { it.id == 1L }
        keeper.describeHolding(shown, HoldingAbout("Dana", "Leumi", "Home"), setOf(2, 3))
        assertEquals(mapOf(1L to "Dana", 2L to "", 3L to "Dana"), trackOwners())
        assertEquals(
            setOf<String?>("Leumi"),
            finance.stored.holdings.map { it.institution }.toSet()
        )
    }

    @Test
    fun `whose a loan is stays when an import before it is undone`() {
        fillTracks(track(1, null))
        val balance = BalancePoint(1, LocalDate.of(2026, 12, 2), 400)
        val update = LoanUpdate(track(1, null).copy(institution = "Leumi"), balance)
        val version = finance::dataVersion
        val saved = runBlocking { dao.saveLoans(listOf(update), finance.dataVersion, version)!! }
        keeper.describeHolding(track(1, null), HoldingAbout("Dana", "", "Flat"), emptySet())
        runBlocking { dao.takeBack(saved, version) }
        val holding = finance.stored.holdings.single()
        assertEquals(track(1, "Dana").copy(partOf = "Flat"), holding)
        assertEquals(500L, finance.stored.balances.single().amount)
        // The bank wasn't the import's either, as there was one.
        fillTracks(track(1, null).copy(institution = "Leumi"))
        val later = update.copy(holding = track(1, null).copy(institution = "Leumi"))
        val next = runBlocking { dao.saveLoans(listOf(later), finance.dataVersion, version)!! }
        keeper.describeHolding(later.holding, HoldingAbout("", "Other", "Home"), emptySet())
        runBlocking { dao.takeBack(next, version) }
        assertEquals("Other", finance.stored.holdings.single().institution)
    }
}
