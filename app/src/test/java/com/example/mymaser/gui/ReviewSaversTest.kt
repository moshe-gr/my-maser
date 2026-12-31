package com.example.mymaser.gui

import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.SaverScope
import androidx.compose.runtime.toMutableStateList
import com.example.mymaser.ai.reading.ExtractedEntry
import com.example.mymaser.ai.review.ChangeReview
import com.example.mymaser.ai.review.EntryChange
import com.example.mymaser.ai.review.NameSuggestion
import com.example.mymaser.ai.review.ReviewEntry
import com.example.mymaser.document.LayoutLesson
import com.example.mymaser.document.LearnedAmount
import com.example.mymaser.document.LearnedLayout
import com.example.mymaser.finance.domain.BankSign
import com.example.mymaser.finance.domain.Category
import com.example.mymaser.finance.domain.CategoryFlow
import com.example.mymaser.finance.domain.PaymentFilter
import com.example.mymaser.finance.domain.PaymentKind
import com.example.mymaser.finance.domain.PaymentLabel
import com.example.mymaser.finance.domain.PaymentTime
import com.example.mymaser.finance.domain.PeriodKind
import com.example.mymaser.finance.domain.TxnFilter
import com.example.mymaser.finance.domain.TxnOrder
import com.example.mymaser.finance.domain.TxnPeriod
import com.example.mymaser.gui.components.ReviewRow
import com.example.mymaser.gui.components.reviewRows
import com.example.mymaser.gui.components.reviewRowsSaver
import com.example.mymaser.gui.components.selectEdit
import com.example.mymaser.gui.components.selectSplit
import com.example.mymaser.gui.components.selectionSaver
import com.example.mymaser.gui.components.toSaved
import com.example.mymaser.gui.finance.PaymentFilterSaver
import com.example.mymaser.gui.finance.PayslipEdit
import com.example.mymaser.gui.finance.PayslipEditSaver
import com.example.mymaser.gui.finance.TxnFilterSaver
import com.example.mymaser.gui.finance.sampleDraft
import com.example.mymaser.history.History
import java.io.ByteArrayOutputStream
import java.io.ObjectInputStream
import java.io.ObjectOutputStream
import java.time.LocalDate
import java.time.YearMonth
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Choices made in one review mustn't be applied to another that opens after a restart. */
class ReviewSaversTest {

    private fun <T, S : Any> Saver<T, S>.saved(value: T): S =
        with(SaverScope { true }) { save(value) }!!

    private fun reviewOf(vararg deletes: History) =
        ChangeReview(emptyList(), emptyList(), deletes.toList(), emptyList())

    private fun added(name: String) =
        ReviewEntry(ExtractedEntry(true, name, 100.0, "ILS", date = null), documentName = name)

    @Test
    fun `choices come back for the same review only`() {
        val review = reviewOf(History(1), History(2))
        val saved = selectionSaver(review).saved(listOf(true, false).toMutableStateList())
        val same = reviewOf(History(1), History(2))
        assertEquals(listOf(true, false), selectionSaver(same).restore(saved)?.toList())
        val longer = reviewOf(History(1), History(2), History(3))
        assertNull(selectionSaver(longer).restore(saved))
        assertNull(selectionSaver(reviewOf(History(1), History(3))).restore(saved))
    }

    @Test
    fun `what was typed over a payslip comes back for the same one only`() {
        val saved = sampleDraft
        val typed = saved.copy(net = "9000", deposits = saved.deposits.drop(1))
        val kept = PayslipEditSaver.restore(PayslipEditSaver.saved(PayslipEdit(saved, typed)))!!
        assertEquals(typed, kept.over(saved))
        // The payslip that has its id in a backup that was restored meanwhile.
        val other = saved.copy(employer = "Another", deposits = emptyList())
        assertEquals(other, kept.over(other))
    }

    @Test
    fun `a filter of transactions comes back as it was`() {
        val filters = listOf(
            TxnFilter(),
            // Only what has no category, which isn't the same as any.
            TxnFilter(categories = setOf(null)),
            TxnFilter(period = TxnPeriod(YearMonth.of(2026, 11))),
            TxnFilter(
                text = "a, b",
                period = TxnPeriod(PeriodKind.Days, from = LocalDate.of(2026, 11, 1)),
                flows = setOf(CategoryFlow.Out, CategoryFlow.Moved),
                categories = setOf(Category.Home, null, Category.Car),
                accounts = setOf(1, 23),
                atLeast = 10_000,
                atMost = 50_050,
                isInstallments = true,
                order = TxnOrder.Largest
            )
        )
        filters.forEach {
            assertEquals(it, TxnFilterSaver.restore(TxnFilterSaver.saved(it)))
        }
    }

    @Test
    fun `a filter of payments comes back as it was`() {
        val filters = listOf(
            PaymentFilter(),
            PaymentFilter(time = PaymentTime.Past, period = TxnPeriod(PeriodKind.NextYear)),
            PaymentFilter(signs = setOf(BankSign.Missing, BankSign.NoStatement)),
            PaymentFilter(time = PaymentTime.Past, isToCheck = true),
            PaymentFilter(
                text = "a, b",
                time = PaymentTime.Ahead,
                period = TxnPeriod(PeriodKind.Year, year = 2027),
                kinds = setOf(PaymentKind.Mortgage, PaymentKind.Loan),
                sources = setOf("1", "Pension fund, the first"),
                labels = mapOf(
                    PaymentLabel.Owner to setOf("one, two", ""),
                    PaymentLabel.Mortgage to setOf("home")
                ),
                atLeast = 10_000,
                atMost = 50_050,
                chosenOrder = TxnOrder.Largest
            )
        )
        filters.forEach {
            assertEquals(it, PaymentFilterSaver.restore(PaymentFilterSaver.saved(it)))
        }
    }

    @Test
    fun `corrections of added entries come back for the same ones only`() {
        val items = listOf(added("Shul"))
        val rows = listOf(ReviewRow(items.single(), selected = false, name = "My shul"))
        val saved = reviewRowsSaver(items).saved(rows.toMutableStateList())
        assertEquals(rows, reviewRowsSaver(items).restore(saved)?.toList())
        assertNull(reviewRowsSaver(listOf(added("Kollel"))).restore(saved))
    }

    @Test
    fun `only a reading the user left right confirms its layout`() {
        val layout = LearnedLayout(
            isDonation = true,
            amountIs = LearnedAmount.Paid,
            name = "name",
            nameLength = 4,
            currency = "ILS",
            currenciesShown = setOf("ILS"),
            taxCredit = true,
            words = emptySet(),
            amount = emptySet(),
            lastDocument = "one"
        )

        fun row(layout: LearnedLayout?) = ReviewRow(
            added("Shul").let {
                it.copy(
                    entry = it.entry.copy(
                        taxCredit = layout?.taxCredit == true,
                        receipt = "12",
                        onPhone = true,
                        layout = layout
                    )
                )
            }
        )

        fun ReviewRow.lesson() = toNewEntry(0)!!.lesson
        val read = row(layout)
        assertEquals(LayoutLesson(layout, wasRight = true, wasOnPhone = true), read.lesson())
        assertTrue(read.copy(name = "My shul", receipt = " 12 ").lesson()!!.wasRight)
        assertFalse(read.copy(amountText = "90").lesson()!!.wasRight)
        assertFalse(read.copy(receipt = "13").lesson()!!.wasRight)
        assertFalse(read.copy(taxCredit = false).lesson()!!.wasRight)
        val unmarked = row(layout.copy(taxCredit = false))
        assertTrue(unmarked.copy(taxCredit = true).lesson()!!.wasRight)
        assertNull(row(null).lesson())
    }

    @Test
    fun `an amount the form can't hold isn't added`() {
        val row = ReviewRow(added("Shul"))
        assertEquals(
            999_999_999_999.99,
            row.copy(amountText = "999999999999.99").toNewEntry(0)!!.amount,
            0.0
        )
        // As a number, that's 1,000,000,000,000.
        assertNull(row.copy(amountText = "999999999999.99999").toNewEntry(0))
        assertNull(row.copy(amountText = "0").toNewEntry(0))
    }

    @Test
    fun `a suggested name brings its tax credit, and never takes one away`() {
        val row = ReviewRow(added("Shul"))
        val credited = row.named(NameSuggestion("My shul", taxCredit = true))
        assertEquals("My shul" to true, credited.name to credited.taxCredit)
        assertTrue(credited.named(NameSuggestion("Other", taxCredit = false)).taxCredit)
    }

    @Test
    fun `the parts of a split are chosen together, and nothing else with them`() {
        val changes = listOf(1, 2).map { EntryChange(History(it), History(it, amount = 5.0)) }
        val items = listOf(added("Vaad").copy(splitOf = 1), added("Shul"))
        val review = ChangeReview(items, changes, emptyList(), emptyList())
        val edits = mutableListOf(true, true)
        val adds = items.map { ReviewRow(it) }.toMutableList()
        selectSplit(1, false, review, edits, adds)
        assertEquals(listOf(false, true), edits)
        assertEquals(listOf(false, true), adds.map { it.selected })
        selectSplit(1, true, review, edits, adds)
        assertEquals(listOf(true, true), edits)
        assertEquals(listOf(true, true), adds.map { it.selected })
    }

    @Test
    fun `a receipt number goes on one of the donations offered`() {
        fun review(chooseFrom: Boolean) = ChangeReview(
            emptyList(),
            listOf(1, 2, 3).map { EntryChange(History(it), History(it, receipt = "77")) },
            emptyList(),
            emptyList(),
            chooseFrom
        )
        val edits = mutableListOf(false, true, false)
        selectEdit(2, true, review(chooseFrom = true), edits)
        assertEquals(listOf(false, false, true), edits)
        selectEdit(2, false, review(chooseFrom = true), edits)
        assertEquals(listOf(false, false, false), edits)
        selectEdit(0, true, review(chooseFrom = false), edits)
        selectEdit(1, true, review(chooseFrom = false), edits)
        assertEquals(listOf(true, true, false), edits)
    }

    @Test
    fun `corrections stay when reading again brings the same entries`() {
        val items = listOf(added("Shul"), added("Kollel"))
        val corrected = items.map { ReviewRow(it, selected = false, name = "My ${it.entry.name}") }
        val saved = corrected.map { it.toSaved() }
        assertEquals(corrected, reviewRows(items, saved))
        // As they're kept while the screen is rebuilt.
        val bytes = ByteArrayOutputStream().also { ObjectOutputStream(it).writeObject(saved) }
        val restored = ObjectInputStream(bytes.toByteArray().inputStream()).readObject()
        assertEquals(saved, restored)
        val other = listOf(items[0], added("Yeshiva"), added("Kollel"))
        assertEquals(
            listOf("My Shul", "Yeshiva", "Kollel"),
            reviewRows(other, saved).map { it.name }
        )
        assertEquals(listOf("Shul", "Kollel"), reviewRows(items, emptyList()).map { it.name })
    }
}
