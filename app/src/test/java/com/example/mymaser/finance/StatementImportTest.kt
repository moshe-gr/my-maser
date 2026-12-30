package com.example.mymaser.finance

import com.example.mymaser.ai.gemini.AiError
import com.example.mymaser.ai.reading.parseTableReply
import com.example.mymaser.finance.data.Account
import com.example.mymaser.finance.data.Statement
import com.example.mymaser.finance.paper.LoanPaperKind
import com.example.mymaser.finance.paper.PaperKind
import com.example.mymaser.finance.scan.PageCover
import com.example.mymaser.finance.scan.PagePoint
import com.example.mymaser.finance.scan.ScanPage
import com.example.mymaser.finance.statement.Installment
import com.example.mymaser.finance.statement.ParsedStatement
import com.example.mymaser.finance.statement.RowState
import com.example.mymaser.finance.statement.StatementColumn
import com.example.mymaser.finance.statement.StatementKind
import com.example.mymaser.finance.statement.StatementRead
import com.example.mymaser.finance.statement.StatementRow
import com.example.mymaser.finance.statement.StatementTable
import com.example.mymaser.finance.statement.SumCheck
import com.example.mymaser.finance.statement.mergeStatement
import com.example.mymaser.finance.statement.ofPages
import com.example.mymaser.finance.statement.parseStatement
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private val DAY = LocalDate.of(2026, 12, 1)

private fun row(description: String, amount: Long = -5_000) =
    StatementRow(DAY, amount, "ILS", description)

private val account = Account(1, StatementKind.Bank, "Savings", "1234", "ILS")

private fun review(rows: List<StatementRow>, account: Account = newAccount(parsed(rows))) =
    StatementImport.Review(
        table = StatementTable(emptyList()),
        documentHash = "hash",
        parsed = parsed(rows),
        rows = emptyList(),
        accounts = emptyList(),
        account = account,
        dataVersion = 0,
        columns = null,
        importedBefore = null
    )

private val columns = StatementImport.Columns(
    table = StatementTable(emptyList()),
    documentHash = "hash",
    columns = emptyMap(),
    kind = StatementKind.Bank,
    titles = emptyList(),
    samples = emptyList()
)

private val pages = StatementImport.Covering(
    List(2) { ScanPage(byteArrayOf(it.toByte())) },
    "hash"
).covering(1, PageCover(listOf(PagePoint(0f, 0f)), 0.1f))

private fun parsed(rows: List<StatementRow>) = ParsedStatement(
    StatementKind.Bank,
    rows,
    SumCheck.None,
    lastDigits = "1234",
    institution = "Example Bank"
)

class StatementImportTest {

    private fun stored(rows: List<StatementRow>) = mergeStatement(rows, emptyList())
        .mapIndexed { index, row -> row.toTxn().copy(id = index + 1L, accountId = account.id) }

    @Test
    fun `what Gemini copied out of a picture is checked like any statement`() {
        fun read(lastBalance: String) = parseStatement(
            StatementTable(
                parseTableReply(
                    """{"rows":[["Example Bank"],
                    ["Date","Description","Debit","Credit","Balance"],
                    ["01/12/2026","Shop","40.00","","960.00"],
                    ["02/12/2026","Salary","","500.00","1,460.00"],
                    ["03/12/2026","Unclear","?","","?"],
                    ["04/12/2026","Shop","60.00","","$lastBalance"]]}"""
                ).orEmpty(),
                isFromPictures = true
            ),
            DAY.plusDays(20),
            "ILS"
        )!!

        // The unclear line took 100, and the last balance shows it.
        val parsed = read("1,300.00")
        assertEquals(listOf(-4_000L, 50_000L, -6_000L), parsed.rows.map { it.amount })
        assertEquals(1, parsed.unread.size)
        assertEquals(10_000L, (parsed.sums as SumCheck.Off).by)
    }

    @Test
    fun `a line of which Gemini could read neither day nor amount is said to be missing`() {
        val rows = listOf(
            listOf("Date", "Merchant", "Details", "Charge amount"),
            listOf("01/12/2026", "Shop", "Food", "40.00"),
            listOf("?", "Market", "Food", "?"),
            listOf("", "Purchases abroad", "", "")
        )
        val parsed = parseStatement(StatementTable(rows, true), DAY, "ILS")!!
        assertEquals(listOf(-4_000L), parsed.rows.map { it.amount })
        assertEquals(listOf("? Market Food ?"), parsed.unread)
    }

    @Test
    fun `a line isn't taken for money in when what went out couldn't be read, nor the reverse`() {
        val rows = listOf(
            listOf("Date", "Description", "Debit", "Credit", "Balance"),
            listOf("01/12/2026", "Shop", "?", "50.00", ""),
            listOf("01/12/2026", "Salary", "50.00", "?", ""),
            listOf("01/12/2026", "Market", "40.00", "", "")
        )
        val parsed = parseStatement(StatementTable(rows, true), DAY, "ILS")!!
        assertEquals(listOf("Market"), parsed.rows.map { it.description })
        assertEquals(2, parsed.unread.size)
    }

    @Test
    fun `what the phone read of a picture is shown only when it says something`() {
        val table = StatementTable(emptyList())
        val shown = review(listOf(row("Shop")))
        assertTrue(shown.isUnderstood)
        val unread = shown.copy(parsed = shown.parsed.copy(unread = List(5) { "? Shop ?" }))
        assertFalse(unread.isUnderstood)
        val loan = StatementImport.LoanReview(table, "hash", LoanPaperKind.Balance, emptyList())
        assertTrue(loan.isUnderstood)
        assertFalse(loan.copy(layout = "xxx | 99").isUnderstood)
        assertFalse(StatementImport.Failed(StatementRead.Reason.Unknown).isUnderstood)
        val payslip = StatementImport.PayslipReview(table, "hash", PayslipDraft(currency = "ILS"))
        assertTrue(payslip.isUnderstood)
        assertFalse(payslip.copy(layout = "xxx | 99").isUnderstood)
        // The user says which column is which.
        assertTrue(columns.isUnderstood)
        assertEquals(
            listOf(PaperKind.Loan, PaperKind.Payslip, PaperKind.Statement, PaperKind.Statement),
            listOf(loan, payslip, columns, shown).map { it.paperKind }
        )
    }

    @Test
    fun `the pages are covered only when the phone understood nothing on them`() {
        val shown = review(listOf(row("Shop")))
        assertEquals(shown, pages.orRead(shown))
        val form = StatementImport.PayslipReview(
            StatementTable(emptyList()),
            "hash",
            PayslipDraft(currency = "ILS"),
            layout = "xxx | 99"
        )
        listOf(null, form, StatementImport.Failed(StatementRead.Reason.Unknown)).forEach {
            assertEquals(pages.copy(isUnreadOnPhone = true), pages.orRead(it))
        }
        // That would say that nothing was sent.
        val sent = pages.afterProblem(AiError.Network)
        assertEquals(sent, sent.orRead(null))
        // Of a PDF, there's the form of the kind that the user chose to fill in, and no other's.
        val pdf = pages.copy(isPdf = true, before = review(listOf(row("Shop"))))
        val filling = pdf.orRead(form, dataVersion = 3) as StatementImport.Covering
        assertEquals(form to 3, filling.before to filling.dataVersion)
        val failed = StatementImport.Failed(StatementRead.Reason.Unknown)
        assertNull((filling.orRead(failed) as StatementImport.Covering).before)
    }

    @Test
    fun `only the pages of what's shown go to Gemini instead of it`() {
        val shown = review(listOf(row("Shop"))).naming("Savings")
        val asked = pages.insteadOf(shown, dataVersion = 3)!!
        // It's kept with what the user did in it, to go back to.
        assertEquals(shown to 3, asked.before to asked.dataVersion)
        assertEquals(pages.covers, asked.covers)
        assertNull(pages.copy(documentHash = "other").insteadOf(shown, 3))
        assertNull(pages.insteadOf(shown.copy(isSaving = true), 3))
        assertNull(pages.insteadOf(shown.copy(isComparing = true), 3))
        assertNull(pages.insteadOf(StatementImport.Reading, 3))

        // What couldn't be read isn't worth going back to, but it may be another kind.
        val source = PaperSource(StatementTable(emptyList()), "hash")
        val failed = StatementImport.Failed(StatementRead.Reason.Unknown, source = source)
        val unread = pages.insteadOf(failed, 3)!!
        assertEquals(null to source, unread.before to unread.source)
        // A list of columns isn't what a loan's letter is, unless the user said so.
        val chosen = columns.choosing(emptyMap(), StatementKind.Bank)
        assertEquals(
            listOf(PaperKind.Loan, PaperKind.Loan, PaperKind.Statement, PaperKind.Statement),
            listOf(failed, columns, chosen, shown)
                .map { pages.insteadOf(it, 3, likely = PaperKind.Loan)!!.kind }
        )
    }

    @Test
    fun `a problem with Gemini doesn't lose what the phone read`() {
        val shown = review(listOf(row("Shop")))
        val asked = pages.insteadOf(shown, 0)!!
        assertEquals(shown, asked.afterProblem(AiError.Network).before)
        val table = StatementTable(emptyList())
        val form = StatementImport.LoanReview(
            table,
            "hash",
            LoanPaperKind.Balance,
            emptyList(),
            layout = "xxx | 99"
        )
        // A form to fill in is better than nothing, but not than what the phone read.
        assertEquals(asked.afterProblem(AiError.Failed), asked.orSent(form))
        assertEquals(form, pages.orSent(form))
        assertEquals(shown, asked.orSent(shown))
        val nothing = StatementImport.Failed(StatementRead.Reason.Unknown)
        assertEquals(pages.afterProblem(AiError.Failed), pages.orSent(nothing))
    }

    @Test
    fun `what was read of a PDF that isn't understood is there to go back to`() {
        val source = PaperSource(StatementTable(emptyList(), pdfPages = 1), "hash")
        val partly = review(listOf(row("Shop")))
        val form = StatementImport.LoanReview(
            source.table,
            "hash",
            LoanPaperKind.Balance,
            emptyList(),
            layout = "xxx | 99"
        )
        listOf(partly, form).forEach { shown ->
            val asked = pages.ofUnknownPdf(shown, PaperKind.Loan, source, dataVersion = 3)
            assertEquals(shown to 3, asked.before to asked.dataVersion)
            assertTrue(asked.isPdf && asked.isUnreadOnPhone)
            assertEquals(shown, asked.afterProblem(AiError.Network).before)
            // The phone didn't understand it either, so Gemini's reading is no worse.
            assertEquals(form, asked.orSent(form))
        }
        assertTrue(form.isForm)
        assertFalse(partly.isForm || form.choosing(LoanPaperKind.Terms).isForm)
        val failed = StatementImport.Failed(StatementRead.Reason.Unknown, source = source)
        assertNull(pages.ofUnknownPdf(failed, PaperKind.Loan, source, 3).before)
    }

    @Test
    fun `pages that can't be drawn aren't offered again`() {
        val table = StatementTable(emptyList(), pdfPages = 2)
        val source = PaperSource(table, "hash")
        listOf(
            review(listOf(row("Shop"))).copy(table = table),
            columns.copy(table = table),
            StatementImport.LoanReview(table, "hash", LoanPaperKind.Balance, emptyList()),
            StatementImport.PayslipReview(table, "hash", PayslipDraft(currency = "ILS")),
            StatementImport.Failed(StatementRead.Reason.Unknown, source = source)
        ).forEach { shown ->
            assertTrue(shown.source!!.table.canBeCovered)
            assertFalse(shown.withoutPages().source!!.table.canBeCovered)
        }
    }

    @Test
    fun `reading again asks first once the user did anything`() {
        val shown = review(listOf(row("Shop")))
        assertFalse(shown.isEdited || columns.isEdited)
        listOf(
            shown.naming("Savings"),
            shown.adding(0, true),
            shown.addingTo(account),
            shown.saying(hasMinusForOut = true),
            columns.choosing(emptyMap(), StatementKind.Card)
        ).forEach { assertTrue("$it", it.isEdited) }
        assertEquals("Savings", shown.naming("Savings").account.name)
        // An account there already keeps its name.
        val kept = shown.addingTo(account)
        assertEquals(kept, kept.naming("Other"))
        assertEquals(emptySet<Int>(), shown.adding(0, true).adding(0, false).added)
    }

    @Test
    fun `a reply without a table isn't one to ask about`() {
        assertFalse(StatementTable(emptyList()).hasCells)
        assertFalse(StatementTable(listOf(listOf("Receipt", ""), listOf("Thanks"))).hasCells)
        assertTrue(StatementTable(listOf(listOf("01/12/2026", "4.00"))).hasCells)
    }

    @Test
    fun `everything saved is known when it comes again`() {
        val rows = listOf(
            row("Shop").copy(reference = "0012", chargeDay = DAY.plusDays(9)),
            row("Sofa").copy(installment = Installment(2, 12), details = "Blue"),
            row("Far shop").copy(originalAmount = 1_300, originalCurrency = "USD", balance = 7)
        )
        val again = mergeStatement(rows, stored(rows).map { it.toKnown() })
        assertTrue(again.all { it.state == RowState.Known })
        val txn = stored(rows)[1]
        assertEquals(2 to 12, txn.installment to txn.installments)
    }

    @Test
    fun `another account under the same id isn't added to`() {
        val shown = review(listOf(row("Shop")), account).copy(added = setOf(0))
        val other = account.copy(name = "Other", lastDigits = "9999")
        val replaced = shown.withAccountAmong(listOf(other))
        assertTrue(replaced.isNewAccount && replaced.added.isEmpty())
        val same = account.copy(id = 7)
        assertEquals(same, shown.withAccountAmong(listOf(other, same)).account)
    }

    @Test
    fun `nothing is saved before the user says which amounts are refunds`() {
        val shown = review(listOf(row("Shop"), row("Refund", 100)), account)
        val unsure = shown.copy(parsed = shown.parsed.copy(signExample = row("Shop")))
        assertTrue(shown.canSave)
        assertFalse(unsure.canSave)
        assertTrue(unsure.copy(hasMinusForOut = true).canSave)
    }

    @Test
    fun `the user's word on one line tells what every minus means`() {
        fun read(vararg rows: String, hasMinusForOut: Boolean? = null) = parseStatement(
            StatementTable(rows.map { row -> row.split("|").map { it.trim() } }),
            DAY.plusMonths(1),
            "ILS",
            StatementKind.Card,
            hasMinusForOut = hasMinusForOut
        )!!
        val title = "Date | Merchant | Amount"
        val grocery = "01/12/2026 | Grocery | -50.00"
        val refunds = arrayOf("02/12/2026 | Refund | 100.00", "03/12/2026 | Refund | 200.00")
        val mostlyMinus = arrayOf("02/12/2026 | Books | -80.00", "03/12/2026 | Refund | 20.00")
        listOf(refunds, mostlyMinus).forEach { others ->
            val rows = arrayOf(title, grocery, *others)
            val asked = read(*rows)
            assertEquals("Grocery", asked.signExample?.description)
            listOf(true to -5_000L, false to 5_000L).forEach { [isPurchase, amount] ->
                val answered = read(*rows, hasMinusForOut = asked.minusForOutIf(isPurchase))
                assertEquals(amount, answered.rows.first().amount)
                // The same answer again changes nothing.
                assertEquals(answered.hasMinusForOut, answered.minusForOutIf(isPurchase))
            }
        }
    }

    @Test
    fun `what a minus means is kept while the amounts are read from the same column`() {
        val columns = mapOf(0 to StatementColumn.Date, 1 to StatementColumn.Amount)
        val shown = StatementImport.Columns(
            StatementTable(emptyList()),
            "hash",
            columns,
            StatementKind.Card,
            titles = emptyList(),
            samples = emptyList(),
            hasMinusForOut = true
        )
        val named = columns + (2 to StatementColumn.Description)
        assertEquals(true, shown.choosing(named, StatementKind.Card).hasMinusForOut)
        assertNull(shown.choosing(columns, StatementKind.Bank).hasMinusForOut)
        val moved = mapOf(0 to StatementColumn.Date, 2 to StatementColumn.Amount)
        assertNull(shown.choosing(moved, StatementKind.Card).hasMinusForOut)
    }

    @Test
    fun `only new rows and ticked ones in doubt are added`() {
        val rows = listOf(row("Shop"), row("Grocery", -700), row("Other name", -900))
        val before = stored(listOf(row("Shop"), row("Something else", -900)))
        val shown =
            review(rows, account).comparedAgain(listOf(account), account, emptyList(), before)
        assertEquals(
            listOf(RowState.Known, RowState.New, RowState.Unsure),
            shown.rows.map { it.state }
        )
        assertEquals(listOf("Grocery"), shown.chosen.map { it.row.description })
        assertEquals(2, shown.copy(added = setOf(0, 2)).chosen.size)
        assertEquals(setOf(1L, 2L), shown.comparedWith)
    }

    @Test
    fun `rows known from a statement that was undone are new again`() {
        val rows = listOf(row("Shop"), row("Other name", -900))
        val before = stored(listOf(row("Shop"), row("Something else", -900)))
        val imported = Statement(1, 1, DAY, DAY, documentHash = "hash", importedOn = DAY)
        val shown = review(rows, account)
            .comparedAgain(listOf(account), account, listOf(imported), before)
            .copy(added = setOf(1), isComparing = true)
        assertEquals(DAY, shown.importedBefore)
        assertFalse(shown.canSave)

        // What's still in doubt stays ticked.
        val partly = shown.comparedAgain(listOf(account), account, emptyList(), before.drop(1))
        assertEquals(listOf(RowState.New, RowState.Unsure), partly.rows.map { it.state })
        assertEquals(setOf(1), partly.added)
        assertEquals(null, partly.importedBefore)

        val undone = shown.comparedAgain(listOf(account), account, emptyList(), emptyList())
        assertTrue(undone.rows.all { it.state == RowState.New } && undone.added.isEmpty())
        assertTrue(undone.canSave)
    }

    @Test
    fun `an account that was deleted meanwhile is chosen again`() {
        val shown = review(listOf(row("Shop")), account)
        val renamed = account.copy(name = "Renamed")
        assertEquals(renamed, shown.accountAmong(listOf(renamed)))
        val same = account.copy(id = 5)
        assertEquals(same, shown.accountAmong(listOf(same)))
        val fresh = shown.accountAmong(emptyList())
        assertEquals(0L to "Savings", fresh.id to fresh.name)

        val typed = review(listOf(row("Shop")))
        val named = typed.copy(account = typed.account.copy(name = "Mine"))
        assertEquals("Example Bank", typed.account.name)
        assertEquals("Mine", named.accountAmong(listOf(account)).name)
    }

    @Test
    fun `columns are asked about only in a list of transactions`() {
        fun columns(vararg rows: List<String>) = StatementImport.Columns(
            StatementTable(rows.toList()),
            "",
            emptyMap(),
            StatementKind.Bank,
            emptyList(),
            emptyList()
        )
        val list = columns(listOf("Sometime", "What"), listOf("01/12/2026", "Shop", "10.00"))
        assertTrue(list.isUnderstoodAs(PaperKind.Statement))
        assertFalse(list.isUnderstoodAs(PaperKind.Loan))
        val letter = columns(listOf("As agreed", "in the branch"))
        assertFalse(letter.isUnderstoodAs(PaperKind.Statement))
    }

    @Test
    fun `Gemini may be asked for a PDF of as many pages as can be covered`() {
        val covered = listOf(0, 1, 10, 11).map {
            StatementTable(emptyList(), pdfPages = it).canBeCovered
        }
        // Of more than ten, the user chooses which.
        assertEquals(listOf(false, true, true, true), covered)
    }

    private val four = StatementImport.Covering(List(4) { ScanPage(byteArrayOf(it.toByte())) }, "")

    @Test
    fun `a page may be sent only after the user looked at it`() {
        assertEquals(1 to false, four.nextToSee to four.canBeSent)
        // From one they went to first, on to those after it and then to those before.
        val there = four.showing(2)
        assertEquals(3, there.nextToSee)
        assertEquals(1, there.showing(3).nextToSee)
        val all = there.showing(3).showing(1)
        assertEquals(null to true, all.nextToSee to all.canBeSent)
        assertEquals(four, four.showing(4))
        // One that's left out needn't be, until it's brought back.
        val left = four.skipping(1, isSkipped = true).showing(2).showing(3)
        assertTrue(left.canBeSent)
        assertFalse(left.skipping(1, isSkipped = false).canBeSent)
        assertTrue(four.keepingOnly(0).canBeSent)
        assertFalse(four.keepingOnly(2).canBeSent)
        assertFalse(four.keepingOnly(0).skipping(0, isSkipped = true).canBeSent)
        // A problem with Gemini isn't a reason to go over them again.
        assertTrue(all.afterProblem(AiError.Network).canBeSent)
    }

    @Test
    fun `a page that's left out keeps its covers for when it's brought back`() {
        val left = pages.skipping(1, isSkipped = true)
        assertEquals(listOf(pages.pages[0]), left.toSend.map { it.first })
        assertEquals(1, left.leftOut)
        assertEquals(pages, left.skipping(1, isSkipped = false))
    }

    /** What's asked of a PDF of 34 pages, before the user chose any. */
    private val long = StatementImport.Covering(
        emptyList(),
        "hash",
        kind = PaperKind.Loan,
        isPdf = true,
        pagesInAll = 34,
        pdf = byteArrayOf(1)
    )

    @Test
    fun `of a long PDF the user chooses the pages, and a loan's likely ones are chosen already`() {
        assertEquals(pages, pages.orChoosing(listOf(1)))
        val choice = long.orChoosing(listOf(4, 2)) as StatementImport.Choosing
        assertEquals(setOf(2, 4) to true, choice.chosen to choice.isSuggested)
        assertEquals(PaperKind.Loan, choice.paperKind)
        val other = choice.choosing(2, isChosen = false).choosing(9, isChosen = true)
        assertEquals(setOf(4, 9) to false, other.chosen to other.isSuggested)
        // For an account, every page with transactions counts, so none is suggested.
        val account = long.copy(kind = PaperKind.Statement).orChoosing(listOf(4, 2))
        account as StatementImport.Choosing
        assertEquals(emptySet<Int>() to false, account.chosen to account.isSuggested)
        // No more than can be covered.
        val most = (1..34).fold(account) { some, page -> some.choosing(page, isChosen = true) }
        assertEquals((1..10).toSet() to false, most.chosen to most.canChooseMore)
        assertEquals(9, most.choosing(10, isChosen = false).chosen.size)
        val all = long.orChoosing((1..34).toList()) as StatementImport.Choosing
        assertEquals(10, all.chosen.size)
    }

    @Test
    fun `chosen pages keep their place in the document, and their covers when others are chosen`() {
        fun page(number: Int) = ScanPage(byteArrayOf(number.toByte()))
        val cover = PageCover(listOf(PagePoint(0f, 0f)), 0.1f)
        val first = long.having(listOf(page(2), page(9)), listOf(2, 9))
            .showing(1).covering(1, cover)
        assertEquals(32, first.leftOut)
        val again = first.skipping(0, isSkipped = true).choosingAgain()!!
        assertEquals(setOf(9), again.chosen)
        val other = again.asked.having(listOf(page(5), page(9)), listOf(5, 9))
        assertEquals(listOf(emptyList(), listOf(cover)), other.covers)
        assertEquals(listOf(5, 9) to emptySet<Int>(), other.numbers to other.skipped)
        // The user looks at them again.
        assertEquals(1, other.nextToSee)
        assertNull(pages.choosingAgain())
    }

    @Test
    fun `what was covered since the pages were first read stays when they're chosen again`() {
        val scan = long.copy(isPdf = false)
        val drawn = listOf(ScanPage(byteArrayOf(2)), ScanPage(byteArrayOf(9)))
        // It's what is kept, with nothing covered yet.
        val before = scan.having(drawn, listOf(2, 9))
        val cover = PageCover(listOf(PagePoint(0f, 0f)), 0.1f)
        val again = before.covering(0, cover).choosingAgain()!!
        assertTrue(again.isForPhone)
        val kept = again.withCovers(before, listOf(2, 9)) as StatementImport.Covering
        assertEquals(listOf(listOf(cover), emptyList()), kept.covers)
        assertEquals(drawn to listOf(2, 9), kept.pages to kept.numbers)
        // Pages that couldn't be drawn are said so as before.
        val failed = again.copy(isUnreadable = true)
        assertEquals(failed, again.withCovers(failed, listOf(2, 9)))
    }

    @Test
    fun `only pages that aren't here yet are drawn when others are chosen`() {
        fun page(number: Int) = ScanPage(byteArrayOf(number.toByte()))
        val asked = long.having(listOf(page(2), page(9)), listOf(2, 9))
        val drawn = mutableListOf<Int>()

        fun choose(vararg numbers: Int) = asked.pagesAt(numbers.toList()) { missing ->
            drawn += missing
            missing.map(::page)
        }?.map { it.picture.single().toInt() }
        assertEquals(listOf(2, 5, 9), choose(2, 5, 9))
        assertEquals(listOf(5), drawn)
        assertEquals(listOf(9), choose(9))
        assertEquals(listOf(5), drawn)
        assertNull(asked.pagesAt(listOf(2, 5)) { null })
    }

    @Test
    fun `the phone reads the chosen pages of a scan first, unless the user turned to Gemini`() {
        fun isForPhone(asked: StatementImport.Covering) =
            (asked.orChoosing() as StatementImport.Choosing).isForPhone
        val scan = long.copy(isPdf = false)
        assertTrue(isForPhone(scan))
        assertFalse(isForPhone(long))
        assertFalse(isForPhone(scan.copy(before = review(listOf(row("Shop"))))))
        assertFalse(isForPhone(scan.afterProblem(AiError.Failed)))
        // What it read is of the pages there were before.
        val source = PaperSource(StatementTable(emptyList()), "hash")
        val page = listOf(ScanPage(byteArrayOf(1)))
        assertNull(scan.copy(source = source).having(page, listOf(3)).source)
        assertEquals(source, long.copy(source = source).having(page, listOf(3)).source)
    }

    @Test
    fun `that the amounts of some of the pages agree says nothing of the whole statement`() {
        val rows = listOf(
            listOf("Date", "Description", "Debit", "Credit", "Balance"),
            listOf("01/12/2026", "Shop", "40.00", "", "960.00"),
            listOf("02/12/2026", "Salary", "", "500.00", "1,460.00"),
            listOf("03/12/2026", "Shop", "60.00", "", "1,400.00")
        )
        val whole = StatementTable(rows, isFromPictures = true)
        assertEquals(SumCheck.AddsUp, parseStatement(whole, DAY.plusDays(20), "ILS")!!.sums)
        val part = parseStatement(whole.copy(leftOut = 2), DAY.plusDays(20), "ILS")!!
        assertEquals(SumCheck.None to null, part.sums to part.closing)
    }

    @Test
    fun `pages with nothing on them are named by their place in the document`() {
        val read = StatementTable(emptyList(), emptyPages = listOf(1), pagesApart = listOf(2, 3))
            .ofPages(listOf(4, 7, 30), inAll = 34)
        assertEquals(listOf(4) to listOf(7, 30), read.emptyPages to read.pagesApart)
        assertEquals(31, read.leftOut)
    }
}
