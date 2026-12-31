package com.example.mymaser.finance

import com.example.mymaser.currency.RateTable
import com.example.mymaser.finance.data.BalancePoint
import com.example.mymaser.finance.data.DepositKind
import com.example.mymaser.finance.data.DocumentDetail
import com.example.mymaser.finance.data.Holding
import com.example.mymaser.finance.data.HoldingKind
import com.example.mymaser.finance.data.LoanDetails
import com.example.mymaser.finance.data.LoanTerms
import com.example.mymaser.finance.data.PayDeposit
import com.example.mymaser.finance.data.Payslip
import com.example.mymaser.finance.data.PayslipWithDeposits
import com.example.mymaser.finance.domain.DivideBy
import com.example.mymaser.finance.domain.HoldingAbout
import com.example.mymaser.finance.domain.LoanOrder
import com.example.mymaser.finance.domain.Money
import com.example.mymaser.finance.domain.PayYear
import com.example.mymaser.finance.domain.Plans
import com.example.mymaser.finance.domain.SavingOrder
import com.example.mymaser.finance.domain.aboutChanges
import com.example.mymaser.finance.domain.alikeOf
import com.example.mymaser.finance.domain.besides
import com.example.mymaser.finance.domain.depositsByEmployer
import com.example.mymaser.finance.domain.described
import com.example.mymaser.finance.domain.divide
import com.example.mymaser.finance.domain.inOrder
import com.example.mymaser.finance.domain.loanOutlooks
import com.example.mymaser.finance.domain.mortgage
import com.example.mymaser.finance.domain.namesOf
import com.example.mymaser.finance.domain.netWorthNow
import com.example.mymaser.finance.domain.savingOutlooks
import com.example.mymaser.finance.domain.totalOf
import com.example.mymaser.finance.domain.withOwners
import com.example.mymaser.finance.domain.worthOf
import com.example.mymaser.gui.finance.loanDivisions
import com.example.mymaser.gui.finance.savingDivisions
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private val TODAY = LocalDate.of(2026, 12, 15)

class GroupingTest {

    private val money = Money(emptyList(), emptyList(), emptyList(), "ILS", RateTable(emptyList()))

    private fun loan(
        id: Long,
        owner: String? = null,
        bank: String? = null,
        partOf: String? = null,
        kind: HoldingKind = HoldingKind.Mortgage,
        currency: String = "ILS"
    ) = Holding(id, kind, "Loan $id", currency, null, owner, bank, partOf)

    /** Each owes or is worth its own id in thousands. */
    private fun plans(vararg holdings: Holding) = Plans(
        worth = worthOf(
            emptyList(),
            emptyList(),
            holdings.toList(),
            holdings.map { BalancePoint(it.id, TODAY, it.id * 1_000) },
            TODAY
        )
    )

    private fun payslip(id: Long, employer: String, owner: String? = null) =
        Payslip(id, employer, LocalDate.of(2026, 11, 1), "ILS", 900, 700, owner = owner)

    @Test
    fun `the largest comes first and those without a name last, each with its part of all`() {
        val items = listOf("a" to 10L, null to 50L, "B" to 30L, " A " to 10L)
        val [first, second, third] = divide(items, { it.first }) { it.second }
        assertEquals(listOf("B", "a", null), listOf(first, second, third).map { it.name })
        assertEquals(listOf(30L, 20L, 50L), listOf(first, second, third).map { it.amount })
        assertEquals(0.3, first.share!!, 1e-9)
        assertEquals(1.0, listOf(first, second, third).sumOf { it.share!! }, 1e-9)
    }

    @Test
    fun `without a rate nothing's part of all is known, and the amount doesn't pass for all`() {
        val items = listOf("a" to 10L, "a" to null, "b" to 5L)
        val divisions = divide(items, { it.first }) { it.second }
        assertEquals(listOf(10L to 1, 5L to 0), divisions.map { it.amount to it.unconverted })
        assertTrue(divisions.all { it.share == null })
        // Of the only one there's no need to say that it's all.
        assertNull(divide(listOf("a" to 10L), { it.first }) { it.second }.single().share)
    }

    @Test
    fun `however loans are divided they come to what the page says is owed`() {
        val loans = loanOutlooks(
            plans(
                loan(1, "Dana", "Leumi", "Home"),
                loan(2, "dana", "Leumi"),
                loan(3, "Avi", kind = HoldingKind.Loan),
                loan(4, kind = HoldingKind.Loan, currency = "USD")
            ),
            TODAY
        )
        val total = totalOf(loans, TODAY, money::convert)
        assertEquals(1, total.unconverted)
        (DivideBy.entries.minus(DivideBy.Employer) + null).forEach { by ->
            val divisions = loanDivisions(loans, by, money, TODAY)
            assertEquals("$by", total.owed, divisions.sumOf { it.amount })
            assertEquals("$by", total.unconverted, divisions.sumOf { it.unconverted })
            assertEquals("$by", loans.size, divisions.sumOf { it.items.size })
        }
        // A track without a mortgage's name is with the others of its bank.
        assertEquals(
            listOf("Leumi", "Home", null),
            loanDivisions(loans, DivideBy.Mortgage, money, TODAY).map { it.name }
        )
    }

    @Test
    fun `however savings are divided they come to the page's total`() {
        val plans = plans(
            loan(1, "Dana", "Fund house", kind = HoldingKind.Pension),
            loan(2, "Avi", "Fund house", kind = HoldingKind.StudyFund),
            loan(3, kind = HoldingKind.Pension)
        )
        val savings = savingOutlooks(plans.worth, TODAY)
        val total = netWorthNow(savings.map { it.worth }, TODAY, money::convert).total
        assertEquals(6_000L, total)
        listOf(null, DivideBy.Owner, DivideBy.Institution).forEach { by ->
            val divisions = savingDivisions(savings, by, money, TODAY)
            assertEquals("$by", total, divisions.sumOf { it.amount })
        }
        assertEquals(
            listOf(4_000L, 2_000L),
            savingDivisions(savings, null, money, TODAY).map { it.amount }
        )
    }

    @Test
    fun `pay of each employer comes to the year's`() {
        val slips = listOf(payslip(1, "Work"), payslip(2, "WORK"), payslip(3, "Other", "Avi"))
            .map { PayslipWithDeposits(it, emptyList()) }
        val year = PayYear(2026, "ILS", slips)
        val divisions = year.dividedBy { it.employer }
        assertEquals(
            listOf("Work" to 1_800L, "Other" to 900L),
            divisions.map { it.name to it.amount }
        )
        assertEquals(year.gross, divisions.sumOf { it.amount })
        assertEquals(listOf("Avi", null), year.dividedBy { it.owner }.map { it.name })
    }

    @Test
    fun `deposits of the last year are divided by employer`() {
        fun slip(employer: String, month: String, vararg amounts: Long) = PayslipWithDeposits(
            payslip(0, employer).copy(month = LocalDate.parse(month)),
            amounts.map { PayDeposit(0, 0, DepositKind.Pension, "", it, 0, 0) }
        )
        val divisions = depositsByEmployer(
            listOf(
                slip("Work", "2026-11-01", 10, 5),
                slip("Work", "2025-11-01", 100),
                slip("Other", "2026-01-01", 40),
                slip("None", "2026-01-01")
            ),
            TODAY,
            money::convert
        )
        assertEquals(listOf("Other" to 40L, "Work" to 15L), divisions.map { it.name to it.amount })
    }

    @Test
    fun `the bank is known by an imported name, unless the user says otherwise`() {
        fun bankOf(name: String, said: String? = null) =
            listOf(loan(1, bank = said).copy(name = name)).described(emptyList()).single()
                .institution
        assertEquals("Example Bank", bankOf("Example Bank · Prime"))
        assertEquals("Leumi", bankOf("Leumi loan"))
        assertNull(bankOf("Car"))
        assertEquals("Other", bankOf("Example Bank · Prime", "Other"))
        assertNull(bankOf("Example Bank · Prime", ""))
    }

    @Test
    fun `the mortgage is known by a document, unless the user says otherwise`() {
        val said = DocumentDetail(holdingId = 1, field = "mortgage", value = "Home")

        fun mortgageOf(partOf: String?) =
            listOf(loan(1, bank = "Leumi", partOf = partOf)).described(listOf(said)).single()
                .mortgage
        assertEquals("Home", mortgageOf(null))
        assertEquals("Flat", mortgageOf("Flat"))
        assertEquals("Leumi", mortgageOf(""))
        // A loan isn't of a mortgage by being from the same bank.
        assertNull(loan(1, bank = "Leumi", kind = HoldingKind.Loan).mortgage)
    }

    @Test
    fun `the other tracks are those of the same mortgage`() {
        val track = loan(1, bank = "Leumi", partOf = "Home")
        val plans = plans(
            track,
            loan(2, partOf = "home"),
            loan(3, bank = "Leumi"),
            loan(4, partOf = "Home", kind = HoldingKind.Savings)
        )
        assertEquals(listOf(2L), plans.besides(track).map { it.id })
        assertTrue(plans.besides(loan(5)).isEmpty())
    }

    /** What saving the form of [holding] stores, with its fields as they were but for the change. */
    private fun Plans.saved(
        holding: Holding,
        isOfAll: Boolean = true,
        stored: Map<Long, Holding> = emptyMap(),
        change: (HoldingAbout) -> HoldingAbout = { it }
    ) = aboutChanges(
        holding,
        change(
            HoldingAbout(
                holding.owner.orEmpty(),
                holding.institution.orEmpty(),
                holding.partOf.orEmpty()
            )
        ),
        // Stored, a person that the user cleared is empty.
        if (isOfAll) besides(holding).map { stored[it.id] ?: it } else emptyList()
    )

    @Test
    fun `only what was changed in the form is the user's word`() {
        val track = loan(1, "Dana", "Leumi", "Home")
        val plans = plans(track, loan(2, "Dana", "Leumi", "Home"))
        assertEquals(emptyMap<Long, HoldingAbout>(), plans.saved(track))
        // A space isn't a change, and what's cleared is none.
        assertEquals(
            mapOf(1L to HoldingAbout(institution = "")),
            plans.saved(track, isOfAll = false) { it.copy(owner = " Dana ", institution = " ") }
        )
        assertEquals(
            listOf(1L, 2L).associateWith { HoldingAbout(owner = "Avi", partOf = "Flat") },
            plans.saved(track) { it.copy(owner = "Avi", partOf = "Flat") }
        )
    }

    @Test
    fun `a person who wasn't changed goes only to tracks that have none`() {
        val track = loan(1, "Dana", "Leumi", "Home")
        val avis = loan(2, "Avi", "Leumi", "Home")
        val nobodys = loan(3, bank = "Leumi", partOf = "Home")
        val plans = plans(track, avis, nobodys)
        assertEquals(
            mapOf(
                1L to HoldingAbout(institution = "Other"),
                2L to HoldingAbout(institution = "Other"),
                3L to HoldingAbout(owner = "Dana", institution = "Other")
            ),
            plans.saved(track) { it.copy(institution = "Other") }
        )
        assertEquals(mapOf(3L to HoldingAbout(owner = "Dana")), plans.saved(track))
        assertEquals(emptyMap<Long, HoldingAbout>(), plans.saved(track, isOfAll = false))
        // The user said that it's nobody's.
        val cleared = mapOf(3L to nobodys.copy(owner = ""))
        assertEquals(emptyMap<Long, HoldingAbout>(), plans.saved(track, stored = cleared))
        // One without a person doesn't take the others' from them.
        assertEquals(emptyMap<Long, HoldingAbout>(), plans.saved(nobodys))
    }

    @Test
    fun `a person is known of the employer's other payslips, until two work there`() {
        fun ownersOf(vararg owners: String?) =
            withOwners(owners.mapIndexed { at, it -> payslip(at + 1L, "Work", it) })
                .map { it.owner }
        assertEquals(listOf("Dana", "Dana"), ownersOf("Dana", null))
        assertEquals(listOf("Dana", "Avi", null), ownersOf("Dana", "Avi", null))
        // The user said that only the first one is Dana's.
        assertEquals(listOf("Dana", null, null), ownersOf("Dana", "", null))
        assertEquals(
            listOf("Dana", null),
            withOwners(listOf(payslip(1, "Work", "Dana"), payslip(2, "Other"))).map { it.owner }
        )
    }

    @Test
    fun `payslips are alike by employer and person`() {
        val slips = listOf(
            payslip(1, "Work", "Dana"),
            payslip(2, "WORK", "dana"),
            payslip(3, "Work", "Avi"),
            payslip(4, "Other", "Dana")
        )
        val all = slips.map { PayslipWithDeposits(it, emptyList()) }
        assertEquals(setOf(2L), alikeOf(slips.first(), all))
        assertEquals(emptySet<Long>(), alikeOf(slips.last(), all))
    }

    @Test
    fun `a name is offered once`() {
        assertEquals(listOf("Avi", "Dana"), namesOf(listOf("Dana", null, " dana", "", "Avi")))
    }

    @Test
    fun `loans are sorted, and what isn't known comes last`() {
        val plans = plans(loan(1), loan(2), loan(3)).copy(
            loanTerms = listOf(LoanTerms(1, 100, 5_000), LoanTerms(2, 1_900, 3_000)),
            loanDetails = listOf(LoanDetails(2, lastDay = LocalDate.of(2027, 2, 1)))
        )
        val loans = loanOutlooks(plans, TODAY)

        fun ids(order: LoanOrder) = loans.inOrder(order) { it.owed }.map { it.holding.id }
        assertEquals(listOf(3L, 2L, 1L), ids(LoanOrder.Amount))
        assertEquals(listOf(1L, 2L, 3L), ids(LoanOrder.Interest))
        assertEquals(3L, ids(LoanOrder.LastDay).last())
        assertEquals(3L, ids(LoanOrder.NextPayment).last())
    }

    @Test
    fun `savings are sorted by what they gained too`() {
        val funds = listOf(1L, 2L, 3L).map { loan(it, kind = HoldingKind.Pension) }
        val balances = listOf(
            BalancePoint(1, TODAY.minusMonths(2), 100),
            BalancePoint(1, TODAY, 500),
            BalancePoint(2, TODAY.minusMonths(2), 900),
            BalancePoint(2, TODAY, 1_000),
            BalancePoint(3, TODAY, 5_000)
        )
        val savings = savingOutlooks(
            worthOf(emptyList(), emptyList(), funds, balances, TODAY),
            TODAY
        )

        fun ids(order: SavingOrder) = savings.inOrder(order) { _, it -> it }.map { it.holding.id }
        assertEquals(listOf(3L, 2L, 1L), ids(SavingOrder.Amount))
        assertEquals(listOf(1L, 2L, 3L), ids(SavingOrder.Change))
    }
}
