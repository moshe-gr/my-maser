package com.example.mymaser.gui.finance

import com.example.mymaser.FakeApp
import com.example.mymaser.currency.RateTable
import com.example.mymaser.data.HistoryRepository
import com.example.mymaser.document.ReadingStep
import com.example.mymaser.document.SentToGemini
import com.example.mymaser.finance.ChangeKeeper
import com.example.mymaser.finance.FakeFinance
import com.example.mymaser.finance.ImportSaved
import com.example.mymaser.finance.NO_FINANCES
import com.example.mymaser.finance.StatementFile
import com.example.mymaser.finance.StatementImport
import com.example.mymaser.finance.data.Account
import com.example.mymaser.finance.data.BackupRead
import com.example.mymaser.finance.data.SavedLoans
import com.example.mymaser.finance.saveChange
import com.example.mymaser.finance.statement.StatementKind
import com.example.mymaser.finance.statement.StatementRead
import com.example.mymaser.mailbox.FakeMuse
import com.example.mymaser.onOneThread
import com.example.mymaser.records.FakeRecords
import com.example.mymaser.records.Notice
import com.example.mymaser.records.Notices
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

private fun statement(vararg shops: String) = StatementFile(
    shops.withIndex().joinToString("\n", "תאריך,תיאור,חובה,זכות,יתרה\n") { [index, shop] ->
        "0${index + 1}/12/2026,$shop,10.00,,${1_000 - 10 * (index + 1)}.00"
    }.toByteArray(),
    name = "statement.csv"
)

class FinanceViewModelTest {
    private val finance = FakeFinance()
    private val records = FakeRecords()
    private val notices = Notices { 0 }

    private fun test(test: suspend (FinanceViewModel) -> Unit) = onOneThread { scope ->
        FakeApp.reset(isAiOn = false)
        test(model(scope))
    }

    private fun model(scope: CoroutineScope) = FinanceViewModel(
        FakeApp,
        finance,
        HistoryRepository(records.historyDao),
        records.source(scope),
        records.changes(scope),
        ChangeKeeper(scope, finance::saveChange, finance::dataVersion, onSaved = {}),
        notices,
        flowOf(RateTable.EMPTY),
        ensureRates = { _, _ -> },
        FakeMuse(),
        loadFormat = { error("Not used") },
        scope
    )

    private suspend fun FinanceViewModel.awaitReview() = importer.state.first {
        it is StatementImport.Review && !it.isComparing
    } as StatementImport.Review

    private suspend fun awaitNotice() = notices.current.first { it != null }!!

    @Test
    fun `a statement is read, reviewed, saved and undone`() = test { model ->
        model.importFiles(listOf(statement("Invented Grocer", "Another Shop")))
        assertTrue(model.importer.openImport.value)
        assertEquals(StatementImport.Reading, model.importer.state.value)
        assertEquals(
            listOf("Invented Grocer", "Another Shop"),
            model.awaitReview().parsed.rows.map { it.description }
        )
        assertEquals(NO_FINANCES, finance.stored)
        val progress = model.importer.progress.value!!
        assertEquals("statement.csv", progress.name)
        assertEquals(ReadingStep.Compare, progress.current)
        assertEquals(SentToGemini.Nothing, progress.sent)

        model.importer.save("Bank", model::importSaved)
        val posted = awaitNotice()
        assertEquals(Notice.StatementSaved(2), posted.notice)
        assertEquals(StatementImport.Idle, model.importer.state.value)
        assertEquals(listOf("Bank"), finance.stored.accounts.map { it.name })
        assertEquals(listOf(-1_000L, -1_000L), finance.stored.txns.map { it.amount })

        notices.undo(posted)
        model.accounts.first { it?.isEmpty() == true }
        assertEquals(NO_FINANCES, finance.stored)
    }

    @Test
    fun `the loans page opens once after loans are saved, when nothing else is read`() =
        test { model ->
            val loans = ImportSaved.Done(SavedLoans(listOf(1), emptyList(), finance.dataVersion))
            model.importSaved(ImportSaved.Failed)
            model.importSaved(ImportSaved.Changed)
            assertFalse(model.openLoans.value)
            model.importSaved(loans)
            assertTrue(model.openLoans.value)
            model.loansOpened()
            assertFalse(model.openLoans.value)

            // A file that's added before the page opened is what's wanted now.
            model.importSaved(loans)
            model.importFiles(emptyList())
            assertTrue(model.openLoans.value)
            model.importFiles(listOf(statement("Another Shop")))
            assertFalse(model.openLoans.value)
            model.awaitReview()
            model.importer.skip()

            // Another file waits, so its page stays.
            model.importFiles(listOf(statement("Invented Grocer")))
            model.importSaved(loans)
            assertFalse(model.openLoans.value)
            model.awaitReview()
            model.importer.save("Bank", model::importSaved)
            model.importer.state.first { it == StatementImport.Idle }
            assertFalse(model.openLoans.value)
        }

    @Test
    fun `a loan's paper whose schedule isn't of its balance is said to be at odds`() =
        test { model ->
            val paper = listOf(
                "דוח יתרות משכנתא",
                "מסלול,יתרה לסילוק,ריבית",
                "קבועה לא צמודה,50000.00,4.25%",
                "פריים,20000.00,5.5%",
                "סה״כ,70000.00,",
                "לוח סילוקין - קבועה לא צמודה",
                "תאריך,תשלום,קרן,ריבית,יתרה",
                "10/01/2027,1030.00,1000.00,30.00,2000.00",
                "10/02/2027,1020.00,1000.00,20.00,1000.00",
                "10/03/2027,1010.00,1000.00,10.00,0.00"
            ).joinToString("\n").toByteArray()
            model.importFiles(listOf(StatementFile(paper, name = "loan.csv")))
            val review = model.importer.state.first { it is StatementImport.LoanReview }
                as StatementImport.LoanReview
            assertEquals(listOf(3, null), review.loans.map { it.schedule?.payments?.size })
            assertEquals(null to true, review.total to review.hasOtherBalances)
        }

    @Test
    fun `a skipped statement leaves nothing, and the next one comes`() = test { model ->
        model.importFiles(listOf(statement("Invented Grocer"), statement("Another Shop")))
        model.awaitReview()
        model.importer.skip()
        val next = model.importer.state.first {
            it is StatementImport.Review && it.parsed.rows.single().description == "Another Shop"
        }
        assertTrue(next is StatementImport.Review)
        model.importer.skip()
        assertEquals(StatementImport.Idle, model.importer.state.value)
        assertEquals(NO_FINANCES, finance.stored)
    }

    @Test
    fun `a file that says nothing is said so`() = test { model ->
        model.importFiles(listOf(StatementFile(ByteArray(0), name = null)))
        val failed = model.importer.state.first { it is StatementImport.Failed }
        assertEquals(
            StatementRead.Reason.Unknown,
            (failed as StatementImport.Failed).reason
        )
    }

    @Test
    fun `what can't be saved is said so, and stays to be saved again`() = test { model ->
        model.importFiles(listOf(statement("Invented Grocer")))
        val shown = model.awaitReview()
        finance.fails = true
        model.importer.save("Bank", model::importSaved)
        assertEquals(Notice.StatementNotSaved, awaitNotice().notice)
        assertEquals(shown, model.importer.state.value)

        finance.fails = false
        notices.close(notices.current.value!!)
        model.importer.save("Bank", model::importSaved)
        assertEquals(Notice.StatementSaved(1), awaitNotice().notice)
    }

    @Test
    fun `a backup takes the place of what's here, or says that it couldn't`() = test { model ->
        val account = Account(7, StatementKind.Bank, "Kept", null, "ILS")
        val backup = BackupRead.Read(NO_FINANCES.copy(accounts = listOf(account)))
        finance.fails = true
        model.restore(backup)
        assertEquals(BackupWork.Working, model.backup.value)
        assertEquals(
            BackupWork.Restored(isDone = false),
            model.backup.first { it != BackupWork.Working }
        )
        assertEquals(NO_FINANCES, finance.stored)
        model.backupDone()
        assertEquals(BackupWork.Idle, model.backup.value)

        finance.fails = false
        model.restore(backup)
        assertEquals(
            BackupWork.Restored(isDone = true),
            model.backup.first { it != BackupWork.Working }
        )
        assertEquals(listOf(account), finance.stored.accounts)
    }

    @Test
    fun `an import can't be undone in the data of a restored backup`() = test { model ->
        model.importFiles(listOf(statement("Invented Grocer")))
        model.awaitReview()
        model.importer.save("Bank", model::importSaved)
        val posted = awaitNotice()
        val backup = finance.stored
        model.restore(BackupRead.Read(backup))
        model.backup.first { it is BackupWork.Restored }

        notices.undo(posted)
        model.accounts.first { it != null }
        assertEquals(backup, finance.stored)
    }
}
