package com.example.mymaser.ai.query

import com.example.mymaser.ai.review.EntryPatch
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class RecordActionTest {

    /** A Thursday. */
    private val today = LocalDate.of(2026, 11, 12)

    private fun plan(fields: String) = parseQueryPlan("""{"fits":true,$fields}""", today)

    private val donations = RecordQuery(QueryMeasure.Entries, QuerySubject.Donations)
    private val yesterday = LocalDate.of(2026, 11, 11)
    private val sunday = LocalDate.of(2026, 11, 15)

    private fun one(query: RecordQuery) = ActionTarget.Matching(query)

    private fun all(query: RecordQuery) = ActionTarget.Matching(query, every = true)

    private val last = one(donations.copy(sort = QuerySort.Newest, limit = 1))

    @Test
    fun `requests in both languages become what they ask for`() {
        val add = """"action":"add","name":"N1","set_amount":180"""
        val lastDonation = """"of":"donations","sort":"newest","limit":1"""
        listOf(
            Triple(
                "Add 180 to N1 yesterday",
                """$add,"of":"donations","set_date":"2026-11-11"""",
                RecordAction.Add("N1", 180.0, QuerySubject.Donations, date = yesterday)
            ),
            Triple(
                "תוסיף 180 ל-N1",
                """$add,"of":"donations"""",
                RecordAction.Add("N1", 180.0, QuerySubject.Donations)
            ),
            Triple("הוסף 180 N1", add, RecordAction.Add("N1", 180.0)),
            Triple(
                "Gave 180 to N1 today",
                """$add,"of":"donations","period":"today"""",
                RecordAction.Add("N1", 180.0, QuerySubject.Donations, date = today)
            ),
            Triple(
                "I got 180 dollars from N1",
                """$add,"of":"income","currency":"usd"""",
                RecordAction.Add("N1", 180.0, QuerySubject.Income, currency = "USD")
            ),
            Triple(
                "תרמתי 180 ל-N1 למס בלבד, תזכיר לי ביום ראשון לבקש קבלה",
                """$add,"of":"tax_only_donations","set_note":"לבקש קבלה","remind_on":"2026-11-15"""",
                RecordAction.Add(
                    "N1",
                    180.0,
                    QuerySubject.TaxOnlyDonations,
                    note = "לבקש קבלה",
                    remindOn = sunday
                )
            ),
            Triple(
                "Add my usual donations",
                """"action":"add_usual","of":"donations"""",
                RecordAction.AddUsual(QuerySubject.Donations)
            ),
            Triple(
                "תוסיף את הקבועים של החודש",
                """"action":"add_usual"""",
                RecordAction.AddUsual(QuerySubject.Everything)
            ),
            Triple(
                "Log my regular income from N1",
                """"action":"add_usual","of":"income","name":"N1"""",
                RecordAction.AddUsual(QuerySubject.Income, "N1")
            ),
            Triple(
                "Change my last donation to 200",
                """"action":"change",$lastDonation,"set_amount":200""",
                RecordAction.Change(last, EntryPatch(amount = 200.0))
            ),
            Triple(
                "שנה את התרומה האחרונה ל-200 שקל",
                """"action":"change",$lastDonation,"set_amount":200,"currency":"ILS"""",
                RecordAction.Change(last, EntryPatch(amount = 200.0), "ILS")
            ),
            Triple(
                "The last donation was actually to N2",
                """"action":"change",$lastDonation,"set_name":"N2"""",
                RecordAction.Change(last, EntryPatch(name = "N2"))
            ),
            Triple(
                "Delete yesterday's donation",
                """"action":"delete","of":"donations","period":"between","from":"2026-11-11",
                "to":"2026-11-11"""",
                RecordAction.Delete(
                    one(donations.copy(period = QueryPeriod.Between(yesterday, yesterday)))
                )
            ),
            Triple(
                "Mark the donations over 500 to take care of",
                """"action":"change","of":"donations","min_amount":500,"every_match":true,
                "take_care":"yes"""",
                RecordAction.Change(all(donations.copy(min = 500.0)), EntryPatch(followUp = true))
            ),
            Triple(
                "טיפלתי בכל התרומות ל-N1",
                """"action":"change","of":"donations","name":"N1","every_match":true,
                "take_care":"done"""",
                RecordAction.Change(all(donations.copy(name = "N1")), EntryPatch(followUp = false))
            ),
            Triple(
                "Remind me about this on Sunday",
                """"action":"change","last_answer":true,"remind_on":"2026-11-15"""",
                RecordAction.Change(ActionTarget.LastAnswer(), EntryPatch(remindOn = sunday))
            ),
            Triple(
                "כל התרומות ל-N1 השנה נחשבות לזיכוי מס",
                """"action":"change","of":"donations","name":"N1","period":"this_year",
                "every_match":true,"set_tax_credit":"yes"""",
                RecordAction.Change(
                    all(donations.copy(name = "N1", period = QueryPeriod.ThisYear)),
                    EntryPatch(taxCredit = true)
                )
            ),
            Triple(
                "The receipt for my last donation is 10234",
                """"action":"change",$lastDonation,"set_receipt_number":"10234"""",
                RecordAction.Change(last, EntryPatch(receipt = "10234"))
            ),
            Triple(
                "Make these count from maser and not only for tax",
                """"action":"change","last_answer":true,"set_type":"maser"""",
                RecordAction.Change(ActionTarget.LastAnswer(), EntryPatch(isTaxOnly = false))
            ),
            Triple(
                "Delete the donation from these",
                """"action":"delete","last_answer":true,"of":"donations"""",
                RecordAction.Delete(ActionTarget.LastAnswer(QuerySubject.Donations))
            ),
            Triple(
                "תמחק את זה",
                """"action":"delete","last_answer":true""",
                RecordAction.Delete(ActionTarget.LastAnswer())
            )
        ).forEach { [request, fields, expected] ->
            val plan = plan(fields)
            assertEquals(request, expected, plan.action)
            assertNull(request, plan.query)
        }
    }

    @Test
    fun `an amount is kept exactly, without the noise of the model's sums`() {
        fun amountOf(amount: String) =
            (plan(""""action":"add","name":"N1","set_amount":$amount""").action as RecordAction.Add)
                .amount
        assertEquals(1_234_567.89, amountOf("1234567.89"), 0.0)
        assertEquals(300.3, amountOf("300.29999999999995"), 0.0)
    }

    @Test
    fun `a question has no action, also when that's said to be nothing`() {
        val plan = plan(""""measure":"total","of":"donations","action":null""")
        assertNotNull(plan.query)
        assertNull(plan.action)
    }

    @Test
    fun `anything unknown, impossible or left open doesn't fit`() {
        val add = """"action":"add","name":"N1","set_amount":180"""
        val change = """"action":"change","of":"donations","name":"N1""""
        listOf(
            """"action":"transfer","name":"N1","set_amount":180""",
            """"action":"add","set_amount":180""",
            """"action":"add","name":"N1"""",
            """"action":"add","name":"N1","set_amount":-5""",
            """"action":"add","name":"N1","set_amount":"NaN"""",
            """"action":"add","name":"N1","set_amount":1e300""",
            """$add,"set_date":"2026-11-13"""",
            """$add,"set_date":"yesterday"""",
            """$add,"currency":"XYZ"""",
            """$add,"of":"maser_from_income"""",
            """$add,"set_name":"N2"""",
            """$add,"take_care":"done"""",
            """$add,"remind_on":"2026-11-12"""",
            """$add,"remind_on":"2126-11-12"""",
            """"action":"add_usual","set_amount":180""",
            """"action":"add_usual","of":"tax_only_donations"""",
            """$add,"set_date":"2026-11-11","period":"today"""",
            """$add,"period":"last_month"""",
            """"action":"add_usual","period":"last_month"""",
            """"action":"add_usual","min_amount":50""",
            change,
            """$change,"set_type":"loan"""",
            """$change,"take_care":"maybe"""",
            """$change,"take_care":"done","remind_on":"2026-11-15"""",
            """$change,"set_receipt_number":"none"""",
            """$change,"set_amount":200,"measure":"total"""",
            """$change,"set_amount":200,"group_by":"month"""",
            """$change,"set_amount":200,"last_answer":true""",
            """$change,"set_note":"${"a".repeat(501)}"""",
            """"action":"delete","of":"donations","every_match":true""",
            """"action":"delete","every_match":true""",
            """"action":"delete","of":"donations","set_amount":5""",
            """"action":"delete","name":"N1","currency":"USD"""",
            """$add,"last_answer":true""",
            """"action":"add_usual","last_answer":true""",
            """$change,"set_note":"Ask","currency":"USD""""
        ).forEach {
            val plan = plan(it)
            assertNull(it, plan.action)
            assertNull(it, plan.query)
        }
    }

    @Test
    fun `a request that doesn't fit has no action either`() {
        val reply = """{"fits":false,"action":"delete","last_answer":true}"""
        assertEquals(QueryPlan(null), parseQueryPlan(reply, today))
    }

    @Test
    fun `its names and note are changed together`() {
        val target = one(donations.copy(name = "N1"))
        val action =
            RecordAction.Change(target, EntryPatch(name = "N2", note = "ask N1", receipt = "N1"))
        assertEquals(
            RecordAction.Change(
                one(donations.copy(name = "[N1]")),
                EntryPatch(name = "[N2]", note = "[ask N1]", receipt = "N1")
            ),
            action.mapText { "[$it]" }
        )
    }
}
