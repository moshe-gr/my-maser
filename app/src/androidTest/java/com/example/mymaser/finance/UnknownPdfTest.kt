package com.example.mymaser.finance

import android.app.Application
import android.graphics.Paint
import android.graphics.pdf.PdfDocument
import androidx.datastore.preferences.core.edit
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.mymaser.core.dataStore
import com.example.mymaser.finance.data.FinanceAccess
import com.example.mymaser.finance.data.FinanceStore
import com.example.mymaser.finance.paper.LoanPaperKind
import com.example.mymaser.finance.paper.PaperKind
import com.example.mymaser.preferences.SettingsKeys
import com.example.mymaser.preferences.aiEnabledFlow
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.KeyStore
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

private const val KEY = "unknown-pdf-test"

/** A PDF's pages are drawn by Android itself, for Gemini to read what the phone doesn't understand. */
@RunWith(AndroidJUnit4::class)
class UnknownPdfTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val directory = File(context.cacheDir, KEY)
    private val scope = CoroutineScope(Dispatchers.Main + Job())
    private val store = FinanceStore(context, directory, KEY)
    private val importer =
        StatementImporter(context.applicationContext as Application, store, scope) {
            error("Nothing is saved")
        }

    @Before
    fun setUp() = runBlocking {
        directory.deleteRecursively()
        directory.mkdirs()
        store.open()
    }

    @After
    fun tearDown() {
        scope.cancel()
        (store.access.value as? FinanceAccess.Ready)?.db?.close()
        directory.deleteRecursively()
        KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.deleteEntry(KEY)
    }

    private fun pdf(rows: List<List<String>>, pages: Int = 1): StatementFile {
        val document = PdfDocument()
        val paint = Paint().apply { textSize = 10f }
        repeat(pages) { index ->
            val size = PdfDocument.PageInfo.Builder(595, 842, index + 1).create()
            val page = document.startPage(size)
            rows.forEachIndexed { row, cells ->
                cells.forEachIndexed { column, text ->
                    page.canvas.drawText(text, 40f + column * 105, 60f + row * 20, paint)
                }
            }
            document.finishPage(page)
        }
        val bytes = ByteArrayOutputStream().also(document::writeTo).toByteArray()
        document.close()
        return StatementFile(bytes, "file.pdf")
    }

    private suspend fun shown(work: () -> Unit): StatementImport {
        withContext(Dispatchers.Main) { work() }
        return withTimeout(2.minutes) {
            importer.state.first { it != StatementImport.Idle && it != StatementImport.Reading }
        }
    }

    /** As [isOn], and then as it was. */
    private suspend fun withAi(isOn: Boolean, test: suspend () -> Unit) {
        val before = context.aiEnabledFlow().first()
        context.dataStore.edit { it[SettingsKeys.AI_ENABLED] = isOn }
        try {
            test()
        } finally {
            context.dataStore.edit { it[SettingsKeys.AI_ENABLED] = before }
        }
    }

    private fun letter(pages: Int = 1) = pdf(
        listOf(listOf("Your new loan")) +
            List(6) { listOf("Interest clause ${'A' + it}", "as agreed", "in the branch") },
        pages
    )

    @Test
    fun aPdfThePhoneDoesntUnderstandIsThereToCover() = runBlocking {
        withAi(isOn = true) { assertAsksToCover() }
    }

    @Test
    fun withoutGeminiWhatThePhoneReadComesFirst() = runBlocking {
        withAi(isOn = false) {
            val file = letter()
            val shown = shown { importer.add(listOf(suspend { file })) }
            assertFalse(shown is StatementImport.Covering)
            val asked = shown { importer.useGemini() } as StatementImport.Covering
            assertEquals(PaperKind.Loan, asked.kind)
            assertCanBeFilledIn(asked)
        }
    }

    private suspend fun assertAsksToCover() {
        val file = letter()
        val shown = shown { importer.add(listOf(suspend { file })) } as StatementImport.Covering
        assertTrue(shown.isPdf)
        assertTrue(shown.isUnreadOnPhone)
        assertEquals(PaperKind.Loan, shown.kind)
        assertEquals(1, shown.pages.size)
        assertCanBeFilledIn(shown)
    }

    /** The user may rather type it in than send it. */
    private suspend fun assertCanBeFilledIn(asked: StatementImport.Covering) {
        assertTrue(asked.before!!.isForm)
        assertEquals(asked.before, shown { importer.backToPhone() })
    }

    @Test
    fun ofALongPdfTheUserChoosesThePagesToCover() = runBlocking {
        withAi(isOn = true) { assertAsksForPages() }
    }

    private suspend fun assertAsksForPages() {
        val file = letter(pages = 12)
        val choice = shown { importer.add(listOf(suspend { file })) } as StatementImport.Choosing
        assertEquals(12, choice.asked.pagesInAll)
        // It can be left for the form, and come back to.
        assertTrue(shown { importer.backToPhone() }.isForm)
        assertEquals(choice.asked.pagesInAll, asksAgain().asked.pagesInAll)
        val asked = shown {
            importer.choosePage(12, true)
            importer.choosePage(3, true)
            importer.useChosen()
        } as StatementImport.Covering
        assertEquals(listOf(3, 12), asked.numbers)
        assertEquals(10, asked.leftOut)
        assertTrue(asked.isPdf && asked.before!!.isForm)
        // Others may be chosen, and going back from there is to these.
        val again = shown { importer.chooseAgain() } as StatementImport.Choosing
        assertEquals(setOf(3, 12), again.chosen)
        assertEquals(asked, shown { importer.backToPhone() })
        assertEquals(asked.before, shown { importer.backToPhone() })
    }

    private suspend fun asksAgain() = shown { importer.useGemini() } as StatementImport.Choosing

    @Test
    fun geminiMayReadAPdfThatWasReadAndItsReadingIsKept() = runBlocking {
        val file = pdf(
            listOf(listOf("Any", "titles", "at", "all")) + List(6) {
                val interest = 60 - it * 10
                listOf(
                    "${it + 10}/0${it + 1}/2026",
                    "$interest.00",
                    "1,0$interest.00",
                    "${5 - it},000.00"
                )
                    .map { it.replace(Regex("^0,000"), "0") }
            }
        )
        val read = shown { importer.add(listOf(suspend { file })) } as StatementImport.LoanReview
        assertEquals(LoanPaperKind.Schedule, read.kind)
        val asked = shown { importer.useGemini() } as StatementImport.Covering
        assertTrue(asked.isPdf)
        assertFalse(asked.isUnreadOnPhone)
        assertEquals(read, asked.before)
        assertEquals(read, shown { importer.backToPhone() })
    }
}
