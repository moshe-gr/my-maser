package com.example.mymaser.ai

import com.example.mymaser.history.History
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import org.junit.Assert.assertEquals
import org.junit.Test

class ReconciliationTest {

    private val zone = ZoneId.of("Asia/Jerusalem")
    private var nextId = 1

    private fun day(month: Int, day: Int, year: Int = 2026) = LocalDate.of(year, month, day)

    private fun donation(
        name: String,
        amount: Float,
        date: LocalDate,
        taxCredit: Boolean = true,
        taxOnly: Boolean = false
    ) = History(
        id = nextId++,
        timeStamp = ZonedDateTime.of(date.atTime(12, 0), zone).toInstant().toEpochMilli(),
        name = name,
        amount = amount,
        isDonation = true,
        isTaxOnly = taxOnly,
        taxCredit = taxCredit
    )

    private fun item(name: String, amount: Double, date: LocalDate?, currency: String? = null) =
        DocumentItem(date, name, amount, currency)

    private fun compare(
        items: List<DocumentItem>,
        records: List<History>,
        set: RecordSet = RecordSet.TaxCredit,
        aliases: Map<String, String> = emptyMap()
    ) = reconcile(items, records, set, "ILS", aliases, zone)

    @Test
    fun `the same donation a few days apart matches`() {
        val result = compare(
            listOf(item("Yad Eliezer", 500.0, day(3, 4))),
            listOf(donation("Yad Eliezer", 500F, day(3, 1)))
        )
        assertEquals(1, result.matched.size)
        assertEquals(500.0, result.documentTotal, 0.0)
        assertEquals(500.0, result.recordsTotal, 0.0)
    }

    @Test
    fun `names match despite legal-form words and containment`() {
        val result = compare(
            listOf(item("עזר מציון ע\"ר", 180.0, day(5, 10))),
            listOf(donation("עזר מציון", 180F, day(5, 10)))
        )
        assertEquals(1, result.matched.size)
    }

    @Test
    fun `a remembered rename makes names match`() {
        val result = compare(
            listOf(item("Jerusalem Charity Fund", 100.0, day(6, 1))),
            listOf(donation("Kupat", 100F, day(6, 20))),
            aliases = mapOf(aliasKey(true, "Jerusalem Charity Fund") to "Kupat")
        )
        assertEquals(1, result.dateDiffers.size)
    }

    @Test
    fun `a different amount or a far date is reported as such`() {
        val result = compare(
            listOf(
                item("Yad Eliezer", 520.0, day(3, 1)),
                item("Lev Echad", 200.0, day(4, 1))
            ),
            listOf(
                donation("Yad Eliezer", 500F, day(3, 2)),
                donation("Lev Echad", 200F, day(4, 30))
            )
        )
        assertEquals(listOf("Yad Eliezer"), result.amountDiffers.map { it.record.name })
        assertEquals(listOf("Lev Echad"), result.dateDiffers.map { it.record.name })
        assertEquals(0, result.matched.size)
    }

    @Test
    fun `a name in another script pairs by amount and date`() {
        val result = compare(
            listOf(item("עזר מציון", 180.0, day(7, 7))),
            listOf(donation("Ezer Mizion", 180F, day(7, 8)))
        )
        assertEquals(1, result.nameDiffers.size)
    }

    @Test
    fun `repeated identical donations pair one to one`() {
        val result = compare(
            listOf(
                item("Shul", 100.0, day(1, 1)),
                item("Shul", 100.0, day(2, 1)),
                item("Shul", 100.0, day(3, 1))
            ),
            listOf(donation("Shul", 100F, day(1, 1)), donation("Shul", 100F, day(2, 1)))
        )
        assertEquals(2, result.matched.size)
        assertEquals(listOf(day(3, 1)), result.onlyInDocument.map { it.date })
    }

    @Test
    fun `a donation logged without the tax credit mark is found`() {
        val result = compare(
            listOf(item("Lev Echad", 250.0, day(8, 1))),
            listOf(donation("Lev Echad", 250F, day(8, 1), taxCredit = false))
        )
        assertEquals(1, result.notMarkedTaxCredit.size)
        assertEquals(0.0, result.recordsTotal, 0.0)
    }

    @Test
    fun `other currencies are kept apart and the range is the items' years`() {
        val result = compare(
            listOf(
                item("Friends", 50.0, day(9, 1), currency = "USD"),
                item("New", 20.0, day(9, 1), currency = "ils")
            ),
            listOf(donation("Old", 10F, day(9, 1, year = 2025)), donation("New", 20F, day(9, 1)))
        )
        assertEquals(1, result.otherCurrency.size)
        assertEquals(20.0, result.documentTotal, 0.0)
        assertEquals(day(1, 1), result.from)
        assertEquals(emptyList<History>(), result.onlyInRecords)
    }

    @Test
    fun `a yearly tax report against the app, as on the device`() {
        val records = listOf(
            donation("Yad Eliezer", 500F, day(1, 15)),
            donation("Kupat Ha'ir", 360F, day(2, 2)),
            donation("Lev Echad", 1000F, day(3, 3), taxCredit = false),
            donation("Ezer Mizion", 180F, day(4, 4)),
            donation("Shul", 1200F, day(5, 5)),
            donation("Gemach", 50F, day(6, 6), taxCredit = false, taxOnly = true)
        )
        val report = listOf(
            item("יד אליעזר", 500.0, day(1, 15)),
            item("Kupat Ha'ir", 360.0, day(3, 10)),
            item("Lev Echad", 1000.0, day(3, 3)),
            item("Ezer Mizion", 200.0, day(4, 4)),
            item("Hatzalah", 720.0, day(9, 9))
        )
        val result = compare(report, records)
        assertEquals(1, result.nameDiffers.size)
        assertEquals(1, result.dateDiffers.size)
        assertEquals(1, result.notMarkedTaxCredit.size)
        assertEquals(1, result.amountDiffers.size)
        assertEquals(listOf("Hatzalah"), result.onlyInDocument.map { it.name })
        assertEquals(listOf("Shul"), result.onlyInRecords.map { it.name })
        assertEquals(2780.0, result.documentTotal, 0.0)
        assertEquals(2240.0, result.recordsTotal, 0.0)
    }
}
