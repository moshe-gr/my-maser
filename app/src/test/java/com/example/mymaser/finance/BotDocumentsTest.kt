package com.example.mymaser.finance

import com.example.mymaser.finance.data.DepositKind
import com.example.mymaser.finance.data.DocumentDetail
import com.example.mymaser.finance.data.HoldingKind
import com.example.mymaser.finance.paper.LoanPaperKind
import com.example.mymaser.finance.paper.ScheduleCheck
import com.example.mymaser.finance.statement.StatementKind
import com.example.mymaser.finance.statement.SumCheck
import com.example.mymaser.gui.finance.DetailField
import com.example.mymaser.gui.finance.DetailList
import com.example.mymaser.gui.finance.DetailType
import com.example.mymaser.gui.finance.detailWord
import java.io.File
import java.time.LocalDate
import java.time.YearMonth
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

private val TODAY = LocalDate.of(2026, 12, 30)

/** What becomes of the same examples that the mailbox checks documents by. */
class BotDocumentsTest {
    private fun example(name: String): JsonObject =
        Json.parseToJsonElement(File("../mailbox/examples/valid/$name.json").readText()).jsonObject

    private fun document(json: String): JsonObject = Json.parseToJsonElement(json).jsonObject

    /** All of the details as `list.field=value`, without the list for those in none. */
    private fun List<DocumentDetail>.texts() = map {
        listOf(it.section, it.field).filter(String::isNotEmpty).joinToString(".") to it.value
    }

    /** Everything a document says in [fields], which [used] doesn't say otherwise. */
    private fun JsonObject.said(used: Set<String>): List<Pair<String, String>> =
        entries.flatMap { [name, value] ->
            when {
                name in used -> emptyList()

                value is JsonArray -> value.flatMap { item ->
                    (item as JsonObject).entries.map { "$name.${it.key}" to it.value }
                }

                else -> listOf(name to value)
            }
        }.filter { it.first !in used }.map { it.first to (it.second as JsonPrimitive).content }

    @Test
    fun `nothing a statement says is lost`() {
        val document = example("statement-full")
        val [parsed, extras] = document.toStatement()
        assertEquals(StatementKind.Bank, parsed.kind)
        assertEquals("Example Bank · Checking" to "1234", parsed.institution to parsed.lastDigits)
        assertEquals(100_000L to 874_410L, parsed.opening to parsed.closing)
        assertEquals("ILS" to SumCheck.AddsUp, parsed.balanceCurrency to parsed.sums)
        assertEquals(
            LocalDate.of(2026, 12, 1) to LocalDate.of(2026, 12, 30),
            extras.from to extras.to
        )
        val used = setOf(
            "type", "kind", "institution", "accountName", "lastDigits", "currency", "from", "to",
            "closing", "transactions"
        )
        assertEquals(document.said(used), extras.more.texts())

        val row = parsed.rows[1]
        assertEquals("Example Shop" to -15_050L, row.description to row.amount)
        assertEquals(-4_000L to "CHF", row.originalAmount to row.originalCurrency)
        assertEquals(2 to 3, row.installment?.number to row.installment?.of)
        assertEquals(LocalDate.of(2027, 1, 10) to 884_950L, row.chargeDay to row.balance)
        val ofRow = setOf(
            "date", "chargeDate", "amount", "currency", "description", "details", "reference",
            "originalAmount", "originalCurrency", "installment", "installments", "balance"
        )
        (document["transactions"] as JsonArray).forEachIndexed { index, item ->
            val said = (item as JsonObject).said(ofRow)
            assertEquals(said, extras.ofRows[index].orEmpty().texts())
        }
    }

    @Test
    fun `nothing a payslip says is lost`() {
        val document = example("payslip-full")
        val [read, more] = document.toPayslip()
        assertEquals("Example Ltd" to YearMonth.of(2026, 11), read.employer to read.month)
        assertEquals(1_000_000L to 795_000L, read.gross to read.net)
        assertEquals(
            listOf(70_000L, 25_000L, 30_000L),
            listOf(read.incomeTax, read.nationalInsurance, read.healthTax)
        )
        assertEquals(
            listOf(
                DepositKind.Pension to "Example Pension",
                DepositKind.StudyFund to "Example Study Fund"
            ),
            read.deposits.map { it.kind to it.fund }
        )
        assertEquals(205_000L, read.totals.deductions)
        val used = setOf(
            "type", "employer", "month", "currency", "gross", "net", "incomeTax",
            "nationalInsurance", "healthTax", "deposits"
        )
        assertEquals(document.said(used), more.texts())
        // It agrees with its own totals, so the review has nothing to warn of.
        val checked = read.toDraft("ILS", LocalDate.of(2026, 12, 31)).checkedBy(read.totals)
        assertEquals(PayCheck.entries.associateWith { 0L }, checked)
    }

    @Test
    fun `a fund of another kind is kept as it's said`() {
        val [read, more] = document(
            """{"type":"payslip","deposits":[{"kind":"other","fund":"Savings plan 123456789",
                "employee":"10"},{"kind":"pension","employee":"5"}]}"""
        ).toPayslip()
        assertEquals(500L, read.deposits.single().employee)
        assertEquals(
            listOf(
                "deposits.kind" to "other",
                "deposits.fund" to "Savings plan •••6789",
                "deposits.employee" to "10"
            ),
            more.texts()
        )
    }

    @Test
    fun `nothing a loan says is lost`() {
        val document = example("loan-full")
        val [read, more] = document.toLoans()
        val loan = read.loans.single()
        assertEquals(LoanPaperKind.Schedule to HoldingKind.Mortgage, read.kind to read.holding)
        assertEquals("Example Bank" to "Track 1", read.institution to loan.name)
        assertEquals(4_800 to 12_000_000L, loan.yearlyRate to loan.borrowed)
        assertTrue(loan.isLinked)
        val schedule = loan.schedule!!
        assertEquals(ScheduleCheck.AddsUp, schedule.check)
        assertEquals(listOf(9_940_000L, 9_879_760L), schedule.payments.map { it.balance })
        val used = setOf(
            "type", "kind", "name", "institution", "lastDigits", "currency", "borrowed",
            "nextRateDate", "linked", "scheduleOpening", "schedule.payment", "schedule.interest",
            "schedule.balance"
        )
        assertEquals(document.said(used).sortedBy { it.first }, more.texts().sortedBy { it.first })
    }

    @Test
    fun `a loan without a schedule is a balance on a day`() {
        val [read, more] = document(
            """{"type":"loan","kind":"other","name":"Friend","currency":"ILS","balance":"500",
                "date":"2026-12-01","payment":"50","schedule":[{"date":"2027-01-01",
                "payment":"50","interest":"0","balance":"450"}],"scheduleOpening":"500"}"""
        ).toLoans()
        assertEquals(LoanPaperKind.Balance to HoldingKind.OtherOwed, read.kind to read.holding)
        assertEquals(LocalDate.of(2026, 12, 1) to 50_000L, read.day to read.loans.single().balance)
        // Neither a payment without a rate nor a single payment is something to go by.
        assertEquals(
            listOf(
                "payment",
                "schedule.date",
                "schedule.payment",
                "schedule.interest",
                "schedule.balance",
                "scheduleOpening"
            ),
            more.texts().map { it.first }
        )
    }

    @Test
    fun `nothing a saving says is lost`() {
        val document = example("saving-full")
        val read = document.toSaving()
        assertEquals("Example Insurance · Example Pension", read.name)
        assertEquals(HoldingKind.Pension to 25_000_000L, read.kind to read.balance)
        assertEquals(listOf(24_500_000L, 24_750_000L), read.history.map { it.amount })
        val used = setOf(
            "type", "kind", "name", "institution", "lastDigits", "currency", "balance", "date",
            "history"
        )
        assertEquals(
            document.said(used + setOf("history.date", "history.balance")),
            read.more.texts()
        )
    }

    @Test
    fun `every field and list the app only shows has its name`() {
        val details = listOf("full", "minimal").flatMap { size ->
            val [_, statement] = example("statement-$size").toStatement()
            statement.more + statement.ofRows.values.flatten() +
                example("payslip-$size").toPayslip().second +
                example("loan-$size").toLoans().second + example("saving-$size").toSaving().more
        }
        details.forEach { assertNotNull(it.field, DetailField.byKey[it.field]) }
        val lists = details.map { it.section }.toSet() - ""
        assertEquals(emptySet<String>(), lists - DetailList.entries.map { it.key }.toSet())
        // Also the fields no example has, and every word there is a choice of.
        val rules = document(File("../mailbox/format/format.schema.json").readText())
            .getValue("\$defs").jsonObject
        val words = details.filter { DetailField.byKey[it.field]?.type == DetailType.Word }
        words.forEach { assertNotNull(it.value, detailWord(it.value)) }
        listOf("rateType" to "loan", "unit" to "leave", "kind" to "leave", "kind" to "deposit")
            .forEach { [field, type] ->
                val choices = rules.getValue(type).jsonObject.getValue("properties").jsonObject
                    .getValue(field).jsonObject.getValue("enum") as JsonArray
                choices.forEach {
                    val word = (it as JsonPrimitive).content
                    assertNotNull(word, detailWord(word))
                }
            }
    }

    @Test
    fun `a payment that doesn't take off what it says is found`() {
        fun loan(second: String, more: String = "") = document(
            """{"type":"loan","kind":"loan","name":"Car","currency":"ILS","balance":"100",
                "date":"2026-12-01","scheduleOpening":"100"$more,"schedule":[
                {"date":"2027-01-01","payment":"60","interest":"10","balance":"50"},
                {"date":"2027-02-01","payment":"55","interest":"5","balance":"$second"}]}"""
        ).toLoans().first.loans.single().schedule!!.check
        assertEquals(ScheduleCheck.AddsUp, loan("0"))
        assertEquals(ScheduleCheck.Off(1, 2), loan("20"))
        // An index may have added it.
        assertEquals(ScheduleCheck.None, loan("20", ""","linked":true"""))
    }

    @Test
    fun `a payment whose parts don't come to it is found`() {
        fun loan(interest: String, more: String = "") = document(
            """{"type":"loan","kind":"loan","name":"Car","currency":"ILS","balance":"1200",
                "date":"2026-12-01","scheduleOpening":"1200","schedule":[
                {"date":"2027-01-01","payment":"1000","principal":"600","interest":"$interest",
                "balance":"600"$more},
                {"date":"2027-02-01","payment":"1000","principal":"600","interest":"400",
                "balance":"0"}]}"""
        ).toLoans().first.loans.single().schedule!!.check
        assertEquals(ScheduleCheck.AddsUp, loan("400"))
        assertEquals(ScheduleCheck.Off(1, 1), loan("40"))
        assertEquals(ScheduleCheck.Off(1, 1), loan("4000"))
        assertEquals(ScheduleCheck.AddsUp, loan("390", ""","fee":"10""""))
    }

    @Test
    fun `numbered payments are as far apart as the document says`() {
        fun loan(more: String, firstDate: String = "2024-01-01") = document(
            (1..40).joinToString(
                ",",
                """{"type":"loan","kind":"loan","name":"Car","currency":"ILS","balance":"28000",
                    "date":"2026-12-15","firstDate":"$firstDate","scheduleOpening":"40000"$more,
                    "schedule":[""",
                "]}"
            ) {
                """{"number":$it,"payment":"1000","interest":"0","balance":"${40_000 - it * 1000}"}"""
            }
        ).toLoans().first.comparedOn(TODAY)

        val quarterly = loan(""","monthsBetweenPayments":3""")
        val draft = quarterly.toDrafts("ILS", emptyList(), TODAY).single()
        val plan = draft.plan(quarterly.kind)!!
        assertEquals(2_800_000L to 3, plan.balanceOn(TODAY) to plan.monthsApart)
        assertFalse(quarterly.hasOtherBalances)
        // By months it would be nearly paid back, which isn't what the document says is owed.
        assertTrue(loan("").hasOtherBalances)
        assertTrue(loan(""","monthsBetweenPayments":3""", "2026-01-01").hasOtherBalances)
    }

    @Test
    fun `an opening or closing balance other than the rows' own doesn't add up`() {
        fun sums(totals: String) = document(
            """{"type":"statement","kind":"bank","institution":"Bank","currency":"ILS",$totals
                "transactions":[
                {"date":"2026-12-01","amount":"-10","description":"A","balance":"990"},
                {"date":"2026-12-02","amount":"-20","description":"B","balance":"970"}]}"""
        ).toStatement().first.sums
        assertEquals(SumCheck.AddsUp, sums(""))
        assertEquals(SumCheck.AddsUp, sums(""""closing":"970","""))
        assertEquals(SumCheck.AddsUp, sums(""""opening":"1000","closing":"970","""))
        val day = LocalDate.of(2026, 12, 2)
        assertEquals(SumCheck.Off(1_403_000, day), sums(""""closing":"15000","""))
        assertEquals(SumCheck.Off(100_000, day), sums(""""opening":"2000","""))
        // These two agree with each other, and not with what's beside the rows.
        assertEquals(SumCheck.Off(400_000, day), sums(""""opening":"5000","closing":"4970","""))
    }

    @Test
    fun `a closing balance that's in another currency than the rows proves nothing`() {
        val [parsed, _] = document(
            """{"type":"statement","kind":"bank","institution":"Bank","currency":"ILS",
                "closing":"5","transactions":[
                {"date":"2026-12-01","amount":"-10","currency":"USD","description":"A",
                "balance":"990"},
                {"date":"2026-12-02","amount":"-20","currency":"USD","description":"B",
                "balance":"970"}]}"""
        ).toStatement()
        assertEquals(SumCheck.None, parsed.sums)
    }

    @Test
    fun `a card whose purchases have no minus is asked about, and can be turned around`() {
        fun card(vararg amounts: String) = document(
            amounts.joinToString(
                ",",
                """{"type":"statement","kind":"card","institution":"Card","currency":"ILS",
                    "transactions":[""",
                "]}"
            ) { """{"date":"2026-12-01","amount":"$it","description":"Shop"}""" }
        ).toStatement().first
        assertEquals(null, card("-40", "-50", "20").signExample)
        val asked = card("40", "50", "-20")
        assertEquals(4_000L, asked.signExample?.amount)
        // The user says it's a purchase.
        val turned = asked.turnedAround()
        assertEquals(asked.minusForOutIf(isPurchase = true), turned.hasMinusForOut)
        assertEquals(listOf(-4_000L, -5_000L, 2_000L), turned.rows.map { it.amount })
        assertEquals(asked.rows, turned.turnedAround().rows)
    }

    @Test
    fun `a payslip's total of the funds is also of those of another kind`() {
        val [read, _] = document(
            """{"type":"payslip","gross":"10000","net":"8000","totalFunds":"800","deposits":[
                {"kind":"pension","employee":"600"},{"kind":"other","employee":"200"}]}"""
        ).toPayslip()
        val checked = read.toDraft("ILS", TODAY).checkedBy(read.totals)
        assertEquals(mapOf(PayCheck.Funds to 0L), checked)
    }

    @Test
    fun `a card's balance is only shown, and another currency isn't added up`() {
        val [card, extras] = document(
            """{"type":"statement","kind":"card","institution":"Card","currency":"ILS",
                "opening":"0","closing":"-10","transactions":[{"date":"2026-12-01",
                "amount":"-10","description":"Shop"},{"date":"2026-12-01","amount":"-3",
                "currency":"USD","description":"Shop"}]}"""
        ).toStatement()
        assertEquals(null, card.closing)
        assertEquals(SumCheck.None, card.sums)
        assertEquals(listOf("opening" to "0", "closing" to "-10"), extras.more.texts())
    }

    @Test
    fun `numbers that tell who someone is keep only their last digits`() {
        val masked = mapOf(
            ("ID number" to "012345678") to "•••5678",
            ("ת.ז." to "123456789") to "•••6789",
            ("Policy" to "0012345678") to "•••5678",
            ("Member" to "IL62 0108 0000 0009 9999 999") to "•••9999",
            ("Account" to "12-345-67890") to "•••7890",
            ("מס' ח-ן" to "123456") to "•••3456",
            ("ח\"ן" to "123456") to "•••3456",
            ("Acct no." to "123456") to "•••3456",
            ("Accounts" to "123456") to "•••3456",
            ("PIN" to "1234") to "•••"
        )
        masked.forEach { [said, shown] ->
            assertEquals(said.first, shown, extraValue(said.first, said.second))
        }
        listOf("12500", "12,500.00", "₪12500", "4 years", "2015", "100%", "-3.75", "2026-12-01")
            .forEach { assertEquals(it, extraValue("Anything", it)) }
    }

    @Test
    fun `interest that a payment doesn't cover is looked at, and kept as it's printed`() {
        val [loans, more] = document(
            """{"type":"loan","kind":"loan","name":"Loan","currency":"ILS","balance":"1000",
                "date":"2026-12-01","scheduleOpening":"1000","schedule":[
                {"date":"2027-01-01","payment":"100","interest":"200","balance":"1100"},
                {"date":"2027-02-01","payment":"1200","interest":"100","balance":"0"}]}"""
        ).toLoans()
        assertEquals(ScheduleCheck.Off(1, first = 1), loans.loans.single().schedule!!.check)
        assertEquals(
            listOf("2027-01-01", "200"),
            more.filter { it.section == "schedule" }.map { it.value }
        )
    }

    @Test
    fun `amounts of a statement keep their currency beside an account in another`() {
        val [_, extras] = document(
            """{"type":"statement","kind":"bank","currency":"USD","creditLimit":"100",
                "transactions":[{"date":"2026-12-01","amount":"-1","description":"Shop"}]}"""
        ).toStatement()
        assertEquals(extras.more, extras.moreIn("USD"))
        assertEquals(
            listOf("currency" to "USD", "creditLimit" to "100"),
            extras.moreIn("ILS").map { it.field to it.value }
        )
    }
}
