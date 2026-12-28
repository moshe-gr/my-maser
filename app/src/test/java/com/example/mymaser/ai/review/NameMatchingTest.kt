package com.example.mymaser.ai.review

import com.example.mymaser.ai.reading.ExtractedEntry
import com.example.mymaser.core.toExact
import com.example.mymaser.history.History
import com.example.mymaser.history.NewEntry
import com.example.mymaser.history.Prefill
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NameMatchingTest {

    private val zone = ZoneId.of("Asia/Jerusalem")
    private val now = ZonedDateTime.of(2026, 11, 13, 12, 0, 0, 0, zone)

    private fun donation(name: String, amount: Double, date: LocalDate) = History(
        timeStamp = date.atTime(9, 0).atZone(zone).toInstant().toEpochMilli(),
        name = name,
        amount = amount,
        isDonation = true,
        currency = "ILS"
    )

    /** One entry on the 10th of each of the last six months. */
    private fun monthly(name: String, amount: Double) =
        (1L..6L).map { donation(name, amount, LocalDate.of(2026, 10, 10).minusMonths(it - 1)) }

    private fun extracted(
        name: String,
        amount: Double = 100.0,
        date: LocalDate? = null,
        knownName: String? = null
    ) = ExtractedEntry(true, name, amount, "ILS", date, knownName)

    private fun resolve(
        entry: ExtractedEntry,
        history: List<History>,
        aliases: Map<String, String> = emptyMap()
    ) = resolveName(entry, history, aliases, now)

    @Test
    fun `a longer official name finds the user's short one`() {
        val names = listOf("שחר טוב", "יוצאי חברון", "תת חברון", "בני תורה", "ועד הרבנים")
        assertEquals("שחר טוב", byContainment("שחר טוב עזרה הדדית (ע\"ר)", names))
        assertEquals("יוצאי חברון", byContainment("יוצאי חברון ועטרת ישראל - קרית יערים", names))
        assertEquals("בני תורה", byContainment("קהילת בני תורה - קרית יערים - אח לאח", names))
        assertEquals("ועד הרבנים", byContainment("ועד הרבנים לעניני צדקה", names))
        assertEquals("Synch", byContainment("Synch Ltd.", listOf("Synch", "דתות")))
    }

    @Test
    fun `containment gives up when two names fit equally or nothing fits`() {
        assertNull(byContainment("קרן חסד ירושלים", listOf("קרן חסד", "חסד ירושלים")))
        assertNull(byContainment("Yad Eliezer", listOf("Ezer Mizion")))
        assertNull(byContainment("א ב", listOf("א")))
    }

    @Test
    fun `a quick-add entry opens the form under the user's own name, with its tax credit`() {
        val history =
            listOf(donation("עזר מציון", 100.0, LocalDate.of(2026, 9, 3)).copy(taxCredit = true))
        val aliases = mapOf(aliasKey(true, "Ezer Fund") to "עזר מציון")
        assertEquals(
            Prefill("עזר מציון", 180.0, "ILS", isDonation = true, taxCredit = true),
            formPrefill(extracted("Ezer Fund", 180.0), history, aliases, now)
        )
        assertEquals(
            Prefill("New Fund", 180.0, "ILS", isDonation = true),
            formPrefill(extracted("New Fund", 180.0), history, aliases, now)
        )
        // The form has no place for these, so they go to the review.
        val dated = extracted("New Fund", 180.0, now.toLocalDate().minusDays(3))
        assertNull(formPrefill(dated, history, aliases, now))
        val numbered = extracted("New Fund", 180.0).copy(receipt = "77")
        assertNull(formPrefill(numbered, history, aliases, now))
        val monthly =
            (1L..4L).map { donation("Rent Fund", 50.0, LocalDate.of(2026, 11, 3).minusMonths(it)) }
        val usual = extracted("Rent Fund", 50.0, now.toLocalDate()).copy(dateEstimated = true)
        assertNull(formPrefill(usual, monthly, aliases, now))
    }

    @Test
    fun `a rename the user made before wins`() {
        val aliases = mapOf(aliasKey(true, "Bank charge 4411") to "בירנצוויג")
        assertEquals("בירנצוויג", resolve(extracted(" bank  charge 4411"), emptyList(), aliases))
        assertEquals(
            "Bank charge 4411",
            resolve(extracted("Bank charge 4411").copy(isDonation = false), emptyList(), aliases)
        )
    }

    @Test
    fun `a monthly amount on its usual day finds an unrelated name`() {
        val history = monthly("בירנצוויג", 500.0) + monthly("כולל עמוד היומי", 300.0)
        assertEquals(
            "בירנצוויג",
            resolve(extracted("הוראת קבע 8812", 500.0, LocalDate.of(2026, 11, 10)), history)
        )
        assertEquals(
            "הוראת קבע 8812",
            resolve(extracted("הוראת קבע 8812", 500.0, LocalDate.of(2026, 11, 22)), history)
        )
        assertEquals(
            "הוראת קבע 8812",
            resolve(extracted("הוראת קבע 8812", 450.0, LocalDate.of(2026, 11, 10)), history)
        )
    }

    @Test
    fun `the model's pick is used only when it names an existing source`() {
        val history = listOf(donation("קופת העיר", 100.0, LocalDate.of(2026, 4, 10)))
        assertEquals(
            "קופת העיר",
            resolve(extracted("City Fund", knownName = "קופת העיר"), history)
        )
        assertEquals("City Fund", resolve(extracted("City Fund", knownName = "Made up"), history))
    }

    @Test
    fun `an entry already logged under the user's name is found and unticked`() {
        val logged = donation("שחר טוב", 1000.0, LocalDate.of(2026, 11, 10))
        val review = prepareReview(
            listOf(extracted("שחר טוב עזרה הדדית (ע\"ר)", 1000.0, LocalDate.of(2026, 11, 10))),
            listOf(logged),
            emptyMap(),
            now
        ).single()
        assertEquals("שחר טוב", review.entry.name)
        assertEquals("שחר טוב עזרה הדדית (ע\"ר)", review.documentName)
        assertEquals(logged, review.loggedAs)
    }

    @Test
    fun `a receipt's number finds its donation though a tax report rounds the amount`() {
        val day = LocalDate.of(2026, 11, 22)
        val logged = donation("Shul", 852.6, day).copy(receipt = "0115412")

        fun loggedAs(receipt: String, amount: Double = 853.0) = prepareReview(
            listOf(extracted("Shul", amount, day).copy(receipt = receipt)),
            listOf(logged),
            emptyMap(),
            now
        ).single().loggedAs
        assertEquals(logged, loggedAs("115412"))
        assertNull(loggedAs("115413"))
        assertNull(loggedAs("115412", amount = 900.0))
        // The same number a year later is another receipt.
        val yearAgo = donation("Shul", 853.0, day.minusYears(1)).copy(receipt = "115412")
        val again = extracted("Shul", 853.0, day).copy(receipt = "115412")
        assertNull(prepareReview(listOf(again), listOf(yearAgo), emptyMap(), now).single().loggedAs)
    }

    @Test
    fun `other amounts, far dates and undated entries aren't treated as logged`() {
        val history = listOf(donation("שחר טוב", 1000.0, LocalDate.of(2026, 11, 10)))

        fun loggedAs(amount: Double, date: LocalDate?) =
            prepareReview(listOf(extracted("שחר טוב", amount, date)), history, emptyMap(), now)
                .single()
                .loggedAs
        assertNull(loggedAs(100.0, LocalDate.of(2026, 11, 10)))
        assertNull(loggedAs(1000.0, LocalDate.of(2026, 10, 10)))
        assertNull(loggedAs(1000.0, null))
    }

    @Test
    fun `a known name's tax credit carries over to the review`() {
        val history =
            listOf(donation("שחר טוב", 100.0, LocalDate.of(2026, 9, 10)).copy(taxCredit = true))
        val review = prepareReview(
            listOf(extracted("שחר טוב עזרה הדדית"), extracted("Other")),
            history,
            emptyMap(),
            now
        )
        assertTrue(review[0].entry.taxCredit)
        assertFalse(review[1].entry.taxCredit)
    }

    @Test
    fun `the same entry twice in one review is marked as a repeat`() {
        val slip = extracted("Acme", 9000.0, LocalDate.of(2026, 10, 31))
        val review =
            prepareReview(listOf(slip, slip, slip.copy(amount = 1.0)), emptyList(), emptyMap(), now)
        assertFalse(review[0].repeat)
        assertTrue(review[1].repeat)
        assertFalse(review[2].repeat)
    }

    @Test
    fun `a rename is remembered, and keeping the document's name undoes an earlier one`() {
        val renamed =
            NewEntry("Acme", 100.0, "ILS", isDonation = false, documentName = "Acme Payroll Ltd")
        assertEquals(
            mapOf("i:acme payroll ltd" to "Acme"),
            aliasesFrom(listOf(renamed), emptyMap())
        )

        val kept = renamed.copy(name = "Acme Payroll Ltd")
        assertEquals(emptyMap<String, String>(), aliasesFrom(listOf(kept), emptyMap()))
        assertEquals(
            mapOf("i:acme payroll ltd" to "Acme Payroll Ltd"),
            aliasesFrom(listOf(kept), mapOf("i:acme payroll ltd" to "Acme"))
        )
        assertEquals(
            emptyMap<String, String>(),
            aliasesFrom(listOf(renamed.copy(documentName = null)), emptyMap())
        )
    }

    private fun estimated(name: String, date: LocalDate) =
        extracted(name, date = date).copy(dateEstimated = true)

    private fun reviewDate(entry: ExtractedEntry, history: List<History>) =
        prepareReview(listOf(entry), history, emptyMap(), now).single().entry.date

    @Test
    fun `an estimated date moves to the source's usual day nearest to it`() {
        val history = monthly("Acme", 9000.0)
        // The email arrived on the 8th; Acme always comes on the 10th.
        assertEquals(
            LocalDate.of(2026, 11, 10),
            reviewDate(estimated("Acme", LocalDate.of(2026, 11, 8)), history)
        )
        // No email: the pay month's last day is closer to next month's 10th than to this month's.
        assertEquals(
            LocalDate.of(2026, 11, 10),
            reviewDate(estimated("Acme", LocalDate.of(2026, 10, 31)), history)
        )
    }

    @Test
    fun `the usual day is found under the user's name for the source`() {
        val entry = estimated("Acme Ltd", LocalDate.of(2026, 11, 8))
        assertEquals(LocalDate.of(2026, 11, 10), reviewDate(entry, monthly("Acme", 9000.0)))
    }

    @Test
    fun `an estimated date stays when the source has no usual day, and never goes past today`() {
        assertEquals(
            LocalDate.of(2026, 11, 8),
            reviewDate(estimated("New", LocalDate.of(2026, 11, 8)), monthly("Acme", 9.0))
        )
        val lateInMonth =
            (1L..6L).map { donation("Late", 50.0, LocalDate.of(2026, 10, 20).minusMonths(it - 1)) }
        assertEquals(
            now.toLocalDate(),
            reviewDate(estimated("Late", LocalDate.of(2026, 11, 12)), lateInMonth)
        )
    }

    @Test
    fun `a printed date is never moved`() {
        assertEquals(
            LocalDate.of(2026, 11, 8),
            reviewDate(extracted("Acme", date = LocalDate.of(2026, 11, 8)), monthly("Acme", 9000.0))
        )
    }

    @Test
    fun `a guessed date moved onto a printed one doesn't make the two entries repeats`() {
        val printed = extracted("Acme", date = LocalDate.of(2026, 11, 10))
        val guessed = estimated("Acme", LocalDate.of(2026, 11, 8))
        val review =
            prepareReview(listOf(printed, guessed), monthly("Acme", 9000.0), emptyMap(), now)
        assertEquals(LocalDate.of(2026, 11, 10), review[1].entry.date)
        assertFalse(review[1].repeat)
    }

    /** The same organisation in the other alphabet, as people write it. */
    private val sameNames = listOf(
        "יד אליעזר" to "Yad Eliezer", "עזר מציון" to "Ezer Mizion", "קופת העיר" to "Kupat Hair",
        "בונה עולם" to "Boneh Olam", "חסדי נעמי" to "Chasdei Naomi", "יד שרה" to "Yad Sarah",
        "לב לאחים" to "Lev LAchim", "אהבת חסד" to "Ahavat Chesed",
        "זכרון מנחם" to "Zichron Menachem",
        "תפארת בחורים" to "Tiferet Bachurim", "נר ישראל" to "Ner Yisrael",
        "אור שמח" to "Or Sameach",
        "בית יעקב" to "Beit Yaakov", "שערי צדק" to "Shaarei Tzedek", "קול תורה" to "Kol Torah",
        "מעיני הישועה" to "Maayanei Hayeshua", "רפואה וישועה" to "Refuah Vishua",
        "תומכי שבת" to "Tomchei Shabbat", "מגן דוד אדום" to "Magen David Adom",
        "חברה קדישא" to "Chevra Kadisha", "ישיבת מיר" to "Yeshivat Mir",
        "לקט ישראל" to "Leket Israel",
        "עלי שור" to "Alei Shur", "דרכי נועם" to "Darchei Noam", "נצח ישראל" to "Netzach Yisrael",
        "קרן אורה" to "Keren Orah", "משכן שילה" to "Mishkan Shiloh",
        "גמילות חסדים" to "Gemilut Chasadim",
        "איחוד הצלה" to "Ichud Hatzalah", "בית כנסת מרכזי" to "Beit Knesset Merkazi"
    )

    private val others = listOf(
        "יד אליעזר" to "Yad Sarah", "עזר מציון" to "Ezer Mizrach", "קופת העיר" to "Kupat Holim",
        "בונה עולם" to "Boneh Yerushalayim", "חסדי נעמי" to "Chasdei Lev",
        "יד שרה" to "Yad Ezra",
        "לב לאחים" to "Lev Tov", "אהבת חסד" to "Ahavat Torah", "זכרון מנחם" to "Zichron Meir",
        "תפארת בחורים" to "Tiferet Israel", "נר ישראל" to "Netzach Yisrael",
        "אור שמח" to "Or Yehuda",
        "בית יעקב" to "Beit Shemesh", "שערי צדק" to "Shaarei Chesed", "קול תורה" to "Kol Haneshama",
        "מעיני הישועה" to "Maayanot", "רפואה וישועה" to "Refuah Shlema",
        "תומכי שבת" to "Tomchei Torah", "מגן דוד אדום" to "Magen Avraham",
        "חברה קדישא" to "Chevra Shas", "ישיבת מיר" to "Yeshivat Hebron",
        "לקט ישראל" to "Lev Israel",
        "עלי שור" to "Aleh Negev", "דרכי נועם" to "Darchei Torah", "נצח ישראל" to "Ner Yisrael",
        "קרן אורה" to "Keren Hayesod", "משכן שילה" to "Mishkan Yosef",
        "גמילות חסדים" to "Gemach Simchas", "איחוד הצלה" to "Ichud Olami",
        "בית כנסת מרכזי" to "Beit Knesset Hagra"
    )

    @Test
    fun `a name in the other alphabet is filled in or asked about, both ways`() {
        val missed = (sameNames + sameNames.map { [a, b] -> b to a }).filter { [document, own] ->
            sameSound(document, listOf(own)) == null && alikeNames(document, listOf(own)).isEmpty()
        }
        assertEquals(emptyList<Pair<String, String>>(), missed)
        val filled = sameNames.count { [document, own] -> sameSound(document, listOf(own)) != null }
        assertTrue("$filled of ${sameNames.size}", filled >= 20)
    }

    @Test
    fun `another organisation's name is never filled in`() {
        val wrong = (others + others.map { [a, b] -> b to a })
            .filter { [document, own] -> sameSound(document, listOf(own)) != null }
        assertEquals(emptyList<Pair<String, String>>(), wrong)
    }

    @Test
    fun `sounding the same isn't enough in one alphabet, for a short name or for two`() {
        assertNull(sameSound("Yad Eliezer", listOf("Yad Elazar")))
        assertNull(sameSound("יד שרה", listOf("Yad Sarah")))
        assertNull(sameSound("יד אליעזר", listOf("Yad Eliezer", "Yad Elazar")))
        assertEquals("Yad Eliezer", sameSound("יד אליעזר", listOf("Yad Eliezer", "yad eliezer")))
    }

    @Test
    fun `the review fills in a sure name and asks about a likely one`() {
        val history = listOf(
            donation("Yad Eliezer", 180.0, LocalDate.of(2026, 6, 3)),
            donation("Yad Sarah", 50.0, LocalDate.of(2026, 7, 9)).copy(taxCredit = true)
        )
        val [sure, likely, unknown] = prepareReview(
            listOf(extracted("יד אליעזר"), extracted("יד שרה"), extracted("מכבי")),
            history,
            emptyMap(),
            now
        )
        assertEquals("Yad Eliezer", sure.entry.name)
        assertEquals("יד אליעזר", sure.documentName)
        assertTrue(sure.suggestions.isEmpty())
        assertEquals("יד שרה", likely.entry.name)
        assertEquals(listOf(NameSuggestion("Yad Sarah", true)), likely.suggestions)
        assertTrue(unknown.suggestions.isEmpty())
        // What the user picks is remembered like any other rename.
        val saved = NewEntry("Yad Sarah", 50.0, "ILS", true, documentName = "יד שרה")
        val aliases = aliasesFrom(listOf(saved), emptyMap())
        assertEquals("Yad Sarah", resolve(extracted("יד שרה"), history, aliases))
    }

    @Test
    fun `an entry logged when amounts were Floats is found by its exact amount`() {
        val day = LocalDate.of(2026, 11, 10)
        val logged = donation("Shul", 250_000.57f.toExact(), day)

        fun loggedAs(amount: Double) =
            prepareReview(listOf(extracted("Shul", amount, day)), listOf(logged), emptyMap(), now)
                .single().loggedAs
        assertEquals(logged, loggedAs(250_000.57))
        assertNull(loggedAs(250_000.67))

        val monthly = monthly("Shul", 250_000.57f.toExact())
        assertEquals("Shul", resolve(extracted("Order 8812", 250_000.57, day), monthly))
    }
}
