package com.example.mymaser.finance

import com.example.mymaser.document.isTrue
import com.example.mymaser.document.list
import com.example.mymaser.document.minor
import com.example.mymaser.document.number
import com.example.mymaser.document.shown
import com.example.mymaser.document.string
import com.example.mymaser.finance.data.BalancePoint
import com.example.mymaser.finance.data.DepositKind
import com.example.mymaser.finance.data.DocumentDetail
import com.example.mymaser.finance.data.HoldingKind
import com.example.mymaser.finance.domain.typedToRate
import com.example.mymaser.finance.paper.LoanPaperKind
import com.example.mymaser.finance.paper.PayTotals
import com.example.mymaser.finance.paper.PrintedPayment
import com.example.mymaser.finance.paper.PrintedSchedule
import com.example.mymaser.finance.paper.ReadDeposit
import com.example.mymaser.finance.paper.ReadLoan
import com.example.mymaser.finance.paper.ReadLoans
import com.example.mymaser.finance.paper.ReadPayslip
import com.example.mymaser.finance.paper.ScheduleCheck
import com.example.mymaser.finance.statement.ACCOUNT_WORD
import com.example.mymaser.finance.statement.Installment
import com.example.mymaser.finance.statement.MASK
import com.example.mymaser.finance.statement.ParsedStatement
import com.example.mymaser.finance.statement.StatementKind
import com.example.mymaser.finance.statement.StatementRow
import com.example.mymaser.finance.statement.SumCheck
import com.example.mymaser.finance.statement.checkBalances
import com.example.mymaser.finance.statement.isPrintedAmount
import com.example.mymaser.finance.statement.withoutLongNumbers
import com.example.mymaser.finance.statement.withoutOwners
import java.time.LocalDate
import java.time.YearMonth
import kotlin.math.abs
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** So many payments make a schedule; fewer are only shown. */
private const val MIN_PAYMENTS = 2
private const val ROUNDED_BY = 3L

/** What a bot's statement says that the app has no place for in [ParsedStatement]. */
data class StatementExtras(
    /** The days it's of, which may have no transactions. */
    val from: LocalDate? = null,
    val to: LocalDate? = null,
    val more: List<DocumentDetail> = emptyList(),
    /** Of each row, by its place among the statement's. */
    val ofRows: Map<Int, List<DocumentDetail>> = emptyMap(),
    /** What the amounts in [more] are in. */
    private val currency: String = ""
) {
    /** What's kept beside an account of [accountCurrency], with its own currency if that's another. */
    fun moreIn(accountCurrency: String): List<DocumentDetail> =
        if (more.isEmpty() || currency == accountCurrency) {
            more
        } else {
            listOf(DocumentDetail(field = "currency", value = currency)) + more
        }
}

/** Something saved, as a bot's document tells of it. */
data class ReadSaving(
    val kind: HoldingKind,
    val name: String,
    val institution: String? = null,
    val lastDigits: String?,
    val currency: String,
    val balance: Long,
    val day: LocalDate,
    /** On other days. */
    val history: List<BalancePoint>,
    val more: List<DocumentDetail>
)

private val IN_ALL = setOf("type", "kind", "institution", "lastDigits", "currency")
private val IN_STATEMENT = IN_ALL + setOf("accountName", "from", "to", "transactions")
private val IN_ROW = setOf(
    "date", "chargeDate", "amount", "currency", "description", "details", "reference",
    "originalAmount", "originalCurrency", "installment", "installments", "balance"
)
private val IN_PAYSLIP = setOf(
    "type", "employer", "month", "currency", "gross", "net", "incomeTax", "nationalInsurance",
    "healthTax", "deposits"
)
private val IN_LOAN = IN_ALL + setOf("name", "borrowed", "nextRateDate", "linked")
private val IN_LOAN_BALANCE = IN_LOAN + setOf("balance", "date", "lastDate")
private val IN_LOAN_SCHEDULE = IN_LOAN + setOf("scheduleOpening", "schedule")
private val IN_PAYMENT = setOf("date", "payment", "interest", "balance")
private val IN_SAVING = IN_ALL + setOf("name", "balance", "date", "history")

/** A checked `statement` as the app reads one from a file. */
internal fun JsonObject.toStatement(): Pair<ParsedStatement, StatementExtras> {
    val kind = if (string("kind") == "card") StatementKind.Card else StatementKind.Bank
    val currency = string("currency").orEmpty()
    val items = list("transactions")
    val rows = items.map { it.toRow(currency) }
    val balances = checkBalances(rows)
    val opening = minor("opening")
    val closing = minor("closing")
    val isOneCurrency = rows.all { it.currency == currency }
    val sums = when {
        balances?.check is SumCheck.Off -> balances.check

        // It's the closing balance that's kept, so the ones beside the rows have to lead to it.
        balances != null && balances.currency == currency -> {
            val by = listOf(opening to balances.opening, closing to balances.closing)
                .firstNotNullOfOrNull { [said, followed] ->
                    said?.let { abs(it - followed) }?.takeIf { it != 0L }
                }
            when {
                by != null -> SumCheck.Off(by, rows.maxOf { it.day })
                opening != null && closing != null && isOneCurrency -> SumCheck.AddsUp
                else -> balances.check
            }
        }

        // The format's check has them agree, unless some are in another currency.
        opening != null && closing != null && isOneCurrency -> SumCheck.AddsUp

        // Nothing was compared with it.
        closing != null -> SumCheck.None

        else -> balances?.check ?: SumCheck.None
    }
    // A card's isn't what's in an account, so it's only shown.
    val isBank = kind == StatementKind.Bank
    val ownClosing = closing.takeIf { isBank }
    val parsed = ParsedStatement(
        kind = kind,
        rows = rows,
        sums = sums,
        opening = opening ?: balances?.opening,
        closing = ownClosing ?: balances?.closing?.takeIf { isBank },
        balanceCurrency = if (ownClosing != null) currency else balances?.currency,
        lastDigits = string("lastDigits"),
        institution = names("institution", "accountName"),
        // As the format has it, for cards too.
        hasMinusForOut = true,
        // Cards print purchases without a minus, so a bot that copied them would send refunds.
        signExample = rows.takeIf { !isBank && it.count { row -> row.amount > 0 } * 2 >= it.size }
            ?.firstOrNull { it.amount > 0 }
    )
    return parsed to StatementExtras(
        from = day("from"),
        to = day("to"),
        more = more(if (isBank) IN_STATEMENT + "closing" else IN_STATEMENT),
        ofRows = items.mapIndexed { index, item -> index to item.more(IN_ROW) }
            .filter { [_, more] -> more.isNotEmpty() }.toMap(),
        currency = currency
    )
}

private fun JsonObject.toRow(currency: String) = StatementRow(
    day = requireNotNull(day("date")),
    amount = requireNotNull(minor("amount")),
    currency = string("currency") ?: currency,
    description = text("description"),
    chargeDay = day("chargeDate"),
    originalAmount = minor("originalAmount"),
    originalCurrency = string("originalCurrency"),
    details = text("details"),
    reference = text("reference"),
    installment = number("installment")?.toInt()?.let { part ->
        number("installments")?.toInt()?.let { Installment(part, it) }
    },
    balance = minor("balance")
)

/** A checked `payslip` as the app reads one from a file, and what else it says. */
internal fun JsonObject.toPayslip(): Pair<ReadPayslip, List<DocumentDetail>> {
    val [known, others] = list("deposits").withIndex().partition { [_, one] ->
        one.string("kind") in DEPOSITS && DEPOSIT_PARTS.any { (one.minor(it) ?: 0) > 0 }
    }
    val read = ReadPayslip(
        employer = name("employer"),
        month = string("month")?.let(YearMonth::parse),
        currency = string("currency"),
        gross = minor("gross"),
        net = minor("net"),
        incomeTax = minor("incomeTax"),
        nationalInsurance = minor("nationalInsurance"),
        healthTax = minor("healthTax"),
        deposits = known.map { [_, one] ->
            ReadDeposit(
                DEPOSITS.getValue(one.string("kind").orEmpty()),
                one.name("fund").orEmpty(),
                one.minor("employee"),
                one.minor("employer"),
                one.minor("severance")
            )
        },
        totals = PayTotals(
            minor("totalDeductions"),
            minor("totalTaxes"),
            minor("totalFunds"),
            otherFunds = others.sumOf { [_, one] -> one.minor("employee") ?: 0 }
        )
    )
    return read to more(IN_PAYSLIP) +
        others.flatMap { [at, one] -> one.asDetails("deposits", at) }
}

private val DEPOSITS = mapOf("pension" to DepositKind.Pension, "studyFund" to DepositKind.StudyFund)
private val DEPOSIT_PARTS = listOf("employee", "employer", "severance")

/** A checked `loan` as the app reads a paper of one, and what else it says. */
internal fun JsonObject.toLoans(): Pair<ReadLoans, List<DocumentDetail>> {
    val schedule = toSchedule()
    val rate = string("yearlyRate")?.let(::typedToRate)
    val payment = minor("payment")?.takeIf { it > 0 }
    // One without the other isn't kept with the loan.
    val hasTerms = schedule == null && rate != null && payment != null
    val loans = ReadLoans(
        kind = if (schedule == null) LoanPaperKind.Balance else LoanPaperKind.Schedule,
        holding = when (string("kind")) {
            "mortgage" -> HoldingKind.Mortgage
            "loan" -> HoldingKind.Loan
            else -> HoldingKind.OtherOwed
        },
        institution = name("institution"),
        day = day("date"),
        currency = string("currency"),
        loans = listOf(
            ReadLoan(
                name = name("name"),
                lastDigits = string("lastDigits"),
                balance = minor("balance"),
                yearlyRate = rate,
                payment = payment,
                isLinked = isTrue("linked"),
                borrowed = minor("borrowed"),
                paidBack = minor("paidBack"),
                count = number("paymentCount")?.toInt(),
                firstDay = day("firstDate"),
                schedule = schedule,
                lastDay = day("lastDate"),
                nextRateDay = day("nextRateDate")
            )
        )
    )
    val used = when {
        schedule != null -> IN_LOAN_SCHEDULE
        hasTerms -> IN_LOAN_BALANCE + setOf("payment", "yearlyRate")
        else -> IN_LOAN_BALANCE
    }
    if (schedule == null) return loans to more(used)
    val ofPayments = list("schedule").flatMapIndexed { index, one ->
        // The day tells which payment they're of.
        val used = if (one.owesInterest()) IN_PAYMENT - "interest" else IN_PAYMENT
        val parts = one.asDetails("schedule", index, used - "date")
        parts.takeIf { it.any { part -> part.field != "date" } }.orEmpty()
    }
    return loans to more(used) + ofPayments
}

/** Whether a payment is less than its interest, so the rest of that is added to what's owed. */
private fun JsonObject.owesInterest(): Boolean = (minor("interest") ?: 0) > (minor("payment") ?: 0)

private fun JsonObject.toSchedule(): PrintedSchedule? {
    val items = list("schedule")
    if (items.size < MIN_PAYMENTS) return null
    val opening = minor("scheduleOpening") ?: return null
    val isDated = items.first().string("date") != null
    val payments = items.map { one ->
        val payment = one.minor("payment") ?: 0
        PrintedPayment(
            day = one.day("date"),
            payment = payment,
            // More than what's paid can't be a part of it. See [owesInterest].
            interest = (one.minor("interest") ?: 0).coerceIn(0L, payment),
            balance = one.minor("balance") ?: 0,
            number = one.number("number")?.toInt().takeIf { !isDated }
        )
    }
    return PrintedSchedule(
        opening,
        payments,
        checkOf(items, opening),
        unread = 0,
        monthsApart = number("monthsBetweenPayments")?.toInt() ?: 1
    )
}

/** Whether each payment is what its parts come to, and takes off the loan what it says. */
private fun JsonObject.checkOf(items: List<JsonObject>, opening: Long): ScheduleCheck {
    var before = opening
    val off = items.withIndex().filter { [_, one] ->
        fun amount(field: String) = one.minor(field) ?: 0
        val rest = amount("payment") - amount("interest") - amount("fee")
        val principal = one.minor("principal")
        // What an index added may be in the payment, or only in what's owed.
        val isSum = principal == null ||
            listOf(0L, amount("indexation")).any { abs(rest - it - principal) <= ROUNDED_BY }
        val expected = before - (principal ?: rest) + amount("indexation")
        before = amount("balance")
        // The app would show less interest than is printed, so the user looks at it.
        !isSum || one.owesInterest() || abs(expected - before) > ROUNDED_BY
    }.map { it.index }
    return when {
        off.isEmpty() -> ScheduleCheck.AddsUp

        // What an index adds isn't said, so nothing can be told of what's left.
        isTrue("linked") && items.none { "indexation" in it } -> ScheduleCheck.None

        else -> ScheduleCheck.Off(off.size, off.first() + 1)
    }
}

/** A checked `saving`. */
internal fun JsonObject.toSaving(): ReadSaving = ReadSaving(
    kind = when (string("kind")) {
        "savings" -> HoldingKind.Savings
        "studyFund" -> HoldingKind.StudyFund
        "pension" -> HoldingKind.Pension
        "investment" -> HoldingKind.Investment
        "property" -> HoldingKind.Property
        "cash" -> HoldingKind.Cash
        else -> HoldingKind.OtherOwned
    },
    name = names("institution", "name").orEmpty(),
    institution = name("institution"),
    lastDigits = string("lastDigits"),
    currency = string("currency").orEmpty(),
    balance = requireNotNull(minor("balance")),
    day = requireNotNull(day("date")),
    history = list("history").map {
        BalancePoint(0, requireNotNull(it.day("date")), requireNotNull(it.minor("balance")))
    },
    more = more(IN_SAVING)
)

private fun JsonObject.day(field: String): LocalDate? = string(field)?.let(LocalDate::parse)

/** With no more than the last digits of an account or a card in it, as from any other file. */
private fun JsonObject.text(field: String): String =
    string(field)?.shown()?.let { withoutOwners(it) }.orEmpty()

private fun JsonObject.name(field: String): String? =
    string(field)?.shown()?.let(::withoutLongNumbers)

private fun JsonObject.names(vararg fields: String): String? =
    fields.mapNotNull(::name).distinct().joinToString(" · ").ifEmpty { null }

/** All that the document says but in the fields that are [used] otherwise. */
private fun JsonObject.more(used: Set<String>): List<DocumentDetail> =
    entries.filter { [field, _] -> field !in used }.flatMap { [field, value] ->
        if (value is JsonArray) {
            value.filterIsInstance<JsonObject>()
                .flatMapIndexed { index, item -> item.asDetails(field, index) }
        } else {
            listOf(DocumentDetail(field = field, value = shownIn(field, value)))
        }
    }

private fun JsonObject.asDetails(
    section: String,
    item: Int,
    used: Set<String> = emptySet()
): List<DocumentDetail> {
    val label = string("label").orEmpty()
    return entries.filter { [field, _] -> field !in used }.map { [field, value] ->
        val isExtra = section == "extra" && field == "value"
        val shown = if (isExtra) extraValue(label, shownIn(field, value)) else shownIn(field, value)
        DocumentDetail(section = section, item = item, field = field, value = shown)
    }
}

/** The fields anything may be written in, which may be a number that tells who someone is. */
private val FREE_TEXT = setOf(
    "accountName", "category", "city", "fund", "label", "linkedTo", "mortgage", "name", "symbol",
    "track", "transactionType"
)

private fun shownIn(field: String, value: JsonElement): String {
    val text = (value as? JsonPrimitive)?.content.orEmpty().shown()
    return if (field in FREE_TEXT) withoutLongNumbers(text) else text
}

private val SECRET =
    Regex("סיסמ|קוד סודי|\\b(?:password|passcode|pin|cvv|cvc)\\b", RegexOption.IGNORE_CASE)

/** What a number that tells who someone is goes under. */
private val IDENTITY = Regex(
    "ת[.\"״']{0,2}ז|זהות|דרכון|$ACCOUNT_WORD|כרטיס|טלפון|נייד|" +
        "\\b(?:id|identity|passport|card|iban|phone|mobile|social security)\\b",
    RegexOption.IGNORE_CASE
)

/** No sum of money anyone has, and it isn't written with zeros before it. */
private val SMALL_NUMBER = Regex("-?(?:0|[1-9]\\d{0,6})(?:\\.\\d+)?%?")

/** Muse is told to leave such numbers out, but one may come under a label of the document's own. */
internal fun extraValue(label: String, value: String): String = when {
    SECRET.containsMatchIn(label) -> MASK
    IDENTITY.containsMatchIn(label) -> withoutLongNumbers(value)
    SMALL_NUMBER.matches(value) || isPrintedAmount(value) -> value
    else -> withoutLongNumbers(value)
}
