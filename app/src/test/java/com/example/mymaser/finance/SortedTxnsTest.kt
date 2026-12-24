package com.example.mymaser.finance

import com.example.mymaser.finance.data.Account
import com.example.mymaser.finance.data.ShopRule
import com.example.mymaser.finance.data.Statement
import com.example.mymaser.finance.data.Txn
import com.example.mymaser.finance.domain.Category
import com.example.mymaser.finance.domain.CategoryFlow
import com.example.mymaser.finance.domain.CategoryTotal
import com.example.mymaser.finance.domain.DonationNames
import com.example.mymaser.finance.domain.MonthPart
import com.example.mymaser.finance.domain.SearchableTxn
import com.example.mymaser.finance.domain.SortedTxn
import com.example.mymaser.finance.domain.TxnFilter
import com.example.mymaser.finance.domain.filterTxns
import com.example.mymaser.finance.domain.latestMonth
import com.example.mymaser.finance.domain.mainCurrency
import com.example.mymaser.finance.domain.monthOverview
import com.example.mymaser.finance.domain.monthsOf
import com.example.mymaser.finance.domain.ruleKey
import com.example.mymaser.finance.domain.sortTxns
import com.example.mymaser.finance.statement.MASK
import com.example.mymaser.finance.statement.StatementKind
import java.time.LocalDate
import java.time.YearMonth
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private const val BANK = 1L
private const val OTHER_BANK = 2L
private const val CARD = 3L
private const val OTHER_CARD = 4L

/** All of it invented. */
class SortedTxnsTest {

    private val accounts = listOf(
        Account(BANK, StatementKind.Bank, "Bank", "1111", "ILS"),
        Account(OTHER_BANK, StatementKind.Bank, "Other bank", "2222", "ILS"),
        Account(CARD, StatementKind.Card, "Card", "3333", "ILS"),
        Account(OTHER_CARD, StatementKind.Card, "Other card", "4444", "ILS")
    )

    private var lastId = 0L

    private fun day(month: Int, day: Int) = LocalDate.of(2026, month, day)

    private fun txn(
        account: Long,
        day: LocalDate,
        amount: Long,
        description: String,
        chargeDay: LocalDate? = null
    ) = Txn(
        id = ++lastId,
        accountId = account,
        statementId = account,
        day = day,
        chargeDay = chargeDay,
        amount = amount,
        currency = "ILS",
        description = description
    )

    private fun statement(account: Long, from: LocalDate, until: LocalDate) = Statement(
        id = account,
        accountId = account,
        firstDay = from,
        lastDay = until,
        documentHash = "$account",
        importedOn = until
    )

    private fun sort(
        vararg txns: Txn,
        statements: List<Statement> = emptyList(),
        rules: List<ShopRule> = emptyList(),
        names: List<String> = emptyList()
    ) = sortTxns(accounts, statements, txns.toList(), rules, DonationNames(names)::isIn)

    private fun List<SortedTxn>.categories() = map { it.category }

    private fun List<SortedTxn>.of(month: Int) = monthOverview(
        this,
        YearMonth.of(2026, month),
        "ILS",
        accounts,
        emptyList()
    ) { _, _, _ -> null }

    // What's it for.

    @Test
    fun `words of a description tell what it's for, whatever's around them`() {
        val sorted = sort(
            txn(CARD, day(11, 1), -100, "שופרסל דיל סניף 123"),
            txn(CARD, day(11, 1), -200, "סופר-פארם בע\"מ"),
            txn(CARD, day(11, 1), -300, "חנות לדוגמה"),
            txn(CARD, day(11, 1), -400, "NETFLIX.COM"),
            txn(BANK, day(11, 1), -500, "משכנתא"),
            txn(BANK, day(11, 1), 600, "משכורת"),
            txn(BANK, day(11, 1), 700, "ביטוח לאומי קצבת ילדים"),
            txn(BANK, day(11, 1), -800, "ביטוח לאומי"),
            txn(CARD, day(11, 1), -900, "ביטוח לדוגמה"),
            txn(BANK, day(11, 1), -950, "1234")
        )
        assertEquals(
            listOf(
                Category.Groceries,
                Category.Health,
                null,
                Category.Leisure,
                Category.Home,
                Category.Salary,
                Category.Benefits,
                Category.Taxes,
                Category.Insurance,
                null
            ),
            sorted.categories()
        )
    }

    @Test
    fun `a word is only found whole`() {
        assertNull(sort(txn(CARD, day(11, 1), -100, "מימון לדוגמה")).single().category)
        assertNull(sort(txn(CARD, day(11, 1), -100, "Foxglove")).single().category)
    }

    @Test
    fun `money in from a clinic or a school isn't what it is going out`() {
        assertNull(sort(txn(BANK, day(11, 1), 100, "מכבי")).single().category)
        assertEquals(
            Category.Health,
            sort(txn(BANK, day(11, 1), -100, "מכבי")).single().category
        )
    }

    @Test
    fun `a rule goes for all of a name, and one choice for its own transaction`() {
        val shop = txn(CARD, day(11, 1), -100, "חנות לדוגמה 17")
        val rule = ShopRule(shop.ruleKey(StatementKind.Card)!!, Category.Clothing.name)
        val sorted = sort(
            shop,
            txn(CARD, day(11, 5), -200, "חנות לדוגמה 9"),
            txn(CARD, day(11, 6), -300, "חנות לדוגמה").copy(category = Category.Children.name),
            txn(BANK, day(11, 7), 400, "חנות לדוגמה"),
            txn(CARD, day(11, 8), -500, "חנות אחרת"),
            rules = listOf(rule, ShopRule("-חנות אחרת", "Unheard"))
        )
        assertEquals(
            listOf(Category.Clothing, Category.Clothing, Category.Children, null, null),
            sorted.categories()
        )
    }

    @Test
    fun `a donation is known by the name the user gives it`() {
        val names = listOf("יד לדוגמה", "Orot", "אור")
        val sorted = sort(
            txn(CARD, day(11, 1), -100, "עמ' יד לדוגמה ירושלים"),
            txn(CARD, day(11, 1), -100, "לדוגמה"),
            txn(CARD, day(11, 1), -100, "אור תאורה"),
            txn(BANK, day(11, 1), 100, "יד לדוגמה"),
            names = names
        )
        assertEquals(listOf(Category.Donations, null, null, null), sorted.categories())
    }

    @Test
    fun `every category can be chosen but the one that's worked out`() {
        listOf(-1L to StatementKind.Bank, 1L to StatementKind.Bank, 1L to StatementKind.Card)
            .forEach { [amount, kind] ->
                val offered = Category.choices(amount, kind).values.flatten()
                assertEquals(offered.distinct(), offered)
                assertTrue(Category.CardPayment !in offered)
            }
        // Money back to a card is less spent, and never income.
        assertTrue(CategoryFlow.In !in Category.choices(1, StatementKind.Card))
    }

    // Transfers.

    @Test
    fun `a transfer between two of the user's accounts leaves both totals`() {
        val sorted = sort(
            txn(BANK, day(11, 1), -50_000, "העברה לחשבון אחר"),
            txn(OTHER_BANK, day(11, 3), 50_000, "זיכוי מבנק אחר")
        )
        assertEquals(listOf(Category.Transfer, Category.Transfer), sorted.categories())
        assertEquals(0, sorted.of(11).moneyIn)
        assertEquals(0, sorted.of(11).moneyOut)
    }

    @Test
    fun `the same amount alone doesn't make a transfer`() {
        val sorted = sort(
            txn(BANK, day(11, 1), -50_000, "לדוגמה"),
            txn(OTHER_BANK, day(11, 1), 50_000, "אחר"),
            // Named by its digits, but too late.
            txn(BANK, day(11, 1), -70_000, "זיכוי $MASK 2222"),
            txn(OTHER_BANK, day(11, 9), 70_000, "אחר"),
            // To the same account.
            txn(BANK, day(11, 1), -90_000, "העברה"),
            txn(BANK, day(11, 1), 90_000, "העברה")
        )
        assertEquals(List(6) { null }, sorted.categories())
        val named = sort(
            txn(BANK, day(11, 1), -70_000, "לדוגמה ${MASK}2222"),
            txn(OTHER_BANK, day(11, 1), 70_000, "אחר")
        )
        assertEquals(List(2) { Category.Transfer }, named.categories())
    }

    @Test
    fun `each side of a transfer has one other, and what the user said stays`() {
        val sorted = sort(
            txn(BANK, day(11, 1), -50_000, "העברה"),
            txn(OTHER_BANK, day(11, 1), 50_000, "העברה"),
            txn(OTHER_BANK, day(11, 2), 50_000, "העברה")
        )
        assertEquals(listOf(Category.Transfer, Category.Transfer, null), sorted.categories())
        val rent = sort(
            txn(BANK, day(11, 1), -50_000, "העברה").copy(category = Category.Home.name),
            txn(OTHER_BANK, day(11, 1), 50_000, "העברה")
        )
        assertEquals(listOf(Category.Home, null), rent.categories())
    }

    // Card payments.

    private fun purchases(card: Long, chargeDay: LocalDate?, vararg amounts: Long) =
        amounts.map { txn(card, day(10, 20), it, "חנות לדוגמה", chargeDay) }.toTypedArray()

    private fun List<SortedTxn>.counted(account: Long) =
        filter { it.txn.accountId == account }.map { it.counted }

    @Test
    fun `a card's bill isn't counted again on top of its purchases`() {
        val sorted = sort(
            txn(BANK, day(11, 10), -30_000, "ישראכרט"),
            *purchases(CARD, day(11, 10), -10_000, -25_000, 5_000)
        )
        assertEquals(listOf(0L), sorted.counted(BANK))
        assertEquals(Category.CardPayment, sorted.first().category)
        assertEquals(0, sorted.of(11).moneyOut)
        assertEquals(30_000, sorted.of(10).moneyOut)
    }

    @Test
    fun `a bill over a weekend, and one the bank doesn't name, are found by their total`() {
        val late = sort(
            txn(BANK, day(11, 12), -30_000, "חיוב לדוגמה"),
            *purchases(CARD, day(11, 10), -10_000, -20_000)
        )
        assertEquals(listOf(0L), late.counted(BANK))
        // One purchase of the same amount is no proof.
        val single = sort(
            txn(BANK, day(11, 10), -30_000, "חיוב לדוגמה"),
            *purchases(CARD, day(11, 10), -30_000)
        )
        assertEquals(listOf(-30_000L), single.counted(BANK))
        assertNull(single.first().category)
    }

    @Test
    fun `a card that isn't here counts as a whole`() {
        val sorted = sort(
            txn(BANK, day(11, 10), -30_000, "ישראכרט"),
            txn(BANK, day(11, 10), -7_000, "מקס איט פיננסים"),
            *purchases(CARD, day(11, 10), -10_000, -20_000)
        )
        assertEquals(listOf(0L, -7_000L), sorted.counted(BANK))
        assertEquals(
            listOf(CategoryTotal(Category.CardPayment, 7_000, 1)),
            sorted.of(11).spending
        )
    }

    @Test
    fun `what's missing of a card's purchases still counts`() {
        val sorted = sort(
            txn(BANK, day(11, 10), -30_000, "ישראכרט"),
            *purchases(CARD, day(11, 10), -10_000, -12_000)
        )
        assertEquals(listOf(-8_000L), sorted.counted(BANK))
        // More than was paid isn't money in.
        val more = sort(
            txn(BANK, day(11, 10), -30_000, "ישראכרט"),
            *purchases(CARD, day(11, 10), -10_000, -32_000)
        )
        assertEquals(listOf(0L), more.counted(BANK))
    }

    @Test
    fun `one line may pay two cards, and each line its own`() {
        val together = sort(
            txn(BANK, day(11, 10), -30_000, "כרטיסי אשראי"),
            *purchases(CARD, day(11, 10), -10_000),
            *purchases(OTHER_CARD, day(11, 10), -20_000)
        )
        assertEquals(listOf(0L), together.counted(BANK))
        val apart = sort(
            txn(BANK, day(11, 10), -20_000, "ויזה 4444"),
            txn(BANK, day(11, 10), -20_000, "ויזה ${MASK}3333"),
            *purchases(CARD, day(11, 10), -20_000),
            *purchases(OTHER_CARD, day(11, 10), -15_000)
        )
        assertEquals(listOf(-5_000L, 0L), apart.counted(BANK))
    }

    @Test
    fun `a statement without charge days is paid after it, month by month`() {
        val statements = listOf(statement(CARD, day(8, 1), day(10, 31)))
        val sorted = sort(
            txn(BANK, day(8, 10), -9_000, "ישראכרט"),
            txn(BANK, day(9, 10), -10_000, "ישראכרט"),
            txn(BANK, day(10, 10), -20_000, "ישראכרט"),
            txn(BANK, day(11, 10), -30_000, "ישראכרט"),
            txn(CARD, day(8, 1), -10_000, "א"),
            txn(CARD, day(9, 3), -20_000, "ב"),
            txn(CARD, day(10, 31), -30_000, "ג"),
            statements = statements
        )
        assertEquals(listOf(-9_000L, 0L, 0L, 0L), sorted.counted(BANK))
    }

    @Test
    fun `what the user made of a card's line stays`() {
        val sorted = sort(
            txn(BANK, day(11, 10), -30_000, "ישראכרט").copy(category = Category.Home.name),
            *purchases(CARD, day(11, 10), -10_000, -20_000)
        )
        assertEquals(Category.Home, sorted.first().category)
        assertEquals(listOf(-30_000L), sorted.counted(BANK))
    }

    // Months.

    @Test
    fun `an installment counts when it's charged and a purchase when it's made`() {
        val installment = txn(CARD, day(2, 1), -10_000, "חנות", day(11, 10))
            .copy(installment = 9, installments = 12)
        val sorted = sort(installment, txn(CARD, day(10, 20), -500, "חנות", day(11, 10)))
        assertEquals(10_000, sorted.of(11).moneyOut)
        assertEquals(500, sorted.of(10).moneyOut)
        assertEquals(0, sorted.of(2).moneyOut)
        assertEquals(YearMonth.of(2026, 10)..YearMonth.of(2026, 11), monthsOf(sorted))
        val unsaid = sort(
            installment.copy(chargeDay = null),
            statements = listOf(statement(CARD, day(2, 1), day(10, 31)))
        )
        assertEquals(10_000, unsaid.of(10).moneyOut)
    }

    @Test
    fun `a refund makes its category less, and savings are neither in nor out`() {
        val overview = sort(
            txn(BANK, day(11, 1), 900_000, "משכורת"),
            txn(CARD, day(11, 2), -30_000, "שופרסל"),
            txn(CARD, day(11, 3), 10_000, "שופרסל"),
            txn(CARD, day(11, 4), -50_000, "חנות לדוגמה"),
            txn(BANK, day(11, 5), -200_000, "הפקדה לפיקדון"),
            txn(BANK, day(11, 5), -100_000, "פיקדון")
        ).of(11)
        assertEquals(900_000, overview.moneyIn)
        assertEquals(270_000, overview.moneyOut)
        assertEquals(630_000, overview.left)
        assertEquals(
            listOf(CategoryTotal(null, 250_000, 2), CategoryTotal(Category.Groceries, 20_000, 2)),
            overview.spending
        )
    }

    @Test
    fun `an amount without a rate is left out and said so`() {
        val sorted = sort(
            txn(CARD, day(11, 1), -100, "א"),
            txn(CARD, day(11, 1), -200, "ב").copy(currency = "USD"),
            txn(CARD, day(11, 1), -300, "ג")
        )
        assertEquals("ILS", mainCurrency(sorted))
        val without = sorted.of(11)
        assertEquals(400, without.moneyOut)
        assertEquals(1, without.unconverted)
        val with = monthOverview(sorted, YearMonth.of(2026, 11), "ILS", accounts, emptyList()) {
                amount,
                from,
                _
            ->
            (amount * 3).takeIf { from == "USD" }
        }
        assertEquals(1_000, with.moneyOut)
        assertEquals(0, with.unconverted)
    }

    @Test
    fun `accounts that don't reach the whole month are named`() {
        val statements = listOf(
            statement(BANK, day(11, 3), day(11, 28)),
            statement(OTHER_BANK, day(11, 1), day(11, 20)),
            statement(CARD, day(10, 1), day(12, 5))
        )
        val overview = monthOverview(
            emptyList(),
            YearMonth.of(2026, 11),
            "ILS",
            accounts,
            statements
        ) { _, _, _ -> null }
        assertEquals(listOf(OTHER_BANK, OTHER_CARD), overview.incomplete.map { it.id })
    }

    @Test
    fun `the first month shown is the bank's last, as a card reaches into the next`() {
        val sorted = sort(
            txn(BANK, day(10, 30), -100, "א"),
            txn(CARD, day(11, 2), -100, "ב")
        )
        assertEquals(YearMonth.of(2026, 10), latestMonth(sorted))
        assertEquals(YearMonth.of(2026, 11), latestMonth(sorted.drop(1)))
        assertNull(latestMonth(emptyList()))
    }

    @Test
    fun `a category's transactions add up to its total`() {
        val sorted = sort(
            txn(BANK, day(11, 1), 900_000, "לדוגמה"),
            txn(BANK, day(11, 10), -30_000, "ישראכרט"),
            txn(BANK, day(11, 10), -7_000, "מקס"),
            txn(CARD, day(11, 1), -500, "חנות"),
            txn(CARD, day(11, 1), 100, "חנות"),
            *purchases(CARD, day(11, 10), -10_000, -20_000)
        )
        val month = YearMonth.of(2026, 11)
        val searchable = sorted.map(::SearchableTxn)
        sorted.of(11).spending.also { assertNotEquals(0, it.size) }.forEach { total ->
            val part = TxnFilter(part = MonthPart(month, total.category))
            val shown = filterTxns(searchable, part).flatMap { it.txns }
            assertEquals(total.total, -shown.sumOf { it.counted })
            assertEquals(total.txns, shown.size)
        }
    }
}
