package com.example.mymaser.finance.paper

import com.example.mymaser.ai.PAYSLIP_TITLE
import com.example.mymaser.ai.PAY_MONTH
import com.example.mymaser.ai.TAX_FILE
import com.example.mymaser.ai.payMonth
import com.example.mymaser.finance.data.DepositKind
import com.example.mymaser.finance.statement.parseMoney
import java.time.YearMonth
import kotlin.math.abs

/** What went into a fund with a payslip, as it's printed. */
data class ReadDeposit(
    val kind: DepositKind,
    val fund: String,
    val employee: Long?,
    val employer: Long?,
    val severance: Long?
)

/** What a payslip prints of all its deductions, to check the rest by. */
data class PayTotals(
    val deductions: Long? = null,
    val taxes: Long? = null,
    /** The employee's part in the funds. */
    val funds: Long? = null
)

/** What a payslip says. What it doesn't, or what couldn't be read, is null. */
data class ReadPayslip(
    val employer: String?,
    val month: YearMonth?,
    /** Null when it prints none, which leaves the one the user uses. */
    val currency: String?,
    val gross: Long?,
    val net: Long?,
    val incomeTax: Long?,
    val nationalInsurance: Long?,
    val healthTax: Long?,
    val deposits: List<ReadDeposit>,
    val totals: PayTotals,
    /** The file has others after it, which weren't read. */
    val hasMore: Boolean = false
)

private enum class PayField {
    Employer,
    Gross,
    Net,
    IncomeTax,
    NationalInsurance,
    HealthTax,
    Deductions,
    TaxTotal,
    FundTotal,
    OtherTotal
}

private val PAY_LABELS = Labels(
    PayField.Employer to labels(
        """
        שם המעסיק, שם מעסיק, שם המעביד, שם מעביד, שם החברה, שם חברה, המעסיק, מעסיק, המעביד, מעביד,
        חברה, employer name, name of employer, employer, company name, company
        """
    ),
    PayField.Gross to labels(
        """
        סך כל התשלומים, סהכ תשלומים, סך התשלומים, סך הכל תשלומים, סהכ ברוטו, סהכ שכר ברוטו,
        שכר ברוטו, משכורת ברוטו, ברוטו, total gross, gross pay, gross salary, gross earnings,
        total earnings, gross, total pay
        """
    ),
    PayField.Net to labels(
        """
        נטו לתשלום, שכר נטו לתשלום, סכום נטו לתשלום, סכום לתשלום, סהכ לתשלום, לתשלום,
        סהכ נטו לתשלום, משכורת נטו, שכר נטו, סהכ נטו, נטו, net pay, net salary, net payment,
        take home pay, net earnings, total net, net
        """
    ),
    PayField.IncomeTax to labels(
        """
        מס הכנסה, ניכוי מס הכנסה, מס הכנסה רגיל, income tax, paye, paye tax, tax
        """
    ),
    PayField.NationalInsurance to labels(
        """
        ביטוח לאומי, ב לאומי, בל, דמי ביטוח לאומי, ניכוי ביטוח לאומי, ביטוח לאומי עובד,
        national insurance, social security
        """
    ),
    PayField.HealthTax to labels(
        """
        מס בריאות, ביטוח בריאות, דמי בריאות, דמי ביטוח בריאות, ניכוי מס בריאות, בריאות,
        health tax, health insurance
        """
    ),
    PayField.Deductions to labels(
        """
        סך כל הניכויים, סהכ ניכויים, סך הניכויים, סך הכל ניכויים, סהכ כל הניכויים,
        total deductions
        """
    ),
    PayField.TaxTotal to labels(
        """
        ניכויי חובה מסים, סהכ ניכויי חובה, סך ניכויי חובה, ניכויי חובה, סהכ מסים,
        statutory deductions, total taxes
        """
    ),
    PayField.FundTotal to labels(
        """
        קופות גמל בהסכם, סהכ קופות גמל, סהכ ניכוי לקופות גמל, סהכ ניכויים לקופות גמל,
        ניכויי קופות גמל, ניכויים לקופות גמל, קופות גמל, total pension deductions
        """
    ),
    PayField.OtherTotal to labels(
        """
        ניכויים אישיים, סהכ ניכויים אישיים, סהכ ניכויי רשות, ניכויי רשות, ניכויים שונים,
        סהכ ניכויים שונים, other deductions, voluntary deductions
        """
    )
)

private enum class FundColumn { Fund, Kind, Employee, Employer, Severance, Base, Rate, Total }

private val FUND_LABELS = Labels(
    FundColumn.Fund to labels(
        """
        שם הקופה, שם קופה, שם הקרן, שם קרן, קופה, קופת גמל, קופות גמל, הקופה, שם, תיאור, קרן,
        fund name, fund, name, description, plan
        """
    ),
    FundColumn.Kind to labels("סוג קופה, סוג הקופה, סוג, סוג קרן, type, fund type, plan type"),
    FundColumn.Employee to labels(
        """
        ניכוי עובד, ניכוי מהעובד, ניכוי מעובד, ניכויי עובד, הפרשת עובד, הפקדת עובד, תגמולי עובד,
        תגמולים עובד, חלק עובד, חלק העובד, עובד, סכום ניכוי, ניכוי, employee contribution,
        employee deduction, employee, employee share, your contribution
        """
    ),
    FundColumn.Employer to labels(
        """
        הפרשת מעסיק, הפרשת מעביד, הפרשות מעסיק, הפרשות מעביד, הפקדת מעסיק, הפקדת מעביד,
        תגמולי מעסיק, תגמולי מעביד, תגמולים מעסיק, תגמולים מעביד, חלק מעסיק, חלק מעביד,
        חלק המעסיק, חלק המעביד, מעסיק, מעביד, סכום הפרשה, הפרשה, employer contribution, employer,
        employer share
        """
    ),
    FundColumn.Severance to labels(
        """
        פיצויים, הפרשת פיצויים, הפרשה לפיצויים, הפקדה לפיצויים, פיצויי פיטורין, פיצויים מעסיק,
        פיצויים מעביד, severance, severance pay, severance contribution
        """
    ),
    FundColumn.Base to labels(
        """
        שכר מבוטח, בסיס, שכר קובע, שכר לקופה, בסיס להפרשה, שכר בסיס, insured salary, base,
        pensionable pay
        """
    ),
    FundColumn.Rate to labels("%, אחוז, שיעור, % עובד, % מעסיק, % מעביד, % פיצויים, rate, percent"),
    FundColumn.Total to labels("סהכ, סך הכל, סהכ הפקדה, total")
)

private enum class FundPart { Employee, Employer, Severance }

/** For a payslip that lists each part by itself, rather than in a table of the funds. */
private val PART_LABELS = Labels(
    (DepositKind.StudyFund to FundPart.Employee) to labels(
        """
        קרן השתלמות עובד, השתלמות עובד, ניכוי קרן השתלמות, ניכוי השתלמות, קרן השתלמות, השתלמות,
        employee study fund, study fund employee, study fund
        """
    ),
    (DepositKind.StudyFund to FundPart.Employer) to labels(
        """
        קרן השתלמות מעסיק, קרן השתלמות מעביד, השתלמות מעסיק, השתלמות מעביד,
        הפרשת מעסיק קרן השתלמות, הפרשת מעביד קרן השתלמות, employer study fund, study fund employer
        """
    ),
    (DepositKind.Pension to FundPart.Employee) to labels(
        """
        פנסיה עובד, ניכוי פנסיה, תגמולי עובד, תגמולים עובד, קרן פנסיה עובד, קרן פנסיה, פנסיה,
        ניכוי קרן פנסיה, תגמולים, employee pension, pension employee, pension contribution, pension
        """
    ),
    (DepositKind.Pension to FundPart.Employer) to labels(
        """
        פנסיה מעסיק, פנסיה מעביד, תגמולי מעסיק, תגמולי מעביד, תגמולים מעסיק, תגמולים מעביד,
        קרן פנסיה מעסיק, קרן פנסיה מעביד, הפרשת מעסיק פנסיה, הפרשת מעביד פנסיה, employer pension,
        pension employer
        """
    ),
    (DepositKind.Pension to FundPart.Severance) to labels(
        """
        פיצויים, הפרשה לפיצויים, הפרשת פיצויים, פיצויים מעסיק, פיצויים מעביד, severance,
        severance pay
        """
    )
)

private val STUDY_FUND =
    Regex("השתלמות|קה[\"״”'׳]{0,2}ש(?!\\p{L})|\\bstudy\\b", RegexOption.IGNORE_CASE)
private val LETTERS = Regex("\\p{L}{2,}")
private const val MAX_TITLE_CHARS = 80
private const val MAX_NAME_CHARS = 60

/** Whether [paper] is a payslip as far as it can be told. */
internal fun isPayslip(paper: Paper): Boolean = paper.lines.any { it.isPayslipTitle() } &&
    paper.fields().any { it.field == PayField.Net }

private fun PaperLine.isPayslipTitle(): Boolean =
    any { it.text.length <= MAX_TITLE_CHARS && PAYSLIP_TITLE.containsMatchIn(it.text) }

private fun Paper.fields(): List<Labeled<PayField>> = labeled(PAY_LABELS) { field, text ->
    if (field == PayField.Employer) {
        LETTERS.containsMatchIn(text) && !isOnlyTitle(text)
    } else {
        parseMoney(text) != null
    }
}

/** What [paper] says of a month's pay, or null when it has neither a gross nor a net. */
fun readPayslip(paper: Paper): ReadPayslip? {
    val first = paper.firstPayslip()
    val found = first.fields()

    fun money(field: PayField) = found.best(field)?.let(::parseMoney)?.minor
    val gross = money(PayField.Gross)
    val net = money(PayField.Net)
    if (gross == null && net == null) return null
    val taxes = listOf(PayField.IncomeTax, PayField.NationalInsurance, PayField.HealthTax)
        .map(::money)
    // Deductions may all be printed with a minus; one that has it alone is money back.
    val isMinusForAll = taxes.filterNotNull().all { it <= 0 }
    val [incomeTax, nationalInsurance, healthTax] = taxes.map {
        if (isMinusForAll) it.size() else it
    }
    val totals = listOf(PayField.TaxTotal, PayField.FundTotal, PayField.OtherTotal)
        .map { money(it).size() }
    return ReadPayslip(
        employer = (found.best(PayField.Employer) ?: first.employerOverTaxFile())
            ?.substringBefore(',')?.trim()?.take(MAX_NAME_CHARS)?.ifEmpty { null },
        month = first.payMonth(),
        currency = first.currency(),
        gross = gross.size(),
        net = net.size(),
        incomeTax = incomeTax,
        nationalInsurance = nationalInsurance,
        healthTax = healthTax,
        deposits = first.fundTable() ?: first.fundParts(),
        totals = PayTotals(
            // Only when all of the kinds are there, so none can be missing from the sum.
            deductions = money(PayField.Deductions).size()
                ?: totals.filterNotNull().takeIf { it.size == totals.size }?.sum(),
            taxes = totals[0],
            funds = totals[1]
        ),
        hasMore = first.lines.size < paper.lines.size
    )
}

private fun Long?.size(): Long? = this?.let(::abs)

/** Up to where another month's begins; its own pages all name the same month. */
private fun Paper.firstPayslip(): Paper {
    var month: YearMonth? = null
    lines.forEachIndexed { index, line ->
        if (!line.isPayslipTitle()) return@forEachIndexed
        val named = monthIn(line) ?: return@forEachIndexed
        if (month != null && named != month) return copy(lines = lines.take(index))
        month = named
    }
    return this
}

private val MONTH_NUMBER = Regex("(?<![\\d/.-])(\\d{1,2})[/.-](20\\d{2})(?![\\d/.-])")
private val MONTH_LABEL = Regex("חודש|תקופה|\\b(?:month|period)\\b", RegexOption.IGNORE_CASE)

private fun monthIn(line: PaperLine): YearMonth? =
    // Printed in Hebrew its cells go from right to left, and may be a name and a year apart.
    listOf(line, line.asReversed()).firstNotNullOfOrNull { cells ->
        val text = cells.joinToString(" ") { it.text }
        PAY_MONTH.findAll(text).firstNotNullOfOrNull(::payMonth)
            ?: MONTH_NUMBER.findAll(text).firstNotNullOfOrNull { match ->
                val [month, year] = match.destructured
                month.toInt().takeIf { it in 1..12 }?.let { YearMonth.of(year.toInt(), it) }
            }
    }

/** The month its title or a label gives, or the only one it names at all. */
private fun Paper.payMonth(): YearMonth? =
    lines.filter { it.isPayslipTitle() }.firstNotNullOfOrNull(::monthIn)
        ?: lines.filter { line -> line.any { MONTH_LABEL.containsMatchIn(it.text) } }
            .firstNotNullOfOrNull(::monthIn)
        ?: lines.mapNotNull(::monthIn).distinct().singleOrNull()

private const val ALIGNED = 10f

/** Printed with its address, right over the number the Tax Authority knows it by. */
private fun Paper.employerOverTaxFile(): String? {
    if (!isPrinted) return null
    val at = lines.indexOfFirst { line -> line.any { it.text.startsWith(TAX_FILE) } }
    if (at < 0) return null
    val file = lines[at].first { it.text.startsWith(TAX_FILE) }
    return lines.take(at).flatten().lastOrNull { abs(it.right - file.right) < ALIGNED }?.text
        ?.takeIf { LETTERS.containsMatchIn(it) }
}

/** An amount that may be printed with its percent under the same title. */
private fun amountIn(text: String): Long? = parseMoney(text)?.minor.size()
    ?: text.split(" ").mapNotNull { parseMoney(it)?.minor.size() }.maxOrNull()

private val TOTAL_LINE =
    Regex("^(?:סה[\"״”'׳]{0,2}כ|סך הכל|סך הכול|total)(?!\\p{L})", RegexOption.IGNORE_CASE)

/** A table with a fund in each row; null when there's none. */
private fun Paper.fundTable(): List<ReadDeposit>? {
    fun isHeader(columns: List<FundColumn>) =
        listOf(FundColumn.Employee, FundColumn.Employer, FundColumn.Severance)
            .count { it in columns } >= 2
    val header = lines.indices.firstNotNullOfOrNull { headerAt(it, FUND_LABELS, ::isHeader) }
        ?: return null
    val deposits = mutableListOf<ReadDeposit>()
    for (line in lines.drop(header.firstRow)) {
        // A line of the pay itself, as the net under a table that has no total, is no fund's.
        val isOver = line.any {
            TOTAL_LINE.containsMatchIn(it.text) || PAY_LABELS.find(it.text) != null
        }
        if (isOver) break
        val row = header.row(line)

        fun money(column: FundColumn) = row[column]?.let(::amountIn)
        val employee = money(FundColumn.Employee)
        val employer = money(FundColumn.Employer)
        val severance = money(FundColumn.Severance)
        val named = listOfNotNull(row[FundColumn.Fund], row[FundColumn.Kind])
            .filter { LETTERS.containsMatchIn(it) }
        if (named.isEmpty() || listOfNotNull(employee, employer, severance).all { it == 0L }) {
            // What comes after the table may look like more of it.
            if (deposits.isNotEmpty()) break
            continue
        }
        deposits += ReadDeposit(
            kind = if (named.any(STUDY_FUND::containsMatchIn)) {
                DepositKind.StudyFund
            } else {
                DepositKind.Pension
            },
            fund = named.first().take(MAX_NAME_CHARS).trim(),
            employee = employee,
            employer = employer,
            severance = severance
        )
    }
    return deposits.takeIf { it.isNotEmpty() }
}

private fun Paper.fundParts(): List<ReadDeposit> {
    val found = labeled(PART_LABELS) { _, text -> parseMoney(text) != null }
    return DepositKind.entries.mapNotNull { kind ->
        fun part(part: FundPart) = found.best(kind to part)?.let(::amountIn)
        ReadDeposit(
            kind,
            fund = "",
            part(FundPart.Employee),
            part(FundPart.Employer),
            part(FundPart.Severance)
        ).takeIf { listOfNotNull(it.employee, it.employer, it.severance).any { part -> part > 0 } }
    }
}
