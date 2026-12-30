package com.example.mymaser.gui.finance

import com.example.mymaser.FakeApp
import com.example.mymaser.currency.RateTable
import com.example.mymaser.data.HistoryRepository
import com.example.mymaser.document.BotDocumentType
import com.example.mymaser.document.DocumentFormat
import com.example.mymaser.finance.BatchState
import com.example.mymaser.finance.ChangeKeeper
import com.example.mymaser.finance.FakeFinance
import com.example.mymaser.finance.LookAt
import com.example.mymaser.finance.NO_FINANCES
import com.example.mymaser.finance.StatementImport
import com.example.mymaser.finance.data.Account
import com.example.mymaser.finance.data.BalancePoint
import com.example.mymaser.finance.data.Holding
import com.example.mymaser.finance.data.HoldingKind
import com.example.mymaser.finance.data.Payslip
import com.example.mymaser.finance.saveChange
import com.example.mymaser.finance.statement.StatementKind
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
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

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

    private fun test(test: suspend (FinanceViewModel) -> Unit) = onOneThread { scope ->
        FakeApp.reset(isAiOn = false)
        test(
            FinanceViewModel(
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
                scope
            )
        )
    }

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
            model.inbox.await { it.lines.size == 1 }.states()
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
}
