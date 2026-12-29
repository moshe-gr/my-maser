package com.example.mymaser.finance.statement

import com.example.mymaser.ai.reading.Page
import com.example.mymaser.document.PdfCell
import com.example.mymaser.document.cellsOf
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
    fun aBalancesMarkTellsWhetherItIsOwed() {
        listOf("50.00 ח", "50.00 חובה", "50.00 ח חובה", "-50.00 ח", "₪50.00 ח").forEach {
            assertEquals(it, -5000L, parseBalance(it)?.minor)
        }
        listOf("50.00 ז", "50.00 זכות", "50.00 ז זכות", "50.00", "50.00 ש\"ח").forEach {
            assertEquals(it, 5000L, parseBalance(it)?.minor)
        }
        assertEquals("ILS", parseBalance("50.00 ש\"ח")?.currency)
        assertNull(parseBalance("חובה"))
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

private const val IBAN = "IL620108000000099999999"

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

    @Test
    fun aNumberOffAPictureIsHiddenThoughItWasntAllRead() {
        mapOf(
            "Transfer to account 12-3?5-678901" to "Transfer to account •••8901",
            "העברה לחשבון ?2-345-678901" to "העברה לחשבון •••8901",
            "account 12-345-6789?1" to "account •••89?1",
            "Card 4580 00?0 0000 0000" to "Card •••0000",
            // A digit was taken for another, so it fails its check.
            "Card 4580 0000 0000 0001" to "Card •••0001",
            "IL62 0108 0?00 0009 9999 999 transfer 58" to "•••9999 transfer 58",
            "IL62 0108 0000 0009 9999 998" to "•••9998",
            "GB29 NWBK 6016 1331 9268 1? John Smith" to "•••681? John Smith"
        ).forEach { [text, kept] ->
            assertEquals(kept, withoutOwners(text, isFromPictures = true))
            assertEquals(kept, withoutOwners(kept, isFromPictures = true))
        }
        listOf("Paid 1?0.00", "account ?1/12/2026", "Is it 12?", "IL62 what is this word here")
            .forEach { assertEquals(it, withoutOwners(it, isFromPictures = true)) }
        assertEquals("Fund •••?789", withoutLongNumbers("Fund 12345?789"))
        val table = table(
            "Account 1234567?89",
            "Date | Description | Amount | Balance",
            "01/12/2026 | Transfer to account 12-3?5-678901, payment 1 of 1? | -10.00 | 90.00"
        ).copy(isFromPictures = true)
        val parsed = parse(table)
        // The digits before the one that's missing aren't its last ones.
        assertEquals(null, parsed.lastDigits)
        val row = parsed.rows.single()
        assertEquals("Transfer to account •••8901, payment 1 of 1?", row.description)
        assertEquals(null, row.installment)
    }

    @Test(timeout = 20_000)
    fun aCellOfNothingButDigitsIsReadQuickly() {
        listOf("account ", "", "IL62 ", "account 1 ").forEach { start ->
            listOf("1", "1 ", "1.", "1-", "?", "1?").forEach { part ->
                val cell = start + part.repeat(MAX_CELL_CHARS / part.length)
                repeat(10) {
                    withoutOwners(cell)
                    withoutOwners(cell, isFromPictures = true)
                }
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

    /** The IBAN is the example in SWIFT's registry. */
    @Test
    fun anIbanTellsTheBankAndTheAccountWhenNothingElseDoes() {
        fun read(vararg preface: String) = parse(
            table(
                *preface,
                "יתרה | חובה | זכות | תיאור | תאריך",
                "1,500.00 | | 500.00 | הפקדה | 01/12/2026",
                "1,400.00 | 100.00 | | חשמל | 02/12/2026"
            )
        ).let { it.institution to it.lastDigits }

        // The number is printed before its label, and the bank's name is only in a picture.
        val account = "999999/99 | חשבון מספר"
        assertEquals(
            "לאומי" to "9999",
            read("IL62 0108 0000 0009 9999 999 | (IBAN) מספר זה\"ב", account)
        )
        assertEquals("הפועלים" to "8901", read("בנק הפועלים", "חשבון | 12-345-678901", IBAN))
        val other = "IL880990000000099999999"
        // A bank whose code isn't known has no name here, and its account is told all the same.
        assertEquals(null to "9999", read("$other | זה\"ב"))
        assertEquals("Leumi", ibanOwnerIn(listOf("IBAN $IBAN", "Balance"))!!.bank)
        assertEquals("לאומי", ibanOwnerIn(listOf("IBAN $IBAN", "יתרה"))!!.bank)
        // The same one twice is still one.
        assertEquals("Leumi", ibanOwnerIn(listOf("IBAN $IBAN", IBAN.lowercase()))!!.bank)
        // Another digit, or two accounts, tell nothing.
        assertEquals(null to null, read("IL62 0108 0000 0009 9999 998 | זה\"ב"))
        assertEquals(null to null, read("$IBAN | זה\"ב", "IL89 0108 0000 0009 9999 998"))
    }

    @Test
    fun aCardIsntOfTheBankThatPaysForIt() {
        val read = parse(
            table(
                "$IBAN | חשבון לחיוב",
                "תאריך | בית עסק | סכום חיוב",
                "01/12/2026 | מכולת | 50.00"
            )
        )
        assertNull(read.institution)
        assertNull(read.lastDigits)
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

    /** Prints each text of a line with its right edge at the place given for its column. */
    private fun Page.line(y: Float, columns: List<Float>, vararg cells: String) =
        cells.forEachIndexed { index, text ->
            if (text.isNotEmpty()) right(1, y, columns[index], text)
        }

    @Test
    fun aPdfsLongNameStaysUnderItsOwnTitle() {
        val columns = listOf(80f, 160f, 240f, 320f, 420f, 560f)
        val name = "העברה לחשבון של חברת הדוגמה הגדולה"
        val page = Page().apply {
            line(80f, columns, "יתרה", "זכות", "חובה", "אסמכתא", "תיאור", "תאריך")
            line(95f, columns, "900.00", "", "100.00", "", name, "01/12/2026")
            line(110f, columns, "850.00", "", "50.00", "4321", "מים", "02/12/2026")
        }
        val read = parse(pdfTable(cellsOf(page.glyphs)))
        assertEquals(listOf(name, "מים"), read.rows.map { it.description })
        assertEquals(listOf("", "4321"), read.rows.map { it.reference })
    }

    @Test
    fun aPdfsNameUnderTwoTitlesGoesToTheCloserOne() {
        fun cell(y: Float, left: Float, right: Float, text: String) =
            PdfCell(page = 1, y = y, left = left, right = right, text = text)

        val read = parse(
            pdfTable(
                listOf(
                    cell(80f, 20f, 50f, "חובה"),
                    cell(80f, 85f, 100f, "Ref"),
                    cell(80f, 215f, 240f, "תיאור"),
                    cell(80f, 300f, 340f, "תאריך"),
                    cell(95f, 20f, 50f, "100.00"),
                    // It starts with one title and ends with the other.
                    cell(95f, 85f, 240f, "העברה לחשבון של חברת הדוגמה"),
                    cell(95f, 290f, 340f, "01/12/2026")
                )
            )
        )
        assertEquals("העברה לחשבון של חברת הדוגמה", read.rows.single().description)
        assertEquals("", read.rows.single().reference)
    }

    @Test
    fun aPdfsNameInPartsStaysUnderItsTitle() {
        fun cell(y: Float, left: Float, right: Float, text: String) =
            PdfCell(page = 1, y = y, left = left, right = right, text = text)

        val read = parse(
            pdfTable(
                listOf(
                    cell(80f, 20f, 50f, "חובה"),
                    cell(80f, 85f, 100f, "Ref"),
                    cell(80f, 215f, 240f, "תיאור"),
                    cell(80f, 400f, 450f, "תאריך"),
                    cell(95f, 20f, 50f, "100.00"),
                    // Together they start closer to the other title than they end to their own.
                    cell(95f, 95f, 240f, "קבע לחברת הדוגמה"),
                    cell(95f, 250f, 290f, "הוראת"),
                    cell(95f, 400f, 450f, "01/12/2026"),
                    cell(105f, 215f, 240f, "לגז")
                )
            )
        )
        assertEquals("הוראת קבע לחברת הדוגמה לגז", read.rows.single().description)
        assertEquals("", read.rows.single().reference)
    }

    @Test
    fun aPdfsTitlesMayTakeTwoLines() {
        val columns = listOf(100f, 200f, 300f, 450f, 560f)
        val page = Page().apply {
            right(1, 60f, 560f, "עסקאות בארץ")
            line(80f, columns, "סכום", "סכום", "תאריך", "שם בית", "תאריך")
            line(90f, columns, "חיוב", "עסקה", "חיוב", "העסק", "עסקה")
            line(110f, columns, "50.00", "150.00", "10/12/2026", "מכולת", "01/12/2026")
        }
        val read = parse(pdfTable(cellsOf(page.glyphs)))
        assertEquals(StatementKind.Card, read.kind)
        val row = read.rows.single()
        assertEquals(LocalDate.of(2026, 12, 1), row.day)
        assertEquals(LocalDate.of(2026, 12, 10), row.chargeDay)
        assertEquals("מכולת", row.description)
        assertEquals(-5000L, row.amount)
        assertEquals(15000L, row.originalAmount)
    }

    @Test
    fun aPdfsWrappedNameIsReadWhole() {
        val columns = listOf(100f, 250f, 420f, 560f)

        fun names(print: Page.() -> Unit) = parse(
            pdfTable(
                cellsOf(
                    Page().apply {
                        line(80f, columns, "יתרה", "חובה", "תיאור", "תאריך")
                        print()
                    }.glyphs
                )
            )
        ).rows.map { it.description }

        val expected = listOf("הוראת קבע לחברת הדוגמה", "מים")
        assertEquals(
            expected,
            names {
                line(100f, columns, "900.00", "100.00", "הוראת קבע", "01/12/2026")
                line(110f, columns, "", "", "לחברת הדוגמה")
                line(125f, columns, "850.00", "50.00", "מים", "02/12/2026")
            }
        )
        // Hebrew goes on from the right also when a wide space parts it.
        assertEquals(
            expected,
            names {
                line(100f, columns, "900.00", "100.00", "הוראת קבע", "01/12/2026")
                right(1, 110f, 420f, "לחברת")
                right(1, 110f, 380f, "הדוגמה")
                line(125f, columns, "850.00", "50.00", "מים", "02/12/2026")
            }
        )
        // The same when it's the transaction's own line that is parted.
        assertEquals(
            listOf("הוראת קבע לגז", "מים"),
            names {
                line(100f, columns, "900.00", "100.00", "", "01/12/2026")
                right(1, 100f, 420f, "הוראת")
                right(1, 100f, 380f, "קבע")
                line(110f, columns, "", "", "לגז")
                line(125f, columns, "850.00", "50.00", "מים", "02/12/2026")
            }
        )
        // The day in the middle of the two lines.
        assertEquals(
            expected,
            names {
                line(100f, columns, "", "", "הוראת קבע")
                line(105f, columns, "900.00", "100.00", "", "01/12/2026")
                line(110f, columns, "", "", "לחברת הדוגמה")
                line(125f, columns, "850.00", "50.00", "מים", "02/12/2026")
            }
        )
    }

    @Test
    fun aPdfsNameMayTakeTwoLinesOverItsDay() {
        val columns = listOf(100f, 250f, 420f, 560f)

        fun names(print: Page.() -> Unit) = parse(
            Page().apply {
                line(80f, columns, "יתרה", "חובה", "תיאור", "תאריך")
                print()
            }
        ).rows.map { it.description }

        // As far from each other as from the day.
        assertEquals(
            listOf("הוראת קבע לחברת הדוגמה", "מים"),
            names {
                line(100f, columns, "", "", "הוראת")
                line(110f, columns, "", "", "קבע")
                line(120f, columns, "900.00", "100.00", "לחברת הדוגמה", "01/12/2026")
                line(135f, columns, "850.00", "50.00", "מים", "02/12/2026")
            }
        )
        // Between two transactions, the widest space tells where one name ends.
        assertEquals(
            listOf("הוראת קבע לחברת הדוגמה", "העברה לחשבון אחר"),
            names {
                line(100f, columns, "900.00", "100.00", "הוראת קבע", "01/12/2026")
                line(110f, columns, "", "", "לחברת הדוגמה")
                line(122f, columns, "", "", "העברה")
                line(131f, columns, "", "", "לחשבון")
                line(141f, columns, "850.00", "50.00", "אחר", "02/12/2026")
            }
        )
    }

    @Test
    fun aNameGoesOnWithItsOwnTransactionWhenItsDayIsLeftOut() {
        val columns = listOf(100f, 250f, 420f, 560f)
        val page = Page().apply {
            line(80f, columns, "יתרה", "חובה", "תיאור", "תאריך")
            line(95f, columns, "900.00", "100.00", "חשמל", "01/12/2026")
            line(110f, columns, "850.00", "50.00", "הוראת קבע", "")
            line(120f, columns, "", "", "לחברת הדוגמה")
            line(132f, columns, "800.00", "50.00", "מים", "02/12/2026")
        }
        val read = parse(page)
        assertEquals(
            listOf("חשמל", "הוראת קבע לחברת הדוגמה", "מים"),
            read.rows.map { it.description }
        )
        assertEquals(listOf(1, 1, 2), read.rows.map { it.day.dayOfMonth })
    }

    @Test
    fun aRemarkUnderAnotherColumnIsNoPartOfAName() {
        val columns = listOf(100f, 250f, 420f, 560f)
        val page = Page().apply {
            line(80f, columns, "יתרה", "חובה", "תיאור", "תאריך")
            line(95f, columns, "900.00", "100.00", "חשמל", "01/12/2026")
            line(105f, columns, "", "משוער", "לבית")
            line(120f, columns, "850.00", "50.00", "מים", "02/12/2026")
        }
        val read = parse(page)
        assertEquals(listOf("חשמל", "מים"), read.rows.map { it.description })
        assertEquals(SumCheck.AddsUp, read.sums)
    }

    @Test
    fun aSectionsNameIsNoPartOfAPdfsTransaction() {
        val columns = listOf(100f, 420f, 560f)

        fun read(vararg names: String) = parse(
            Page().apply {
                line(80f, columns, "סכום חיוב", "בית עסק", "תאריך")
                line(95f, columns, "50.00", "מכולת", "01/12/2026")
                names.forEachIndexed { index, name ->
                    line(107f + index * 24f, columns, "", name)
                    line(119f + index * 24f, columns, "20.00", "קפה", "02/12/2026")
                }
            }
        )
        listOf("עסקאות", "עסקות").forEach { word ->
            val pending = read("$word שטרם נקלטו")
            assertEquals("מכולת", pending.rows.single().description)
            assertEquals(1, pending.pending)
            val posted = read("$word שטרם נקלטו", "$word בארץ")
            assertEquals(listOf("מכולת", "קפה"), posted.rows.map { it.description })
            assertEquals(1, posted.pending)
            assertEquals(1, read("$word עתידיות").pending)
        }
    }

    @Test
    fun aSectionsNameRightOverTwoLinesOfTitlesIsNoTitle() {
        val columns = listOf(100f, 200f, 300f, 450f, 560f)
        val page = Page().apply {
            right(1, 65f, 450f, "עסקאות שטרם נקלטו")
            line(80f, columns, "סכום", "סכום", "תאריך", "שם בית", "תאריך")
            line(90f, columns, "חיוב", "עסקה", "חיוב", "העסק", "עסקה")
            line(110f, columns, "50.00", "150.00", "10/12/2026", "מכולת", "01/12/2026")
        }
        val read = parse(page)
        assertEquals(1, read.pending)
        assertTrue(read.rows.isEmpty())
    }

    /** An account's page that prints each day once and without its year, as Leumi's does. */
    private fun accountPage(vararg preface: String) = Page().apply {
        val columns = listOf(120f, 220f, 320f, 370f, 500f, 535f, 575f)
        preface.forEachIndexed { index, text -> right(1, 30f + index * 12f, 575f, text) }
        line(80f, columns, "יתרה", "חובה", "זכות", "אסמכתא", "מקור", "ערך", "תאריך")
        line(95f, columns, "50.00 ח חובה", "150.00", "", "111", "חשמל", "", "30/12")
        // The balance a little over the line of the rest.
        line(107.6f, columns, "950.00")
        line(110f, columns, "", "", "1,000.00", "222", "משכורת", "", "")
        line(125f, columns, "1,150.00", "", "200.00", "333", "העברה", "", "2/01")
    }

    private fun parse(page: Page) = parse(pdfTable(cellsOf(page.glyphs)))

    @Test
    fun daysWithoutAYearOrPrintedOnceAreRead() {
        val page = accountPage("תאריך: 05/01/2026", "דף חשבון")
        assertTrue(looksLikeStatement(cellsOf(page.glyphs)))
        val read = parse(page)
        assertEquals(StatementKind.Bank, read.kind)
        assertEquals(
            listOf(
                LocalDate.of(2025, 12, 30),
                LocalDate.of(2025, 12, 30),
                LocalDate.of(2026, 1, 2)
            ),
            read.rows.map { it.day }
        )
        assertEquals(listOf(-15000L, 100000L, 20000L), read.rows.map { it.amount })
        assertEquals(listOf(-5000L, 95000L, 115000L), read.rows.map { it.balance })
        assertEquals(listOf("חשמל", "משכורת", "העברה"), read.rows.map { it.description })
        assertEquals(SumCheck.AddsUp, read.sums)
        assertTrue(read.unread.isEmpty())
    }

    @Test
    fun aDayWithoutAYearIsNotGuessed() {
        assertTrue(parse(accountPage()).rows.isEmpty())
        // The statement may be of either.
        val unsure = parse(accountPage("תאריך: 05/01/2026", "מיום: 01/01/2024"))
        assertTrue(unsure.rows.isEmpty())
        assertEquals(3, unsure.unread.size)
    }

    private val yearless = "תאריך | תיאור | חובה | יתרה"

    @Test
    fun aPeriodThatIsNotOverYetTellsTheYear() {
        val rows = arrayOf("02/12 | חשמל | 100.00 | 900.00", "15/12 | מים | 50.00 | 850.00")
        listOf("01/12/2026 - 31/12/2026", "01/01/2026 - 31/12/2026", "20/12/2026").forEach {
            val read = parse(table("לתקופה $it", yearless, *rows))
            assertEquals(
                it,
                listOf(LocalDate.of(2026, 12, 2), LocalDate.of(2026, 12, 15)),
                read.rows.map { row -> row.day }
            )
        }
        // A card's last day, years ahead, isn't the statement's.
        val old = parse(table("05/01/2026 בתוקף עד 31/12/2030", yearless, *rows))
        assertEquals(listOf(2025, 2025), old.rows.map { it.day.year })
    }

    @Test
    fun aDaySoonAfterTheOnlyDateMayBeOfEitherYear() {
        val read = parse(
            table(
                "יתרה ליום 30/11/2026",
                yearless,
                "02/12 | חשמל | 100.00 | 900.00",
                "15/12 | מים | 50.00 | 850.00"
            )
        )
        assertTrue(read.rows.isEmpty())
        assertEquals(2, read.unread.size)
    }

    @Test
    fun aChargeDayWithoutAYearComesAfterItsPurchase() {
        fun chargeDay(day: String, charged: String) = parse(
            table(
                "תאריך הפקה: 15/12/2026",
                "תאריך עסקה | שם בית עסק | סכום חיוב | תאריך חיוב",
                "$day | מכולת | 50.00 | $charged"
            )
        ).rows.single().chargeDay
        assertEquals(LocalDate.of(2027, 1, 2), chargeDay("05/12", "02/01"))
        assertEquals(LocalDate.of(2026, 12, 10), chargeDay("20/11/2026", "10/12"))
        assertEquals(LocalDate.of(2026, 2, 10), chargeDay("05/02/2026", "10/02"))
        // A payment for a purchase of long ago may be of either year.
        assertNull(chargeDay("01/11/2025", "10/12"))
    }

    @Test
    fun daysWithoutAYearMayPrintTheMonthFirst() {
        val read = parse(
            table(
                "Account statement 12/15/2026",
                "Date | Description | Amount | Balance",
                "11/25 | Gas | -10.00 | 90.00",
                "12/05 | Water | -5.00 | 85.00"
            )
        )
        assertEquals(
            listOf(LocalDate.of(2026, 11, 25), LocalDate.of(2026, 12, 5)),
            read.rows.map { it.day }
        )
        assertEquals(DateOrder.Unclear, dateOrder(listOf("11/25", "25/11")))
        val days = StatementDays(LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 15))
        assertNull(readDayAndMonth("11/05", days, DateOrder.Unclear))
        assertEquals(LocalDate.of(2026, 11, 25), readDayAndMonth("11/25", days, DateOrder.Unclear))
    }

    @Test
    fun theStatementsOwnDateGoesByTheOrderOfItsDays() {
        fun days(preface: String, vararg days: String) = parse(
            table(
                preface,
                "Date | Description | Amount | Balance",
                *days.mapIndexed { index, day -> "$day | Gas | -10.00 | ${90 - index * 10}.00" }
                    .toTypedArray()
            )
        ).rows.map { it.day }

        // The first of May, as the days under it print the month first.
        val april = listOf(LocalDate.of(2026, 4, 25), LocalDate.of(2026, 4, 26))
        assertEquals(april, days("Statement date 05/01/2026", "04/25", "04/26"))
        // One that can only be day first tells of those beside it.
        assertEquals(april, days("01/04/2026 - 30/04/2026", "04/25", "04/26"))
        // Nothing tells which of the two it is.
        assertTrue(days("Statement date 05/01/2026", "04/25", "26/04").isEmpty())
    }

    @Test
    fun aTotalWithoutADayIsNoTransactionOfTheOneAbove() {
        val read = parse(
            table(
                yearless,
                "02/12/2026 | מים | 50.00 | 850.00",
                "01/12/2026 | חשמל | 100.00 | 900.00",
                " | סה\"כ | 150.00 | 1,000.00"
            )
        )
        assertEquals(listOf("מים", "חשמל"), read.rows.map { it.description })
        assertEquals(SumCheck.AddsUp, read.sums)
    }

    @Test
    fun aLineWithoutADayIsReadOnlyWhenTheBalanceFollows() {
        val title = "תאריך | תיאור | חובה | יתרה"
        val first = "01/12/2026 | חשמל | 100.00 | 900.00"
        val read = parse(table(title, first, " | מים | 50.00 | 850.00"))
        assertEquals(listOf(1, 1), read.rows.map { it.day.dayOfMonth })
        val unsure = parse(table(title, first, " | מים | 50.00 | 800.00"))
        assertEquals("חשמל", unsure.rows.single().description)
        assertEquals(1, unsure.unread.size)
    }

    @Test
    fun aLineWithoutADayIsOfTheLastDayPrintedEvenIfNothingMovedThen() {
        val title = "תאריך | תיאור | חובה | יתרה"
        val first = "01/12/2026 | חשמל | 100.00 | 900.00"
        val last = " | מים | 50.00 | 850.00"
        val read = parse(table(title, first, "02/12/2026 | הודעה | 0.00 | 900.00", last))
        assertEquals(listOf(1, 2), read.rows.map { it.day.dayOfMonth })
        // A day that can't be read isn't the one before it either.
        listOf("32/12/2026", "??/12/2026", "יום 2").forEach { day ->
            val unsure = parse(table(title, first, "$day | הודעה | 0.00 | 900.00", last))
            assertEquals(day, "חשמל", unsure.rows.single().description)
            assertEquals(day, 1, unsure.unread.size)
        }
        // A page's number is no day, nor are words alone, such as a balance brought over from it.
        listOf("יתרה מועברת | | | 900.00", "עמוד 2", "Page 2 | | |").forEach { between ->
            val nextPage = parse(table(title, first, between, last))
            assertEquals(between, listOf(1, 1), nextPage.rows.map { it.day.dayOfMonth })
        }
    }

    @Test
    fun aPdfsNameRightBesideItsDayIsAColumnOfItsOwn() {
        val columns = listOf(150f, 263f, 310f, 500f, 550f)
        val page = Page().apply {
            line(80f, columns, "הערות", "סכום", "סכום", "שם בית העסק/העסקה", "תאריך")
            line(88f, columns, "", "החיוב", "העסקה", "", "העסקה")
            line(100f, columns, "", "50.00", "50.00")
            // With the number of a remark before the day.
            right(1, 100f, 557.5f, "1 01/12/26 מכולת השכונה")
            line(112f, columns, "", "20.00", "20.00")
            right(1, 112f, 550f, "02/12/26 קפה")
            line(124f, columns, "", "70.00")
            right(1, 124f, 550f, "סה\"כ חיוב לתאריך 10/12/26 :")
        }
        val name = Page().apply { right(1, 40f, 550f, "פירוט חיובים") }
        assertTrue(looksLikeStatement(cellsOf(name.glyphs + page.glyphs)))
        val read = parse(page)
        assertEquals(StatementKind.Card, read.kind)
        assertEquals(listOf("מכולת השכונה", "קפה"), read.rows.map { it.description })
        assertEquals(listOf(1, 2), read.rows.map { it.day.dayOfMonth })
        assertEquals(SumCheck.AddsUp, read.sums)
        assertTrue(read.unread.isEmpty())
    }

    @Test
    fun aSectionMayGoOnOverThePage() {
        val title = "תאריך | בית עסק | סכום חיוב"

        fun sums(second: String) = parse(
            table(
                "עסקות בחו\"ל",
                title,
                "01/12/2026 | מלון | 10.00",
                "סה\"כ | | 10.00",
                "עסקות בארץ",
                title,
                "02/12/2026 | מכולת | 50.00",
                second,
                title,
                "03/12/2026 | קפה | 15.00",
                "סה\"כ | | 65.00"
            )
        ).sums
        assertEquals(SumCheck.AddsUp, sums("עסקות בארץ - המשך"))
        assertEquals(SumCheck.Off(5000, null), sums("עסקות אחרות"))
    }

    @Test
    fun theNumberOfThePageBesideTheTitlesMakesNoOtherTable() {
        val title = "תאריך | בית עסק | סכום חיוב | הערות"
        listOf(
            arrayOf("עסקות בארץ - המשך", "$title | 2 מתוך 3"),
            // On a line of its own, it's no name of another table either.
            arrayOf("2 מתוך 3", title)
        ).forEach { nextPage ->
            val read = parse(
                table(
                    "עסקות בחו\"ל",
                    title,
                    "01/12/2026 | מלון | 10.00 |",
                    "סה\"כ | | 10.00 |",
                    "עסקות בארץ",
                    title,
                    "02/12/2026 | מכולת | 50.00 | .",
                    *nextPage,
                    "03/12/2026 | קפה | 15.00 | הוראת קבע |",
                    "סה\"כ | | 65.00 | |"
                )
            )
            assertEquals(SumCheck.AddsUp, read.sums)
            assertEquals(listOf("", "", "הוראת קבע"), read.rows.map { it.details })
        }
    }

    @Test
    fun theMonthOverATableIsNoNumberOfAPage() {
        val title = "תאריך | בית עסק | סכום חיוב"
        val read = parse(
            table(
                "11/2026",
                title,
                "01/11/2026 | מלון | 10.00",
                "סה\"כ | | 10.00",
                "12/2026",
                title,
                "01/12/2026 | מכולת | 20.00",
                "סה\"כ | | 20.00"
            )
        )
        assertEquals(SumCheck.AddsUp, read.sums)
    }

    @Test
    fun aTableWithOtherTitlesGoesOnFromNoOther() {
        val read = parse(
            table(
                "עסקות בחו\"ל",
                "תאריך | בית עסק | סכום חיוב",
                "01/12/2026 | מלון | 10.00",
                "סה\"כ | | 10.00",
                "עסקות בארץ",
                "תאריך | בית עסק | סכום חיוב",
                "02/12/2026 | מכולת | 50.00",
                "עסקות אחרות - המשך",
                "תאריך | בית עסק | סכום חיוב | הערות",
                "03/12/2026 | קפה | 15.00 |",
                "סה\"כ | | 65.00 |"
            )
        )
        assertEquals(SumCheck.Off(5000, null), read.sums)
    }

    @Test
    fun aSourceIsTheDescriptionOnlyWhenNothingElseIs() {
        assertEquals(
            StatementColumn.Description,
            headerIn(listOf("חובה", "מקור", "תאריך"))?.get(1)
        )
        val both = headerIn(listOf("חובה", "מקור", "תיאור", "תאריך"))
        assertNull(both?.get(1))
        assertEquals(StatementColumn.Description, both?.get(2))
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
