package com.example.mymaser.finance.statement

import com.example.mymaser.ai.Page
import com.example.mymaser.ai.cellsOf
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private val TODAY = LocalDate.of(2026, 12, 20)

private fun table(vararg rows: String) =
    StatementTable(rows.map { row -> row.split("|").map { it.trim() } })

private fun parse(table: StatementTable) = parseStatement(table, TODAY, "ILS")!!

class StatementMoneyTest {
    @Test
    fun readsAmountsAsPrinted() {
        assertEquals(123456L, parseMoney("1,234.56")?.minor)
        assertEquals(-123456L, parseMoney("1,234.56-")?.minor)
        assertEquals(-5000L, parseMoney("(50.00)")?.minor)
        assertEquals(StatementMoney(-1990, "ILS"), parseMoney("\u200E-₪ 19.90"))
        assertEquals(StatementMoney(1000, "USD"), parseMoney("10 $"))
        assertEquals(StatementMoney(1000, "ILS"), parseMoney("10.00 ש\"ח"))
        assertEquals(50L, parseMoney(".5")?.minor)
        // Files often hold two apostrophes for the quote.
        listOf("ש''ח", "ש'ח", "ש״ח", "ש׳׳ח").forEach {
            assertEquals(it, StatementMoney(1000, "ILS"), parseMoney("10.00 $it"))
        }
    }

    @Test
    fun aTitleMayNameItsColumnsCurrency() {
        assertEquals("ILS", currencyIn("סכום חיוב בש\"ח"))
        assertEquals("ILS", currencyIn("חובה (₪)"))
        assertEquals("USD", currencyIn("Amount (USD)"))
        assertNull(currencyIn("סכום"))
        assertNull(currencyIn("₪ / $"))
    }

    @Test
    fun refusesWhatIsNoAmount() {
        listOf("", "12,34", "12/05/2026", "5 of 6", "₪5 $", "12345678901", "שלום 5").forEach {
            assertNull(it, parseMoney(it))
        }
    }

    @Test
    fun roundsWhatASpreadsheetHidesAndConvertsBack() {
        assertEquals(1010L, parseMoney("10.0999999")?.minor)
        assertEquals(10.1, minorToAmount(1010), 0.0)
    }
}

class StatementColumnsTest {
    @Test
    fun findsTitlesWithCurrencyAndQuotes() {
        assertEquals(StatementColumn.Charged, columnOf("סכום חיוב בש\"ח"))
        assertEquals(StatementColumn.Debit, columnOf("₪ חובה"))
        assertEquals(StatementColumn.Balance, columnOf("יתרה (ש״ח)"))
        assertEquals(StatementColumn.Reference, columnOf("מס' אסמכתא"))
        assertNull(columnOf("קרן בניין"))
    }

    @Test
    fun aRowWithoutADateOrAnAmountTitleIsNoHeader() {
        assertNull(headerIn(listOf("תיאור", "חובה")))
        assertNull(headerIn(listOf("תאריך", "תיאור")))
        assertNotNull(headerIn(listOf("תאריך", "תיאור", "חובה")))
    }
}

class StatementDatesTest {
    @Test
    fun theWholeColumnTellsWhichNumberIsTheDay() {
        val us = listOf("11/05/2026", "11/25/2026")
        assertEquals(DateOrder.MonthFirst, dateOrder(us))
        assertEquals(DateOrder.DayFirst, dateOrder(listOf("11/05/2026", "2026-11-25", "")))
        assertEquals(DateOrder.Unclear, dateOrder(us + "25/11/2026"))
        assertEquals(LocalDate.of(2026, 11, 5), readDate("11/05/2026", DateOrder.MonthFirst))
        assertEquals(LocalDate.of(2026, 5, 11), readDate("11/05/2026", DateOrder.DayFirst))
        assertNull(readDate("11/05/2026", DateOrder.Unclear))
        assertEquals(LocalDate.of(2026, 11, 25), readDate("11/25/2026", DateOrder.Unclear))
        // There's no February 30, so it tells nothing about the others.
        assertEquals(DateOrder.DayFirst, dateOrder(listOf("05/11/2026", "02/30/2026")))
        assertEquals(LocalDate.of(2026, 11, 25), readDate("25/11/2026", DateOrder.Unclear))
        assertEquals(LocalDate.of(2026, 11, 5), readDate("2026-11-05", DateOrder.Unclear))
    }

    @Test
    fun aDayIsRecognizedInAnyFormButNotAnAmountOrAMonth() {
        listOf(
            "03/25", "03/25/2026", "12.05.2026", "2026-12-01", "Mar 25", "25 Mar 2026",
            "December 1, 2026", "25-Mar-26", "1 בדצמבר", "03/25 SHOP"
        ).forEach { assertTrue(it, looksLikeDate(it)) }
        listOf("12.05", "11/2026", "Mar 2026", "45/60", "1,234.00", "Market 12", "").forEach {
            assertFalse(it, looksLikeDate(it))
        }
    }
}

class StatementParserTest {
    private val bank = table(
        "בנק לאומי",
        "חשבון | 12-345-678901",
        "תאריך | תאריך ערך | תיאור | אסמכתא | חובה | זכות | יתרה",
        "01/12/2026 | 01/12/2026 | משכורת | 111 |  | 9,000.00 | 10,000.00",
        "03/12/2026 | 03/12/2026 | חשמל | 222 | 400.50 |  | 9,599.50",
        "10/12/2026 | 10/12/2026 | ישראכרט | 333 | 2,000.00 | | 7,599.50"
    )

    @Test
    fun readsABankStatementAndItsBalances() {
        val read = parse(bank)
        assertEquals(StatementKind.Bank, read.kind)
        assertEquals(listOf(900000L, -40050L, -200000L), read.rows.map { it.amount })
        assertEquals(SumCheck.AddsUp, read.sums)
        assertEquals(100000L, read.opening)
        assertEquals(759950L, read.closing)
        assertEquals("8901", read.lastDigits)
        assertEquals("לאומי", read.institution)
        assertTrue(read.unread.isEmpty())
    }

    @Test
    fun newestFirstAddsUpToo() {
        val reversed = StatementTable(bank.rows.take(3) + bank.rows.drop(3).reversed())
        val read = parse(reversed)
        assertEquals(SumCheck.AddsUp, read.sums)
        assertEquals(759950L, read.closing)
    }

    @Test
    fun aMissingRowIsNoticed() {
        val cut = StatementTable(bank.rows.filterNot { "חשמל" in it })
        assertEquals(SumCheck.Off(40050, LocalDate.of(2026, 12, 10)), parse(cut).sums)
    }

    @Test
    fun anUnreadableAmountIsListedNotGuessed() {
        val read = parse(
            table(
                "תאריך | תיאור | חובה | זכות",
                "01/12/2026 | חשמל | 4O0.50 |",
                "02/12/2026 | מים | 50.00 | 50.00",
                "03/12/2026 | גז | 30.00 |"
            )
        )
        assertEquals(1, read.rows.size)
        assertEquals(2, read.unread.size)
        assertEquals(SumCheck.None, read.sums)
    }

    private val card = table(
        "פירוט חיובים לכרטיס ויזה המסתיים ב-4321",
        "תאריך עסקה | שם בית עסק | סכום עסקה | סכום חיוב | הערות",
        "01/11/2026 | מכולת | 50.00 ₪ | 50.00 ₪ |",
        "01/11/2026 | מכולת | 50.00 ₪ | 50.00 ₪ |",
        "05/11/2026 | רהיטים | 1,200.00 ₪ | 100.00 ₪ | תשלום 2 מתוך 12",
        "07/11/2026 | Shop | $ 10.00 | 37.00 ₪ |",
        "08/11/2026 | החזר | -20.00 ₪ | -20.00 ₪ |",
        "סה\"כ לחיוב | | | 217.00 ₪ |"
    )

    @Test
    fun readsACardStatementWithInstallmentsRefundsAndForeignPrices() {
        val read = parse(card)
        assertEquals(StatementKind.Card, read.kind)
        assertEquals("4321", read.lastDigits)
        assertEquals(listOf(-5000L, -5000L, -10000L, -3700L, 2000L), read.rows.map { it.amount })
        assertEquals(Installment(2, 12), read.rows[2].installment)
        assertEquals(120000L, read.rows[2].originalAmount)
        assertEquals("USD", read.rows[3].originalCurrency)
        assertNull(read.rows[0].originalAmount)
        assertEquals(SumCheck.AddsUp, read.sums)
    }

    @Test
    fun aCardTotalThatDiffersIsNoticed() {
        val cut = StatementTable(card.rows.filterNot { "רהיטים" in it })
        assertEquals(SumCheck.Off(10000, null), parse(cut).sums)
    }

    @Test
    fun pendingRowsAreLeftForLater() {
        val read = parse(
            table(
                "תאריך | בית עסק | סכום עסקה | סכום חיוב",
                "01/12/2026 | מכולת | 50.00 | 50.00",
                "02/12/2026 | קפה | 15.00 |",
                "עסקאות שטרם נקלטו",
                "תאריך | בית עסק | סכום עסקה | סכום חיוב",
                "19/12/2026 | דלק | 200.00 | 200.00"
            )
        )
        assertEquals(1, read.rows.size)
        assertEquals(2, read.pending)
    }

    @Test
    fun columnsTheUserPointedOutAreUsed() {
        val odd = table("א | ב | ג", "01/12/2026 | חשמל | -40.00", "02/12/2026 | זיכוי | 5.00")
        assertNull(parseStatement(odd, TODAY, "ILS"))
        val columns = mapOf(
            0 to StatementColumn.Date,
            1 to StatementColumn.Description,
            2 to StatementColumn.Amount
        )
        val read = parseStatement(odd, TODAY, "ILS", StatementKind.Bank, columns)!!
        assertEquals(listOf(-4000L, 500L), read.rows.map { it.amount })
        assertEquals(layoutKey(odd.likelyTitles()!!), read.layout)
    }

    @Test
    fun theCurrencyComesFromTheClosestPlaceThatNamesOne() {
        fun currencies(vararg rows: String) =
            parseStatement(table(*rows), TODAY, "USD")!!.rows.map { it.currency }
        assertEquals(
            listOf("ILS", "ILS"),
            currencies(
                "תאריך | תיאור | חובה (₪) | זכות (₪)",
                "01/12/2026 | גז | 30 |",
                "02/12/2026 | משכורת | | 9000"
            )
        )
        assertEquals(
            listOf("EUR", "GBP", "ILS"),
            currencies(
                "תאריך | תיאור | סכום בש\"ח | מטבע",
                "01/12/2026 | א | €30 | GBP",
                "02/12/2026 | ב | 30 | GBP",
                "03/12/2026 | ג | 30 |"
            )
        )
        assertEquals(
            listOf("USD"),
            currencies("תאריך | תיאור | סכום", "01/12/2026 | גז | 30")
        )
    }

    @Test
    fun aCurrencyColumnIsUsedAndAnUnknownOneIsNotGuessed() {
        val read = parse(
            table(
                "תאריך | תיאור | סכום | מטבע",
                "01/12/2026 | Shop | 10.00 | USD",
                "02/12/2026 | גז | 20.00 | ש''ח",
                "03/12/2026 | מים | 30.00 |",
                "04/12/2026 | Far shop | 40.00 | XXX"
            )
        )
        assertEquals(listOf("USD", "ILS", "ILS"), read.rows.map { it.currency })
        assertEquals(1, read.unread.size)
    }

    @Test
    fun aPurchasePriceIsInItsOwnCurrency() {
        val read = parse(
            table(
                "תאריך עסקה | שם בית עסק | סכום עסקה | מטבע עסקה",
                "07/11/2026 | Shop | 10.00 | USD",
                "08/11/2026 | Far shop | 10.00 | XXX"
            )
        )
        val row = read.rows.single()
        assertEquals(-1000L to "USD", row.amount to row.currency)
        assertNull(row.originalAmount)
        assertEquals(1, read.unread.size)
    }

    @Test
    fun aDatesYearIsNoAccountNumber() {
        fun digits(vararg preface: String) = parse(
            table(*preface, "תאריך | תיאור | חובה | יתרה", "01/12/2026 | גז | 30.00 | 70.00")
        ).lastDigits
        assertNull(digits("דף חשבון תאריך הפקה: 20/12/2026"))
        assertNull(digits("תנועות בחשבון לתאריך 20/12/2026"))
        assertNull(digits("Account statement 01/11/2026"))
        assertNull(digits("דף חשבון לחודש 11/2026"))
        assertNull(digits("Account statement November 2026"))
        assertEquals(
            "8901",
            digits("דף חשבון", "תאריך הפקה: 20/12/2026", "חשבון 12-345-678901")
        )
    }

    @Test
    fun aStatementOfSeveralCardsIsNoOnesOwn() {
        val title = "תאריך | בית עסק | סכום חיוב"
        val row = "01/12/2026 | מכולת | 50.00"

        fun digits(vararg rows: String) = parse(table(*rows)).lastDigits
        assertEquals("1234", digits("כרטיס המסתיים ב-1234", title, row))
        assertEquals("4321", digits("כרטיס 4580-1234-5678-4321", title, row))
        assertNull(
            digits("כרטיס המסתיים ב-1234", title, row, "כרטיס המסתיים ב-5678", title, row)
        )
        val column = "תאריך | בית עסק | סכום חיוב | כרטיס"
        assertEquals("1234", digits(column, "$row | 1234", "$row | 1234"))
        assertNull(digits("כרטיס 1234", column, "$row | 1234", "$row | 5678"))
    }

    @Test
    fun aLineWithoutADateIsListedNotDropped() {
        val read = parse(
            table(
                "תאריך | תיאור | חובה | זכות",
                " | עמלה | 400 |",
                "1 בדצמבר | עמלה | 40.5 |",
                " | | 217 |",
                "01/12/2026 | גז | 30 |"
            )
        )
        assertEquals(1, read.rows.size)
        assertEquals(3, read.unread.size)
        val price =
            parse(table("תאריך | בית עסק | סכום עסקה", " | Shop | 40", "01/12/2026 | א | 5"))
        assertEquals(1, price.unread.size)
    }

    @Test
    fun aTransactionsPlaceIsFoundWithoutDecimals() {
        val odd = table(
            "הפקה | 20/12/2026",
            "א | ב | ג",
            "01/12/2026 | חשמל | 400",
            "02/12/2026 | גז | 40.5",
            "03/12/2026 | מים | 35.55"
        )
        assertEquals(2, odd.firstDatedRow())
        assertEquals(odd.rows[1], odd.likelyTitles())
        val whole = StatementTable(odd.rows.subList(1, 4))
        assertEquals(whole.rows[0], whole.likelyTitles())
    }

    @Test
    fun aCardsPlainAmountsAreMoneyOut() {
        val read = parse(
            table(
                "תאריך | שם בית עסק | סכום",
                "01/12/2026 | מכולת | 50.00",
                "02/12/2026 | החזר | -20.00"
            )
        )
        assertEquals(StatementKind.Card, read.kind)
        assertEquals(listOf(-5000L, 2000L), read.rows.map { it.amount })
    }

    @Test
    fun aCardsMinusForMoneyOutIsKept() {
        val rows = table(
            "Date | Merchant | Amount",
            "01/12/2026 | Grocery | -45.00",
            "02/12/2026 | Refund | 5.00",
            "Total | | -40.00"
        )
        val read = parse(rows)
        assertEquals(StatementKind.Card, read.kind)
        assertEquals(listOf(-4500L, 500L), read.rows.map { it.amount })
        assertEquals(SumCheck.AddsUp, read.sums)
        // As when the user says so, or did for an earlier statement.
        val asked = parseStatement(rows, TODAY, "ILS", StatementKind.Card)!!
        assertEquals(listOf(-4500L, 500L), asked.rows.map { it.amount })
    }

    @Test
    fun aCardsSignsAreAskedAboutWhenTheyMayMeanEither() {
        val rows = table(
            "Date | Merchant | Amount",
            "01/12/2026 | Grocery | -50.00",
            "02/12/2026 | Refund | 100.00",
            "03/12/2026 | Refund | 200.00"
        )
        val read = parse(rows)
        assertEquals(read.rows.first(), read.signExample)
        assertEquals(listOf(5000L, -10000L, -20000L), read.rows.map { it.amount })
        val swapped = parseStatement(
            rows,
            TODAY,
            "ILS",
            read.kind,
            hasMinusForOut = !read.hasMinusForOut
        )!!
        assertEquals(listOf(-5000L, 10000L, 20000L), swapped.rows.map { it.amount })
        assertNull(parse(StatementTable(rows.rows.take(2))).signExample)
        assertNull(parse(card).signExample)
        // What a column says is charged tells nothing of the minus in another.
        val mixed = table(
            "Date | Merchant | Charged amount",
            "01/12/2026 | Gas | 10.00",
            "Date | Merchant | Amount",
            "02/12/2026 | Grocery | -50.00",
            "03/12/2026 | Refund | 100.00"
        )
        assertEquals("Grocery", parse(mixed).signExample?.description)
    }

    @Test
    fun aSignedCardTotalMayBeMoneyBack() {
        val read = parse(
            table(
                "Date | Merchant | Amount",
                "01/12/2026 | Grocery | -10.00",
                "02/12/2026 | Grocery | -10.00",
                "03/12/2026 | Grocery | -10.00",
                "04/12/2026 | Refund | 100.00",
                "Total | | 70.00"
            )
        )
        assertEquals(listOf(-1000L, -1000L, -1000L, 10000L), read.rows.map { it.amount })
        assertEquals(SumCheck.AddsUp, read.sums)
    }

    @Test
    fun aShopCalledTotalIsNoTotal() {
        val read = parse(
            table(
                "Date | Description | Amount | Balance",
                "01/12/2026 | Gas | -10.00 | 90.00",
                "32/12/2026 | TOTAL station | -50.00 | 40.00"
            )
        )
        assertEquals(1, read.unread.size)
    }

    @Test
    fun aTotalWithSomethingElseForItsDayHasToAddUp() {
        fun read(vararg last: String) = parse(
            table(
                "Purchase date | Merchant | Charge amount",
                "01/12/2026 | Gas | 10.00",
                "02/12/2026 | Books | 20.00",
                *last
            )
        )
        val shop = read("bad date | TOTAL station | 50.00")
        assertEquals(1 to SumCheck.None, shop.unread.size to shop.sums)
        val total = read("Card 1234 | Total | 30.00")
        assertEquals(0 to SumCheck.AddsUp, total.unread.size to total.sums)
        val off = read("Total | | 50.00")
        assertEquals(0 to SumCheck.Off(2_000, null), off.unread.size to off.sums)
    }

    @Test
    fun theDaysTellTheOrderBeforeTheBalancesDo() {
        val rows = arrayOf(
            "01/12/2026 | Gas | -100.00 | 900.00",
            "02/12/2026 | Water | -200.00 | 1000.00"
        )
        listOf(rows, rows.reversedArray()).forEach {
            val read = parse(table("Date | Description | Amount | Balance", *it))
            assertEquals(SumCheck.Off(30000, LocalDate.of(2026, 12, 2)), read.sums)
            assertEquals(100000L, read.closing)
        }
    }

    @Test
    fun aChargeDateHasAnOrderOfItsOwn() {
        val read = parse(
            table(
                "תאריך עסקה | שם בית עסק | סכום חיוב | תאריך חיוב",
                "2026-11-05 | מכולת | 50.00 | 11/25/2026"
            )
        )
        assertEquals(LocalDate.of(2026, 11, 25), read.rows.single().chargeDay)
    }

    @Test
    fun aChargeDateThatMayBeEitherGoesByTheOtherDates() {
        val title = "Date | Merchant | Charge amount | Charge date"

        fun chargeDay(vararg rows: String) = parse(table(title, *rows)).rows.first().chargeDay
        val monthFirst = "03/25/2026 | Grocery | 50.00 | 04/10/2026"
        assertEquals(LocalDate.of(2026, 4, 10), chargeDay(monthFirst))
        val dayFirst = "25/03/2026 | Grocery | 50.00 | 10/04/2026"
        assertEquals(LocalDate.of(2026, 4, 10), chargeDay(dayFirst))
        // When those don't tell either, it's left out rather than guessed.
        assertNull(chargeDay(monthFirst, dayFirst))
    }

    @Test
    fun aPurchaseIsKnownInALaterFileThatTellsTheOrderOfItsChargeDates() {
        val title = "Date | Merchant | Charge amount | Charge date"
        val row = "03/25/2026 | Grocery | 50.00 | 04/10/2026"
        val stored = parse(table(title, row)).rows.single()
        val later = parse(table(title, row, "03/26/2026 | Books | 20.00 | 04/22/2026"))
        val known = KnownRow(
            1,
            stored.day,
            stored.amount,
            stored.currency,
            stored.description,
            stored.chargeDay
        )
        assertEquals(
            listOf(RowState.Known, RowState.New),
            mergeStatement(later.rows, listOf(known)).map { it.state }
        )
    }

    @Test
    fun theBalancesTellTheOrderOfASingleDay() {
        val rows = arrayOf(
            "01/12/2026 | Water | -200.00 | 700.00",
            "01/12/2026 | Gas | -100.00 | 900.00"
        )
        listOf(rows, rows.reversedArray()).forEach {
            val read = parse(table("Date | Description | Amount | Balance", *it))
            assertEquals(SumCheck.AddsUp, read.sums)
            assertEquals(100000L to 70000L, read.opening to read.closing)
        }
    }

    @Test
    fun onlyTheLastDigitsOfAnAccountOrCardAreKept() {
        mapOf(
            "Transfer to account 12-345-678901" to "Transfer to account •••8901",
            "העברה לחשבון מס' 12-345-678901 01/12/2026" to
                "העברה לחשבון מס' •••8901 01/12/2026",
            "Card 4580 0000 0000 0000" to "Card •••0000",
            "Card 3782 822463 10005" to "Card •••0005",
            "Card 2223003122003222" to "Card •••3222",
            "IL62 0108 0000 0009 9999 999" to "•••9999",
            "IL62 0108 0000 0009 9999 999 transfer 58" to "•••9999 transfer 58",
            "To DE89370400440532013000" to "To •••3000",
            "gb29 nwbk 6016 1331 9268 19 John Smith" to "•••6819 John Smith",
            "DE89 3704 0044 0532 0130 00 to GB29NWBK60161331926819" to "•••3000 to •••6819",
            "ח״ן 12-345-678901" to "ח״ן •••8901",
            "ח''ן 12-345-678901" to "ח''ן •••8901",
            "ח”ן 12-345-678901" to "ח”ן •••8901",
            "ח־ן 12־345־678901" to "ח־ן •••8901",
            "חשבון־12345678" to "חשבון־•••5678",
            "חשבון – 12–345–678901" to "חשבון – •••8901",
            "חשבון מס'12345678" to "חשבון מס'•••5678",
            "account 12/345/67890, 10.50" to "account •••7890, 10.50"
        ).forEach { [text, kept] ->
            assertEquals(kept, withoutOwners(text))
            assertEquals(kept, withoutOwners(kept))
        }
        listOf(
            "חשבון חשמל 123456789",
            "תשלום חשבון 12/2026",
            "חשבון 01/12/2026",
            "חשבונית 123456",
            "4580123412341234",
            "Order 0012345678",
            "Order AB12 3456 7890 1234 5678",
            "account 12345.67",
            "account 1234"
        ).forEach { assertEquals(it, withoutOwners(it)) }
        val read = parse(
            table(
                "Date | Description | Reference | Amount | Balance",
                "01/12/2026 | Transfer to account 12-345-678901 | 0012345 | -10.00 | 90.00"
            )
        ).rows.single()
        assertEquals("Transfer to account •••8901" to "0012345", read.description to read.reference)
        val others = parse(
            table(
                "Date | Description | Details | Reference | Amount | Balance",
                "01/12/2026 | Transfer | IL62 0108 0000 0009 9999 999 | account 12-345-678901 | " +
                    "-10.00 | 90.00"
            )
        ).rows.single()
        assertEquals("•••9999" to "account •••8901", others.details to others.reference)
    }

    @Test(timeout = 20_000)
    fun aCellOfNothingButDigitsIsReadQuickly() {
        listOf("account ", "", "IL62 ", "account 1 ").forEach { start ->
            listOf("1", "1 ", "1.", "1-").forEach { part ->
                repeat(20) { withoutOwners(start + part.repeat(MAX_CELL_CHARS / part.length)) }
            }
        }
    }

    @Test
    fun aPendingSectionGoesOnUntilAnotherIsNamed() {
        val title = "תאריך | בית עסק | סכום חיוב"
        val page = arrayOf(
            "עסקאות שטרם נקלטו",
            title,
            "01/12/2026 | חנות עם שם | 50.00",
            "ארוך מאוד",
            "02/12/2026 | קפה | 15.00",
            "עמוד 1 מתוך 2",
            title,
            "03/12/2026 | דלק | 200.00"
        )
        val read = parse(table(*page))
        assertEquals(3, read.pending)
        assertTrue(read.rows.isEmpty())
        val posted = parse(table(*page, "עסקאות בארץ", title, "04/12/2026 | גז | 30.00"))
        assertEquals(3 to 1, posted.pending to posted.rows.size)
    }

    @Test
    fun rowsMarkedNotFinalOrOfTomorrowAreLeftForLater() {
        val read = parse(
            table(
                "תאריך | בית עסק | סכום חיוב | הערות",
                "01/12/2026 | מכולת | 50.00 | ממתין לאישור",
                "${TODAY.plusDays(1)} | קפה | 15.00 |",
                "$TODAY | גז | 30.00 |"
            )
        )
        assertEquals(2, read.pending)
        assertEquals(listOf(-3000L), read.rows.map { it.amount })
    }

    @Test
    fun aDateAfterPaymentIsNoInstallment() {
        val read = parse(
            table(
                "יתרה | חובה | תיאור | תאריך",
                "1,400.00 | 100.00 | תשלום | 02/12/2026",
                "1,300.00 | 100.00 | Loan payment 03/12/2026 | 03/12/2026",
                "1,200.00 | 100.00 | ספה תשלום 2 מתוך 12 | 04/12/2026",
                "1,100.00 | 100.00 | תשלום 5 מתוך 3 | 05/12/2026"
            )
        )
        assertEquals(listOf(null, null, Installment(2, 12), null), read.rows.map { it.installment })
    }

    @Test
    fun monthFirstDatesAreReadByTheirWholeColumn() {
        val read = parse(
            table(
                "Date | Description | Amount",
                "11/05/2026 | Shop | -4.00",
                "11/25/2026 | Cafe | -5.00"
            )
        )
        assertEquals(
            listOf(LocalDate.of(2026, 11, 5), LocalDate.of(2026, 11, 25)),
            read.rows.map { it.day }
        )
        val mixed = parse(
            table(
                "Date | Description | Amount",
                "11/05/2026 | Shop | -4.00",
                "11/25/2026 | Cafe | -5.00",
                "25/11/2026 | Gas | -6.00"
            )
        )
        // Only the first may be either of two days.
        val november25 = LocalDate.of(2026, 11, 25)
        assertEquals(listOf(november25, november25), mixed.rows.map { it.day })
        assertEquals(1, mixed.unread.size)
    }

    @Test
    fun sectionsAndAGrandTotalAddUp() {
        val title = "תאריך | בית עסק | סכום חיוב"

        fun sums(second: String) = parse(
            table(
                title,
                "01/12/2026 | מכולת | 50.00",
                "סך הכול לחיוב | | 50.00",
                "עסקאות בחו\"ל",
                title,
                "02/12/2026 | קפה | $second",
                "סה\"כ | | 15.00",
                "סה\"כ לכל הכרטיסים | | 65.00"
            )
        ).sums
        assertEquals(SumCheck.AddsUp, sums("15.00"))
        assertEquals(SumCheck.Off(100, null), sums("14.00"))
    }

    @Test
    fun aBalancePrintedOnceADayIsFollowed() {
        val rows = listOf(
            "01/12/2026 | א | 10.00 |",
            "01/12/2026 | ב | 20.00 | 970.00",
            "02/12/2026 | ג | 70.00 | 900.00"
        )
        val title = "תאריך | תיאור | חובה | יתרה"
        val read = parse(table(title, *rows.toTypedArray()))
        assertEquals(SumCheck.AddsUp, read.sums)
        assertEquals(100000L to 90000L, read.opening to read.closing)
        val newestFirst = listOf(
            "02/12/2026 | ג | 70.00 | 900.00",
            "01/12/2026 | ב | 20.00 | 970.00",
            "01/12/2026 | א | 10.00 |"
        )
        val reversed = parse(table(title, *newestFirst.toTypedArray()))
        assertEquals(SumCheck.AddsUp, reversed.sums)
        assertEquals(100000L to 90000L, reversed.opening to reversed.closing)
    }

    @Test
    fun aSingleBalanceIsKeptWithNothingToCheck() {
        val title = "תאריך | תיאור | חובה ($) | יתרה ($)"
        val read = parse(table(title, "10/12/2026 | גז | 30.00 | 7,599.50"))
        assertEquals(759950L, read.closing)
        assertEquals("USD", read.balanceCurrency)
        assertEquals(SumCheck.None, read.sums)
        // Either of the two may be the last.
        val unsure = parse(
            table(title, "10/12/2026 | גז | 30.00 | 7,599.50", "10/12/2026 | מים | 5.00 |")
        )
        assertNull(unsure.closing)
    }

    @Test
    fun theInstitutionIsNamedAsTheStatementNamesIt() {
        val title = "תאריך | בית עסק | סכום חיוב"

        fun name(preface: String) =
            parse(table(preface, title, "01/12/2026 | מכולת | 50.00")).institution
        assertEquals("American Express", name("American Express card"))
        assertEquals("אמריקן אקספרס", name("כרטיס אמריקן אקספרס"))
    }

    @Test
    fun aPdfsValuesGoUnderTheirOwnTitles() {
        val page = Page().apply {
            right(1, 40f, 560f, "דף חשבון")

            fun line(y: Float, vararg cells: String) = cells.forEachIndexed { index, text ->
                if (text.isNotEmpty()) right(1, y, 100f + index * 110f, text)
            }
            line(80f, "יתרה", "זכות", "חובה", "תיאור", "תאריך")
            line(95f, "1,500.00", "500.00", "", "הפקדה", "01/12/2026")
            line(110f, "1,400.00", "", "100.00", "חשמל לבית", "02/12/2026")
        }
        val cells = cellsOf(page.glyphs)
        val read = parse(pdfTable(cells))
        assertEquals(listOf(50000L, -10000L), read.rows.map { it.amount })
        assertEquals("חשמל לבית", read.rows[1].description)
        assertEquals(SumCheck.AddsUp, read.sums)
        assertTrue(looksLikeStatement(cells))
    }

    @Test
    fun aLayoutIsDescribedWithoutWhatItSays() {
        val described = bank.describeLayout()
        assertTrue("תאריך" in described)
        listOf("משכורת", "9,000", "לאומי", "678901", "111").forEach {
            assertTrue(it, it !in described)
        }
    }
}
