package com.example.mymaser.finance.paper

import com.example.mymaser.finance.data.HoldingKind
import com.example.mymaser.finance.domain.MAX_LOAN_PAYMENTS
import com.example.mymaser.finance.domain.typedToRate
import com.example.mymaser.finance.statement.DateOrder
import com.example.mymaser.finance.statement.dateOrder
import com.example.mymaser.finance.statement.institutionIn
import com.example.mymaser.finance.statement.parseMoney
import com.example.mymaser.finance.statement.readDate
import com.example.mymaser.finance.statement.visible
import com.example.mymaser.finance.statement.withoutOwners
import java.time.LocalDate
import java.time.YearMonth
import kotlin.math.abs

/** Which of a loan's papers it is. */
enum class LoanPaperKind {
    /** What's owed on a day, maybe of several tracks. */
    Balance,

    /** A row for each payment, with what's left after it. */
    Schedule,

    /** How much it is, for how many payments and at what interest. */
    Terms
}

/** A payment as a schedule prints it; [day] is null when only its number is printed. */
data class PrintedPayment(
    val day: LocalDate?,
    val payment: Long,
    val interest: Long,
    val balance: Long
)

/** Whether a schedule's own numbers agree. */
sealed interface ScheduleCheck {
    data object AddsUp : ScheduleCheck

    /** It lacks what's needed to tell, or is linked to an index, which changes what's left. */
    data object None : ScheduleCheck

    /** So many payments don't, the first of them being number [first]. */
    data class Off(val count: Int, val first: Int) : ScheduleCheck
}

data class PrintedSchedule(
    val opening: Long,
    val payments: List<PrintedPayment>,
    val check: ScheduleCheck,
    /** Rows that look like payments and couldn't be read. */
    val unread: Int
)

/** A loan, or one track of it, as a paper tells of it. What it doesn't say is null. */
data class ReadLoan(
    val name: String? = null,
    val lastDigits: String? = null,
    val balance: Long? = null,
    /** In thousandths of a percent. */
    val yearlyRate: Int? = null,
    val payment: Long? = null,
    val isLinked: Boolean = false,
    val borrowed: Long? = null,
    /** All that's paid back, with the interest. */
    val paidBack: Long? = null,
    /** A total that doesn't say which of the two it is. */
    val total: Long? = null,
    val count: Int? = null,
    val firstDay: LocalDate? = null,
    val schedule: PrintedSchedule? = null
)

data class ReadLoans(
    val kind: LoanPaperKind,
    val holding: HoldingKind,
    val institution: String?,
    /** The day the balances are of. */
    val day: LocalDate?,
    /** Null when it prints none, which leaves the one the user uses. */
    val currency: String?,
    val loans: List<ReadLoan>,
    /** How far the balances are from the paper's own total; null when it has none to compare. */
    val offBy: Long? = null
)

private enum class LoanField {
    Name,
    Number,
    Balance,
    Rate,
    Payment,
    Borrowed,
    PaidBack,
    Total,
    Count,
    Years,
    FirstDay,
    Day,
    Linkage
}

/** What only a loan's paper calls a balance; just `יתרה` may be an account's. */
private val LOAN_BALANCES = labels(
    """
    יתרה לסילוק, יתרה לסילוק מוקדם, יתרת סילוק, סכום לסילוק, סך הכל לסילוק, יתרת הלוואה,
    יתרת ההלוואה, יתרת הלואה, יתרת ההלואה, יתרת הלוואות, יתרת משכנתא, יתרת המשכנתא, יתרת חוב,
    יתרת החוב, יתרת קרן, יתרת הקרן, יתרת קרן משוערכת, קרן משוערכת, יתרת קרן נוכחית, payoff amount,
    payoff balance, loan balance, mortgage balance, outstanding balance, outstanding principal,
    principal balance, remaining principal, remaining balance, unpaid principal balance,
    unpaid principal, balance outstanding
    """
)
private val BALANCES = LOAN_BALANCES + labels(
    """
    יתרה משוערכת, יתרה, היתרה, יתרה נוכחית, balance, current balance
    """
)
private val RATES = labels(
    """
    ריבית, שיעור ריבית, שיעור הריבית, ריבית שנתית, ריבית נומינלית, ריבית נומינלית שנתית,
    שיעור ריבית שנתית, אחוז ריבית, אחוז הריבית, % ריבית, ריבית %, ריבית נוכחית, ריבית מתואמת,
    interest rate, annual interest rate, yearly interest, rate, current interest rate, interest,
    annual rate, apr
    """
)
private val PAYMENTS = labels(
    """
    תשלום חודשי, החזר חודשי, סכום תשלום חודשי, סכום החזר חודשי, תשלום חודשי נוכחי,
    סכום התשלום החודשי, סכום התשלום, תשלום אחרון, גובה תשלום, החזר חודשי נוכחי, monthly payment,
    monthly repayment, payment amount, monthly installment, regular payment
    """
)
private val NUMBERS = labels(
    """
    מספר הלוואה, מספר ההלוואה, מספר הלואה, מס הלוואה, מס ההלוואה, מס הלואה, מספר תיק, מספר משכנתא,
    מספר חשבון הלוואה, loan number, loan no, loan account, loan account number, mortgage number,
    mortgage account number
    """
)
private val NAMES = labels(
    """
    מסלול, שם מסלול, שם המסלול, סוג מסלול, סוג הלוואה, סוג ההלוואה, סוג הלואה, שם הלוואה,
    שם ההלוואה, תיאור הלוואה, מטרת הלוואה, מטרת ההלוואה, הלוואה, חלק, track, loan type,
    type of loan, loan, loan name, loan purpose, part
    """
)

private val LOAN_LABELS = Labels(
    LoanField.Balance to BALANCES,
    LoanField.Rate to RATES,
    LoanField.Payment to PAYMENTS,
    LoanField.Number to NUMBERS,
    LoanField.Name to NAMES,
    LoanField.Borrowed to labels(
        """
        סכום ההלוואה, סכום הלוואה, סכום ההלואה, סכום הלואה, קרן ההלוואה, קרן הלוואה, סכום המשכנתא,
        סכום משכנתא, סכום ההלוואה המקורי, סכום מקורי, קרן מקורית, סכום קרן, קרן, loan amount,
        amount borrowed, original loan amount, original principal, principal amount,
        mortgage amount, amount financed, principal
        """
    ),
    LoanField.PaidBack to labels(
        """
        סך כל התשלומים, סהכ תשלומים, סהכ לתשלום, סהכ החזר, סהכ להחזר, סך ההחזר, סך הכל לתשלום,
        סך הכל תשלומים, סך כל ההחזרים, סהכ החזרים, סך הכל להחזר, total of payments,
        total repayment, total to repay, total payable, total amount payable, total payments,
        total to pay
        """
    ),
    LoanField.Total to labels(
        """
        סהכ, סך הכל, סך הכול, סכום כולל, סכום, סכום סופי, total, total amount, amount
        """
    ),
    LoanField.Count to labels(
        """
        מספר תשלומים, מספר התשלומים, מס תשלומים, מס התשלומים, כמות תשלומים, תשלומים,
        תקופה בחודשים, תקופת ההלוואה בחודשים, תקופת הלוואה בחודשים, מספר חודשים, תקופת ההלוואה,
        תקופת הלוואה, תקופה, number of payments, no of payments, payments, number of installments,
        installments, term in months, loan term, term, months
        """
    ),
    LoanField.Years to labels(
        """
        תקופה בשנים, תקופת ההלוואה בשנים, תקופת הלוואה בשנים, מספר שנים, term in years, years
        """
    ),
    LoanField.FirstDay to labels(
        """
        תאריך תשלום ראשון, מועד תשלום ראשון, תשלום ראשון, תאריך התשלום הראשון, מועד התשלום הראשון,
        תחילת תשלומים, תאריך תחילת תשלומים, first payment, first payment date,
        date of first payment, first installment date
        """
    ),
    LoanField.Day to labels(
        """
        ליום, נכון ליום, נכון לתאריך, יתרות ליום, יתרה ליום, תאריך הדוח, תאריך דוח, תאריך הפקה,
        תאריך הפקת הדוח, תאריך סילוק, מועד סילוק, תאריך, as of, as of date, statement date,
        report date, payoff date, date
        """
    ),
    LoanField.Linkage to labels(
        """
        הצמדה, סוג הצמדה, בסיס הצמדה, סוג ריבית, linkage, linked to, rate type
        """
    )
)

private enum class ScheduleColumn {
    Number,
    Day,
    Payment,
    Principal,
    Interest,
    Linkage,
    Fee,
    Opening,
    Balance
}

private val SCHEDULE_LABELS = Labels(
    ScheduleColumn.Number to labels(
        """
        מס, מסד, מספר, מספר תשלום, מס תשלום, תשלום מס, תשלום מספר, #, no, number, payment no,
        payment number, pmt no, period, month
        """
    ),
    ScheduleColumn.Day to labels(
        """
        תאריך, תאריך תשלום, מועד תשלום, תאריך פירעון, תאריך פרעון, מועד פירעון, מועד פרעון, מועד,
        חודש, date, payment date, due date
        """
    ),
    ScheduleColumn.Payment to labels(
        """
        תשלום, סכום תשלום, סכום התשלום, תשלום חודשי, החזר חודשי, החזר, סהכ תשלום, סהכ לתשלום,
        תשלום כולל, סהכ תשלום חודשי, סהכ, payment, total payment, payment amount, monthly payment,
        scheduled payment, installment, total
        """
    ),
    ScheduleColumn.Principal to labels(
        """
        קרן, תשלום קרן, עח קרן, על חשבון קרן, תשלום על חשבון קרן, החזר קרן, סכום קרן, principal,
        principal payment, principal paid
        """
    ),
    ScheduleColumn.Interest to labels(
        """
        ריבית, תשלום ריבית, עח ריבית, על חשבון ריבית, תשלום על חשבון ריבית, סכום ריבית, interest,
        interest payment, interest paid
        """
    ),
    ScheduleColumn.Linkage to labels(
        """
        הצמדה, הפרשי הצמדה, הצמדה קרן, הצמדת קרן, הצמדה ריבית, linkage, indexation
        """
    ),
    ScheduleColumn.Fee to labels(
        """
        עמלה, עמלות, ביטוח, fee, fees, insurance, escrow
        """
    ),
    ScheduleColumn.Opening to labels(
        """
        יתרת פתיחה, יתרה לפני תשלום, יתרת קרן לפני תשלום, beginning balance, opening balance,
        starting balance
        """
    ),
    ScheduleColumn.Balance to labels(
        """
        יתרה, יתרת קרן, יתרת הקרן, יתרה לאחר תשלום, יתרת קרן לאחר תשלום, יתרת סגירה, יתרת הלוואה,
        יתרת ההלוואה, יתרה לסילוק, יתרה בסוף תקופה, balance, ending balance, remaining balance,
        closing balance, loan balance, principal balance, remaining principal, outstanding balance
        """
    )
)

private fun isScheduleHeader(columns: List<ScheduleColumn>): Boolean =
    ScheduleColumn.Balance in columns &&
        (ScheduleColumn.Day in columns || ScheduleColumn.Number in columns) &&
        (ScheduleColumn.Principal in columns || ScheduleColumn.Interest in columns) &&
        listOf(ScheduleColumn.Payment, ScheduleColumn.Principal, ScheduleColumn.Interest)
            .count { it in columns } >= 2

/** One row tells nothing of how it goes on. */
private const val MIN_PAYMENTS = 2

/** Amounts of a row are each rounded by themselves. */
private const val ROUNDED_BY = 3L

private val MONTH = Regex("(\\d{1,2})[/.-](\\d{4})")

/** The first of the month, when that's all a schedule says of a payment's day. */
private fun firstOfMonth(text: String): LocalDate? =
    MONTH.matchEntire(text.visible())?.destructured?.let { [month, year] ->
        month.toInt().takeIf { it in 1..12 }?.let { YearMonth.of(year.toInt(), it).atDay(1) }
    }

private fun Paper.schedule(): PrintedSchedule? {
    val rows = mutableListOf<Map<ScheduleColumn, String>>()
    var header: PaperHeader<ScheduleColumn>? = null
    var at = 0
    while (at < lines.size) {
        // Printed again on each page, where it may be placed differently.
        val found = headerAt(at, SCHEDULE_LABELS, ::isScheduleHeader)
        if (found != null) {
            header = found
            at = found.firstRow
        } else {
            header?.let { rows += it.row(lines[at]) }
            at++
        }
    }
    val columns = header?.columns ?: return null
    return scheduleOf(rows, columns.toSet())
}

private fun scheduleOf(
    rows: List<Map<ScheduleColumn, String>>,
    columns: Set<ScheduleColumn>
): PrintedSchedule? {
    val order = dateOrder(rows.mapNotNull { it[ScheduleColumn.Day] })

    fun day(row: Map<ScheduleColumn, String>) =
        row[ScheduleColumn.Day]?.let { readDate(it, order) ?: firstOfMonth(it) }

    fun Map<ScheduleColumn, String>.money(column: ScheduleColumn) =
        get(column)?.let(::parseMoney)?.minor

    // A total has neither, and a sentence no amounts.
    val listed = rows.filter { row ->
        val isPayment = if (ScheduleColumn.Day in columns) {
            day(row) != null
        } else {
            row[ScheduleColumn.Number]?.visible()?.toIntOrNull() != null
        }
        isPayment && ScheduleColumn.entries.any { it > ScheduleColumn.Day && row.money(it) != null }
    }
    val payments = mutableListOf<PrintedPayment>()
    var opening: Long? = null
    var last: Long? = null
    var unread = 0
    val off = mutableListOf<Int>()
    var isChecked = false
    val hasOthers = ScheduleColumn.Linkage in columns || ScheduleColumn.Fee in columns
    listed.forEach { row ->
        val balance = row.money(ScheduleColumn.Balance)
        val principal = row.money(ScheduleColumn.Principal)
        val interest = row.money(ScheduleColumn.Interest)
        val others =
            (row.money(ScheduleColumn.Linkage) ?: 0L) + (row.money(ScheduleColumn.Fee) ?: 0L)
        val payment = row.money(ScheduleColumn.Payment)
            ?: principal?.let { it + (interest ?: 0L) + others }
        if (balance == null || payment == null || balance < 0 || payment < 0) {
            unread++
            return@forEach
        }
        if (payments.isEmpty() && payment == 0L) {
            // The day the loan was given.
            opening = balance
            last = balance
            return@forEach
        }
        val paidOff = principal ?: (payment - (interest ?: 0L) - others)
        val before = last ?: row.money(ScheduleColumn.Opening) ?: (balance + paidOff)
        if (opening == null) opening = before
        val isWhole = principal != null && interest != null
        val isSum = !isWhole || abs(principal + interest + others - payment) <= ROUNDED_BY
        // What an index adds isn't in the payments.
        val isNext = ScheduleColumn.Linkage in columns ||
            abs(before - paidOff - balance) <= ROUNDED_BY
        if (!isSum || !isNext) off += payments.size + 1
        if (last != null && !hasOthers) isChecked = true
        payments += PrintedPayment(
            day(row),
            payment,
            (interest ?: (payment - paidOff - others)).coerceIn(0L, payment),
            balance
        )
        last = balance
    }
    val days = payments.map { it.day }
    // Two on one day, or out of order, are of several loans, or of pages in the wrong order.
    val isInOrder = days.all { it == null } ||
        days.zipWithNext().all { [one, next] -> one != null && next != null && one < next }
    if (payments.size !in MIN_PAYMENTS..MAX_LOAN_PAYMENTS || !isInOrder) return null
    return PrintedSchedule(
        opening = opening ?: return null,
        payments = payments,
        check = when {
            off.isNotEmpty() -> ScheduleCheck.Off(off.size, off.first())
            isChecked -> ScheduleCheck.AddsUp
            else -> ScheduleCheck.None
        },
        unread = unread
    )
}

private val PERCENT = Regex("(\\d{1,2}(?:\\.\\d+)?) ?%|% ?(\\d{1,2}(?:\\.\\d+)?)")
private val RATE_NUMBER = Regex("\\d{1,2}(?:\\.\\d{1,3}0*)?")

/** `4.25%` or, when it's all there is, `4.25`. One given as prime and so much more isn't known. */
internal fun rateIn(text: String): Int? {
    val shown = text.visible()
    if (LINKED.containsMatchIn(shown) || '+' in shown) return null
    val number = PERCENT.matchEntire(shown)?.let { it.groupValues[1].ifEmpty { it.groupValues[2] } }
        ?: shown.takeIf { RATE_NUMBER.matches(it) } ?: return null
    return typedToRate(number) ?: typedToRate(number.trimEnd('0'))
}

private val COUNT = Regex("(\\d{1,4})(?: ?(?:תשלומים|חודשים|חודש|months?|payments|installments))?")
private val YEARS = Regex("(\\d{1,2})(?: ?(?:שנים|שנה|years?))")

private fun countIn(text: String): Int? {
    val shown = text.visible().lowercase()
    val count = COUNT.matchEntire(shown)?.groupValues?.get(1)?.toInt()
        ?: YEARS.matchEntire(shown)?.groupValues?.get(1)?.toInt()?.times(12)
    return count?.takeIf { it in 1..MAX_LOAN_PAYMENTS }
}

private fun yearsIn(text: String): Int? = text.visible().filter { it.isDigit() }.toIntOrNull()
    ?.times(12)?.takeIf { it in 1..MAX_LOAN_PAYMENTS }

private val LINKED = Regex(
    "(?<!לא )(?<!אינה )צמוד|(?<!\\p{L})[בלה]?מדד(?!\\p{L})|פריים|\\bprime\\b|\\bcpi\\b|\\bvariable\\b|משתנה",
    RegexOption.IGNORE_CASE
)

private val LAST_DIGITS = Regex("(\\d{4})\\D*$")

private fun digitsOf(number: String): String? =
    LAST_DIGITS.find(number.visible())?.groupValues?.get(1)

private val LETTERS = Regex("\\p{L}{2,}")

/** Whether [text] can be what a label of [field] names. */
private fun isValue(field: LoanField, text: String): Boolean = when (field) {
    LoanField.Name -> LETTERS.containsMatchIn(text)

    LoanField.Number -> digitsOf(text) != null && !LETTERS.containsMatchIn(text)

    LoanField.Rate -> rateIn(text) != null || LINKED.containsMatchIn(text)

    LoanField.Count -> countIn(text) != null

    LoanField.Years -> yearsIn(text) != null

    LoanField.FirstDay, LoanField.Day -> readDate(text, DateOrder.DayFirst) != null

    LoanField.Linkage -> LETTERS.containsMatchIn(text)

    LoanField.Balance, LoanField.Payment, LoanField.Borrowed, LoanField.PaidBack,
    LoanField.Total -> parseMoney(text) != null
}

private const val MAX_NAME_CHARS = 60

private typealias LabeledLoan = Labeled<LoanField>

/** [found] has one value for each field, or several of which the best counts. */
private fun loanOf(found: List<Labeled<LoanField>>): ReadLoan {
    fun text(field: LoanField) = found.best(field)

    fun money(field: LoanField) = text(field)?.let(::parseMoney)?.minor?.let(::abs)
    val name = text(LoanField.Name)?.let(::withoutOwners)?.take(MAX_NAME_CHARS)?.trim()
    return ReadLoan(
        name = name,
        lastDigits = text(LoanField.Number)?.let(::digitsOf),
        balance = money(LoanField.Balance),
        yearlyRate = text(LoanField.Rate)?.let(::rateIn),
        payment = money(LoanField.Payment)?.takeIf { it > 0 },
        isLinked = listOf(LoanField.Name, LoanField.Rate, LoanField.Linkage)
            .any { field -> text(field)?.let(LINKED::containsMatchIn) == true },
        borrowed = money(LoanField.Borrowed),
        paidBack = money(LoanField.PaidBack),
        total = money(LoanField.Total),
        count = text(LoanField.Count)?.let(::countIn) ?: text(LoanField.Years)?.let(::yearsIn),
        firstDay = text(LoanField.FirstDay)?.let { readDate(it, DateOrder.DayFirst) }
    )
}

private val TOTAL_LINE =
    Regex("^(?:סה[\"״”'׳]{0,2}כ|סך הכל|סך הכול|total)(?!\\p{L})", RegexOption.IGNORE_CASE)

private class Tracks(val loans: List<ReadLoan>, val total: Long?)

/** A table with a loan or a track in each row. */
private fun Paper.trackTable(): Tracks? {
    fun isHeader(columns: List<LoanField>) = LoanField.Balance in columns &&
        listOf(
            LoanField.Rate,
            LoanField.Payment,
            LoanField.Number,
            LoanField.Name,
            LoanField.Borrowed
        )
            .count { it in columns } >= 2
    val header = lines.indices.firstNotNullOfOrNull { headerAt(it, LOAN_LABELS, ::isHeader) }
        ?: return null
    val loans = mutableListOf<ReadLoan>()
    var total: Long? = null
    for (line in lines.drop(header.firstRow)) {
        val row = header.row(line)
        val values = row.filter { [field, text] -> isValue(field, text) }
        if (line.any { TOTAL_LINE.containsMatchIn(it.text) }) {
            total = values[LoanField.Balance]?.let(::parseMoney)?.minor
            break
        }
        if (LoanField.Balance !in values || values.size < 2) continue
        // A number may be printed where the names are.
        val number = row[LoanField.Name]?.takeIf {
            LoanField.Name !in values && LoanField.Number !in values && digitsOf(it) != null
        }?.let { mapOf(LoanField.Number to it) }.orEmpty()
        loans += loanOf((values + number).map { [field, text] -> Labeled(field, 0, text, 0) })
    }
    return Tracks(loans, total).takeIf { loans.isNotEmpty() }
}

/** Loans one under the other, each with the same labels again. */
private fun blocks(found: List<LabeledLoan>): List<List<LabeledLoan>> {
    val starting = setOf(LoanField.Name, LoanField.Number, LoanField.Balance)
    val blocks = mutableListOf(mutableListOf<LabeledLoan>())
    found.forEach { one ->
        val isAgain = one.field in starting &&
            blocks.last().any { it.field == one.field && it.rank == one.rank } &&
            blocks.last().any { it.field == LoanField.Balance }
        if (isAgain) blocks += mutableListOf<LabeledLoan>()
        blocks.last() += one
    }
    return blocks
}

private val LOAN_WORDS = Regex(
    "(?<!\\p{L})[בלהמש]{0,2}(?:הלוו?אה|הלוו?אות|הלוואתך|משכנת(?:א|אות|ה)|סילוקין)(?!\\p{L})|" +
        "\\b(?:loans?|mortgages?|amorti[sz]ation)\\b",
    RegexOption.IGNORE_CASE
)
private val MORTGAGE_WORDS =
    Regex(
        "(?<!\\p{L})[בלהמש]{0,2}משכנת(?:א|אות|ה)(?!\\p{L})|לדיור|\\bmortgages?\\b",
        RegexOption.IGNORE_CASE
    )
private const val MAX_TITLE_CHARS = 80

/** Whether a heading, and not something a table lists, says it's about a loan. */
private fun Paper.isAboutLoan(): Boolean = lines.any { line ->
    line.size <= 2 &&
        line.any { it.text.length <= MAX_TITLE_CHARS && LOAN_WORDS.containsMatchIn(it.text) }
} || lines.any { line ->
    line.any { cell ->
        val found = LOAN_LABELS.find(cell.text) ?: LOAN_LABELS.startOf(cell.text)?.first
        found != null && LOAN_WORDS.containsMatchIn(cell.text) && found.value != LoanField.Name
    }
}

/** What [paper] says of loans, or null when it isn't a loan's paper as far as it can be told. */
fun readLoans(paper: Paper): ReadLoans? {
    val schedule = paper.schedule()
    val found = paper.labeled(LOAN_LABELS, ::isValue)
    val tracks = if (schedule == null) paper.trackTable() else null
    val own = tracks?.loans ?: if (schedule == null) {
        blocks(found).map(::loanOf)
    } else {
        // Over the table are the loan's own details, and each row of it has amounts of its own.
        listOf(loanOf(found).copy(balance = null, schedule = schedule))
    }
    val isLoan = schedule != null || (paper.isAboutLoan() && own.any { it.isEnough })
    if (!isLoan) return null
    val loans = own.filter { it.schedule != null || it.isEnough }
    val balances = loans.mapNotNull { it.balance }
    val isLinked = paper.texts.any { it.length <= MAX_TITLE_CHARS && LINKED.containsMatchIn(it) }
    val isSchedule = schedule != null
    return ReadLoans(
        kind = when {
            isSchedule -> LoanPaperKind.Schedule
            balances.isNotEmpty() -> LoanPaperKind.Balance
            else -> LoanPaperKind.Terms
        },
        holding = paper.holdingKind(),
        institution = institutionIn(paper.texts),
        day = found.best(LoanField.Day)?.let { readDate(it, DateOrder.DayFirst) }
            ?: DATED.firstDayIn(paper.texts),
        currency = paper.currency(),
        loans = if (loans.size == 1) {
            loans.map { it.copy(isLinked = it.isLinked || isLinked) }
        } else {
            loans
        },
        offBy = tracks?.total?.let { abs(it - balances.sum()) }
    )
}

/** What a payslip or a receipt for one payment has none of, though it may name a loan too. */
private val ReadLoan.isTelling: Boolean
    get() = schedule != null || balance != null ||
        (yearlyRate != null && (borrowed ?: paidBack ?: total) != null)

private val NOT_LOANS = Regex(
    "(?<!\\p{L})(?:תלוש|קבלה)(?!\\p{L})|\\b(?:pay ?slip|pay ?stub|receipt)\\b",
    RegexOption.IGNORE_CASE
)

/** Whether a heading says what else it is, whatever it tells of a loan. */
private fun Paper.isNamedOtherwise(): Boolean =
    lines.any { line -> line.any { it.text.length <= MAX_TITLE_CHARS && it.isOther() } }

private fun PaperCell.isOther() = NOT_LOANS.containsMatchIn(text)

/**
 * Whether [paper] tells what someone owes, which must not be sent anywhere unasked. With [isPart]
 * it's only the start of a page, where naming a loan is enough.
 */
internal fun looksLikeLoan(paper: Paper, isPart: Boolean): Boolean {
    if (isPart) return paper.isAboutLoan()
    if (paper.isNamedOtherwise()) return false
    return readLoans(paper)?.loans.orEmpty().any { it.isTelling }
}

private val ReadLoan.isEnough: Boolean
    get() = balance != null ||
        ((borrowed ?: paidBack ?: total) != null && (count != null || yearlyRate != null))

internal fun Paper.holdingKind(): HoldingKind =
    if (texts.any(MORTGAGE_WORDS::containsMatchIn)) HoldingKind.Mortgage else HoldingKind.Loan

/** The currency of the amounts, when they say one and all the same. */
internal fun Paper.currency(): String? = lines.flatten()
    .mapNotNull { cell -> parseMoney(cell.text)?.currency }.distinct().singleOrNull()

private val DATED = Regex(
    "(?:ליום|לתאריך|\\bas of\\b)[: ]{0,3}(\\d{1,2}[/.-]\\d{1,2}[/.-]\\d{2,4})",
    RegexOption.IGNORE_CASE
)

private fun Regex.firstDayIn(texts: List<String>): LocalDate? = texts.firstNotNullOfOrNull { text ->
    find(text)?.groupValues?.get(1)?.let { readDate(it, DateOrder.DayFirst) }
}
