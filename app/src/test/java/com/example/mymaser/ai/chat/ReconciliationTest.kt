package com.example.mymaser.ai.chat

import com.example.mymaser.ai.review.aliasKey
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
        amount: Double,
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
        aliases: Map<String, String> = emptyMap(),
        from: LocalDate? = null,
        to: LocalDate? = null,
        receipts: Boolean = false,
        receiptNumbers: Boolean = true
    ) = reconcile(
        items,
        records,
        set,
        "ILS",
        aliases,
        zone,
        from,
        to,
        receipts,
        receiptNumbers
    )

    @Test
    fun `the same donation a few days apart matches`() {
        val result = compare(
            listOf(item("Yad Eliezer", 500.0, day(3, 4))),
            listOf(donation("Yad Eliezer", 500.0, day(3, 1)))
        )
        assertEquals(1, result.matched.size)
        assertEquals(500.0, result.documentTotal, 0.0)
        assertEquals(500.0, result.recordsTotal, 0.0)
    }

    @Test
    fun `names match despite legal-form words and containment`() {
        val result = compare(
            listOf(item("עזר מציון ע\"ר", 180.0, day(5, 10))),
            listOf(donation("עזר מציון", 180.0, day(5, 10)))
        )
        assertEquals(1, result.matched.size)
    }

    @Test
    fun `a remembered rename makes names match`() {
        val result = compare(
            listOf(item("Jerusalem Charity Fund", 100.0, day(6, 1))),
            listOf(donation("Kupat", 100.0, day(6, 20))),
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
                donation("Yad Eliezer", 500.0, day(3, 2)),
                donation("Lev Echad", 200.0, day(4, 30))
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
            listOf(donation("Ezer Mizion", 180.0, day(7, 8)))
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
            listOf(donation("Shul", 100.0, day(1, 1)), donation("Shul", 100.0, day(2, 1)))
        )
        assertEquals(2, result.matched.size)
        assertEquals(listOf(day(3, 1)), result.onlyInDocument.map { it.date })
    }

    @Test
    fun `a donation logged without the tax credit mark is found`() {
        val result = compare(
            listOf(item("Lev Echad", 250.0, day(8, 1))),
            listOf(donation("Lev Echad", 250.0, day(8, 1), taxCredit = false))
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
            listOf(donation("Old", 10.0, day(9, 1, year = 2025)), donation("New", 20.0, day(9, 1)))
        )
        assertEquals(1, result.otherCurrency.size)
        assertEquals(20.0, result.documentTotal, 0.0)
        assertEquals(day(1, 1), result.from)
        assertEquals(emptyList<History>(), result.onlyInRecords)
    }

    @Test
    fun `a yearly tax report against the app, as on the device`() {
        val records = listOf(
            donation("Yad Eliezer", 500.0, day(1, 15)),
            donation("Kupat Ha'ir", 360.0, day(2, 2)),
            donation("Lev Echad", 1000.0, day(3, 3), taxCredit = false),
            donation("Ezer Mizion", 180.0, day(4, 4)),
            donation("Shul", 1200.0, day(5, 5)),
            donation("Gemach", 50.0, day(6, 6), taxCredit = false, taxOnly = true)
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

    @Test
    fun `an explicit period leaves out both the items and the records outside it`() {
        val result = compare(
            listOf(item("Shul", 100.0, day(3, 5)), item("Gemach", 70.0, day(4, 5))),
            listOf(
                donation("Shul", 100.0, day(3, 5)),
                donation("Kollel", 40.0, day(3, 31)),
                donation("Lev Echad", 60.0, day(4, 1))
            ),
            set = RecordSet.AllDonations,
            from = day(3, 1),
            to = day(3, 31)
        )
        assertEquals(100.0, result.documentTotal, 0.0)
        assertEquals(140.0, result.recordsTotal, 0.0)
        assertEquals(emptyList<DocumentItem>(), result.onlyInDocument)
        assertEquals(listOf("Gemach"), result.outsidePeriod.map { it.name })
        assertEquals(listOf("Kollel"), result.onlyInRecords.map { it.name })
    }

    @Test
    fun `a record just outside the period is a date difference, since the totals leave it out`() {
        val result = compare(
            listOf(item("Shul", 100.0, day(1, 1)), item("Gemach", 70.0, day(4, 5))),
            listOf(
                donation("Shul", 100.0, day(12, 31, year = 2025)),
                donation("Gemach", 70.0, day(4, 5))
            )
        )
        assertEquals(listOf("Gemach"), result.matched.map { it.record.name })
        assertEquals(listOf("Shul"), result.dateDiffers.map { it.record.name })
        assertEquals(100.0, result.documentTotal - result.recordsTotal, 0.0)
    }

    @Test
    fun `records are looked for up to 45 days outside the period`() {
        val result = compare(
            listOf(item("Shul", 100.0, day(1, 5)), item("Gemach", 70.0, day(1, 5))),
            listOf(
                donation("Shul", 100.0, day(12, 1, year = 2025)),
                donation("Gemach", 70.0, day(11, 10, year = 2025))
            )
        )
        assertEquals(listOf("Shul"), result.dateDiffers.map { it.record.name })
        assertEquals(listOf("Gemach"), result.onlyInDocument.map { it.name })
        assertEquals(emptyList<History>(), result.onlyInRecords)
    }

    @Test
    fun `a single receipt is compared only with its own entry`() {
        val records = listOf(
            donation("Shul", 100.0, day(3, 5)),
            donation("Kollel", 40.0, day(3, 6)),
            donation("Lev Echad", 60.0, day(8, 1))
        )
        listOf(RecordSet.TaxCredit, RecordSet.AllDonations).forEach { set ->
            val result = compare(listOf(item("Shul", 100.0, day(3, 5))), records, set)
            assertEquals(1, result.matched.size)
            assertEquals(100.0, result.recordsTotal, 0.0)
            assertEquals(emptyList<History>(), result.onlyInRecords)
            assertEquals(null, result.from)
        }
    }

    @Test
    fun `a statement without a period says nothing about other records`() {
        val result = compare(
            listOf(item("Shul", 100.0, day(3, 5)), item("Kollel", 45.0, day(3, 6))),
            listOf(
                donation("Shul", 100.0, day(3, 5)),
                donation("Kollel", 40.0, day(3, 6)),
                donation("Lev Echad", 60.0, day(8, 1))
            ),
            set = RecordSet.AllDonations
        )
        assertEquals(140.0, result.recordsTotal, 0.0)
        assertEquals(emptyList<History>(), result.onlyInRecords)
    }

    @Test
    fun `an exact donation without the mark is found before another marked one`() {
        val result = compare(
            listOf(item("Shul", 100.0, day(3, 3))),
            listOf(
                donation("Shul", 100.0, day(3, 20)),
                donation("Shul", 100.0, day(3, 3), taxCredit = false)
            )
        )
        assertEquals(listOf(day(3, 3)), result.notMarkedTaxCredit.map { it.item.date })
        assertEquals(0, result.dateDiffers.size)
    }

    @Test
    fun `an undated item doesn't take the record of a dated one`() {
        val records =
            listOf(donation("Shul", 100.0, day(3, 1)), donation("Shul", 100.0, day(1, 1)))
        listOf(day(3, 3), day(3, 14)).forEach { date ->
            val result = compare(
                listOf(item("Shul", 100.0, null), item("Shul", 100.0, date)),
                records
            )
            assertEquals(2, result.matched.size + result.dateDiffers.size)
            assertEquals(emptyList<DocumentItem>(), result.onlyInDocument)
        }
    }

    @Test
    fun `an undated item needs both the name and the amount`() {
        val result = compare(
            listOf(item("עזר מציון", 180.0, null), item("Shul", 1200.0, null)),
            listOf(donation("Gemach", 180.0, day(7, 8)), donation("Shul", 100.0, day(7, 8)))
        )
        assertEquals(0, result.nameDiffers.size)
        assertEquals(0, result.amountDiffers.size)
        assertEquals(2, result.onlyInDocument.size)
        val unmarked = compare(
            listOf(item("Shul", 100.0, null)),
            listOf(donation("Shul", 100.0, day(7, 8), taxCredit = false))
        )
        assertEquals(1, unmarked.notMarkedTaxCredit.size)
    }

    @Test
    fun `a forgotten month of a monthly donation isn't taken for the month beside it`() {
        val logged = listOf(day(12, 10, year = 2025)) + (2..6).map { day(it, 10) }
        val result = compare(
            (1..6).map { item("Shul", 100.0, day(it, 10)) },
            logged.map { donation("Shul", 100.0, it) }
        )
        assertEquals(5, result.matched.size)
        assertEquals(0, result.dateDiffers.size)
        assertEquals(listOf(day(1, 10)), result.onlyInDocument.map { it.date })
    }

    @Test
    fun `a monthly donation logged late in its own month is still a date difference`() {
        val result = compare(
            (1..3).map { item("Shul", 100.0, day(it, 10)) },
            listOf(day(1, 10), day(2, 22), day(3, 10)).map { donation("Shul", 100.0, it) }
        )
        assertEquals(listOf(day(2, 10)), result.dateDiffers.map { it.item.date })
    }

    @Test
    fun `each record set holds its own kind of entries`() {
        val date = day(3, 5)
        val records = listOf(
            donation("Marked", 1.0, date),
            donation("Maser", 2.0, date, taxCredit = false),
            donation("Tax only", 4.0, date, taxCredit = false, taxOnly = true),
            History(timeStamp = donation("", 0.0, date).timeStamp, name = "Acme", amount = 8.0)
        )
        val totals = RecordSet.entries.associateWith { set ->
            val result =
                compare(listOf(item("None", 50.0, date)), records, set, from = date, to = date)
            result.recordsTotal
        }
        assertEquals(
            mapOf(
                RecordSet.TaxCredit to 1.0,
                RecordSet.AllDonations to 7.0,
                RecordSet.MaserDonations to 3.0,
                RecordSet.Income to 8.0
            ),
            totals
        )
    }

    @Test
    fun `names are compared by their totals even when one receipt covers several donations`() {
        val result = compare(
            listOf(
                item("שחר טוב ע\"ר", 1300.0, day(12, 31)),
                item("Ezer Mizion", 180.0, day(7, 7)),
                item("Ezer Mizion", 180.0, day(8, 7)),
                item("Hatzalah", 720.0, day(9, 9))
            ),
            listOf(
                donation("שחר טוב", 600.0, day(1, 10)),
                donation("שחר טוב", 600.0, day(2, 10)),
                donation("שחר טוב", 100.0, day(3, 10), taxCredit = false),
                donation("עזר מציון", 180.0, day(7, 8)),
                donation("עזר מציון", 180.0, day(8, 8)),
                donation("Shul", 50.0, day(5, 5))
            )
        )
        assertEquals(
            listOf("Hatzalah", "שחר טוב", "Shul", "עזר מציון"),
            result.byName.map { it.name }
        )
        assertEquals(listOf(720.0, 1300.0, 0.0, 360.0), result.byName.map { it.documentTotal })
        assertEquals(listOf(0.0, 1200.0, 50.0, 360.0), result.byName.map { it.recordsTotal })
        assertEquals(listOf(0, 1, 0, 0), result.byName.map { it.notMarkedTaxCredit.size })
        assertEquals(result.documentTotal, result.byName.sumOf { it.documentTotal }, 0.0)
        assertEquals(result.recordsTotal, result.byName.sumOf { it.recordsTotal }, 0.0)
    }

    /** Each name's document and app totals. */
    private fun Reconciliation.totals() =
        byName.map { Triple(it.name, it.documentTotal, it.recordsTotal) }

    @Test
    fun `one donation of the same amount doesn't move a whole name to another`() {
        val dates = listOf(day(3, 1), day(5, 1), day(7, 1))
        val result = compare(
            dates.zip(listOf(100.0, 250.0, 300.0)) { date, amount ->
                item("Hatzalah", amount, date)
            },
            listOf(donation("Shul", 100.0, day(3, 2)))
        )
        assertEquals(1, result.nameDiffers.size)
        assertEquals(
            listOf(Triple("Hatzalah", 650.0, 0.0), Triple("Shul", 0.0, 100.0)),
            result.totals()
        )
    }

    @Test
    fun `a name the document has itself doesn't take in another one`() {
        val result = compare(
            listOf(item("Shul", 1200.0, day(1, 5)), item("Hatzalah", 100.0, day(3, 1))),
            listOf(donation("Shul", 1200.0, day(1, 5)), donation("Shul", 100.0, day(3, 2)))
        )
        assertEquals(
            listOf(Triple("Shul", 1200.0, 1300.0), Triple("Hatzalah", 100.0, 0.0)),
            result.totals()
        )
    }

    @Test
    fun `a forgotten month goes with the name in another script its other months have`() {
        val result = compare(
            (1..3).map { item("עזר מציון", 180.0, day(it, 7)) },
            (1..2).map { donation("Ezer Mizion", 180.0, day(it, 7)) }
        )
        assertEquals(listOf(Triple("Ezer Mizion", 540.0, 360.0)), result.totals())
    }

    @Test
    fun `items go with the record they were paired with when the name fits two`() {
        val result = compare(
            listOf(item("Chabad", 500.0, day(3, 1)), item("Chabad", 500.0, day(5, 1))),
            listOf(
                donation("Chabad Haifa", 500.0, day(3, 1)),
                donation("Chabad Tel Aviv", 500.0, day(5, 1))
            )
        )
        assertEquals(2, result.matched.size)
        assertEquals(
            setOf(Triple("Chabad Haifa", 500.0, 500.0), Triple("Chabad Tel Aviv", 500.0, 500.0)),
            result.totals().toSet()
        )
    }

    @Test
    fun `spellings of one name in the app are compared together`() {
        listOf("חב\"ד" to "חב״ד", "שחר טוב" to "עמותת שחר טוב").forEach { [name, other] ->
            val result = compare(
                listOf(item(name, 1000.0, day(12, 31))),
                listOf(donation(name, 600.0, day(1, 10)), donation(other, 600.0, day(5, 10))),
                from = day(1, 1),
                to = day(12, 31)
            )
            assertEquals(listOf(Triple(other, 1000.0, 1200.0)), result.totals())
        }
    }

    @Test
    fun `a rename joins a name's totals even when nothing pairs`() {
        val result = compare(
            listOf(item("Jerusalem Charity Fund", 1300.0, day(12, 31))),
            listOf(donation("Kupat", 600.0, day(1, 10)), donation("Kupat", 600.0, day(5, 10))),
            aliases = mapOf(aliasKey(true, "Jerusalem Charity Fund") to "Kupat"),
            from = day(1, 1),
            to = day(12, 31)
        )
        assertEquals(0, result.matched.size)
        assertEquals(listOf(Triple("Kupat", 1300.0, 1200.0)), result.totals())
    }

    @Test
    fun `names of records that aren't compared are left out`() {
        val records = listOf(
            donation("Shul", 100.0, day(3, 5)),
            donation("Shul", 70.0, day(8, 5), taxCredit = false),
            donation("Kollel", 40.0, day(3, 6)),
            donation("Gemach", 30.0, day(3, 6), taxCredit = false)
        )
        val receipt = compare(listOf(item("Shul", 100.0, day(3, 5))), records)
        assertEquals(listOf(Triple("Shul", 100.0, 100.0)), receipt.totals())
        assertEquals(0, receipt.byName.single().notMarkedTaxCredit.size)

        val march = compare(
            listOf(item("Shul", 100.0, day(3, 5))),
            records,
            from = day(3, 1),
            to = day(3, 31)
        )
        assertEquals(
            listOf(Triple("Kollel", 0.0, 40.0), Triple("Shul", 100.0, 100.0)),
            march.totals()
        )
        assertEquals(listOf(0, 0), march.byName.map { it.notMarkedTaxCredit.size })
    }

    @Test
    fun `a payslip is found among the income, never the donations`() {
        val result = compare(
            listOf(item("Acme Ltd", 9000.0, day(3, 9))),
            listOf(
                donation("Acme", 9000.0, day(3, 9)),
                donation("Acme", 9000.0, day(3, 10)).copy(isDonation = false, taxCredit = false)
            ),
            set = RecordSet.Income
        )
        assertEquals(listOf(false), result.matched.map { it.record.isDonation })
        assertEquals(0, result.notMarkedTaxCredit.size)
    }

    @Test
    fun `a monthly donation logged at the end of its own month is a date difference`() {
        listOf(true, false).forEach { marked ->
            val result = compare(
                (1..3).map { item("Shul", 100.0, day(it, 2)) },
                listOf(
                    donation("Shul", 100.0, day(1, 2)),
                    donation("Shul", 100.0, day(2, 27), taxCredit = marked),
                    donation("Shul", 100.0, day(3, 2))
                )
            )
            val late = if (marked) result.dateDiffers else result.notMarkedTaxCredit
            assertEquals(listOf(day(2, 2)), late.map { it.item.date })
            assertEquals(emptyList<DocumentItem>(), result.onlyInDocument)
        }
    }

    @Test
    fun `separate receipts are compared only with the organisations on them`() {
        val items = listOf(item("Shul", 100.0, day(1, 5)), item("Gemach", 1200.0, day(12, 31)))
        val records = listOf(
            donation("Shul", 100.0, day(1, 5)),
            donation("Shul", 70.0, day(6, 5)),
            donation("Gemach", 600.0, day(2, 5)),
            donation("Gemach", 600.0, day(8, 5)),
            donation("Kollel", 40.0, day(3, 6)),
            donation("Lev Echad", 60.0, day(3, 6), taxCredit = false)
        )
        val receipts = compare(items, records, receipts = true)
        assertEquals(
            listOf(Triple("Shul", 100.0, 170.0), Triple("Gemach", 1200.0, 1200.0)),
            receipts.totals()
        )
        assertEquals(1370.0, receipts.recordsTotal, 0.0)
        assertEquals(setOf("Shul", "Gemach"), receipts.onlyInRecords.map { it.name }.toSet())
        assertEquals(1410.0, compare(items, records).recordsTotal, 0.0)
    }

    @Test
    fun `an undated item isn't found outside the period, marked or not`() {
        listOf(true, false).forEach { marked ->
            val result = compare(
                listOf(item("Shul", 100.0, null)),
                listOf(donation("Shul", 100.0, day(4, 10), taxCredit = marked)),
                from = day(3, 1),
                to = day(3, 31)
            )
            assertEquals(listOf("Shul"), result.onlyInDocument.map { it.name })
            assertEquals(0, result.notMarkedTaxCredit.size)
        }
    }

    @Test
    fun `records under the name from before a rename are totalled with the new one`() {
        val result = compare(
            listOf(item("Old Charity", 1300.0, day(12, 31))),
            listOf(
                donation("Old Charity", 600.0, day(1, 10)),
                donation("New Charity", 600.0, day(5, 10))
            ),
            aliases = mapOf(aliasKey(true, "Old Charity") to "New Charity"),
            from = day(1, 1),
            to = day(12, 31)
        )
        assertEquals(listOf(Triple("New Charity", 1300.0, 1200.0)), result.totals())
    }

    @Test
    fun `a donation repeats under another spelling too`() {
        listOf("עמותת שחר טוב", "שחר טוב").forEach { january ->
            val result = compare(
                listOf(item(january, 100.0, day(1, 2)), item("שחר טוב", 100.0, day(2, 2))),
                listOf(donation("שחר טוב", 100.0, day(3, 1)))
            )
            assertEquals(0, result.dateDiffers.size)
            assertEquals(2, result.onlyInDocument.size)
        }
    }

    @Test
    fun `an undated item takes the record under its own name before a later branch's`() {
        val result = compare(
            listOf(item("Yad Sarah", 500.0, null)),
            listOf(
                donation("Yad Sarah", 500.0, day(1, 10)),
                donation("Yad Sarah Haifa", 500.0, day(5, 10))
            ),
            from = day(1, 1),
            to = day(12, 31)
        )
        assertEquals(listOf("Yad Sarah"), result.matched.map { it.record.name })
        assertEquals(listOf("Yad Sarah Haifa"), result.onlyInRecords.map { it.name })
    }

    @Test
    fun `the same receipt number decides which of several alike donations an item is`() {
        val first = donation("Yad Eliezer", 100.0, day(3, 1)).copy(receipt = "0071")
        val second = donation("Yad Eliezer", 100.0, day(3, 5))
        val result = compare(
            listOf(item("Yad Eliezer", 100.0, day(3, 5)).copy(reference = "71")),
            listOf(second, first),
            from = day(1, 1),
            to = day(12, 31)
        )
        assertEquals(listOf(first), result.matched.map { it.record })
        assertEquals(listOf(second), result.onlyInRecords)
    }

    @Test
    fun `a receipt number finds its donation even when that one isn't marked`() {
        val marked = donation("Yad Eliezer", 100.0, day(3, 5))
        val unmarked =
            donation("Yad Eliezer", 100.0, day(3, 1), taxCredit = false).copy(receipt = "71")
        val result = compare(
            listOf(item("Yad Eliezer", 100.0, day(3, 5)).copy(reference = "71")),
            listOf(marked, unmarked),
            from = day(1, 1),
            to = day(12, 31)
        )
        assertEquals(listOf(unmarked), result.notMarkedTaxCredit.map { it.record })
        assertEquals(emptyList<ItemMatch>(), result.matched)
        assertEquals(listOf(marked), result.onlyInRecords)
    }

    @Test
    fun `a receipt number finds an undated item's donation, not the latest one like it`() {
        val older = donation("Yad Eliezer", 100.0, day(3, 1)).copy(receipt = "71")
        val latest = donation("Yad Eliezer", 100.0, day(6, 1))
        val result = compare(
            listOf(item("Yad Eliezer", 100.0, null).copy(reference = "71")),
            listOf(latest, older),
            from = day(1, 1),
            to = day(12, 31)
        )
        assertEquals(listOf(older), result.matched.map { it.record })
    }

    @Test
    fun `items with the same receipt number still show what differs`() {
        val records = listOf(
            donation("Yad Eliezer", 100.0, day(3, 1)).copy(receipt = "71"),
            donation("Yad Eliezer", 100.0, day(5, 1)).copy(receipt = "72"),
            donation("Yad Eliezer", 300.0, day(7, 1), taxCredit = false).copy(receipt = "73")
        )
        val result = compare(
            listOf(
                item("Yad Eliezer", 120.0, day(3, 20)).copy(reference = "71"),
                item("Yad Eliezer", 100.0, day(5, 25)).copy(reference = "72"),
                item("Yad Eliezer", 300.0, day(7, 1)).copy(reference = "73")
            ),
            records
        )
        assertEquals(listOf(records[0]), result.amountDiffers.map { it.record })
        assertEquals(listOf(records[1]), result.dateDiffers.map { it.record })
        assertEquals(listOf(records[2]), result.notMarkedTaxCredit.map { it.record })
    }

    @Test
    fun `another organisation's receipt number, or one from another year, means nothing`() {
        val records = listOf(
            donation("Kupat Ha'ir", 100.0, day(3, 1)).copy(receipt = "12"),
            donation("Yad Eliezer", 100.0, day(9, 1)).copy(receipt = "12")
        )
        val result = compare(
            listOf(item("Yad Eliezer", 100.0, day(3, 20)).copy(reference = "12")),
            records,
            from = day(1, 1),
            to = day(12, 31)
        )
        assertEquals(1, result.onlyInDocument.size)
        assertEquals(records, result.onlyInRecords)
    }

    @Test
    fun `a bank's own reference isn't taken for a receipt number`() {
        val items = listOf(item("Shul", 100.0, day(3, 5)).copy(reference = "71"))
        val other = donation("Shul", 500.0, day(3, 1)).copy(receipt = "71")
        val same = donation("Shul", 100.0, day(3, 5))
        val statement = compare(
            items,
            listOf(other, same),
            set = RecordSet.AllDonations,
            from = day(1, 1),
            to = day(12, 31),
            receiptNumbers = false
        )
        assertEquals(listOf(same), statement.matched.map { it.record })
        assertEquals(listOf(other), statement.onlyInRecords)
        // On a report it's the surest sign, even with another amount.
        val report = compare(items, listOf(other, same))
        assertEquals(listOf(other), report.amountDiffers.map { it.record })
    }

    @Test
    fun `the same entries never cover donations under two names`() {
        val records = listOf(
            donation("Chabad", 600.0, day(1, 1)),
            donation("Chabad", 400.0, day(2, 1)),
            donation("Chabad Haifa", 50.0, day(5, 1)),
            donation("Chabad Tel Aviv", 60.0, day(6, 1))
        )
        val result = compare(
            listOf(
                item("Chabad Haifa", 1000.0, day(12, 20)),
                item("Chabad Tel Aviv", 1000.0, day(12, 20))
            ),
            records,
            from = day(1, 1),
            to = day(12, 31)
        )
        assertEquals(2, result.onlyInDocument.size)
        val split = result.splitMoney(records, emptyMap(), true, zone, complete = true)
        assertEquals(records.take(2), split.values.single().records)
    }
}
