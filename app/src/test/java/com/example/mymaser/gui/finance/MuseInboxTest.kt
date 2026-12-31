package com.example.mymaser.gui.finance

import com.example.mymaser.FakeApp
import com.example.mymaser.ai.review.nameAliasesFlow
import com.example.mymaser.currency.RateTable
import com.example.mymaser.data.HistoryRepository
import com.example.mymaser.document.BotDocumentType
import com.example.mymaser.document.DocumentFormat
import com.example.mymaser.finance.BatchState
import com.example.mymaser.finance.ChangeKeeper
import com.example.mymaser.finance.FakeFinance
import com.example.mymaser.finance.ImportSaved
import com.example.mymaser.finance.LookAt
import com.example.mymaser.finance.NO_FINANCES
import com.example.mymaser.finance.StatementImport
import com.example.mymaser.finance.data.Account
import com.example.mymaser.finance.data.BackupRead
import com.example.mymaser.finance.data.BalancePoint
import com.example.mymaser.finance.data.DocumentDetail
import com.example.mymaser.finance.data.FinanceAccess
import com.example.mymaser.finance.data.Holding
import com.example.mymaser.finance.data.HoldingKind
import com.example.mymaser.finance.data.Payslip
import com.example.mymaser.finance.data.PayslipWithDeposits
import com.example.mymaser.finance.minusForOutIf
import com.example.mymaser.finance.save
import com.example.mymaser.finance.saveChange
import com.example.mymaser.finance.saveShown
import com.example.mymaser.finance.statement.StatementKind
import com.example.mymaser.finance.statement.StatementTable
import com.example.mymaser.finance.toDraft
import com.example.mymaser.history.NewEntry
import com.example.mymaser.mailbox.FakeMuse
import com.example.mymaser.mailbox.MailboxProblem
import com.example.mymaser.mailbox.MuseQuestion
import com.example.mymaser.mailbox.OpenedItem
import com.example.mymaser.onOneThread
import com.example.mymaser.records.FakeRecords
import com.example.mymaser.records.Notice
import com.example.mymaser.records.Notices
import java.io.File
import java.time.LocalDate
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** A day after all that's in the documents. */
private val TODAY = LocalDate.of(2026, 12, 31)

private val FORMAT = File("../mailbox/format/format.schema.json").readText()

private fun example(name: String) = File("../mailbox/examples/valid/$name.json").readText()

/** Of the bank account that [KNOWN] has. Each row is a day of December and an amount. */
private fun bank(opening: String, closing: String, vararg rows: Pair<Int, String>) =
    rows.joinToString(
        ",",
        """{"type":"statement","kind":"bank","institution":"Example Bank","lastDigits":"1234",""" +
            """"currency":"ILS","opening":"$opening","closing":"$closing","transactions":[""",
        "]}"
    ) { [day, amount] ->
        """{"date":"2026-12-0$day","amount":"$amount","description":"Shop $day"}"""
    }

private fun payslip(month: Int, employer: String = "Example Ltd", net: String = "8000") =
    """{"type":"payslip","employer":"$employer","month":"2026-0$month","currency":"ILS",""" +
        """"gross":"10000","net":"$net","totalDeductions":"2000"}"""

private fun saving(day: Int, balance: String) =
    """{"type":"saving","kind":"pension","name":"Example Pension","currency":"ILS",""" +
        """"balance":"$balance","date":"2026-11-$day"}"""

private fun loan(day: String, name: String, balance: String, more: String = "") =
    """{"type":"loan","kind":"mortgage","name":"$name","lastDigits":"4321","currency":"ILS",""" +
        """"balance":"$balance","date":"$day"$more}"""

/** Monthly payments of 1000 without interest, from the month after [day] on. */
private fun schedule(day: LocalDate, opening: Int, payments: Int = opening / 1000) =
    (1..payments).joinToString(
        ",",
        ""","scheduleOpening":"$opening","schedule":[""",
        "]"
    ) {
        """{"date":"${day.plusMonths(it.toLong())}","payment":"1000","interest":"0",""" +
            """"balance":"${opening - it * 1000}"}"""
    }

private val KNOWN = NO_FINANCES.copy(
    accounts = listOf(Account(900, StatementKind.Bank, "Bank", "1234", "ILS")),
    payslips = listOf(
        Payslip(901, "Example Ltd", LocalDate.of(2026, 1, 1), "ILS", 1_000_000, 800_000)
    ),
    holdings = listOf(Holding(902, HoldingKind.Pension, "Example Pension", "ILS")),
    balances = listOf(BalancePoint(902, LocalDate.of(2026, 11, 10), 100_000))
)

class MuseInboxTest {
    private val finance = FakeFinance()
    private val records = FakeRecords()
    private val muse = FakeMuse()
    private val notices = Notices { 0 }

    private fun test(today: LocalDate = TODAY, test: suspend (FinanceViewModel) -> Unit) =
        onOneThread { scope ->
            FakeApp.reset(isAiOn = false)
            test(windowOf(scope, today))
        }

    private fun windowOf(scope: CoroutineScope, today: LocalDate) = FinanceViewModel(
        FakeApp,
        finance,
        HistoryRepository(records.historyDao),
        records.source(scope),
        records.changes(scope),
        ChangeKeeper(scope, finance::saveChange, finance::dataVersion, onSaved = {}),
        notices,
        flowOf(RateTable.EMPTY),
        ensureRates = { _, _ -> },
        muse,
        loadFormat = { DocumentFormat(FORMAT) },
        scope,
        today = { today }
    )

    private suspend fun MuseInbox.await(isRight: (InboxState) -> Boolean = { true }) =
        state.first { it != null && isRight(it) }!!

    private suspend fun awaitNotice(isRight: (Notice) -> Boolean = { true }) =
        notices.current.first { it != null && isRight(it.notice) }!!

    private fun InboxState.states() = lines.map { (it.content as LineContent.Document).state }

    private fun look(vararg reasons: LookAt) = BatchState.Look(reasons.toSet())

    @Test
    fun `in an empty app nothing is ready, however right it is`() = test { model ->
        listOf(
            "entries-minimal",
            "statement-full",
            "statement-minimal",
            "payslip-full",
            "loan-full",
            "loan-minimal",
            "saving-full"
        ).forEach { muse.add(example(it)) }
        val state = model.inbox.await()
        assertEquals(1, state.entries?.count)
        assertEquals(0, state.ready)
        assertEquals(
            listOf(
                look(LookAt.NewAccount),
                look(LookAt.NewAccount),
                look(LookAt.NewEmployer),
                look(LookAt.NewLoan),
                look(LookAt.NewLoan),
                look(LookAt.NewSaving)
            ),
            state.states()
        )
        val summary = (state.lines[2].content as LineContent.Document).summary
        assertEquals("Example Ltd" to 795_000L, summary.name to summary.amount)
        model.inbox.saveReady()
        assertFalse(model.inbox.isSaving.value)
        assertEquals(NO_FINANCES, finance.stored)
    }

    @Test
    fun `twenty at once are saved together, each once, and taken back together`() = test { model ->
        finance.restore(KNOWN)
        // Two statements that overlap, seven payslips, ten balances, and one that's no good.
        muse.add(bank("1000", "970", 1 to "-10", 2 to "-20"))
        muse.add(bank("990", "940", 2 to "-20", 3 to "-30"))
        (2..8).forEach { muse.add(payslip(it)) }
        (11..20).forEach { muse.add(saving(it, "${1000 + it}")) }
        val bad = muse.add("""{"type":"payslip"}""")
        val state = model.inbox.await()
        assertEquals(20, state.lines.size)
        assertEquals(19, state.ready)

        model.inbox.saveReady()
        val saved = awaitNotice()
        // An earlier balance comes before the later ones, so all of them are saved in turn.
        assertEquals(Notice.BatchSaved(19, left = 0), saved.notice)
        assertEquals(listOf(bad), muse.items.value!!.map { it.id })
        assertEquals(listOf(-1_000L, -2_000L, -3_000L), finance.stored.txns.map { it.amount })
        assertEquals(8, finance.stored.payslips.size)
        assertEquals(11, finance.stored.balances.size)

        notices.undo(saved)
        muse.items.first { it!!.size == 20 }
        assertEquals(KNOWN, finance.stored)
        assertEquals(19, model.inbox.await { it.lines.size == 20 }.ready)
    }

    @Test
    fun `each reason to look at something is told`() = test { model ->
        finance.restore(KNOWN)
        listOf(
            bank("1000", "990", 1 to "-10").replace(""""opening":"1000",""", ""),
            payslip(1),
            payslip(2, employer = "Another Ltd"),
            payslip(3, net = "7000"),
            """{"type":"payslip","employer":"Example Ltd","month":"2026-04","currency":"ILS",""" +
                """"gross":"10000","net":"8000"}""",
            saving(10, "2000"),
            saving(11, "2000")
        ).forEach { muse.add(it) }
        assertEquals(
            listOf(
                look(LookAt.Unchecked),
                look(LookAt.SameMonth),
                look(LookAt.NewEmployer),
                look(LookAt.DoesNotAddUp),
                look(LookAt.Unchecked),
                look(LookAt.OlderBalance),
                BatchState.Ready
            ),
            model.inbox.await().states()
        )
    }

    @Test
    fun `what one that was just saved changes, the next one is compared with`() = test { model ->
        finance.restore(KNOWN)
        muse.add(payslip(2))
        muse.add(payslip(2, net = "8000"))
        assertEquals(2, model.inbox.await().ready)
        model.inbox.saveReady()
        assertEquals(Notice.BatchSaved(1, left = 1), awaitNotice().notice)
        assertEquals(2, finance.stored.payslips.size)
        assertEquals(
            listOf(look(LookAt.SameMonth)),
            model.inbox.await { it.lines.size == 1 && it.ready == 0 }.states()
        )
    }

    @Test
    fun `one that's reviewed by itself is settled once it's saved`() = test { model ->
        finance.restore(KNOWN)
        model.inbox.review(muse.add(payslip(2)))
        model.importer.state.first { it is StatementImport.PayslipReview }
        model.importer.savePayslip(model::importSaved)
        val saved = awaitNotice()
        assertEquals(Notice.PayslipSaved, saved.notice)
        muse.items.first { it!!.isEmpty() }
        assertTrue(finance.stored.payslips.size == 2)

        notices.undo(saved)
        muse.items.first { it!!.size == 1 }
        assertEquals(KNOWN, finance.stored)
    }

    @Test
    fun `one that was reviewed still waits when a restore takes it away`() = test { model ->
        finance.restore(KNOWN)
        val id = muse.add(payslip(2))

        model.inbox.review(id)
        model.importer.state.first { it is StatementImport.PayslipReview }
        muse.meanwhile = { finance.restore(KNOWN) }
        model.importer.savePayslip(model::importSaved)
        assertEquals(Notice.StatementChanged, awaitNotice().notice)
        assertEquals(listOf(id), muse.items.value!!.map { it.id })
        assertEquals(KNOWN, finance.stored)
    }

    @Test
    fun `what was decided on in another window isn't saved again`() = test { model ->
        finance.restore(KNOWN)
        val payslip = muse.add(payslip(2))
        model.inbox.review(payslip)
        model.importer.state.first { it is StatementImport.PayslipReview }
        muse.settle(listOf(payslip))
        model.importer.savePayslip(model::importSaved)
        val first = awaitNotice()
        assertEquals(Notice.NoLongerWaiting, first.notice)
        assertEquals(StatementImport.Idle, model.importer.state.value)
        assertEquals(KNOWN, finance.stored)
        notices.close(first)

        // Of several reviewed together, one is enough: it can't be told which entries are its.
        val entries = List(2) { muse.add(example("entries-minimal")) }
        model.inbox.await { it.entries?.count == 2 }
        model.inbox.reviewEntries()
        model.inbox.entriesReview.first { it != null }
        muse.settle(entries.take(1))
        model.inbox.saveEntries(listOf(NewEntry("Charity", 36.0, "USD", isDonation = true)))
        assertEquals(Notice.NoLongerWaiting, awaitNotice().notice)
        assertEquals(emptyList<Any>(), records.entries)
        assertEquals(entries.drop(1), muse.items.value!!.map { it.id })
    }

    /** Has nothing settled until both windows have had the time to begin what [save] starts. */
    private suspend fun saveInBoth(save: () -> Unit) {
        val settling = CompletableDeferred<Unit>()
        muse.settling = settling
        save()
        repeat(20) { yield() }
        settling.complete(Unit)
        muse.settling = null
    }

    @Test
    fun `what's saved in two windows at the same moment is saved once`() = onOneThread { scope ->
        FakeApp.reset(isAiOn = false)
        val windows = List(2) { windowOf(scope, TODAY) }

        val saving = muse.add(example("saving-full"))
        windows.forEach { window ->
            window.inbox.await()
            window.inbox.review(saving)
            window.importer.state.first { it is StatementImport.SavingReview }
            window.importer.changeSaving { it.copy(name = "My pension") }
        }
        val results = windows.map { CompletableDeferred<ImportSaved>() }
        saveInBoth {
            windows.zip(results) { window, result ->
                window.importer.saveSaving { result.complete(it) }
            }
        }
        val [saved, refused] = results.map { it.await() }.partition { it is ImportSaved.Done }
        assertEquals(1, saved.size)
        assertEquals(listOf(ImportSaved.NoLongerWaiting), refused)
        assertEquals(1, finance.stored.holdings.size)

        val entries = muse.add(example("entries-minimal"))
        windows.forEach { window ->
            window.inbox.await { it.entries?.count == 1 }
            window.inbox.reviewEntries()
            window.inbox.entriesReview.first { it != null }
        }
        saveInBoth {
            windows.forEachIndexed { i, window ->
                val named =
                    NewEntry("Name $i", 36.0, "USD", isDonation = true, documentName = "Shul")
                window.inbox.saveEntries(listOf(named))
            }
        }
        awaitNotice { it == Notice.NoLongerWaiting }
        assertEquals(listOf("Name 0"), records.entries.map { it.name })
        // Nor is a name learned from the one that wasn't saved.
        val names = FakeApp.nameAliasesFlow().first { it.isNotEmpty() }
        assertEquals(listOf("Name 0"), names.values.toList())

        finance.restore(KNOWN)
        (2..3).forEach { muse.add(payslip(it)) }
        windows.forEach { window -> window.inbox.await { it.ready == 2 } }
        saveInBoth { windows.forEach { it.inbox.saveReady() } }
        // Each may save a part of it.
        windows.forEach { window -> window.inbox.isSaving.first { !it } }
        assertEquals(emptyList<Any>(), muse.items.value)
        assertEquals(3, finance.stored.payslips.size)
    }

    @Test
    fun `savings are reviewed like a file, saved, and undone back into the list`() = test { model ->
        val id = muse.add(example("saving-full"))
        model.inbox.await()
        model.inbox.review(id)
        val review = model.importer.state.first { it is StatementImport.SavingReview }
            as StatementImport.SavingReview
        assertNull(review.draft.target)
        model.importer.changeSaving { it.copy(name = "My pension") }
        model.importer.saveSaving(model::importSaved)
        val saved = awaitNotice()
        assertEquals(Notice.SavingSaved, saved.notice)
        assertFalse(model.openLoans.value)
        assertEquals("My pension", finance.stored.holdings.single().name)
        assertEquals(3, finance.stored.balances.size)
        assertTrue(finance.stored.documentDetails.any { it.field == "track" })
        muse.items.first { it!!.isEmpty() }

        notices.undo(saved)
        muse.items.first { it!!.size == 1 }
        assertEquals(NO_FINANCES, finance.stored)
    }

    @Test
    fun `income and donations are added only as the user left them`() = test { model ->
        muse.add(example("entries-minimal"))
        muse.add(example("entries-minimal").replace("Example Charity", "Another Charity"))
        assertEquals(2, model.inbox.await().entries?.count)
        model.inbox.reviewEntries()
        val review = model.inbox.entriesReview.first { it != null }!!
        assertEquals(
            listOf("Example Charity", "Another Charity"),
            review.map { it.entry.name }
        )
        assertEquals(emptyList<Any>(), records.entries)
        model.inbox.saveEntries(emptyList())
        muse.items.first { it!!.isEmpty() }

        notices.undo(awaitNotice())
        muse.items.first { it!!.size == 2 }
        model.inbox.await { it.entries?.count == 2 }
    }

    @Test
    fun `what can't be opened says so, and dismissing can be taken back`() = test { model ->
        muse.add(OpenedItem.Broken)
        muse.add("[]")
        muse.add(OpenedItem.Document("""{"format":"my-maser","version":2}""".encodeToByteArray()))
        muse.add(OpenedItem.File("a.pdf", "%PDF-1.7".encodeToByteArray()))
        muse.add(OpenedItem.File("a.pdf", "PK".encodeToByteArray()))
        val state = model.inbox.await()
        assertEquals(
            listOf(
                LineContent.Unusable,
                LineContent.Unusable,
                LineContent.Newer,
                LineContent.File("a.pdf", 8, canBeEntries = true),
                LineContent.File("a.pdf", 2, canBeEntries = false)
            ),
            state.lines.map { it.content }
        )
        model.inbox.dismiss(state.ids)
        val posted = awaitNotice()
        assertEquals(Notice.Dismissed(5), posted.notice)
        assertTrue(muse.items.value!!.isEmpty())
        notices.undo(posted)
        muse.items.first { it!!.size == 5 }
    }

    @Test
    fun `a question that failed is sent again as the same one`() = test { model ->
        val inbox = model.inbox
        val question = MuseQuestion(setOf(BotDocumentType.Payslip))
        muse.problems += MailboxProblem.Unreachable
        inbox.ask(question)
        assertEquals(MailboxProblem.Unreachable, inbox.asking.first { it.problem != null }.problem)
        inbox.ask(question)
        inbox.asking.first { it.isSent }
        inbox.askAnew()
        inbox.ask(question)
        inbox.asking.first { it.isSent }
        val ids = muse.asked.map { it.first }
        assertEquals(ids[0], ids[1])
        assertEquals(2, ids.distinct().size)
        inbox.cancel(muse.requests.value!!.first())
        muse.requests.first { it!!.size == 1 }
    }

    private val track = KNOWN.copy(
        holdings = listOf(
            Holding(902, HoldingKind.Mortgage, "Track 1", "ILS", lastDigits = "4321")
        ),
        balances = listOf(BalancePoint(902, LocalDate.of(2026, 11, 10), 45_000_000))
    )

    @Test
    fun `a balance that contradicts the statement's own rows isn't ready`() = test { model ->
        finance.restore(KNOWN)
        val rows = bank("1000", "970", 1 to "-10", 2 to "-20")
            .replace(""""description":"Shop 1"""", """"description":"Shop 1","balance":"990"""")
            .replace(""""description":"Shop 2"""", """"description":"Shop 2","balance":"970"""")
        muse.add(rows)
        muse.add(rows.replace(""""opening":"1000","closing":"970"""", """"closing":"15000""""))
        assertEquals(
            listOf(BatchState.Ready, look(LookAt.DoesNotAddUp)),
            model.inbox.await().states()
        )
    }

    @Test
    fun `an account in another currency isn't the one with its number`() = test { model ->
        finance.restore(KNOWN)
        muse.add(bank("1000", "990", 1 to "-10").replace("ILS", "USD"))
        assertEquals(listOf(look(LookAt.NewAccount)), model.inbox.await().states())
    }

    @Test
    fun `a card whose purchases may be refunds is never ready`() = test { model ->
        finance.restore(
            KNOWN.copy(
                accounts = listOf(Account(900, StatementKind.Card, "Card", "1234", "ILS"))
            )
        )
        // Also when what was charged is told, as it would add up either way.
        val signs = listOf("-", "").map { sign ->
            bank("0", "${sign}30", 1 to "${sign}10", 2 to "${sign}20").replace("bank", "card")
        }
        signs.forEach { muse.add(it) }
        assertEquals(
            listOf(BatchState.Ready, look(LookAt.Unchecked)),
            model.inbox.await().states()
        )
        model.inbox.review(muse.items.value!!.last().id)
        val asked = model.importer.state.first { it is StatementImport.Review }
            as StatementImport.Review
        assertFalse(asked.canSave)
        model.importer.setSigns(asked.parsed.minusForOutIf(isPurchase = true))
        val said = model.importer.state.first { it is StatementImport.Review && it.canSave }
            as StatementImport.Review
        assertEquals(listOf(-1_000L, -2_000L), said.chosen.map { it.row.amount })
    }

    @Test
    fun `earlier balances never change those that are kept`() = test { model ->
        finance.restore(KNOWN)
        val history = { amount: String ->
            saving(20, "2000").dropLast(1) +
                ""","history":[{"date":"2026-10-01","balance":"800"},""" +
                """{"date":"2026-11-10","balance":"$amount"}]}"""
        }
        val wrong = muse.add(history("100"))
        assertEquals(listOf(look(LookAt.OlderBalance)), model.inbox.await().states())
        model.inbox.review(wrong)
        model.importer.state.first { it is StatementImport.SavingReview }
        model.importer.saveSaving(model::importSaved)
        awaitNotice()
        assertEquals(
            listOf(80_000L, 100_000L, 200_000L),
            finance.stored.balances.sortedBy { it.day }.map { it.amount }
        )
        finance.restore(KNOWN)
        muse.add(history("1000"))
        assertEquals(1, model.inbox.await { it.lines.size == 1 && it.ready == 1 }.ready)
    }

    @Test
    fun `a loan's older schedule doesn't take the place of what's newer`() = test { model ->
        finance.restore(track)
        val june = LocalDate.of(2026, 6, 30)
        val december = LocalDate.of(2026, 12, 1)
        muse.add(loan("$december", "Track 1", "449000", schedule(december, 449_000, 30)))
        muse.add(loan("$june", "Track 1", "510000", schedule(june, 510_000, 30)))
        assertEquals(
            listOf(BatchState.Ready, look(LookAt.OlderBalance)),
            model.inbox.await().states()
        )
    }

    @Test
    fun `of two schedules sent together only the newer one is saved`() = test { model ->
        finance.restore(track)
        val [november, december] = listOf(11, 12).map { LocalDate.of(2026, it, 15) }
        muse.add(loan("$december", "Track 1", "449000", schedule(december, 449_000, 30)))
        muse.add(loan("$november", "Track 1", "450000", schedule(november, 450_000, 30)))
        assertEquals(2, model.inbox.await().ready)
        model.inbox.saveReady()
        assertEquals(Notice.BatchSaved(1, left = 1), awaitNotice().notice)
        assertEquals(44_900_000L, finance.stored.loanPlans.single().opening)
    }

    @Test
    fun `a track isn't taken for another one with the mortgage's number`() = test { model ->
        finance.restore(track)
        muse.add(loan("2026-12-01", "Track 2", "150000"))
        muse.add(loan("2026-12-01", "Track 1", "300000"))
        muse.add(loan("2026-12-01", "Track 2", "1").replace("mortgage", "loan"))
        assertEquals(
            listOf(look(LookAt.NewLoan), BatchState.Ready, look(LookAt.OtherName)),
            model.inbox.await().states()
        )
    }

    @Test
    fun `a payslip with a fund that's only shown is looked at, and does add up`() = test { model ->
        finance.restore(KNOWN)
        muse.add(
            payslip(2).dropLast(1) +
                ""","totalFunds":"800","deposits":[{"kind":"pension","employee":"600"},""" +
                """{"kind":"other","employee":"200"}]}"""
        )
        assertEquals(listOf(look(LookAt.Unchecked)), model.inbox.await().states())
    }

    @Test
    fun `one that the database refuses doesn't hold up the rest`() = test { model ->
        finance.restore(KNOWN)
        val refused = muse.add(saving(20, "2000"))
        muse.add(payslip(2))
        assertEquals(2, model.inbox.await().ready)
        finance.refuses = { it.balances.any { one -> one.amount == 200_000L } }
        model.inbox.saveReady()
        assertEquals(Notice.BatchSaved(1, left = 1), awaitNotice().notice)
        assertEquals(listOf(refused), muse.items.value!!.map { it.id })
        assertEquals(2, finance.stored.payslips.size)
    }

    @Test
    fun `entries that couldn't be opened wait on, whatever is saved`() = test { model ->
        muse.add(example("entries-minimal"))
        val locked = muse.add(example("entries-minimal"))
        model.inbox.await { it.entries?.count == 2 }
        muse.locked += locked
        model.inbox.reviewEntries()
        assertEquals(1, model.inbox.entriesReview.first { it != null }!!.size)
        model.inbox.saveEntries(emptyList())
        assertEquals(listOf(locked), muse.items.first { it!!.size == 1 }!!.map { it.id })
    }

    @Test
    fun `what a loan's newer document says elsewhere isn't kept as a detail`() =
        test(LocalDate.now()) { model ->
            finance.restore(track)
            val day = LocalDate.of(2026, 12, 1)
            val fee = ""","earlyRepaymentFee":"250""""
            muse.add(loan("$day", "Track 1", "300000", schedule(day, 300_000, 30) + fee))
            model.inbox.await { it.ready == 1 }
            model.inbox.saveReady()
            awaitNotice()
            assertTrue(finance.stored.documentDetails.any { it.field == "balance" })
            // The one saved has what's owed today, so this is of today too.
            muse.add(loan("${LocalDate.now()}", "Track 1", "299000"))
            model.inbox.review(muse.items.first { it!!.size == 1 }!!.single().id)
            model.importer.state.first { it is StatementImport.LoanReview }
            model.importer.saveLoans(model::importSaved)
            muse.items.first { it!!.isEmpty() }
            assertEquals(
                listOf("earlyRepaymentFee"),
                finance.stored.documentDetails.filter { it.section.isEmpty() }.map { it.field }
            )
        }

    @Test
    fun `a payslip replaced from a file keeps what Muse told of it`() = test { model ->
        val more = listOf(DocumentDetail(field = "jobPercent", value = "100", payslipId = 901))
        finance.restore(KNOWN.copy(documentDetails = more))
        val sent = StatementImport.PayslipReview(
            StatementTable(emptyList()),
            "",
            KNOWN.payslips.single().let { PayslipWithDeposits(it, emptyList()) }.toDraft(),
            replaces = 901,
            dataVersion = finance.dataVersion
        )

        suspend fun save(review: StatementImport) =
            finance.save { it.saveShown(review, LocalDate.now(), finance::dataVersion)!! }
        save(sent)
        assertEquals(
            listOf("100"),
            finance.stored.documentDetails.map { it.value }
        )
        // Muse's own takes the place of all it said before.
        save(sent.copy(table = StatementTable(emptyList(), isData = true)))
        assertEquals(emptyList<Any>(), finance.stored.documentDetails)
    }

    @Test
    fun `rows that are there already, or may be, are told`() = test { model ->
        finance.restore(KNOWN)
        val document = bank("1000", "970", 1 to "-10", 2 to "-20")
        muse.add(document)
        model.inbox.await { it.ready == 1 }
        model.inbox.saveReady()
        awaitNotice()
        muse.items.first { it!!.isEmpty() }

        muse.add(bank("1000", "990", 1 to "-10"))
        muse.add(document.replace("Shop 2", "Another name"))
        assertEquals(
            listOf(BatchState.NothingNew, look(LookAt.MayRepeat)),
            model.inbox.await { it.lines.size == 2 }.states()
        )

        // The same document, when one of its rows was deleted since.
        finance.restore(finance.stored.copy(txns = finance.stored.txns.take(1)))
        muse.items.value = emptyList()
        muse.add(document)
        assertEquals(
            listOf(look(LookAt.ImportedBefore)),
            model.inbox.await { it.lines.size == 1 }.states()
        )
    }

    @Test
    fun `a known loan's schedule is ready only when it's whole and adds up`() = test { model ->
        finance.restore(track)
        val day = LocalDate.of(2026, 12, 1)
        val right = loan("$day", "Track 1", "449000", schedule(day, 449_000))
        val wrong = right.replace(""""balance":"440000"""", """"balance":"440500"""")
        listOf(
            right,
            wrong,
            // What an index adds isn't said, so it may still be right.
            wrong.replace(""""kind":"mortgage"""", """"kind":"mortgage","linked":true"""),
            right.replace(Regex(""",\{"date":"2027-03-01".*?\}"""), "")
        ).forEach { muse.add(it) }
        val states = model.inbox.await().states()
        assertEquals(BatchState.Ready, states[0])
        listOf(LookAt.DoesNotAddUp, LookAt.Unchecked, LookAt.Incomplete).zip(states.drop(1))
            .forEach { [reason, state] ->
                assertTrue("$reason", reason in (state as BatchState.Look).reasons)
            }
    }

    @Test
    fun `what's said of a transaction is kept with that one, and of its own days`() =
        test { model ->
            finance.restore(KNOWN)

            fun inCities(document: String) =
                document.replace(Regex(""""description":"Shop (.)"""")) {
                    it.value + ""","city":"City ${it.groupValues[1]}""""
                }.replace(""""opening"""", """"from":"2026-11-30","to":"2026-12-10","opening"""")
            muse.add(inCities(bank("1000", "970", 1 to "-10", 2 to "-20")))
            muse.add(inCities(bank("990", "900", 2 to "-20", 3 to "-30", 4 to "-40")))
            model.inbox.await { it.ready == 2 }
            model.inbox.saveReady()
            awaitNotice()
            val stored = finance.stored
            val cities = stored.documentDetails.filter { it.field == "city" }
                .associate { it.txnId to it.value }
            assertEquals(
                (1..4).associate { "Shop $it" to "City $it" },
                stored.txns.associate { it.description to cities[it.id] }
            )
            assertEquals(
                setOf(LocalDate.of(2026, 11, 30) to LocalDate.of(2026, 12, 10)),
                stored.statements.map { it.firstDay to it.lastDay }.toSet()
            )
        }

    @Test
    fun `entries are saved once, as the user changed them, each with its own note`() =
        test { model ->
            listOf("Example Charity" to "Food", "Another Charity" to "Books").forEach {
                muse.add(
                    example("entries-minimal").replace("Example Charity", it.first)
                        .replace(""""amount"""", """"purpose":"${it.second}","amount"""")
                )
            }
            model.inbox.await { it.entries?.count == 2 }
            model.inbox.reviewEntries()
            val review = model.inbox.entriesReview.first { it != null }!!
            assertEquals(
                listOf("Example Charity", "Another Charity"),
                review.map { it.entry.name }
            )
            assertTrue(review[0].note.contains("Food") && review[1].note.contains("Books"))

            val chosen = NewEntry("Another Charity", 36.0, "USD", isDonation = true, note = "Mine")
            model.inbox.saveEntries(listOf(chosen))
            model.inbox.saveEntries(listOf(chosen))
            val saved = awaitNotice()
            assertEquals(Notice.EntriesSaved(1), saved.notice)
            muse.items.first { it!!.isEmpty() }
            val entry = records.entries.single()
            assertEquals("Another Charity" to "Mine", entry.name to entry.note)

            notices.undo(saved)
            muse.items.first { it!!.size == 2 }
            assertEquals(emptyList<Any>(), records.entries)
        }

    @Test
    fun `a great many entries are reviewed in parts`() = test { model ->
        val [name, others] = example("entries-minimal").split("[", limit = 2)
        val one = others.substringBeforeLast("]")
        val many = "$name[${List(150) { one }.joinToString(",")}]}"
        repeat(3) { muse.add(many) }
        model.inbox.await { it.entries?.count == 450 }
        model.inbox.reviewEntries()
        assertEquals(300, model.inbox.entriesReview.first { it != null }!!.size)
        model.inbox.saveEntries(emptyList())
        muse.items.first { it!!.size == 1 }
        assertEquals(150, model.inbox.await { it.entries?.count == 150 }.entries?.count)
    }

    @Test
    fun `when nothing can be saved it's said so, and all of it stays`() = test { model ->
        finance.restore(KNOWN)
        listOf(payslip(2), payslip(3)).forEach { muse.add(it) }
        model.inbox.await { it.ready == 2 }
        finance.refusesPayslip = { true }
        model.inbox.saveReady()
        assertEquals(Notice.StatementNotSaved, awaitNotice().notice)
        model.inbox.isSaving.first { !it }
        assertEquals(2, muse.items.value!!.size)
        assertEquals(KNOWN, finance.stored)
    }

    @Test
    fun `a batch of which some was refused is undone for what was saved`() = test { model ->
        finance.restore(KNOWN)
        val ids = (2..4).map { muse.add(payslip(it)) }
        model.inbox.await { it.ready == 3 }
        finance.refusesPayslip = { it.month.monthValue == 3 }
        model.inbox.saveReady()
        val saved = awaitNotice()
        assertEquals(Notice.BatchSaved(2, left = 1), saved.notice)
        assertEquals(listOf(ids[1]), muse.items.value!!.map { it.id })
        assertEquals(3, finance.stored.payslips.size)
        notices.undo(saved)
        muse.items.first { it!!.size == 3 }
        assertEquals(KNOWN, finance.stored)
    }

    @Test
    fun `what a restore in another window takes away right after it's saved still waits`() =
        test { model ->
            finance.restore(KNOWN)
            val id = muse.add(payslip(2))
            model.inbox.await()
            muse.meanwhile = { finance.restore(KNOWN) }
            model.inbox.saveReady()
            assertEquals(Notice.StatementChanged, awaitNotice().notice)
            assertEquals(listOf(id), muse.items.value!!.map { it.id })
            assertEquals(KNOWN, finance.stored)
        }

    @Test
    fun `a statement isn't saved to the account that has the same id in restored data`() =
        test { model ->
            finance.restore(KNOWN)
            model.inbox.review(muse.add(bank("1000", "990", 1 to "-10")))
            val shown = model.importer.state.first { it is StatementImport.Review && it.canSave }
            assertEquals(900L, (shown as StatementImport.Review).account.id)
            val other = Account(900, StatementKind.Bank, "Other", "5678", "ILS")
            val restored = KNOWN.copy(accounts = listOf(other))
            finance.restore(restored)
            finance.save { assertNull(it.saveShown(shown, TODAY, finance::dataVersion)) }
            // The review finds its account again rather than add to the other one.
            model.importer.save("Mine", model::importSaved)
            val again = model.importer.state.first {
                it is StatementImport.Review && it.canSave && it.dataVersion == finance.dataVersion
            } as StatementImport.Review
            assertTrue(again.isNewAccount)
            assertEquals(restored, finance.stored)
        }

    @Test
    fun `no backup is restored while a batch is being saved`() = test { model ->
        finance.restore(KNOWN)
        muse.add(payslip(2))
        model.inbox.await { it.ready == 1 }
        model.inbox.saveReady()
        model.restore(BackupRead.Read(NO_FINANCES))
        assertEquals(
            BackupWork.Restored(isDone = false),
            model.backup.first { it is BackupWork.Restored }
        )
        assertEquals(Notice.BatchSaved(1, left = 0), awaitNotice().notice)
        assertEquals(2, finance.stored.payslips.size)
    }

    @Test
    fun `what was saved into data that's replaced meanwhile isn't settled`() = test { model ->
        finance.restore(KNOWN)
        val lost = muse.add(payslip(2))
        muse.add(payslip(3))
        model.inbox.await { it.ready == 2 }
        finance.refusesPayslip = {
            // As in another window, right after the first of them.
            if (it.month.monthValue == 3) finance.dataVersion++
            false
        }
        model.inbox.saveReady()
        awaitNotice()
        assertTrue(lost in muse.items.value!!.map { it.id })
    }

    @Test
    fun `a batch ends when the data can't be read any more, and holds up nothing`() =
        test { model ->
            finance.restore(KNOWN)
            val id = muse.add(payslip(2))
            val state = model.inbox.await { it.ready == 1 }
            finance.access.value = FinanceAccess.Unreadable
            model.inbox.saveReady()
            assertEquals(Notice.StatementNotSaved, awaitNotice().notice)
            model.inbox.isSaving.first { !it }
            assertEquals(listOf(id), muse.items.value!!.map { it.id })
            model.inbox.dismiss(state.ids)
            muse.items.first { it!!.isEmpty() }
        }

    @Test
    fun `what's undone comes back only once it's out of the data`() = test { model ->
        finance.restore(KNOWN)

        /** Saves one, by itself or as a batch, and undoes it while the data is closed. */
        suspend fun undoFailing(month: Int, isBatch: Boolean) {
            val id = muse.add(payslip(month))
            model.inbox.await { it.ready == 1 }
            if (isBatch) {
                model.inbox.saveReady()
            } else {
                model.inbox.review(id)
                model.importer.state.first { it is StatementImport.PayslipReview }
                model.importer.savePayslip(model::importSaved)
            }
            val saved = awaitNotice()
            val open = finance.access.value
            finance.access.value = FinanceAccess.Unavailable
            notices.undo(saved)
            model.hasUnsaved.first { it }
            finance.access.value = open
            assertEquals(emptyList<Any>(), muse.items.value)
        }

        for (isBatch in listOf(false, true)) {
            undoFailing(month = 2, isBatch)
            model.retryUnsaved()
            val back = muse.items.first { it!!.isNotEmpty() }!!
            assertEquals(KNOWN, finance.stored)
            muse.settle(back.map { it.id })

            // Given up, it stays saved.
            undoFailing(month = 3, isBatch)
            model.giveUpUnsaved()
            model.hasUnsaved.first { !it }
            repeat(20) { yield() }
            assertEquals(emptyList<Any>(), muse.items.value)
            assertEquals(2, finance.stored.payslips.size)
            finance.restore(KNOWN)
        }
    }

    @Test
    fun `a second tap finds nothing that's settled already`() = test { model ->
        finance.restore(KNOWN)
        val id = muse.add(payslip(2))
        val state = model.inbox.await { it.ready == 1 }
        muse.settle(listOf(id))
        // Before it's looked at again.
        model.inbox.dismiss(state.ids)
        model.inbox.saveReady()
        assertFalse(model.inbox.isSaving.value)
        assertNull(notices.current.value)
        assertTrue(model.inbox.await { it.isEmpty }.isEmpty)
    }

    @Test
    fun `one that's open already isn't opened a second time`() = test { model ->
        finance.restore(KNOWN)
        val id = muse.add(payslip(2))
        model.inbox.await()
        repeat(2) { model.inbox.review(id) }
        model.importer.state.first { it is StatementImport.PayslipReview }
        model.inbox.review(id)
        model.importer.savePayslip(model::importSaved)
        awaitNotice()
        assertEquals(StatementImport.Idle, model.importer.state.value)
        assertEquals(2, finance.stored.payslips.size)
    }

    @Test
    fun `a file is opened once, however often the data changes`() = test { model ->
        finance.restore(KNOWN)
        val file = muse.add(OpenedItem.File("a.pdf", "%PDF-1.7".encodeToByteArray()))
        (2..5).forEach { muse.add(payslip(it)) }
        model.inbox.await { it.lines.size == 5 }
        model.inbox.saveReady()
        awaitNotice()
        model.inbox.await { it.lines.size == 1 }
        assertEquals(1, muse.opens[file])
    }

    @Test
    fun `what can't be opened now is told apart from nothing`() = test { model ->
        muse.locked += muse.add(payslip(2))
        val state = model.inbox.await()
        assertTrue(state.isEmpty)
        assertEquals(muse.locked, state.unopened)
    }

    @Test
    fun `how asking the mailbox went is told while the page is open`() = test { model ->
        val inbox = model.inbox
        muse.problems += MailboxProblem.Unreachable
        inbox.checkNow()
        assertEquals(MailboxProblem.Unreachable, inbox.check.first { it != null }?.problem)
        inbox.isChecking.first { !it }
        inbox.closed()
        assertNull(inbox.check.value)

        inbox.ask(MuseQuestion(setOf(BotDocumentType.Payslip)))
        inbox.asking.first { it.isSent }
        val request = muse.requests.value!!.single()
        muse.problems += MailboxProblem.Unreachable
        inbox.cancel(request)
        assertEquals(MailboxProblem.Unreachable, inbox.check.first { it != null }?.problem)
        assertEquals(listOf(request), muse.requests.value)
        // It worked this time, so the problem is no more.
        inbox.cancel(request)
        assertNull(inbox.check.first { it == null })
        assertEquals(0, muse.requests.value!!.size)
    }

    @Test
    fun `a question whose page was left doesn't tell the next one how it went`() = test { model ->
        val inbox = model.inbox
        val answer = CompletableDeferred<Unit>()
        muse.answer = answer
        muse.problems += MailboxProblem.Unreachable
        inbox.ask(MuseQuestion(setOf(BotDocumentType.Payslip)))
        assertTrue(inbox.asking.value.isSending)
        inbox.askAnew()
        assertEquals(AskWork(), inbox.asking.value)
        answer.complete(Unit)
        assertEquals(MailboxProblem.Unreachable, inbox.check.first { it != null }?.problem)
        assertEquals(AskWork(), inbox.asking.value)
    }
}
