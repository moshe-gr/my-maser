package com.example.mymaser.finance

import com.example.mymaser.finance.data.Account
import com.example.mymaser.finance.data.FinanceSnapshot
import com.example.mymaser.finance.data.ShopRule
import com.example.mymaser.finance.data.Statement
import com.example.mymaser.finance.data.Txn
import com.example.mymaser.finance.domain.Category
import com.example.mymaser.finance.domain.SortedTxn
import com.example.mymaser.finance.domain.ruleKey
import com.example.mymaser.finance.domain.sortTxns
import com.example.mymaser.finance.statement.MASK
import com.example.mymaser.finance.statement.StatementKind
import com.example.mymaser.history.History
import com.example.mymaser.preferences.MaserBasis
import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private val ZONE = ZoneId.of("Asia/Jerusalem")
private val TODAY = LocalDate.of(2026, 12, 20)
private val DAY = LocalDate.of(2026, 12, 9)
private val BANK_ACCOUNT =
    Account(id = 1, kind = StatementKind.Bank, name = "Bank", currency = "ILS")

/** All of it invented. */
class MaserGapsTest {

    private var lastId = 0

    private fun txn(
        amount: Long,
        category: Category?,
        day: LocalDate = DAY,
        kind: StatementKind = StatementKind.Bank,
        description: String = "לדוגמה"
    ) = SortedTxn(
        Txn(
            id = (++lastId).toLong(),
            accountId = 1,
            statementId = 1,
            day = day,
            amount = amount,
            currency = "ILS",
            description = description
        ),
        kind,
        category
    )

    private fun entry(
        amount: Double,
        isDonation: Boolean,
        day: LocalDate = DAY,
        name: String = "Name"
    ) = History(
        id = ++lastId,
        timeStamp = day.atTime(12, 0).atZone(ZONE).toInstant().toEpochMilli(),
        name = name,
        amount = amount,
        isDonation = isDonation,
        maserPercentage = 10f,
        currency = "ILS"
    )

    private val old = entry(1.0, isDonation = true, day = DAY.minusMonths(6))

    private fun gaps(
        txns: List<SortedTxn>,
        vararg history: History,
        basis: MaserBasis = MaserBasis.Net
    ) = findMaserGaps(txns, history.toList() + old, basis, TODAY, ZONE)

    @Test
    fun `income and donations that aren't in the records are found, and nothing else`() {
        val salary = txn(900_000, Category.Salary)
        val donation = txn(-18_000, Category.Donations, kind = StatementKind.Card)
        val unknown = txn(5_000, null)
        val gaps = gaps(
            listOf(
                salary,
                donation,
                unknown,
                txn(-5_000, Category.Groceries),
                txn(5_000, Category.Transfer).copy(isDecided = true),
                txn(5_000, Category.Transfer).copy(isBetweenOwn = true),
                txn(-5_000, Category.Transfer),
                txn(5_000, Category.LoanReceived),
                txn(18_000, Category.Donations, kind = StatementKind.Card),
                txn(5_000, Category.Benefits, day = TODAY.plusDays(1)),
                txn(5_000, Category.Benefits, day = DAY.minusMonths(7))
            )
        )
        assertEquals(listOf(salary, donation, unknown), gaps.missing)
        assertEquals(2, gaps.incomes)
        assertEquals(1, gaps.donations)
    }

    @Test
    fun `a transfer that came in may be income, so it's asked about and not ticked as sure`() {
        val transfer = txn(290_000, Category.Transfer, description = "העברה דיגיטל")
        val gaps = gaps(listOf(transfer))
        assertEquals(listOf(transfer), gaps.missing)
        assertEquals(1 to 0, gaps.incomes to gaps.donations)
        val review =
            toReview(gaps.missing, emptyList(), emptyMap(), emptyList(), TODAY.atStartOfDay(ZONE))
                .single()
        assertTrue(review.isUnsure)
        assertEquals(false to 2_900.0, review.entry.isDonation to review.entry.amount)
    }

    @Test
    fun `one that's written down is known by its amount and day, whatever its name`() {
        val salary = txn(900_050, Category.Salary)
        val donation = txn(-18_000, Category.Donations)
        val gaps = gaps(
            listOf(salary, donation),
            entry(9_000.5, isDonation = false, day = DAY.minusDays(9)),
            entry(180.0, isDonation = true, day = DAY.minusDays(2))
        )
        assertEquals(emptyList<SortedTxn>(), gaps.missing)
        assertEquals(setOf(salary.txn.id, donation.txn.id), gaps.recorded)
    }

    @Test
    fun `one entry stands for one transaction, the nearest`() {
        val first = txn(-18_000, Category.Donations, day = DAY.minusDays(3))
        val second = txn(-18_000, Category.Donations)
        val gaps = gaps(listOf(first, second), entry(180.0, isDonation = true))
        assertEquals(listOf(first), gaps.missing)
        // An income of the same amount is something else.
        assertEquals(2, gaps(listOf(first, second), entry(180.0, false)).missing.size)
    }

    @Test
    fun `what the user decided isn't suggested again`() {
        // Its amount was corrected in the records since.
        val entry = entry(47.0, isDonation = false)
        val added = txn(5_000, null).let { it.copy(txn = it.txn.copy(maserEntry = entry.id)) }
        val ignored = txn(5_000, null).let { it.copy(txn = it.txn.copy(isNotMaser = true)) }
        assertEquals(
            MaserGaps(recorded = setOf(added.txn.id), entries = setOf(entry.id)),
            gaps(listOf(added, ignored), entry)
        )
        // Deleted there: it isn't said to be recorded, nor suggested against the user's will.
        assertEquals(MaserGaps(), gaps(listOf(added, ignored)))
    }

    @Test
    fun `what was decided about the bank's line goes for the card's`() {
        val accounts = listOf(
            Account(1, StatementKind.Bank, "Bank", "1111", "ILS"),
            Account(2, StatementKind.Card, "Card", "3333", "ILS")
        )
        val bank = txn(-18_000, null, day = DAY.plusDays(2), description = "יד שרה").txn
        val card = txn(-18_000, null, description = "יד שרה").txn
            .copy(accountId = 2, chargeDay = DAY.plusDays(1))
        val entry = entry(180.0, isDonation = true, day = DAY.plusDays(2))

        fun gapsOf(vararg txns: Txn) =
            gaps(sortTxns(accounts, emptyList(), txns.toList(), emptyList()), entry)
        val added = gapsOf(bank.copy(maserEntry = entry.id), card)
        assertEquals(MaserGaps(recorded = setOf(card.id), entries = setOf(entry.id)), added)

        // The entry is for another, so it doesn't tell of this one.
        val other = card.copy(id = 1_000, description = "עזר מציון", maserEntry = entry.id)
        val ignored = gapsOf(bank.copy(isNotMaser = true), card, other)
        assertEquals(emptyList<SortedTxn>(), ignored.missing)
        // Each was added, as before the two were known to be one: neither entry is free.
        val second = entry(180.0, isDonation = true)
        val twice = sortTxns(
            accounts,
            emptyList(),
            listOf(bank.copy(maserEntry = entry.id), card.copy(maserEntry = second.id)),
            emptyList()
        )
        assertEquals(setOf(entry.id, second.id), gaps(twice, entry, second).entries)
    }

    @Test
    fun `later installments go by the entry added for the first`() {
        val bought = LocalDate.of(2026, 10, 20)
        val [first, second] = (1..2).map { number ->
            txn(-10_000, Category.Donations, day = bought, kind = StatementKind.Card).let {
                it.copy(
                    txn = it.txn.copy(installment = number, installments = 12),
                    countedOn = LocalDate.of(2026, 10 + number, 10)
                )
            }
        }
        val entry = entry(1_200.0, isDonation = true, day = first.countedOn)
        val linked = first.copy(txn = first.txn.copy(maserEntry = entry.id))
        assertEquals(emptyList<SortedTxn>(), gaps(listOf(linked, second), entry).missing)
        // Nor does it matter whose statement was imported first, or who wrote the entry.
        assertEquals(emptyList<SortedTxn>(), gaps(listOf(second, first), entry).missing)
        // Another such donation of that day isn't the one the entry was added for.
        val other = first.copy(txn = first.txn.copy(id = 1_000))
        assertEquals(listOf(other), gaps(listOf(other, linked, second), entry).missing)
        // An entry for one of them says nothing of the next.
        val one = entry(100.0, isDonation = true, day = first.countedOn)
        assertEquals(listOf(second), gaps(listOf(first, second), one).missing)
    }

    @Test
    fun `a restored link is kept only to an entry that may be its own`() {
        val added = txn(-18_000, Category.Donations).txn.copy(maserEntry = 50)
        val salary = txn(900_000, Category.Salary).txn.copy(maserEntry = 50)
        val installment = txn(-10_000, Category.Donations).txn.copy(
            day = DAY.minusMonths(1),
            installment = 2,
            installments = 12,
            maserEntry = 50
        )
        val statement = Statement(
            id = 1,
            accountId = 1,
            firstDay = DAY.minusMonths(1),
            lastDay = DAY,
            documentHash = "",
            importedOn = DAY
        )

        fun backupOf(txn: Txn) = FinanceSnapshot(
            listOf(BANK_ACCOUNT),
            listOf(statement),
            listOf(txn),
            layouts = emptyList(),
            rules = emptyList(),
            budgets = emptyList(),
            goals = emptyList(),
            holdings = emptyList(),
            balances = emptyList(),
            loanTerms = emptyList()
        )

        fun isKept(txn: Txn, vararg history: History): Boolean {
            val [restored] =
                withoutLostEntries(backupOf(txn), history.toList(), ZONE).txns
            assertEquals(txn.copy(maserEntry = restored.maserEntry), restored)
            return restored.maserEntry != null
        }
        val donation = entry(180.0, isDonation = true, day = DAY.minusDays(2)).copy(id = 50)
        assertTrue(isKept(added, donation))
        // Corrected since, or in the currency the card was charged for.
        assertTrue(isKept(added, donation.copy(amount = 200.0)))
        val dollars = added.copy(originalAmount = 5_000, originalCurrency = "USD")
        assertTrue(isKept(dollars, donation.copy(amount = 50.0, currency = "USD")))
        assertTrue(isKept(salary, entry(12_000.0, isDonation = false).copy(id = 50)))
        assertTrue(isKept(installment, entry(1_200.0, isDonation = true).copy(id = 50)))
        assertFalse(isKept(added.copy(maserEntry = null, isNotMaser = true)))

        assertFalse(isKept(added))
        assertFalse(isKept(added, donation.copy(id = 51)))
        assertFalse(isKept(added, donation.copy(isDonation = false)))
        assertFalse(isKept(added, donation.copy(currency = "USD")))
        assertFalse(isKept(added, donation.copy(amount = 5_000.0)))
        // The same as every month, but another month's.
        assertFalse(isKept(added, entry(180.0, true, DAY.minusMonths(1)).copy(id = 50)))
        assertFalse(isKept(salary, entry(220.0, isDonation = false).copy(id = 50)))

        // So it's offered again, rather than never.
        val other = entry(180.0, true, DAY.minusMonths(1)).copy(id = 50)
        val sorted = SortedTxn(added, StatementKind.Bank, Category.Donations)
        assertEquals(emptyList<SortedTxn>(), gaps(listOf(sorted), other).missing)
        val restored = withoutLostEntries(backupOf(added), listOf(other), ZONE)
        assertEquals(1, gaps(restored.txns.map { sorted.copy(txn = it) }, other).missing.size)
    }

    @Test
    fun `a donation in dollars is known though the card charged shekels`() {
        val donation = txn(-37_000, Category.Donations, kind = StatementKind.Card).let {
            it.copy(txn = it.txn.copy(originalAmount = 10_000, originalCurrency = "USD"))
        }
        val entry = entry(100.0, isDonation = true)
        assertEquals(1, gaps(listOf(donation), entry).missing.size)
        assertEquals(0, gaps(listOf(donation), entry.copy(currency = "USD")).missing.size)
    }

    @Test
    fun `rounded installments are known by the price of the whole`() {
        val parts = listOf(33_334L, 33_333L, 33_333L).mapIndexed { index, amount ->
            txn(-amount, Category.Donations, kind = StatementKind.Card).let {
                it.copy(
                    txn = it.txn.copy(
                        installment = index + 1,
                        installments = 3,
                        originalAmount = 100_000,
                        originalCurrency = "ILS"
                    )
                )
            }
        }
        assertEquals(3, gaps(parts).missing.size)
        assertEquals(0, gaps(parts, entry(1_000.0, isDonation = true)).missing.size)
    }

    @Test
    fun `one entry isn't both a donation and another's installments`() {
        val single = txn(-120_000, Category.Donations, kind = StatementKind.Card)
        val parts = (1..2).map { number ->
            txn(-10_000, Category.Donations, kind = StatementKind.Card)
                .let { it.copy(txn = it.txn.copy(installment = number, installments = 12)) }
        }
        val entry = entry(1_200.0, isDonation = true)
        assertEquals(parts, gaps(listOf(single) + parts, entry).missing)
        assertEquals(emptyList<SortedTxn>(), gaps(parts, entry).missing)

        // Two such donations on one day.
        val again = parts.map { it.copy(txn = it.txn.copy(id = it.txn.id + 1_000)) }
        assertEquals(2, gaps(parts + again, entry).missing.size)
        val other = entry(1_200.0, isDonation = true)
        assertEquals(emptyList<SortedTxn>(), gaps(parts + again, entry, other).missing)
    }

    @Test
    fun `only what refunds don't explain is offered`() {
        val paid = txn(30_000, null).copy(counted = 20_000)
        val row = toReview(
            listOf(paid),
            emptyList(),
            emptyMap(),
            emptyList(),
            TODAY.atStartOfDay(ZONE)
        ).single()
        assertEquals(200.0, row.entry.amount, 0.0)
        assertTrue(row.isUnsure)
    }

    @Test
    fun `what a card company paid is known whole or without its refunds`() {
        val paid = txn(120_000, null).copy(counted = 10_000)
        listOf(1_200.0, 100.0).forEach {
            assertEquals(1, gaps(listOf(paid), entry(it, isDonation = false)).recorded.size)
        }
        assertEquals(1, gaps(listOf(paid), entry(1_100.0, isDonation = false)).missing.size)
    }

    @Test
    fun `a restored link to what refunds left of a payment is kept`() {
        val bank = txn(120_000, null, description = "כאל").txn.copy(maserEntry = 50)
        val refund = txn(110_000, null, description = "חנות לדוגמה").txn
            .copy(accountId = 2, statementId = 2, chargeDay = DAY)
        val card = BANK_ACCOUNT.copy(id = 2, kind = StatementKind.Card)
        val statement = Statement(1, 1, DAY, DAY, documentHash = "", importedOn = DAY)
        val backup = FinanceSnapshot(
            listOf(BANK_ACCOUNT, card),
            listOf(statement, statement.copy(id = 2, accountId = 2)),
            listOf(bank, refund),
            layouts = emptyList(),
            rules = emptyList(),
            budgets = emptyList(),
            goals = emptyList(),
            holdings = emptyList(),
            balances = emptyList(),
            loanTerms = emptyList()
        )

        fun link(amount: Double) = withoutLostEntries(
            backup,
            listOf(entry(amount, isDonation = false).copy(id = 50)),
            ZONE
        ).txns.first().maserEntry
        assertEquals(50, link(100.0))
        assertNull(link(300.0))
    }

    @Test
    fun `one entry isn't for two equal donations charged as 1 of 1`() {
        val two = List(2) {
            txn(-18_000, Category.Donations, kind = StatementKind.Card)
                .let { it.copy(txn = it.txn.copy(installment = 1, installments = 1)) }
        }
        assertEquals(1, gaps(two, entry(180.0, isDonation = true)).missing.size)
    }

    @Test
    fun `the second of two equal donations is one to add`() {
        val [first, second] = List(2) { txn(-5_000, Category.Donations) }

        fun review(txns: List<SortedTxn>, stored: List<History>, taken: Set<Int>) = toReview(
            txns,
            emptyList(),
            emptyMap(),
            stored,
            TODAY.atStartOfDay(ZONE),
            taken
        )
        val both = review(listOf(first, second), emptyList(), emptySet())
        assertEquals(listOf(false, false), both.map { it.repeat })

        val stored = entry(50.0, isDonation = true).copy(name = both.first().entry.name)
        val gaps = gaps(listOf(first, second), stored)
        assertEquals(1, gaps.missing.size)
        assertEquals(null, review(gaps.missing, listOf(stored), gaps.entries).single().loggedAs)
        assertEquals(stored, review(gaps.missing, listOf(stored), emptySet()).single().loggedAs)
    }

    @Test
    fun `a gross salary doesn't take the entry of another income`() {
        val salary = txn(900_000, Category.Salary)
        val rent = txn(1_200_000, Category.OtherIncome, day = DAY.minusDays(1))
        val gaps = gaps(
            listOf(salary, rent),
            entry(12_000.0, isDonation = false),
            basis = MaserBasis.Gross
        )
        assertEquals(listOf(salary), gaps.salaries)
        assertEquals(emptyList<SortedTxn>(), gaps.missing)
    }

    @Test
    fun `what's counted on the card isn't suggested for the bank too`() {
        val bank = txn(-18_000, Category.Donations).copy(counted = 0)
        assertEquals(MaserGaps(), gaps(listOf(bank)))
    }

    @Test
    fun `a salary needs its payslip when maser is counted from the gross pay`() {
        val salary = txn(900_000, Category.Salary)
        val benefit = txn(50_000, Category.Benefits)
        val gaps = gaps(listOf(salary, benefit), basis = MaserBasis.Gross)
        assertEquals(listOf(salary), gaps.salaries)
        assertEquals(listOf(benefit), gaps.missing)
        val payslip = entry(12_500.0, isDonation = false, day = DAY.minusDays(9))
        val recorded = gaps(listOf(salary, benefit), payslip, basis = MaserBasis.Gross)
        assertEquals(emptyList<SortedTxn>(), recorded.salaries)
        assertEquals(setOf(salary.txn.id), recorded.recorded)
        assertEquals(listOf(salary), gaps(listOf(salary), payslip).missing)
    }

    @Test
    fun `a donation in installments may be written down once`() {
        val parts = listOf(1, 2).map { number ->
            txn(-10_000, Category.Donations).let {
                it.copy(
                    txn = it.txn.copy(installment = number, installments = 12),
                    countedOn = DAY.plusDays(number.toLong())
                )
            }
        }
        assertEquals(parts, gaps(parts).missing)
        assertEquals(
            emptyList<SortedTxn>(),
            gaps(parts, entry(1_200.0, isDonation = true)).missing
        )
    }

    @Test
    fun `without records only the last two months are looked at`() {
        val recent = txn(5_000, null)
        val all = listOf(recent, txn(5_000, null, day = TODAY.minusDays(70)))
        assertEquals(
            listOf(recent),
            findMaserGaps(all, emptyList(), MaserBasis.Net, TODAY, ZONE).missing
        )
    }

    @Test
    fun `a large transaction is offered to the agora, and known once it's added`() {
        val bonus = txn(123_456_789, Category.Salary)
        val row =
            toReview(listOf(bonus), emptyList(), emptyMap(), emptyList(), TODAY.atStartOfDay(ZONE))
                .single()
        assertEquals(1_234_567.89, row.entry.amount, 0.0)
        val added = entry(row.entry.amount, isDonation = false)
        assertTrue(gaps(listOf(bonus), added).missing.isEmpty())
    }

    @Test
    fun `the review starts from the user's own names and leaves out numbers of accounts`() {
        val salary = txn(900_000, Category.Salary, description = "משכורת לדוגמה ${MASK}1234")
        val unknown = txn(5_000, null, description = "זיכוי")
        val donation = txn(-18_050, Category.Donations, description = "קופה 77")
        val rules = listOf(
            ShopRule(donation.txn.ruleKey(donation.kind)!!, maserName = "My charity"),
            // Money in under the same name is another matter.
            ShopRule("-זיכוי", maserName = "Not this")
        )
        val rows = toReview(
            listOf(salary, unknown, donation),
            rules,
            emptyMap(),
            emptyList(),
            TODAY.atStartOfDay(ZONE)
        )
        assertEquals(
            listOf("משכורת לדוגמה", "זיכוי", "My charity"),
            rows.map { it.entry.name }
        )
        assertEquals(listOf(9_000.0, 50.0, 180.5), rows.map { it.entry.amount })
        assertEquals(listOf(false, false, true), rows.map { it.entry.isDonation })
        assertEquals(listOf(DAY, DAY, DAY), rows.map { it.entry.date })
        assertEquals(listOf(salary, unknown, donation).map { it.txn.id }, rows.map { it.sourceId })
        assertFalse(rows[0].isUnsure)
        assertTrue(rows[1].isUnsure)
    }
}
