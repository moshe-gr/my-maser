package com.example.mymaser.finance

import com.example.mymaser.currency.ExchangeRate
import com.example.mymaser.currency.RateTable
import com.example.mymaser.finance.data.Account
import com.example.mymaser.finance.data.FinanceDao
import com.example.mymaser.finance.data.ShopRule
import com.example.mymaser.finance.data.Statement
import com.example.mymaser.finance.data.Txn
import com.example.mymaser.finance.domain.Category
import com.example.mymaser.finance.domain.CategoryFlow
import com.example.mymaser.finance.domain.CategoryTotal
import com.example.mymaser.finance.domain.DonationNames
import com.example.mymaser.finance.domain.Money
import com.example.mymaser.finance.domain.MonthPart
import com.example.mymaser.finance.domain.SearchableTxn
import com.example.mymaser.finance.domain.SortedTxn
import com.example.mymaser.finance.domain.TxnFilter
import com.example.mymaser.finance.domain.TxnOrder
import com.example.mymaser.finance.domain.filterTxns
import com.example.mymaser.finance.domain.hasUnsorted
import com.example.mymaser.finance.domain.latestMonth
import com.example.mymaser.finance.domain.mainCurrency
import com.example.mymaser.finance.domain.monthOverview
import com.example.mymaser.finance.domain.monthsOf
import com.example.mymaser.finance.domain.ruleKey
import com.example.mymaser.finance.domain.ruleKeys
import com.example.mymaser.finance.domain.saysNoName
import com.example.mymaser.finance.domain.searchable
import com.example.mymaser.finance.domain.shopKey
import com.example.mymaser.finance.domain.sortTxns
import com.example.mymaser.finance.domain.unsorted
import com.example.mymaser.finance.domain.withoutRate
import com.example.mymaser.finance.statement.MASK
import com.example.mymaser.finance.statement.StatementKind
import java.lang.reflect.Proxy
import java.time.LocalDate
import java.time.YearMonth
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private const val BANK = 1L
private const val OTHER_BANK = 2L
private const val CARD = 3L
private const val OTHER_CARD = 4L
private val NOTHING_ELSE = Proxy.newProxyInstance(
    FinanceDao::class.java.classLoader,
    arrayOf(FinanceDao::class.java)
) { _, method, _ -> error("Not used: ${method.name}") } as FinanceDao

/** Keeps only the rules; how they're taught is the real one's. */
private class FakeRules(vararg taught: ShopRule) : FinanceDao by NOTHING_ELSE {
    val rules = taught.associateBy { it.key }.toMutableMap()

    override suspend fun setCategory(id: Long, category: String?) = Unit

    override suspend fun rule(key: String): ShopRule? = rules[key]

    override suspend fun saveRules(rules: List<ShopRule>) {
        this.rules += rules.associateBy { it.key }
    }

    override suspend fun chooseCategory(
        id: Long,
        category: String,
        ruleKey: String?,
        otherKeys: List<String>
    ) = super.chooseCategory(id, category, ruleKey, otherKeys)

    override suspend fun forgetCategory(ruleKey: String) = super.forgetCategory(ruleKey)
}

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
                Category.Mortgage,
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

    private fun categoryOf(description: String, amount: Long = -100, account: Long = BANK) =
        sort(txn(account, day(11, 1), amount, description)).single().category

    @Test
    fun `a letter before a word doesn't hide it, unless the word is short`() {
        assertEquals(Category.Mortgage, categoryOf("לאומי למשכנתאות"))
        assertEquals(Category.Groceries, categoryOf("קניה בשופרסל", account = CARD))
        assertEquals(Category.Education, categoryOf("תשלום לבית ספר"))
        // Both are there, and the longer one says more.
        assertEquals(Category.Taxes, categoryOf("תשלום לביטוח לאומי"))
        assertEquals(Category.Health, categoryOf("קניה בסופר פארם", account = CARD))
        assertEquals(Category.Children, categoryOf("תשלום למעון"))
        assertNull(categoryOf("שמים", account = CARD))
        // A name, the general and the national, not a day care or a health fund.
        listOf("שמעון כהן", "משה שמעון", "ההסתדרות הכללית", "הספרייה הלאומית").forEach {
            assertNull(it, categoryOf(it))
        }
        assertEquals(Category.OtherTransfer, categoryOf("העברה שמעון כהן"))
        // One of each, so either would be a guess.
        assertNull(categoryOf("ממכבי לשופרסל"))
    }

    @Test
    fun `a name the bank cut short is known by what's left of it`() {
        assertEquals(Category.Mortgage, categoryOf("לאומי למשכנת-י"))
        assertEquals(Category.Mortgage, categoryOf("בנק לדוגמה משכנת"))
        assertEquals(Category.Health, categoryOf("תשלום קופת חול-י"))
        assertEquals(Category.Salary, categoryOf("העברת משכור-י", amount = 100))
        assertEquals(Category.Benefits, categoryOf("ביטוח לאומ-י", amount = 100))
        assertEquals(Category.Donations, categoryOf("זכרון מנח-י", account = CARD))
        // One whole word of a name is in many others too.
        assertNull(categoryOf("הראל חברה לביטוח", amount = 100))
        assertNull(categoryOf("חומוס זכרון", account = CARD))
        assertNull(categoryOf("פיצוחי זכרון-י", account = CARD))
        assertNull(categoryOf("רכישת תוכנית"))
        assertEquals(Category.OtherTransfer, categoryOf("העברה לאיחוד"))
        // Too little is left, or it may be more than one thing.
        assertNull(categoryOf("לאומי למשכ-י"))
        assertNull(categoryOf("חנות לדוגמה super", account = CARD))
        // Not cut, only a bank's or another shop's whole name.
        assertNull(categoryOf("סניף בנק לאומי", account = CARD))
        assertNull(categoryOf("משכנת", account = CARD))
        // A card's bill has to be named, as its purchases are taken off it.
        assertNull(categoryOf("חנות לדוגמה ישראכר"))
    }

    @Test
    fun `what's bought for the home, the car and others has a category of its own`() {
        mapOf(
            "איקאה נתניה" to Category.HomeGoods,
            "רמי לוי תקשורת" to Category.Communication,
            "רמי לוי" to Category.Groceries,
            "פנגו" to Category.Car,
            "מונית" to Category.Transport,
            "מספרה לדוגמה" to Category.PersonalCare,
            "פרחי לדוגמה" to Category.Gifts,
            "צומת ספרים" to Category.Judaica,
            "מחסני חשמל" to Category.Shopping,
            "חשמל" to Category.Bills
        ).forEach { [name, category] ->
            assertEquals(name, category, categoryOf(name, account = CARD))
        }
    }

    @Test
    fun `a rule goes for a name with the bank's mark and without it`() {
        val marked = txn(BANK, day(11, 1), -100, "קרן לדוגמה-י")
        val bare = txn(BANK, day(11, 2), -100, "קרן לדוגמה")
        listOf(marked, bare).forEach { taught ->
            val rule = ShopRule(taught.ruleKey(StatementKind.Bank)!!, Category.Loans.name)
            val sorted = sort(marked, bare, rules = listOf(rule))
            assertEquals(List(2) { Category.Loans }, sorted.categories())
            assertTrue(sorted.all { rule.key in it.txn.ruleKeys(it.kind) })
        }
        val both = listOf(marked to Category.Loans, bare to Category.Donations)
            .map { [one, category] -> ShopRule(one.ruleKey(StatementKind.Bank)!!, category.name) }
        assertEquals(
            listOf(Category.Loans, Category.Donations),
            sort(marked, bare, rules = both).categories()
        )
    }

    @Test
    fun `a rule taught for a name takes the place of one for the name written otherwise`() =
        runBlocking {
            val [marked, bare] = listOf("קרן לדוגמה-י", "קרן לדוגמה").map { name ->
                txn(BANK, day(11, 1), -100, name)
            }
            val [markedKey, bareKey] = bare.ruleKeys(StatementKind.Bank).reversed()
            val dao = FakeRules(ShopRule(markedKey, Category.Loans.name, "Name"))
            dao.chooseCategory(bare.id, Category.Donations.name, bareKey, listOf(markedKey))
            assertEquals(ShopRule(markedKey, null, "Name"), dao.rule(markedKey))
            assertEquals(
                List(2) { Category.Donations },
                sort(marked, bare, rules = dao.rules.values.toList()).categories()
            )
            // A choice for one transaction leaves them all.
            dao.chooseCategory(bare.id, Category.Home.name, null)
            assertEquals(Category.Donations.name, dao.rule(bareKey)?.category)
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
        val school = txn(CARD, day(11, 1), -100, "תלמוד תורה אורות")
        assertEquals(Category.Education, sort(school).single().category)
        assertEquals(
            Category.Donations,
            sort(school, names = listOf("תלמוד תורה אורות")).single().category
        )
    }

    @Test
    fun `a donation named by how it was paid says nothing of others paid so`() {
        val lines =
            listOf(
                "משיכת מזומן",
                "כספומט לדוגמה",
                "משיכה מכספומט",
                "העברה בנקאית לדוגמה",
                "הוראת קבע",
                "כרטיס אשראי"
            )
        val names =
            listOf(
                "מזומן",
                "כספומט",
                "משיכה מכספומט",
                "העברה",
                "העברה בנקאית",
                "הוראת קבע",
                "כרטיס אשראי"
            )
        lines.forEach {
            val sorted = sort(txn(BANK, day(11, 1), -100, it), names = names).single()
            assertNotEquals(it, Category.Donations, sorted.category)
        }
        listOf("כספומט", "משיכה מכספומט").forEach {
            val cash = sort(txn(BANK, day(11, 1), -100, it), names = names).single()
            assertEquals(it, Category.Cash, cash.category)
        }
        val transfer = txn(BANK, day(11, 1), -100, "העברה אורות לדוגמה")
        val named = sort(transfer, names = listOf("העברה אורות")).single()
        assertEquals(Category.Donations, named.category)
    }

    @Test
    fun `every category can be chosen but the one that's worked out`() {
        listOf(-1L to StatementKind.Bank, 1L to StatementKind.Bank, 1L to StatementKind.Card)
            .forEach { [amount, kind] ->
                val offered = Category.choices(amount, kind)
                assertEquals(offered.distinct(), offered)
                assertTrue(Category.CardPayment !in offered)
            }
        // Money back to a card is less spent, and never income.
        assertTrue(Category.choices(1, StatementKind.Card).none { it.flow == CategoryFlow.In })
        // Only what comes in can be a loan, and all that's spent has a heading to be under.
        assertTrue(Category.LoanReceived !in Category.choices(-1, StatementKind.Bank))
        assertTrue(
            Category.entries.filter { it.flow == CategoryFlow.Out && it.group == null } ==
                listOf(Category.CardPayment)
        )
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
        assertEquals(0, sorted.of(11).totals.movedIn)
        assertEquals(0, sorted.of(11).totals.movedOut)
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
        assertEquals(List(4) { null } + List(2) { Category.OtherTransfer }, sorted.categories())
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
        assertEquals(
            listOf(Category.Transfer, Category.Transfer, Category.OtherTransfer),
            sorted.categories()
        )
        val rent = sort(
            txn(BANK, day(11, 1), -50_000, "העברה").copy(category = Category.Home.name),
            txn(OTHER_BANK, day(11, 1), 50_000, "העברה")
        )
        assertEquals(listOf(Category.Home, Category.OtherTransfer), rent.categories())
    }

    @Test
    fun `a transfer is neither income nor spending, whichever way it goes`() {
        val overview = sort(
            txn(BANK, day(11, 1), 290_000, "העברה דיגיטל"),
            txn(BANK, day(11, 2), -80_000, "העברה דיגיטל"),
            txn(BANK, day(11, 3), 30_000, "הפועלים-ביט"),
            txn(CARD, day(11, 4), -10_000, "BIT"),
            txn(BANK, day(11, 5), 900_000, "משכורת")
        ).of(11)
        assertEquals(900_000, overview.moneyIn)
        assertEquals(0, overview.moneyOut)
        assertEquals(320_000, overview.totals.movedIn)
        assertEquals(90_000, overview.totals.movedOut)
        assertEquals(1_130_000, overview.left)
        assertTrue(overview.spending.isEmpty())
    }

    @Test
    fun `a loan sent on leaves nothing but what's left of it`() {
        val sorted = sort(
            txn(BANK, day(11, 1), 38_900_000, "העמדת הלואה"),
            txn(BANK, day(11, 2), -38_850_000, "העברה דיגיטל"),
            txn(BANK, day(11, 10), -100_000, "פרעון הלוואה")
        )
        assertEquals(
            listOf(Category.LoanReceived, Category.OtherTransfer, Category.Loans),
            sorted.categories()
        )
        val overview = sorted.of(11)
        assertEquals(0, overview.moneyIn)
        assertEquals(100_000, overview.moneyOut)
        assertEquals(50_000, overview.totals.moved)
        assertEquals(-50_000, overview.left)
    }

    @Test
    fun `what a transfer was for says more than that it's one`() {
        val out = txn(BANK, day(11, 1), -80_000, "העברה דיגיטל")
        val chosen = sort(out.copy(category = Category.Home.name)).of(11)
        assertEquals(80_000, chosen.moneyOut)
        assertEquals(0, chosen.totals.movedOut)
        assertEquals(
            listOf(Category.Home, Category.Salary, null),
            sort(
                txn(BANK, day(11, 1), -80_000, "העברה שכר דירה"),
                txn(BANK, day(11, 1), 80_000, "העברת משכורת"),
                txn(CARD, day(11, 1), -80_000, "ביט לדוגמה")
            ).categories()
        )
    }

    @Test
    fun `one the bank calls the user's own isn't counted, though the other account isn't here`() {
        val sorted = sort(
            txn(BANK, day(11, 1), -50_000, "העברה עצמית"),
            txn(BANK, day(11, 2), 20_000, "העברה עצמית")
        )
        assertTrue(sorted.none { it.isForMaser })
        assertEquals(0, sorted.of(11).left)
        assertEquals(0, sorted.of(11).totals.movedIn)
    }

    @Test
    fun `the user may say a transfer is between their own accounts, and it isn't counted`() {
        val out = txn(BANK, day(11, 1), -300_000, "הוראת קבע לדוגמה")
        val into = txn(BANK, day(11, 2), 100_000, "העברה לדוגמה")
        // As it was stored before transfers were counted.
        val rules = listOf(ShopRule(out.ruleKey(StatementKind.Bank)!!, category = "Transfer"))
        val sorted = sort(out, into.copy(category = "Transfer"), rules = rules)
        assertEquals(0, sorted.of(11).left)
        assertTrue(sorted.none { it.isForMaser })
        listOf(out, into).forEach {
            assertTrue(Category.Transfer in Category.choices(it.amount, StatementKind.Bank))
        }
        assertEquals(-200_000, sort(out, into).of(11).left)
    }

    @Test
    fun `a transfer by someone named as a card leaves both totals, unless it pays a bill`() {
        val transfer = arrayOf(
            txn(BANK, day(11, 10), -50_000, "העברה מקס לוי"),
            txn(OTHER_BANK, day(11, 10), 50_000, "העברה מחשבון אחר")
        )
        val sorted = sort(*transfer)
        assertEquals(List(2) { Category.Transfer }, sorted.categories())
        assertEquals(0, sorted.of(11).moneyIn)
        assertEquals(0, sorted.of(11).moneyOut)
        val bill = sort(*transfer, *purchases(CARD, day(11, 10), -20_000, -30_000))
        assertEquals(
            listOf(Category.CardPayment, Category.OtherTransfer),
            bill.take(2).map { it.category }
        )
        assertEquals(0, bill.first().counted)
        // Nothing came in for it, so it's a card that isn't here.
        val alone = sort(txn(BANK, day(11, 10), -50_000, "העברה מקס")).single()
        assertEquals(Category.CardPayment, alone.category)
        assertEquals(-50_000, alone.counted)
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

    @Test
    fun `cash and debits both statements list count once`() {
        val sorted = sort(
            txn(BANK, day(11, 5), -50_000, "משיכת מזומן"),
            txn(BANK, day(11, 6), -20_000, "שופרסל דיל 12"),
            txn(BANK, day(11, 7), -9_000, "חנות לדוגמה"),
            txn(BANK, day(11, 10), -30_000, "ישראכרט"),
            txn(CARD, day(11, 5), -50_000, "כספומט לדוגמה", day(11, 5)),
            txn(CARD, day(11, 5), -20_000, "שופרסל דיל", day(11, 6)),
            txn(CARD, day(11, 7), -9_000, "חנות לדוגמה", day(11, 7)),
            *purchases(CARD, day(11, 10), -30_000),
            // Another day, and another shop.
            txn(BANK, day(11, 20), -50_000, "משיכת מזומן"),
            txn(CARD, day(11, 7), -9_000, "חנות אחרת", day(11, 7))
        )
        assertEquals(listOf(0L, 0L, 0L, 0L, -50_000L), sorted.counted(BANK))
        assertEquals(138_000, sorted.of(11).moneyOut)
    }

    @Test
    fun `what the user made of cash doesn't make it count twice`() {
        val bank = txn(BANK, day(11, 5), -50_000, "משיכת מזומן")
        val card = txn(CARD, day(11, 5), -50_000, "כספומט לדוגמה", day(11, 5))
        val home = Category.Home.name

        fun rule(txn: Txn, kind: StatementKind) = listOf(ShopRule(txn.ruleKey(kind)!!, home))
        listOf(
            sort(bank.copy(category = home), card),
            sort(bank, card.copy(category = home)),
            sort(bank, card, rules = rule(bank, StatementKind.Bank)),
            sort(bank, card, rules = rule(card, StatementKind.Card))
        ).forEach {
            assertEquals(listOf(CategoryTotal(Category.Home, 50_000, 1)), it.of(11).spending)
        }
        // A donation once written down as cash doesn't make all cash one.
        val named = sort(bank, card, names = listOf("מזומן", "במזומן", "כספומט לדוגמה"))
        assertEquals(listOf(0L), named.counted(BANK))
        assertEquals(Category.Cash, named.first().category)
    }

    @Test
    fun `what the user made of the bank's line goes for the card's`() {
        val bank = txn(BANK, day(11, 5), -18_000, "חנות לדוגמה")
            .copy(category = Category.Donations.name)
        val card = txn(CARD, day(11, 5), -18_000, "חנות לדוגמה", day(11, 6))
        val sorted = sort(bank, card)
        assertEquals(listOf(0L, -18_000L), sorted.map { it.counted })
        assertEquals(Category.Donations, sorted.last().category)
        // There's nothing of its own to take back.
        assertTrue(!sorted.last().isDecided)
        val both = sort(bank, card.copy(category = Category.Children.name))
        assertEquals(Category.Children, both.last().category)
        // One choice says more than a rule.
        val rule = ShopRule(card.ruleKey(StatementKind.Card)!!, Category.Clothing.name)
        assertEquals(Category.Donations, sort(bank, card, rules = listOf(rule)).last().category)
    }

    @Test
    fun `what says only that money moved is a transfer also when both statements list it`() {
        val sorted = sort(
            txn(BANK, day(11, 5), -20_000, "BIT"),
            txn(CARD, day(11, 5), -20_000, "BIT", day(11, 5))
        )
        assertEquals(List(2) { Category.OtherTransfer }, sorted.categories())
        assertEquals(listOf(0L, -20_000L), sorted.map { it.counted })
        val totals = sorted.of(11).totals
        assertEquals(0L to 20_000L, totals.moneyOut to totals.movedOut)
    }

    @Test
    fun `what the user says of one side goes for both, also when the bank calls it their own`() {
        val sorted = sort(
            txn(BANK, day(11, 5), -20_000, "העברה עצמית").copy(category = Category.Home.name),
            txn(CARD, day(11, 5), -20_000, "העברה עצמית", day(11, 5))
        )
        assertEquals(List(2) { Category.Home }, sorted.categories())
        assertEquals(20_000, sorted.of(11).moneyOut)
    }

    @Test
    fun `a refund both statements list counts once, as less spent`() {
        val sorted = sort(
            txn(BANK, day(11, 5), 10_000, "שופרסל"),
            txn(CARD, day(11, 5), 10_000, "שופרסל", day(11, 5))
        )
        assertEquals(listOf(0L), sorted.counted(BANK))
        assertEquals(0, sorted.of(11).moneyIn)
        assertEquals(-10_000, sorted.of(11).moneyOut)
    }

    @Test
    fun `a transfer between own accounts doesn't pay a card's bill`() {
        val sorted = sort(
            txn(BANK, day(11, 10), -10_000, "העברה"),
            txn(BANK, day(11, 10), -15_000, "ישראכרט"),
            txn(OTHER_BANK, day(11, 10), 10_000, "זיכוי"),
            *purchases(CARD, day(11, 10), -5_000, -5_000)
        )
        assertEquals(listOf(-10_000L, -5_000L), sorted.counted(BANK))
        assertEquals(Category.Transfer, sorted.first().category)
    }

    @Test
    fun `a line that names its card gets that card's bill, whichever comes first`() {
        val lines = listOf(
            txn(BANK, day(11, 11), -10_000, "כרטיסי אשראי"),
            txn(BANK, day(11, 10), -10_000, "ויזה 3333")
        )
        listOf(lines, lines.reversed()).forEach { [first, second] ->
            val sorted = sort(
                first,
                second,
                *purchases(CARD, day(11, 10), -5_000, -5_000),
                *purchases(OTHER_CARD, day(11, 10), -3_000, -3_000)
            ).filter { it.txn.accountId == BANK }.associate { it.txn.description to it.counted }
            assertEquals(mapOf("ויזה 3333" to 0L, "כרטיסי אשראי" to -4_000L), sorted)
        }
    }

    @Test
    fun `debits in a statement without charge days aren't part of its bill`() {
        val sorted = sort(
            txn(BANK, day(10, 5), -50_000, "משיכת מזומן"),
            txn(BANK, day(11, 10), -30_000, "ישראכרט"),
            txn(CARD, day(10, 5), -50_000, "משיכת מזומן"),
            txn(CARD, day(10, 6), -30_000, "חנות"),
            statements = listOf(statement(CARD, day(10, 1), day(10, 31)))
        )
        assertEquals(listOf(0L, 0L), sorted.counted(BANK))
        assertEquals(80_000, sorted.of(10).moneyOut)
    }

    @Test
    fun `a card that gives back more than was spent brings no income`() {
        val credit = purchases(CARD, day(11, 10), -20_000, 50_000)
        val here = sort(txn(BANK, day(11, 10), 30_000, "ישראכרט"), *credit)
        assertEquals(listOf(0L), here.counted(BANK))
        assertEquals(0, here.of(11).moneyIn)
        assertEquals(-30_000, here.of(10).moneyOut)
        assertEquals(Category.CardPayment, here.first().category)
    }

    @Test
    fun `what a card company pays may be income, unless a card's refunds come to it`() {
        // It pays a business what its customers paid, and its own workers.
        val paid = sort(
            txn(BANK, day(11, 10), 1_200_000, "כאל"),
            txn(BANK, day(11, 11), 50_000, "העברה מאת מקס לוי"),
            txn(BANK, day(11, 12), 900_000, "ישראכרט משכורת")
        )
        assertEquals(listOf(null, Category.OtherTransfer, Category.Salary), paid.categories())
        assertTrue(paid.all { it.isForMaser })
        assertEquals(2_100_000, paid.of(11).moneyIn)
        assertEquals(50_000, paid.of(11).totals.movedIn)
        assertEquals(0, paid.of(11).moneyOut)
        // What a refund explains of it is less spent, and only the rest came in.
        val partly = sort(
            txn(BANK, day(11, 10), 1_200_000, "כאל"),
            *purchases(CARD, day(11, 10), -20_000, 50_000)
        )
        assertNull(partly.first().category)
        assertEquals(1_170_000, partly.of(11).moneyIn)
        assertEquals(-30_000, partly.of(10).moneyOut)
        // Someone who's called as a card is has nothing to do with it.
        val someone = sort(
            txn(BANK, day(11, 10), 50_000, "העברה מאת מקס לוי"),
            *purchases(CARD, day(11, 10), -20_000, 50_000)
        )
        assertEquals(50_000, someone.of(11).totals.movedIn)
        // Nor does it move money from the user's other account.
        val apart = sort(
            txn(BANK, day(11, 10), 50_000, "כאל"),
            txn(OTHER_BANK, day(11, 10), -50_000, "העברה לדוגמה")
        )
        assertEquals(listOf(null, Category.OtherTransfer), apart.categories())
    }

    @Test
    fun `taking back a rule matches the card's bill again`() {
        val line = txn(BANK, day(11, 10), -30_000, "ישראכרט")
        val all = arrayOf(line, *purchases(CARD, day(11, 10), -10_000, -20_000))
        val key = line.ruleKey(StatementKind.Bank)!!
        val ruled = sort(*all, rules = listOf(ShopRule(key, Category.OtherSpending.name)))
        assertEquals(listOf(-30_000L), ruled.counted(BANK))
        assertTrue(ruled.first().isDecided)
        val freed = sort(*all, rules = listOf(ShopRule(key, null, "Name")))
        assertEquals(listOf(0L), freed.counted(BANK))
        assertTrue(!freed.first().isDecided)
    }

    @Test
    fun `the way it was paid says nothing about to whom`() {
        listOf(
            "משיכת מזומן",
            "שיק 1001",
            "הפקדת שיק",
            "צ'ק",
            "ביט",
            "BIT",
            "PAYBOX",
            "הפועלים-ביט",
            "זיכוי",
            "הוראת קבע",
            "העברה לדוגמה"
        ).forEach { assertTrue(it, saysNoName(shopKey(it))) }
        listOf("שופרסל", "ביט לדוגמה", "ישראכרט").forEach {
            assertTrue(it, !saysNoName(shopKey(it)))
        }
    }

    // Months.

    @Test
    fun `another currency is converted at the rate of the day it counts on`() {
        val statements = listOf(statement(CARD, day(10, 1), day(10, 31)))
        val txns = listOf(
            txn(CARD, day(11, 3), -1_000, "א").copy(currency = "USD"),
            txn(CARD, day(2, 1), -1_000, "ב", day(11, 10))
                .copy(currency = "USD", installment = 9, installments = 12),
            txn(CARD, day(11, 3), -1, "ג"),
            txn(CARD, day(11, 3), -1, "ד"),
            txn(CARD, day(11, 3), -1, "ה")
        )
        val rates = RateTable(
            listOf(
                ExchangeRate(day(2, 1).toEpochDay(), "ILS", 9.0),
                ExchangeRate(day(2, 1).toEpochDay(), "USD", 1.0),
                ExchangeRate(day(11, 1).toEpochDay(), "ILS", 3.7),
                ExchangeRate(day(11, 5).toEpochDay(), "ILS", 4.0)
            )
        )
        val sorted = sortTxns(accounts, statements, txns, emptyList())
        val money = Money(sorted, accounts, statements, "ILS", rates)
        assertEquals(3_700L + 4_000 + 3, money.month(YearMonth.of(2026, 11)).moneyOut)
        assertEquals(setOf("USD", "ILS"), money.currencies)
        assertEquals(day(11, 3), money.firstDay)
    }

    @Test
    fun `a refund in another currency cancels its purchase out`() {
        val txns = listOf(-1L, 1L).map {
            txn(CARD, day(11, 3), it, "א").copy(currency = "USD")
        }
        val rates = RateTable(
            listOf(
                ExchangeRate(day(11, 1).toEpochDay(), "ILS", 4.5),
                ExchangeRate(day(11, 1).toEpochDay(), "USD", 1.0)
            )
        )
        val sorted = sortTxns(accounts, emptyList(), txns, emptyList())
        val money = Money(sorted, accounts, emptyList(), "ILS", rates)
        assertEquals(0, money.month(YearMonth.of(2026, 11)).moneyOut)
    }

    @Test
    fun `a card little used is whole when no statement of it is missing`() {
        /** A statement for each list of purchase days, charged on the 10th of the next month. */
        fun incomplete(hasChargeDays: Boolean, vararg purchases: List<LocalDate>): List<Int> {
            val statements = purchases.mapIndexed { index, days ->
                statement(CARD, days.min(), days.max()).copy(id = index + 1L)
            }
            val txns = purchases.flatMapIndexed { index, days ->
                val chargeDay = days.max().plusMonths(1).withDayOfMonth(10)
                days.map {
                    txn(CARD, it, -100, "א", chargeDay.takeIf { hasChargeDays })
                        .copy(statementId = index + 1L)
                }
            }
            val sorted = sortTxns(accounts, statements, txns, emptyList())
            return (1..4).filter { month ->
                monthOverview(
                    sorted,
                    YearMonth.of(2026, month),
                    "ILS",
                    accounts.filter { it.id == CARD },
                    statements
                ) { _, _, _ -> null }.incomplete.isNotEmpty()
            }
        }
        val quiet = arrayOf(
            listOf(day(1, 3), day(1, 8)),
            listOf(day(2, 4), day(2, 9)),
            listOf(day(3, 2), day(3, 7))
        )
        assertEquals(listOf(3, 4), incomplete(hasChargeDays = false, *quiet))
        // Charged a month after each other, however far apart what was bought is.
        val quieter = arrayOf(listOf(day(1, 3)), listOf(day(2, 25)), listOf(day(3, 30)))
        assertEquals(listOf(4), incomplete(hasChargeDays = true, *quieter))
        // February's was left out, though the others reach into it and into March.
        val gap = arrayOf(listOf(day(1, 2), day(2, 8)), listOf(day(3, 10), day(4, 30)))
        assertEquals(listOf(2, 3), incomplete(hasChargeDays = false, *gap))
        val uncharged = arrayOf(listOf(day(1, 2), day(1, 31)), listOf(day(3, 2), day(3, 31)))
        assertEquals(listOf(2, 4), incomplete(hasChargeDays = true, *uncharged))
    }

    @Test
    fun `a statement of nothing but installments is of when they were charged`() {
        val txns = (1..3).map { month ->
            txn(CARD, day(1, 1).minusYears(1), -100, "א", day(month, 28))
                .copy(statementId = month.toLong(), installment = month, installments = 12)
        }
        val statements = txns.map { statement(CARD, it.day, it.day).copy(id = it.statementId) }
        val overview = monthOverview(
            sortTxns(accounts, statements, txns, emptyList()),
            YearMonth.of(2026, 2),
            "ILS",
            accounts.filter { it.id == CARD },
            statements
        ) { _, _, _ -> null }
        assertEquals(emptyList<Account>(), overview.incomplete)
    }

    @Test
    fun `a month whose statement was left out isn't whole`() {
        fun covers(month: Int, statements: List<Statement>, txns: List<SortedTxn> = emptyList()) =
            monthOverview(txns, YearMonth.of(2026, month), "ILS", accounts.take(1), statements) {
                    _,
                    _,
                    _
                ->
                null
            }.incomplete.isEmpty()
        val [first, second, third] = listOf(1, 2, 3).map {
            statement(BANK, day(it, 3), day(it, 26)).copy(id = it.toLong())
        }
        assertTrue(covers(2, listOf(third, first, second)))
        assertTrue(!covers(2, listOf(first, third)))

        // Its first day is that of a purchase paid in installments since.
        val card = statement(BANK, day(1, 1), day(11, 30))
        val txns = sort(
            txn(BANK, day(1, 1), -100, "א").copy(installment = 9, installments = 12),
            txn(BANK, day(11, 2), -100, "ב")
        )
        assertTrue(!covers(5, listOf(card), txns))
        assertTrue(covers(11, listOf(card), txns))
    }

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
        assertEquals(70_000, overview.moneyOut)
        assertEquals(830_000, overview.left)
        assertEquals(
            listOf(CategoryTotal(null, 50_000, 1), CategoryTotal(Category.Groceries, 20_000, 2)),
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
        assertEquals("ILS", mainCurrency(sorted, chosen = "USD"))
        assertEquals("USD", mainCurrency(emptyList(), chosen = "USD"))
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
            txn(BANK, day(11, 2), 8_000, "העברה"),
            txn(BANK, day(11, 3), -20_000, "העברה"),
            txn(BANK, day(11, 10), -30_000, "ישראכרט"),
            txn(BANK, day(11, 10), -7_000, "מקס"),
            txn(CARD, day(11, 1), -500, "חנות"),
            txn(CARD, day(11, 1), 100, "חנות"),
            *purchases(CARD, day(11, 10), -10_000, -20_000),
            // Bought long before, and charged in this month or only in the next.
            txn(OTHER_CARD, day(2, 1), -600, "חנות", day(11, 20))
                .copy(installment = 9, installments = 12),
            txn(OTHER_CARD, day(11, 2), -700, "חנות", day(12, 20))
                .copy(installment = 1, installments = 12)
        )
        val month = YearMonth.of(2026, 11)
        val searchable = sorted.map(::SearchableTxn)
        val overview = sorted.of(11)

        fun shown(flow: CategoryFlow, vararg categories: Category?) =
            filterTxns(searchable, MonthPart(month, flow, categories.toSet()).filter, day(12, 31))
                .flatMap { it.txns }
        overview.spending.also { assertNotEquals(0, it.size) }.forEach { total ->
            val shown = shown(CategoryFlow.Out, total.category)
            assertEquals(total.total, -shown.sumOf { it.counted })
            assertEquals(total.txns, shown.size)
        }
        assertEquals(overview.moneyIn, shown(CategoryFlow.In).sumOf { it.counted })
        assertEquals(-overview.moneyOut, shown(CategoryFlow.Out).sumOf { it.counted })
        assertEquals(
            overview.totals.moved,
            shown(CategoryFlow.Moved).sumOf { it.counted }.also { assertEquals(-12_000, it) }
        )
        // What the list says it comes to is what the month does.
        val money = Money(sorted, accounts, emptyList(), "ILS", RateTable(emptyList()))
        assertEquals(overview.totals, money.totals(sorted.filter { it.countedOn.monthValue == 11 }))
    }

    @Test
    fun `what has no category is put together by name, but not what names no one`() {
        val txns = arrayOf(
            txn(BANK, day(12, 1), -186_000, "הוראת קבע"),
            txn(BANK, day(11, 1), -186_000, "הוראת קבע"),
            txn(CARD, day(11, 5), -3_000, "חנות לדוגמה 12"),
            txn(CARD, day(11, 4), 500, "חנות לדוגמה 34"),
            txn(BANK, day(11, 3), -200_000, "קרן לדוגמה-י"),
            txn(BANK, day(10, 3), -100_000, "קרן לדוגמה"),
            txn(BANK, day(10, 2), 40_000, "קרן לדוגמה"),
            txn(CARD, day(10, 1), -9_000, "שופרסל"),
            txn(BANK, day(10, 1), -9_000, "העברה")
        )

        fun unsorted(vararg rules: ShopRule) = Money(
            sort(*txns, rules = rules.toList()),
            accounts,
            emptyList(),
            "ILS",
            RateTable(emptyList())
        ).unsorted()
        val unsorted = unsorted()
        assertEquals(
            listOf(-300_000L to true, -186_000L to false, -186_000L to false, 40_000L to true) +
                (-2_500L to true),
            unsorted.map { it.total to it.isNamed }
        )
        // Choosing for the name leaves none of it.
        val rule = ShopRule(
            unsorted.first().latest.let { it.txn.ruleKey(it.kind).orEmpty() },
            category = Category.Loans.name
        )
        assertEquals(4, unsorted(rule).size)
    }

    @Test
    fun `what a card company pays is listed alone, and what has no rate in its own currency`() {
        val shop = "חנות לדוגמה"

        fun moneyOf(vararg txns: Txn) =
            Money(sort(*txns), accounts, emptyList(), "ILS", RateTable.EMPTY)
        val dollars = listOf(-1_000L, -2_000L, -30_000L)
            .map { txn(CARD, day(11, 5), it, shop).copy(currency = "USD") }
        val company = txn(BANK, day(11, 1), 90_000, "כאל")
        val mixed = moneyOf(company, dollars.first(), txn(CARD, day(11, 6), -500, shop))
        assertTrue(mixed.hasUnsorted)
        assertEquals(
            listOf(Triple(90_000L, 90_000L, false), Triple(null, null, true)),
            mixed.unsorted().map { Triple(it.total, it.ownTotal, it.isNamed) }
        )
        val foreign = moneyOf(*dollars.toTypedArray()).unsorted().single()
        assertEquals(null to -33_000L, foreign.total to foreign.ownTotal)
        val sorted = moneyOf(txn(CARD, day(11, 1), -100, "שופרסל"))
        assertTrue(!sorted.hasUnsorted)
        assertEquals(0, sorted.unsorted().size)
    }

    @Test
    fun `amounts are compared in the main currency, and one without a rate is kept last`() {
        val sorted = sort(
            txn(CARD, day(11, 5), -60_000, "א"),
            txn(CARD, day(11, 5), -50_000, "ב").copy(currency = "USD"),
            txn(CARD, day(11, 5), -900_000, "ג").copy(currency = "GBP"),
            txn(CARD, day(11, 5), -200_000, "ד")
        )
        val rates = RateTable(
            listOf(
                ExchangeRate(day(11, 1).toEpochDay(), "ILS", 3.7),
                ExchangeRate(day(11, 1).toEpochDay(), "USD", 1.0)
            )
        )
        val txns = Money(sorted, accounts, emptyList(), "ILS", rates).searchable()

        fun shown(filter: TxnFilter) = filterTxns(txns, filter, day(12, 31))
            .flatMap { it.txns }.joinToString("") { it.txn.description }
        assertEquals("דבאג", shown(TxnFilter(order = TxnOrder.Largest)))
        assertEquals("בגד", shown(TxnFilter(atLeast = 100_000)))
        assertEquals("אג", shown(TxnFilter(atMost = 100_000)))
    }

    @Test
    fun `the list tells of all it has without a rate, also of savings that no total counts`() {
        val sorted = sort(
            txn(BANK, day(11, 5), -60_000, "א"),
            txn(BANK, day(11, 6), -50_000, "ב").copy(currency = "GBP"),
            txn(BANK, day(11, 7), -900_000, "ג")
                .copy(currency = "GBP", category = Category.Savings.name)
        )
        val money = Money(sorted, accounts, emptyList(), "ILS", RateTable.EMPTY)
        assertEquals(1, money.totals(sorted).unconverted)
        assertEquals(2, money.withoutRate(sorted))
        assertEquals(
            listOf(false, true, true, true),
            listOf(
                TxnFilter(),
                TxnFilter(atLeast = 1),
                TxnFilter(atMost = 1),
                TxnFilter(order = TxnOrder.Largest)
            ).map { it.comparesAmounts }
        )
    }

    @Test
    fun `a transfer is to the user's own account only when the bank says all of it`() {
        val sorted = sort(
            txn(BANK, day(11, 1), 50_000, "זיכוי העברה"),
            txn(BANK, day(11, 2), 60_000, "זיכוי מהעברה"),
            txn(BANK, day(11, 3), -70_000, "העברה ל"),
            txn(BANK, day(11, 4), -80_000, "העברה עצמית")
        )
        assertEquals(
            List(3) { Category.OtherTransfer } + Category.Transfer,
            sorted.categories()
        )
    }
}
