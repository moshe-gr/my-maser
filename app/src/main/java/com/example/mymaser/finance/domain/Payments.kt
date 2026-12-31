package com.example.mymaser.finance.domain

import com.example.mymaser.finance.data.DepositKind
import com.example.mymaser.finance.data.Holding
import com.example.mymaser.finance.data.HoldingKind
import com.example.mymaser.finance.data.PayDeposit
import com.example.mymaser.finance.data.Payslip
import com.example.mymaser.finance.paper.labelKey
import com.example.mymaser.history.nameKey
import java.time.LocalDate
import java.time.YearMonth

/** What a [Payment] is of. */
enum class PaymentKind(val isLoan: Boolean) {
    Mortgage(isLoan = true),
    Loan(isLoan = true),
    OtherOwed(isLoan = true),
    Pension(isLoan = false),
    StudyFund(isLoan = false);

    companion object {
        /** Of something that's owed. */
        fun of(kind: HoldingKind): PaymentKind = when (kind) {
            HoldingKind.Mortgage -> Mortgage
            HoldingKind.Loan -> Loan
            else -> OtherOwed
        }

        fun of(kind: DepositKind): PaymentKind = when (kind) {
            DepositKind.Pension -> Pension
            DepositKind.StudyFund -> StudyFund
        }
    }
}

/** What a payment is made of: the first ones are of a loan's, the others of a deposit. */
enum class PaymentPart { Principal, Interest, Other, Employee, Employer, Severance }

/** A payment of a loan or a deposit into a fund, made already or still ahead. */
data class Payment(
    val kind: PaymentKind,
    /** The loan it's of, or the fund when it's known which. */
    val holdingId: Long? = null,
    /** The payslip that tells of it. */
    val payslipId: Long? = null,
    /** The loan's or the fund's, which is empty when the payslip doesn't say it. */
    val name: String,
    val employer: String? = null,
    /** The person whose it is. */
    val owner: String? = null,
    /** The bank or fund company. */
    val institution: String? = null,
    /** What the loan is one of; see [Holding.mortgage]. */
    val mortgage: String? = null,
    val day: LocalDate,
    /** Otherwise only the month of [day] is. */
    val isDayKnown: Boolean,
    val isAhead: Boolean,
    val amount: Long,
    val currency: String,
    /** Those there are any of. */
    val parts: Map<PaymentPart, Long>,
    /** What's owed after it. */
    val balance: Long? = null,
    val isEstimate: Boolean = false,
    /** Null when nothing can be said, as of what's ahead or of a deposit. */
    val inBank: InBank? = null
) {
    /** Tells the loan or fund from the others: two loans may be called the same. */
    val source: String get() = holdingId?.let { "$it" } ?: "${kind.name} ${labelKey(name)}"
}

/** All that are known, oldest first: of loans by what's known of each, of funds by the payslips. */
fun paymentsOf(plans: Plans, today: LocalDate): List<Payment> {
    val ofLoans = loanOutlooks(plans, today).flatMap { it.payments() }
    val ofFunds = plans.payslips.flatMap { [payslip, deposits] ->
        deposits.map { it.asPayment(payslip, plans.fundOf(DepositSource(payslip, it))) }
    }
    return (ofLoans + ofFunds).sortedBy { it.day }
}

private fun PayDeposit.asPayment(payslip: Payslip, holding: Holding?) = Payment(
    kind = PaymentKind.of(kind),
    holdingId = holding?.id,
    payslipId = payslip.id,
    name = fund.ifBlank { holding?.name.orEmpty() },
    employer = payslip.employer,
    owner = payslip.owner ?: holding?.owner,
    institution = holding?.institution,
    day = payslip.month,
    isDayKnown = false,
    isAhead = false,
    amount = employee + employer + severance,
    currency = payslip.currency,
    parts = mapOf(
        PaymentPart.Employee to employee,
        PaymentPart.Employer to employer,
        PaymentPart.Severance to severance
    ).filterValues { it != 0L }
)

enum class PaymentTime(private vararg val without: PeriodKind) {
    Past(PeriodKind.NextMonth, PeriodKind.NextYear),
    Ahead(PeriodKind.LastMonth, PeriodKind.LastYear),
    All;

    /** Those to choose from. A list of all the months may be of hundreds. */
    val periods: List<PeriodKind>
        get() = PeriodKind.entries.filter { it != PeriodKind.Month && it !in without }
}

/** What a list of payments shows. An empty set leaves out nothing. */
data class PaymentFilter(
    val text: String = "",
    val time: PaymentTime = PaymentTime.All,
    val period: TxnPeriod = TxnPeriod(),
    val kinds: Set<PaymentKind> = emptySet(),
    /** By [Payment.source]. */
    val sources: Set<String> = emptySet(),
    /** What the bank's statements have to tell. */
    val signs: Set<BankSign> = emptySet(),
    /** Only what [toLookInto] finds. */
    val isToCheck: Boolean = false,
    /** By [PaymentLabel.keyOf]. */
    val labels: Map<PaymentLabel, Set<String>> = emptyMap(),
    /** Of [SearchablePayment.size]. One without a rate is kept. */
    val atLeast: Long? = null,
    val atMost: Long? = null,
    /** Null goes by [time]. */
    val chosenOrder: TxnOrder? = null
) {
    /** What's ahead begins with what comes next, and what's past with what was last. */
    val order: TxnOrder
        get() = chosenOrder
            ?: if (time == PaymentTime.Past) TxnOrder.Newest else TxnOrder.Oldest

    /** Whether what it shows depends on the exchange rates. */
    val comparesAmounts: Boolean
        get() = atLeast != null || atMost != null || order == TxnOrder.Largest

    /** Without what [time] has nothing of. */
    fun at(time: PaymentTime): PaymentFilter = copy(
        time = time,
        period = if (period.kind in time.periods) period else TxnPeriod(),
        signs = if (time == PaymentTime.Ahead) emptySet() else signs,
        isToCheck = isToCheck && time != PaymentTime.Ahead
    )

    fun with(label: PaymentLabel, keys: Set<String>): PaymentFilter =
        copy(labels = if (keys.isEmpty()) labels - label else labels + (label to keys))

    fun holds(searchable: SearchablePayment, today: LocalDate): Boolean {
        val payment = searchable.payment
        val size = searchable.size
        return (time == PaymentTime.All || payment.isAhead == (time == PaymentTime.Ahead)) &&
            period.holds(payment.day, today) &&
            (kinds.isEmpty() || payment.kind in kinds) &&
            (sources.isEmpty() || payment.source in sources) &&
            (signs.isEmpty() || payment.inBank?.sign in signs) &&
            (!isToCheck || payment.isToCheck(today)) &&
            labels.all { [label, keys] -> label.keyOf(payment) in keys } &&
            (atLeast == null || size == null || size >= atLeast) &&
            (atMost == null || size == null || size <= atMost)
    }
}

/** Whose a payment is, in each way that a list may be narrowed down by. */
enum class PaymentLabel(val of: (Payment) -> String?) {
    Owner({ it.owner }),
    Employer({ it.employer }),
    Institution({ it.institution }),
    Mortgage({ it.mortgage });

    /** One employer may be written a little differently on each payslip. */
    fun keyOf(payment: Payment): String? = of(payment)?.let(::labelKey)
}

/** A payment with what it's searched by, as preparing it for thousands takes long. */
class SearchablePayment(
    val payment: Payment,
    /** Its amount in the main currency, or null without a rate. */
    val size: Long? = payment.amount
) {
    private val texts =
        (listOf(payment.name) + PaymentLabel.entries.mapNotNull { it.of(payment) }).map(::nameKey)
    private val amount = searchableAmount(payment.amount)

    fun mentions(key: String): Boolean = texts.any { key in it }

    /** `40` finds 40.00 and 40.50, and `40.5` finds 40.50. */
    fun isFor(typed: String): Boolean = amount.startsWith(typed)
}

/** All of [payments], with their amounts by the rates of [today], as one ahead has none yet. */
fun Money.searchable(payments: List<Payment>, today: LocalDate): List<SearchablePayment> =
    payments.map { SearchablePayment(it, convert(it.amount, it.currency, today)) }

/**
 * Those that fit [filter] out of [payments], which come oldest first, in its order. By [kindNames],
 * what each kind is called on the screen, as a fund the payslip doesn't name is called by its kind.
 */
fun filterPayments(
    payments: List<SearchablePayment>,
    filter: PaymentFilter,
    today: LocalDate,
    kindNames: Map<PaymentKind, String> = emptyMap()
): List<Payment> {
    val key = nameKey(filter.text)
    val kinds = kindNames.filterValues { key in nameKey(it) }.keys
    val amount = searchedAmount(filter.text)
    val found = payments.filter { searchable ->
        filter.holds(searchable, today) && (
            key.isEmpty() || searchable.mentions(key) || searchable.payment.kind in kinds ||
                (amount != null && searchable.isFor(amount))
            )
    }
    return when (filter.order) {
        TxnOrder.Oldest -> found

        TxnOrder.Newest -> found.asReversed()

        // Those without a rate come last.
        TxnOrder.Largest -> found.sortedByDescending { it.size }
    }.map { it.payment }
}

/** Payments of one month, or of one year when [month] is null. Of neither they aren't by time. */
data class PaymentGroup(val year: Int?, val month: YearMonth?, val payments: List<Payment>)

/**
 * [payments] in the order they come in: by year when they're of one loan or fund, as there's hardly
 * more than one of it in a month, or else by month. All together when they aren't [byTime].
 */
fun groupPayments(payments: List<Payment>, byTime: Boolean): List<PaymentGroup> = when {
    payments.isEmpty() -> emptyList()

    !byTime -> listOf(PaymentGroup(null, null, payments))

    payments.distinctBy { it.source }.size == 1 -> payments.groupBy { it.day.year }
        .map { [year, all] -> PaymentGroup(year, null, all) }

    else -> payments.groupBy { YearMonth.from(it.day) }
        .map { [month, all] -> PaymentGroup(month.year, month, all) }
}

/** What payments come to, in [currency]. */
data class PaymentTotals(
    val currency: String,
    val total: Long,
    /** Those there are any of. */
    val parts: Map<PaymentPart, Long>,
    /** Some were in another currency, and are in the sums by today's rate. */
    val isConverted: Boolean,
    /** How many are left out, as there's no exchange rate for them. */
    val unconverted: Int
)

/** In their own currency when it's the same for all, or else in the main one. */
fun Money.totalsOf(payments: List<Payment>, today: LocalDate): PaymentTotals {
    val own = payments.map { it.currency }.distinct().singleOrNull()
    if (own != null) return totals(payments, own) { it }
    val [known, unknown] = payments.partition { convert(it.amount, it.currency, today) != null }
    val amounts = known.groupBy { it.currency }.map { [currency, all] ->
        // Summed up first, so that what's rounded isn't many small amounts.
        totals(all, currency) { convert(it, currency, today) ?: 0L }
    }
    return PaymentTotals(
        currency,
        amounts.sumOf { it.total },
        PaymentPart.entries.associateWith { part -> amounts.sumOf { it.parts[part] ?: 0L } }
            .filterValues { it != 0L },
        isConverted = known.any { it.currency != currency },
        unconverted = unknown.size
    )
}

private fun totals(
    payments: List<Payment>,
    currency: String,
    inTotal: (Long) -> Long
): PaymentTotals = PaymentTotals(
    currency,
    inTotal(payments.sumOf { it.amount }),
    PaymentPart.entries.associateWith { part -> payments.sumOf { it.parts[part] ?: 0L } }
        .filterValues { it != 0L }.mapValues { inTotal(it.value) },
    isConverted = false,
    unconverted = 0
)
