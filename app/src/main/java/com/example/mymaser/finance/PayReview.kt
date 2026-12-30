package com.example.mymaser.finance

import com.example.mymaser.finance.data.DepositKind
import com.example.mymaser.finance.data.PayDeposit
import com.example.mymaser.finance.data.Payslip
import com.example.mymaser.finance.data.PayslipWithDeposits
import com.example.mymaser.finance.domain.minorToTyped
import com.example.mymaser.finance.domain.typedToMinor
import com.example.mymaser.finance.paper.PayTotals
import com.example.mymaser.finance.paper.ReadPayslip
import com.example.mymaser.finance.paper.labelKey
import java.time.LocalDate
import java.time.YearMonth
import kotlin.math.abs

/** What went into a fund, as it was read and as the user corrects it. An empty amount is none. */
data class DepositDraft(
    val kind: DepositKind = DepositKind.Pension,
    val fund: String = "",
    val employee: String = "",
    val employer: String = "",
    val severance: String = "",
    /** An amount of it couldn't be read, and the user hasn't said yet that they're right. */
    val isUnread: Boolean = false
) {
    private val amounts get() = listOf(employee, employer, severance)

    /** Something typed that's no amount. */
    val isUnclear: Boolean
        get() = amounts.any { it.isNotBlank() && (typedToMinor(it) ?: -1) < 0 }
    val isEmpty: Boolean get() = amounts.all { (typedToMinor(it) ?: 0) == 0L } && !isUnclear

    fun toDeposit() = PayDeposit(
        payslipId = 0,
        kind = kind,
        fund = fund.trim(),
        employee = typedToMinor(employee) ?: 0,
        employer = typedToMinor(employer) ?: 0,
        severance = typedToMinor(severance) ?: 0
    )
}

/** What doesn't agree with a total the payslip prints itself. */
enum class PayCheck { Net, Taxes, Funds }

/** A payslip as it was read and as the user corrects it: amounts are as they're typed. */
data class PayslipDraft(
    val employer: String = "",
    val month: YearMonth? = null,
    val currency: String,
    val gross: String = "",
    val net: String = "",
    val incomeTax: String = "",
    val nationalInsurance: String = "",
    val healthTax: String = "",
    val deposits: List<DepositDraft> = emptyList()
) {
    private val taxes get() = listOf(incomeTax, nationalInsurance, healthTax)

    /** What to save, or null while something is missing or isn't clear. */
    fun toPayslip(): PayslipWithDeposits? {
        val isClear = taxes.all { it.isBlank() || typedToMinor(it) != null } &&
            deposits.none { it.isUnclear || it.isUnread }
        val month = month ?: return null
        if (employer.isBlank() || !isClear) return null
        val payslip = Payslip(
            employer = employer.trim(),
            month = month.atDay(1),
            currency = currency,
            gross = typedToMinor(gross)?.takeIf { it > 0 } ?: return null,
            // Nothing is left when all of it was taken off.
            net = typedToMinor(net)?.takeIf { it >= 0 } ?: return null,
            incomeTax = typedToMinor(incomeTax),
            nationalInsurance = typedToMinor(nationalInsurance),
            healthTax = typedToMinor(healthTax)
        )
        return PayslipWithDeposits(
            payslip,
            deposits.filterNot { it.isEmpty }.map { it.toDeposit() }
        )
    }

    /**
     * How far off each of what [totals] can tell of is, 0 for what agrees. What the payslip doesn't
     * print, or wasn't read, isn't here.
     */
    fun checkedBy(totals: PayTotals): Map<PayCheck, Long> = buildMap {
        val pay = typedToMinor(gross)
        val paid = typedToMinor(net)
        if (pay != null && paid != null && totals.deductions != null) {
            put(PayCheck.Net, abs(pay - totals.deductions - paid))
        }
        val funds = deposits.sumOf { typedToMinor(it.employee) ?: 0L } + totals.otherFunds
        val known = taxes.map(::typedToMinor)
        if (totals.taxes != null && known.all { it != null }) {
            val sum = known.sumOf { it ?: 0L }
            // Some count the funds among what must be deducted, and some apart from it.
            put(PayCheck.Taxes, listOf(sum, sum + funds).minOf { abs(totals.taxes - it) })
        }
        if (totals.funds != null) put(PayCheck.Funds, abs(totals.funds - funds))
    }

    /**
     * The ones already kept of the same month that are of the same employer, or have the same pay:
     * the user may have corrected the name since.
     */
    fun sameAmong(payslips: List<PayslipWithDeposits>): List<PayslipWithDeposits> =
        payslips.filter { [saved] ->
            saved.month == month?.atDay(1) &&
                (labelKey(saved.employer) == labelKey(employer) || hasPayOf(saved))
        }

    private fun hasPayOf(saved: Payslip): Boolean = saved.currency == currency &&
        saved.gross == typedToMinor(gross) && saved.net == typedToMinor(net)
}

/** [currency] is for a payslip that prints none. A month that's still ahead was misread. */
internal fun ReadPayslip.toDraft(currency: String, today: LocalDate): PayslipDraft {
    fun typed(amount: Long?) = amount?.let(::minorToTyped).orEmpty()
    return PayslipDraft(
        employer = employer.orEmpty(),
        month = month?.takeIf { it <= YearMonth.from(today) },
        currency = this.currency ?: currency,
        gross = typed(gross),
        net = typed(net),
        incomeTax = typed(incomeTax),
        nationalInsurance = typed(nationalInsurance),
        healthTax = typed(healthTax),
        deposits = deposits.map {
            DepositDraft(
                it.kind,
                it.fund,
                typed(it.employee),
                typed(it.employer),
                typed(it.severance),
                isUnread = it.isUnclear
            )
        }
    )
}

/** To correct one that was saved. */
fun PayslipWithDeposits.toDraft(): PayslipDraft {
    fun typed(amount: Long?) = amount?.let(::minorToTyped).orEmpty()

    fun part(amount: Long) = if (amount == 0L) "" else minorToTyped(amount)
    return PayslipDraft(
        employer = payslip.employer,
        month = YearMonth.from(payslip.month),
        currency = payslip.currency,
        gross = typed(payslip.gross),
        net = typed(payslip.net),
        incomeTax = typed(payslip.incomeTax),
        nationalInsurance = typed(payslip.nationalInsurance),
        healthTax = typed(payslip.healthTax),
        deposits = deposits.map {
            DepositDraft(
                it.kind,
                it.fund,
                part(it.employee),
                part(it.employer),
                part(it.severance)
            )
        }
    )
}
