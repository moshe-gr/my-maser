package com.example.mymaser.finance.paper

import com.example.mymaser.document.PdfCell
import com.example.mymaser.document.UNREADABLE_CELL
import com.example.mymaser.document.cellOf
import com.example.mymaser.document.words
import com.example.mymaser.finance.data.HoldingKind
import com.example.mymaser.finance.domain.MAX_LOAN_PAYMENTS
import com.example.mymaser.finance.domain.typedToRate
import com.example.mymaser.finance.statement.DateOrder
import com.example.mymaser.finance.statement.currencyIn
import com.example.mymaser.finance.statement.dateOrder
import com.example.mymaser.finance.statement.datesIn
import com.example.mymaser.finance.statement.institutionIn
import com.example.mymaser.finance.statement.isDate
import com.example.mymaser.finance.statement.isPrintedAmount
import com.example.mymaser.finance.statement.mayBeTransaction
import com.example.mymaser.finance.statement.parseMoney
import com.example.mymaser.finance.statement.readDate
import com.example.mymaser.finance.statement.visible
import com.example.mymaser.finance.statement.withoutLongNumbers
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import java.time.YearMonth
import java.time.temporal.ChronoUnit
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

/** A payment as a schedule prints it: with its [day], or with its [number] when it has no days. */
data class PrintedPayment(
    val day: LocalDate?,
    val payment: Long,
    val interest: Long,
    val balance: Long,
    val number: Int? = null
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
    val unread: Int,
    /** From one number of a payment to the next, where they have no days. */
    val monthsApart: Int = 1
) {
    /** When [payment] is, where [first] is the day of number 1; null when it can't be told. */
    fun dayOf(payment: PrintedPayment, first: LocalDate?): LocalDate? = payment.day
        ?: payment.number?.let { first?.plusMonths((it - 1L) * monthsApart) }
}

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
    val schedule: PrintedSchedule? = null,
    /** Of the last payment. */
    val lastDay: LocalDate? = null,
    /** When its interest is next set again. */
    val nextRateDay: LocalDate? = null,
    /** What a schedule has of [balance], when that has the interest until its day or a fee in it. */
    val principal: Long? = null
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
    /** What the paper itself says all of the balances come to, if it does. */
    val total: Long? = null,
    /** How many more loans or tracks the paper speaks of, as far as it can be told. */
    val missing: Int = 0,
    /** It has a schedule too, and nothing tells which of [loans] that's of. */
    val hasOtherSchedule: Boolean = false,
    /** It says of one of [loans] that something else is owed too, as on another day. */
    val hasOtherBalances: Boolean = false
)

internal enum class LoanField {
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
    LastDay,
    NextRate,
    Day,
    Linkage,

    /** What an index added to the principal, which isn't in it. */
    LinkageAmount,
    InterestAmount,
    InterestLinkage,
    Fee,
    Arrears,

    /** How many loans or tracks there are. */
    Tracks
}

/** The principal by itself, to which an index may have added more. */
private val PRINCIPAL_BALANCES = labels(
    """
    יתרת קרן, יתרת הקרן, יתרת קרן נוכחית, יתרת קרן לא משוערכת, outstanding principal,
    principal balance, remaining principal, unpaid principal balance, unpaid principal
    """
)
private val PRINCIPAL_KEYS = PRINCIPAL_BALANCES.map(::labelKey).toSet()

/** Whether [title] is of the principal alone. */
internal fun isPrincipalOnly(title: String): Boolean = labelKey(title) in PRINCIPAL_KEYS

/** What only a loan's paper calls a balance; just `יתרה` may be an account's. */
private val LOAN_BALANCES = labels(
    """
    יתרה לסילוק, יתרה לסילוק מוקדם, יתרה לסילוק מלא, יתרת סילוק, סכום לסילוק, סך הכל לסילוק,
    סהכ לסילוק, סהכ יתרה לסילוק, סך הכל יתרה לסילוק, יתרת ההלוואה לסילוק, יתרת הלוואה לסילוק,
    סהכ יתרה, סך הכל יתרה, יתרה כוללת, יתרה לתשלום, יתרה לפירעון, יתרה לפרעון, יתרת הלוואה,
    יתרת ההלוואה, יתרת הלואה, יתרת ההלואה, יתרת הלוואות, יתרת משכנתא, יתרת המשכנתא, יתרת חוב,
    יתרת החוב, יתרת קרן משוערכת, קרן משוערכת, יתרת קרן צמודה, יתרת קרן כולל הצמדה,
    יתרת קרן כולל הפרשי הצמדה, payoff amount, total payoff,
    payoff balance, loan balance, mortgage balance, outstanding balance, remaining balance,
    balance outstanding
    """
)
private val ANY_BALANCES = labels(
    """
    יתרה משוערכת, יתרה, היתרה, יתרה נוכחית, balance, current balance
    """
)

/** Beside any other balance, the principal isn't all that's owed. */
private val BALANCES = LOAN_BALANCES + ANY_BALANCES + PRINCIPAL_BALANCES
private val RATES = labels(
    """
    ריבית, שיעור ריבית, שיעור הריבית, ריבית שנתית, ריבית נומינלית, ריבית נומינלית שנתית,
    שיעור ריבית שנתית, אחוז ריבית, אחוז הריבית, אחוז ריבית כולל, אחוז ריבית לשנה,
    % ריבית, ריבית %, ריבית נוכחית, ריבית מתואמת, שיעורי ריבית, שיעורי הריבית, אחוזי ריבית,
    ריבית בפועל, ריבית נקובה, ריבית שנתית נומינלית, שיעור ריבית נומינלית, שיעור ריבית נוכחי,
    שיעור הריבית הנוכחי, שיעור ריבית נוכחית, רבית, שיעור רבית, שיעור הרבית,
    interest rate, annual interest rate, yearly interest, rate, current interest rate, interest,
    annual rate, apr
    """
)
private val PAYMENTS = labels(
    """
    תשלום חודשי, החזר חודשי, סכום תשלום חודשי, סכום החזר חודשי, תשלום חודשי נוכחי,
    סכום התשלום החודשי, סכום התשלום, תשלום אחרון, גובה תשלום, החזר חודשי נוכחי,
    תשלום קרן וריבית קבוע, תשלום קרן ורבית קבוע, ההחזר החודשי, התשלום החודשי, גובה החזר,
    גובה ההחזר, גובה החזר חודשי, גובה ההחזר החודשי, סכום ההחזר החודשי, סכום ההחזר, סכום החזר,
    החזר חודשי אחרון, תשלום חודשי אחרון, סכום תשלום אחרון, monthly payment, monthly repayment,
    payment amount, monthly installment, regular payment
    """
)

/** Of a file with all of its loans or tracks, and none of them. */
private val MORTGAGE_NUMBERS = labels(
    """
    מספר תיק, מספר משכנתא, מספר חשבון משכנתא, mortgage number, mortgage account number
    """
)
private val NUMBERS = labels(
    """
    מספר הלוואה, מספר ההלוואה, מספר הלואה, מס הלוואה, מס ההלוואה, מס הלואה,
    מספר חשבון הלוואה, מספר תת הלוואה, מס תת הלוואה, תת הלוואה, מספר הלוואה תת הלוואה,
    הלוואה תת הלוואה, מזהה הלוואה, הלוואה מספר, הלוואה מס, הלואה מספר, הלואה מס, loan id,
    loan reference, loan number, loan no, loan account, loan account number
    """
) + MORTGAGE_NUMBERS
private val NAMES = labels(
    """
    מסלול, שם מסלול, שם המסלול, סוג מסלול, סוג המסלול, תיאור מסלול, תיאור המסלול, שם החלק,
    מספר מסלול, מספר חלק, סוג הלוואה, סוג ההלוואה, סוג הלואה, שם הלוואה,
    שם ההלוואה, תיאור הלוואה, מטרת הלוואה, מטרת ההלוואה, הלוואה, חלק, track, loan type,
    type of loan, loan, loan name, loan purpose, part
    """
)

internal val LOAN_LABELS = Labels(
    LoanField.Balance to BALANCES,
    LoanField.Rate to RATES,
    LoanField.Payment to PAYMENTS,
    LoanField.Number to NUMBERS,
    LoanField.Name to NAMES,
    LoanField.Borrowed to labels(
        """
        סכום ההלוואה, סכום הלוואה, סכום ההלואה, סכום הלואה, קרן ההלוואה, קרן הלוואה, סכום המשכנתא,
        סכום משכנתא, סכום ההלוואה המקורי, סכום הלוואה מקורי, סכום מקורי, קרן מקורית, סכום קרן, קרן, loan amount,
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
    LoanField.LastDay to labels(
        """
        תאריך תשלום אחרון, מועד תשלום אחרון, תאריך התשלום האחרון, מועד התשלום האחרון, תאריך סיום,
        מועד סיום, תאריך סיום ההלוואה, מועד סיום ההלוואה, תאריך פירעון סופי, תאריך פרעון סופי,
        מועד פירעון סופי, מועד פרעון סופי, מועד הפירעון הסופי, תאריך גמר, last payment date,
        final payment date, maturity date, end date
        """
    ),
    LoanField.NextRate to labels(
        """
        תאריך שינוי ריבית, מועד שינוי ריבית, תאריך שינוי ריבית הבא, מועד שינוי ריבית הבא,
        מועד שינוי הריבית הבא, מועד עדכון ריבית, מועד עדכון ריבית הבא, תאריך עדכון ריבית,
        תאריך עדכון ריבית הבא, מועד עדכון הריבית הבא, next rate change, next rate change date,
        rate change date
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
    ),
    LoanField.LinkageAmount to labels(
        """
        הפרשי הצמדה, הפרשי הצמדה קרן, הפרשי הצמדת קרן, הפרשי הצמדה על הקרן, הפרשי קרן, הצמדת קרן,
        הצמדה קרן, סכום הצמדה, linkage differences, indexation
        """
    ),
    LoanField.InterestAmount to labels(
        """
        ריבית צבורה, ריבית שנצברה, סכום ריבית, סכום הריבית, accrued interest, interest due
        """
    ),
    LoanField.InterestLinkage to labels(
        """
        הפרשי ריבית, הפרשי הצמדה ריבית, הפרשי הצמדת ריבית, הצמדת ריבית, הצמדה ריבית
        """
    ),
    LoanField.Fee to labels(
        """
        עמלת פירעון מוקדם, עמלת פרעון מוקדם, עמלות פירעון מוקדם, עמלות פרעון מוקדם, עמלת סילוק,
        עמלת סילוק מוקדם, עמלת היוון, עמלה, עמלות, prepayment fee, prepayment penalty, fee, fees
        """
    ),
    LoanField.Arrears to labels(
        """
        פיגורים, פיגור, חוב בפיגור, סכום בפיגור, חוב בפיגורים, arrears, past due
        """
    ),
    LoanField.Tracks to labels(
        """
        מספר מסלולים, מספר הלוואות, מספר חלקים, מספר תתי הלוואות, מספר תתי הלוואה, כמות מסלולים,
        number of loans, number of tracks, number of parts
        """
    )
)

private fun ranksOf(labels: List<String>): Set<Int> =
    labels.mapNotNull { LOAN_LABELS.find(it)?.index }.toSet()

private val PRINCIPAL_RANKS = ranksOf(PRINCIPAL_BALANCES)
private val ANY_BALANCE_RANKS = ranksOf(ANY_BALANCES)
private val MORTGAGE_NUMBER_RANKS = ranksOf(MORTGAGE_NUMBERS)

/** Whether the balance of [rank] is of the principal alone. */
internal fun isOfPrincipal(rank: Int): Boolean = rank in PRINCIPAL_RANKS

/** Whether [number] is the one of a whole mortgage, which may have several loans. */
internal fun isOfWholeMortgage(number: Labeled<LoanField>): Boolean =
    number.rank in MORTGAGE_NUMBER_RANKS

internal enum class ScheduleColumn {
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
        קרן, תשלום קרן, עח קרן, תשלום עח קרן, על חשבון קרן, תשלום על חשבון קרן, החזר קרן,
        סכום קרן, principal, principal payment, principal paid
        """
    ),
    ScheduleColumn.Interest to labels(
        """
        ריבית, תשלום ריבית, עח ריבית, תשלום עח ריבית, על חשבון ריבית, תשלום על חשבון ריבית,
        סכום ריבית, רבית, תשלום רבית, עח רבית, תשלום עח רבית, על חשבון רבית,
        תשלום על חשבון רבית, סכום רבית, interest, interest payment, interest paid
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
        יתרת ההלוואה, יתרה לסילוק, יתרה לפרעון, יתרה לפירעון, יתרה בסוף תקופה,
        balance, ending balance, remaining balance, closing balance, loan balance,
        principal balance, remaining principal, outstanding balance
        """
    )
)

private fun isScheduleHeader(columns: List<ScheduleColumn>): Boolean =
    ScheduleColumn.Balance in columns &&
        (ScheduleColumn.Day in columns || ScheduleColumn.Number in columns) &&
        (ScheduleColumn.Principal in columns || ScheduleColumn.Interest in columns) &&
        listOf(ScheduleColumn.Payment, ScheduleColumn.Principal, ScheduleColumn.Interest)
            .count { it in columns } >= 2

/** A title has at most so many words, and a schedule's titles have at least and at most so many. */
private const val MAX_TITLE_WORDS = 5
private val SCHEDULE_TITLE_WORDS = 4..30

/**
 * The titles of a schedule each in a cell of its own, when some are printed no farther apart than
 * the words of one are. Null unless all of the [line] is titles, and they weren't apart already.
 * A cell that is one stays if it can, though one may begin in a cell and go on in the next.
 */
internal fun withScheduleTitles(line: List<PdfCell>): List<PdfCell>? {
    if (line.any { cell -> cell.text.any(Char::isDigit) }) return null
    if (line.all { SCHEDULE_LABELS.find(it.text) != null }) return null
    val isLeftward = line.any { cell -> cell.text.any { it in 'א'..'ת' } }

    fun <T> List<T>.inOrder() = if (isLeftward) asReversed() else this
    val cells = line.inOrder().map { it.words().inOrder().map(::cellOf) }
    val words = cells.flatten()
    if (words.size !in SCHEDULE_TITLE_WORDS) return null
    // Where each cell that is a title begins, and how many words it has.
    val known = cells.runningFold(0) { at, cell -> at + cell.size }.zip(line.inOrder())
        .zip(cells).filter { [place, _] -> SCHEDULE_LABELS.find(place.second.text) != null }
        .associate { [place, cell] -> place.first to cell.size }

    /** Longest first, as one title may begin with another. */
    fun titlesFrom(at: Int, before: List<ScheduleColumn>, known: Map<Int, Int>): List<IntRange>? {
        if (at == words.size) return emptyList<IntRange>().takeIf { isScheduleHeader(before) }
        val nextKnown = known.keys.filter { it > at }.minOrNull() ?: words.size
        val ends = known[at]?.let { at + it..at + it }
            ?: (minOf(at + MAX_TITLE_WORDS, nextKnown) downTo at + 1)
        return ends.firstNotNullOfOrNull { to ->
            val title = words.subList(at, to).joinToString(" ") { it.text }
            SCHEDULE_LABELS.find(title)?.value?.takeIf { it !in before }
                ?.let { titlesFrom(to, before + it, known) }?.let { listOf(at until to) + it }
        }
    }
    return (titlesFrom(0, emptyList(), known) ?: titlesFrom(0, emptyList(), emptyMap()))
        ?.map { range -> cellOf(words.slice(range).flatMap { it.glyphs }.sortedBy { it.x }) }
        ?.sortedBy { it.left }
}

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

internal typealias ScheduleRow = Map<ScheduleColumn, String>

private fun ScheduleRow.money(column: ScheduleColumn): Long? = get(column)?.let(::parseMoney)?.minor

/** Whether there's an amount that can't be read, rather than words or nothing. */
private fun ScheduleRow.isUnclear(column: ScheduleColumn): Boolean =
    get(column)?.let { parseMoney(it) == null && (isUnreadable(it) || it.any(Char::isDigit)) } ==
        true

private fun ScheduleRow.isTotal(): Boolean = values.any(TOTAL_LINE::containsMatchIn)

/** A table of payments. [read] is null when it isn't one loan's, in order, so it can't be used. */
internal class FoundSchedule(
    val read: PrintedSchedule?,
    /** The order of its days, when they tell. */
    val order: DateOrder?,
    val isLinked: Boolean,
    /** The lines it takes, with its titles. */
    val lines: Set<Int>,
    /** What's printed over it. */
    val heading: String = "",
    val name: String? = null,
    val lastDigits: String? = null,
    /** An index added to its payments, and it's not only that there's a column for it. */
    val hasLinkage: Boolean = isLinked,
    /** One for each of several loans, when all of them can be told apart. [read] is null then. */
    val several: List<LabeledSchedule> = emptyList()
)

/** What tells one loan or track in a table from another. */
private val NAMING = listOf(LoanField.Number, LoanField.Name)

/** By its titles, or by its numbers when those tell more, as titles may be of the first page alone. */
internal fun Paper.findSchedule(): FoundSchedule? {
    val titled = titledSchedule()
    if (titled?.several?.isNotEmpty() == true) return titled
    val proven = provenSchedule(titled?.isLinked == true) ?: return titled
    val payments = proven.read?.payments ?: return titled ?: proven
    val read = titled?.read?.takeIf { it.check !is ScheduleCheck.Off } ?: return proven
    return if (payments.size > read.payments.size) proven else titled
}

/** What titles there are on lines of nothing else, also when they aren't enough to read by. */
private fun Paper.scheduleTitles(): Set<ScheduleColumn> = lines
    .filter { line -> line.none { cell -> cell.text.any(Char::isDigit) } }
    .map { line -> line.mapNotNull { SCHEDULE_LABELS.find(it.text)?.value } }
    .filter { it.size > 1 }.flatten().toSet()

/** [isLinked] when the titles of a part of it already say so. */
private fun Paper.provenSchedule(isLinked: Boolean): FoundSchedule? {
    val proven = provenPayments(lines) ?: return null
    val titles = scheduleTitles()
    val days = proven.rows.mapNotNull { it[ScheduleColumn.Day] }
    val order = dateOrder(days, otherwise = dateOrder(datesIn(texts)))
    // An account's balance may go down for a while too, but not once a month. Days that may be read
    // either way aren't taken for months here, as no title says that it's a schedule.
    if (stepsOfMonths(days, order) * 2 < days.size) return null
    // Still a loan's, though what's left after each payment can't be told.
    val isBefore = ScheduleColumn.Opening in titles && ScheduleColumn.Balance !in titles
    if (!proven.isClear || isBefore) return FoundSchedule(null, order, isLinked, proven.lines)
    val read = scheduleOf(proven.rows, proven.rows.first().keys, order, proven.others)
        ?.takeIf { it.check == ScheduleCheck.AddsUp } ?: return null
    // Its numbers agree now, and an index will change them.
    val changes = isLinked || ScheduleColumn.Linkage in titles
    return FoundSchedule(
        if (changes) read.copy(check = ScheduleCheck.None) else read,
        order,
        isLinked = changes,
        lines = proven.lines,
        heading = headingOver(proven.lines.min())
    )
}

/** How many lines over a table may say what it's of. */
private const val HEADING_LINES = 3

/** What's right over the line [at], up to the rows of what's printed before it. */
private fun Paper.headingOver(at: Int): String = (at - 1 downTo maxOf(0, at - HEADING_LINES))
    .takeWhile { !isRow(it) }.reversed().joinToString(" ") { texts[it] }

/** Whether the line [at] is of a table, or has an amount, so it's no heading. */
internal fun Paper.isRow(at: Int): Boolean = lines[at].size > 2 || lines[at].isTotal() ||
    lines[at].any { isPrintedAmount(it.text) }

/** What's under one printing of a schedule's titles, which each page may have again. */
private class SchedulePart(
    val header: PaperHeader<ScheduleColumn>,
    val from: Int,
    val nameTitles: PaperHeader<LoanField>?,
    val heading: String,
    /** The loan's name and number, when they're printed since the part before. */
    val name: String?,
    val lastDigits: String?
) {
    /** The lines in place and the others that look like payments. */
    val rows = mutableListOf<Int>()
    val shifted = mutableListOf<Int>()
    var total: Int? = null
}

private fun Paper.scheduleParts(): List<SchedulePart> {
    val parts = mutableListOf<SchedulePart>()
    val naming by lazy {
        labeled(LOAN_LABELS, ::isLoanValue).filter { it.field in NAMING }
    }
    var at = 0
    while (at < lines.size) {
        // Printed again on each page, where it may be placed differently.
        val found = headerAt(at, SCHEDULE_LABELS, ::isScheduleHeader)
        if (found != null) {
            val after = parts.lastOrNull()
                ?.let { part -> (part.rows + part.shifted).lastOrNull(::isRow) ?: part.from } ?: -1
            val own = naming.filter { it.line in after + 1 until at }
            parts += SchedulePart(
                header = found,
                from = at,
                nameTitles = headerAt(at, LOAN_LABELS) { titles -> NAMING.any { it in titles } },
                heading = headingOver(at),
                name = own.lastOrNull { it.field == LoanField.Name }?.text?.let(::loanNameIn),
                lastDigits = own.lastOrNull { it.field == LoanField.Number }
                    ?.text?.let(::digitsOf)
            )
            at = found.firstRow
            continue
        }
        parts.lastOrNull()?.let { part ->
            when {
                isInPlace(part.header, at) -> {
                    part.rows += at
                    if (lines[at].isTotal()) part.total = at
                }

                lines[at].isTotal() -> part.total = at

                isShifted(part.header, at) -> part.shifted += at
            }
        }
        at++
    }
    return parts
}

private fun Paper.titledSchedule(): FoundSchedule? {
    val parts = scheduleParts()
    if (parts.isEmpty()) return null
    val columns = parts.last().header.columns.toSet()
    val rowOf = parts.flatMap { part -> part.rows.map { it to part.header.row(lines[it]) } }.toMap()
    val nameOf = parts.flatMap { part ->
        part.rows.map { at ->
            at to
                part.nameTitles?.row(lines[at])?.let { row ->
                    NAMING.firstNotNullOfOrNull(row::get)
                }
        }
    }.toMap()
    val days = rowOf.values.mapNotNull { it[ScheduleColumn.Day] }
    val bySteps = orderBySteps(days)
    val order = dateOrder(days, otherwise = bySteps ?: dateOrder(datesIn(texts)))
    val listed = rowOf.mapValues { it.value.toListed(columns, order) }

    fun paymentsOf(of: List<SchedulePart>) =
        of.flatMap { it.rows }.filter { listed[it] == Listed.Payment }

    fun isReport(of: List<SchedulePart>) = paymentsOf(of).let { payments ->
        isTrackReport(payments.map(rowOf::getValue), payments.map(nameOf::get), order)
    }
    if (isReport(parts)) return null
    // Beside a schedule there may be a report of the tracks with much the same titles.
    val own = parts.filterNot { part ->
        val payments = paymentsOf(listOf(part))
        payments.map(nameOf::get).distinct().size > 1 && isReport(listOf(part))
    }

    fun lostIn(of: List<SchedulePart>) = of.sumOf { part ->
        part.rows.count { listed[it] == Listed.Lost } + part.shifted.size
    }
    if (paymentsOf(own).size + lostIn(own) < MIN_PAYMENTS) return null

    fun read(of: List<SchedulePart>) =
        scheduleOf(paymentsOf(of).map(rowOf::getValue), columns, order, lostIn(of))

    // Each has the same columns, and in those of a loan that isn't linked there's nothing.
    fun isLinked(of: List<SchedulePart>) = paymentsOf(of).any { at ->
        rowOf[at]?.get(ScheduleColumn.Linkage)?.let(::parseMoney)?.minor?.let { it != 0L } == true
    }

    val several = severalOf(own, ::read, ::isLinked)
    return FoundSchedule(
        read = if (several.isEmpty()) read(own) else null,
        order = bySteps,
        isLinked = ScheduleColumn.Linkage in columns,
        lines = own.flatMapTo(mutableSetOf()) { part ->
            val payments = (part.rows.filter { listed[it] != Listed.No } + part.shifted)
            val last = maxOf(payments.maxOrNull() ?: 0, part.header.firstRow - 1)
            // The total is of the payments, when it's right under them.
            (part.from..last) + listOfNotNull(part.total?.takeIf { it == last + 1 })
        },
        heading = own.first().heading,
        name = own.first().name,
        lastDigits = own.first().lastDigits,
        hasLinkage = isLinked(own),
        several = several
    )
}

/**
 * A schedule for each loan, when what's printed over them tells of more than one. Nothing if one of
 * them can't be read, or doesn't add up, as then its payments may be another's.
 */
private fun severalOf(
    parts: List<SchedulePart>,
    read: (List<SchedulePart>) -> PrintedSchedule?,
    isLinked: (List<SchedulePart>) -> Boolean
): List<LabeledSchedule> {
    val groups = mutableListOf<MutableList<SchedulePart>>()
    parts.forEach { part ->
        val last = groups.lastOrNull()?.first()
        // On each page the loan may be named again.
        val isNew = last == null ||
            (part.name != null && part.name != last.name) ||
            (part.lastDigits != null && part.lastDigits != last.lastDigits)
        if (isNew) groups += mutableListOf(part) else groups.last() += part
    }
    if (groups.size < 2) return emptyList()
    val labels = groups.map { it.first().name to it.first().lastDigits }
    if (labels.distinct().size < labels.size || (null to null) in labels) return emptyList()
    return groups.map { group ->
        val schedule = read(group)?.takeIf { it.check !is ScheduleCheck.Off } ?: return emptyList()
        val first = group.first()
        LabeledSchedule(
            schedule,
            first.name,
            first.lastDigits,
            first.heading,
            isLinked = isLinked(group) || isLinked(first.name ?: first.heading)
        )
    }
}

private const val SHORTEST_MONTH = 28L

private fun stepsOfMonths(days: List<String>, order: DateOrder): Int =
    days.mapNotNull { readDate(it, order) }.zipWithNext()
        .count { [one, next] -> next >= one.plusDays(SHORTEST_MONTH) }

/**
 * The order by which payments are at least a month apart. Paid on one of the first days of a month,
 * as most are, each may be read either way, and the wrong one gives days right after each other.
 */
private fun orderBySteps(days: List<String>): DateOrder? {
    val dayFirst = stepsOfMonths(days, DateOrder.DayFirst)
    val monthFirst = stepsOfMonths(days, DateOrder.MonthFirst)
    return when {
        dayFirst > monthFirst -> DateOrder.DayFirst
        monthFirst > dayFirst -> DateOrder.MonthFirst
        else -> null
    }
}

/**
 * Whether these [rows] are a loan's tracks rather than its payments, as a balance report may have
 * the same titles: more than half of the [names] are of different ones, or in place of what was
 * paid of the interest there are different rates, and nothing goes from one row to the next.
 */
private fun isTrackReport(
    rows: List<ScheduleRow>,
    names: List<String?>,
    order: DateOrder
): Boolean {
    if (rows.isNotEmpty() && null !in names) return names.distinct().size * 2 > rows.size
    val rates = rows.mapNotNull { it[ScheduleColumn.Interest] }
    val areRates = rates.distinct().size > 1 && rates.all { '%' in it || isLinked(it) }
    if (!areRates) return false
    val followed = rows.zipWithNext().count { [one, next] ->
        val before = one.money(ScheduleColumn.Balance)
        val after = next.money(ScheduleColumn.Balance)
        val principal = next.money(ScheduleColumn.Principal)
        before != null && after != null && principal != null &&
            abs(before - principal - after) <= ROUNDED_BY
    }
    val monthly = stepsOfMonths(rows.mapNotNull { it[ScheduleColumn.Day] }, order)
    return maxOf(followed, monthly) * 2 < rows.size
}

private fun ScheduleRow.day(order: DateOrder): LocalDate? =
    get(ScheduleColumn.Day)?.let { readDate(it, order) ?: firstOfMonth(it) }

private fun ScheduleRow.number(): Int? = get(ScheduleColumn.Number)?.visible()?.toIntOrNull()

/** What a line under a schedule's titles is. */
private enum class Listed {
    Payment,

    /** A payment whose day or number can't be read. */
    Lost,

    /** A total has neither, and a sentence no amounts. */
    No
}

private fun ScheduleRow.toListed(columns: Set<ScheduleColumn>, order: DateOrder): Listed {
    val hasAmounts = ScheduleColumn.entries.any {
        it > ScheduleColumn.Day && (money(it) != null || get(it)?.let(::isUnreadable) == true)
    }
    if (!hasAmounts) return Listed.No
    val isDated = ScheduleColumn.Day in columns
    if ((if (isDated) day(order) else number()) != null) return Listed.Payment
    val printed = get(if (isDated) ScheduleColumn.Day else ScheduleColumn.Number).orEmpty()
    // The year alone is of what the year comes to.
    val isLost = isUnreadable(printed) ||
        (printed.any(Char::isDigit) && (!isDated || printed.any { it in "/.-" }))
    return if (isLost && !isTotal()) Listed.Lost else Listed.No
}

/** Null when [rows] can't be the payments of one loan. [lost] are those left out of them. */
private fun scheduleOf(
    rows: List<ScheduleRow>,
    columns: Set<ScheduleColumn>,
    order: DateOrder,
    lost: Int
): PrintedSchedule? {
    val payments = mutableListOf<PrintedPayment>()
    var opening: Long? = null
    var last: Long? = null
    var unread = lost
    val off = mutableListOf<Int>()
    var isChecked = false
    val hasOthers = ScheduleColumn.Linkage in columns || ScheduleColumn.Fee in columns
    rows.forEach { row ->
        val balance = row.money(ScheduleColumn.Balance)
        val principal = row.money(ScheduleColumn.Principal)
        val interest = row.money(ScheduleColumn.Interest)
        val others =
            (row.money(ScheduleColumn.Linkage) ?: 0L) + (row.money(ScheduleColumn.Fee) ?: 0L)
        val printed = row.money(ScheduleColumn.Payment)
        // A part that's there and can't be read is missing from their sum.
        val isUnclear = if (printed == null) {
            PARTS.any(row::isUnclear)
        } else {
            principal == null && row[ScheduleColumn.Interest]?.let(::isUnreadable) == true
        }
        val payment = printed ?: principal?.let { it + (interest ?: 0L) + others }
        if (balance == null || payment == null || balance < 0 || payment < 0 || isUnclear) {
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
            row.day(order),
            payment,
            (interest ?: (payment - paidOff - others)).coerceIn(0L, payment),
            balance,
            number = if (ScheduleColumn.Day in columns) null else row.number()
        )
        last = balance
    }
    // Two on one day, or out of order, are of several loans, or of pages in the wrong order.
    val isInOrder = payments.zipWithNext().all { [one, next] ->
        if (one.day != null && next.day != null) {
            one.day < next.day
        } else {
            one.number != null && next.number != null && one.number < next.number
        }
    }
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

private val PARTS = listOf(ScheduleColumn.Interest, ScheduleColumn.Linkage, ScheduleColumn.Fee)

private val PERCENT = Regex("(\\d{1,2}(?:\\.\\d+)?) ?%|% ?(\\d{1,2}(?:\\.\\d+)?)")
private val RATE_NUMBER = Regex("\\d{1,2}(?:\\.\\d+)?")

/** Thousandths of a percent are all that's kept. */
private const val RATE_DECIMALS = 3

/** `4.25%` or, when it's all there is, `4.25`. One given as prime and so much more isn't known. */
internal fun rateIn(text: String): Int? {
    val shown = text.visible()
    if (isLinked(shown) || '+' in shown) return null
    val number = PERCENT.matchEntire(shown)?.let { it.groupValues[1].ifEmpty { it.groupValues[2] } }
        ?: shown.takeIf { RATE_NUMBER.matches(it) } ?: return null
    val rate = BigDecimal(number)
    // Under one and with so many digits, it may be a part of one, as 0.0425 is of 4.25%.
    if (rate < BigDecimal.ONE && rate.stripTrailingZeros().scale() > RATE_DECIMALS) return null
    return typedToRate(rate.setScale(RATE_DECIMALS, RoundingMode.HALF_UP).toPlainString())
}

private val COUNT = Regex("(\\d{1,4})(?: ?(?:תשלומים|חודשים|חודש|months?|payments|installments))?")
private val YEARS =
    Regex("(\\d{1,2}(?:\\.\\d{1,2})?)(?: ?(?:שנים|שנה|years?))?", RegexOption.IGNORE_CASE)
private val MONTHS_IN_YEAR = BigDecimal(12)

private fun countIn(text: String): Int? {
    val shown = text.visible().lowercase()
    val count = COUNT.matchEntire(shown)?.groupValues?.get(1)?.toInt()
        ?: shown.takeIf { it.any(Char::isLetter) }?.let(::yearsIn)
    return count?.takeIf { it in 1..MAX_LOAN_PAYMENTS }
}

/** `7.5` is 90 months, and a number that's no whole number of them isn't how long a loan is. */
private fun yearsIn(text: String): Int? {
    val years = YEARS.matchEntire(text.visible())?.groupValues?.get(1) ?: return null
    val months = (BigDecimal(years) * MONTHS_IN_YEAR).stripTrailingZeros()
    return months.takeIf { it.scale() <= 0 }?.toInt()?.takeIf { it in 1..MAX_LOAN_PAYMENTS }
}

private val LINKED = Regex(
    "צמוד|(?<!\\p{L})[בלה]?מדד(?!\\p{L})|פריים|\\bprime\\b|\\bcpi\\b|\\bvariable\\b|משתנה",
    RegexOption.IGNORE_CASE
)

private val NOT_LINKED = Regex(
    "(?<!\\p{L})(?:לא|ש?אינ[הוםן]|בלתי|ללא)[ \\-־–](?:צמוד\\p{L}*|הצמדה|משתנה)(?: ?[בל]?ה?מדד)?|" +
        "\\bnot (?:linked|indexed) to [^,.;]*|\\b(?:not|non)[ -]variable\\b",
    RegexOption.IGNORE_CASE
)

/** Whether [text] says that a loan goes by an index or the prime rate. */
private fun isLinked(text: String): Boolean = LINKED.containsMatchIn(text.replace(NOT_LINKED, ""))

private val LAST_DIGITS = Regex("(\\d{4})[^\\d?]*$")

internal fun digitsOf(number: String): String? =
    LAST_DIGITS.find(number.visible())?.groupValues?.get(1)

internal val WORD_LETTERS = Regex("\\p{L}{2,}")

/** `חלק 2`, with its number in a cell of its own. */
private val PART_NUMBER = Regex("\\d{1,2}")

/** Whether [text] can be what a label of [field] names. */
internal fun isLoanValue(field: LoanField, text: String): Boolean = when (field) {
    LoanField.Name -> WORD_LETTERS.containsMatchIn(text) || PART_NUMBER.matches(text.visible())

    LoanField.Number -> digitsOf(text) != null && !WORD_LETTERS.containsMatchIn(text)

    LoanField.Rate -> rateIn(text) != null || isLinked(text)

    LoanField.Count -> countIn(text) != null

    LoanField.Years -> yearsIn(text) != null

    LoanField.Tracks -> countIn(text) != null

    LoanField.FirstDay, LoanField.LastDay, LoanField.NextRate, LoanField.Day -> isDate(text)

    LoanField.Linkage -> WORD_LETTERS.containsMatchIn(text)

    // One that can't be read still tells that the principal isn't all that's owed.
    LoanField.LinkageAmount -> parseMoney(text) != null || isUnreadable(text)

    LoanField.Balance, LoanField.Payment, LoanField.Borrowed, LoanField.PaidBack,
    LoanField.Total, LoanField.InterestAmount, LoanField.InterestLinkage, LoanField.Fee,
    LoanField.Arrears -> parseMoney(text) != null
}

private const val MAX_NAME_CHARS = 60

private typealias LabeledLoan = Labeled<LoanField>

internal fun loanNameIn(text: String): String = withoutLongNumbers(text).take(MAX_NAME_CHARS).trim()

/** [found] has one value for each field, or several of which the best counts. */
internal fun loanOf(found: List<LabeledLoan>, order: DateOrder): ReadLoan {
    fun text(field: LoanField) = found.best(field)

    fun money(field: LoanField) = text(field)?.let(::parseMoney)?.minor?.let(::abs)
    val balance = found.filter { it.field == LoanField.Balance }.minByOrNull { it.rank }
    val values = found.map { it.field }.distinct()
        .mapNotNull { field -> text(field)?.let { field to it } }.toMap()
    val owed = owedBy(values, isPrincipal = balance != null && isOfPrincipal(balance.rank))
    return ReadLoan(
        name = text(LoanField.Name)?.let(::loanNameIn),
        lastDigits = text(LoanField.Number)?.let(::digitsOf),
        balance = owed?.all,
        principal = owed?.principal,
        yearlyRate = text(LoanField.Rate)?.let(::rateIn),
        payment = money(LoanField.Payment)?.takeIf { it > 0 },
        isLinked = listOf(LoanField.Name, LoanField.Rate, LoanField.Linkage)
            .any { field -> text(field)?.let(::isLinked) == true },
        borrowed = money(LoanField.Borrowed),
        paidBack = money(LoanField.PaidBack),
        total = money(LoanField.Total),
        count = text(LoanField.Count)?.let(::countIn) ?: text(LoanField.Years)?.let(::yearsIn),
        firstDay = text(LoanField.FirstDay)?.let { readDate(it, order) },
        lastDay = text(LoanField.LastDay)?.let { readDate(it, order) },
        nextRateDay = text(LoanField.NextRate)?.let { readDate(it, order) }
    )
}

/** One part in so many of what's owed may be interest and what an index added. */
private const val ADDED_WITHIN = 4

/** Whether one of them may be the principal of what's owed in all, which is the other. */
internal fun isAboutAsMuch(one: Long, other: Long): Boolean =
    abs(one - other) <= maxOf(one, other) / ADDED_WITHIN

/** In a list, a balance far from the principal that doesn't say what it's of may be an account's. */
private fun List<LabeledLoan>.withoutAccounts(): List<LabeledLoan> {
    fun amount(one: LabeledLoan) = parseMoney(one.text)?.minor?.let(::abs)
    val balances = filter { it.field == LoanField.Balance }
    val principal = balances.firstOrNull { isOfPrincipal(it.rank) }?.let(::amount) ?: return this
    return this - balances.filter { one ->
        one.rank in ANY_BALANCE_RANKS && amount(one)?.let { isAboutAsMuch(it, principal) } != true
    }.toSet()
}

private val TOTAL_LINE =
    Regex("^(?:סה[\"״”'׳]{0,2}כ|סך הכל|סך הכול|total)(?!\\p{L})", RegexOption.IGNORE_CASE)

internal fun PaperLine.isTotal(): Boolean = any { TOTAL_LINE.containsMatchIn(it.text) }

/** Loans one under the other, each with the same labels again. */
private fun blocks(found: List<LabeledLoan>): List<List<LabeledLoan>> {
    val starting = setOf(LoanField.Name, LoanField.Number, LoanField.Balance)
    val blocks = mutableListOf(mutableListOf<LabeledLoan>())
    found.forEach { one ->
        val isAgain = one.field in starting &&
            blocks.last().any { it.isSameLabelAs(one) } &&
            blocks.last().any { it.field == LoanField.Balance }
        if (isAgain) blocks += mutableListOf<LabeledLoan>()
        blocks.last() += one
    }
    // Printed again on the next page, they're of a loan that's here already.
    val loans = mutableListOf<MutableList<LabeledLoan>>()
    blocks.forEach { block ->
        val same = loans.firstOrNull { loan -> isOneLoan(loan, block, starting) }
        if (same != null) same += block else loans += block
    }
    return loans
}

private fun LabeledLoan.isSameLabelAs(other: LabeledLoan) =
    field == other.field && rank == other.rank

/** What it says, however it's printed: a sentence may have a currency after the same amount. */
private fun LabeledLoan.value(): Any = when (field) {
    LoanField.Balance, LoanField.Payment, LoanField.Borrowed, LoanField.PaidBack,
    LoanField.Total -> parseMoney(text)?.minor?.let(::abs)

    LoanField.Rate -> rateIn(text)

    LoanField.Count -> countIn(text)

    else -> null
} ?: text

/** Whether both say the same of one of the [telling] fields, and nothing else of any other. */
private fun isOneLoan(
    one: List<LabeledLoan>,
    other: List<LabeledLoan>,
    telling: Set<LoanField>
): Boolean {
    val pairs = one.flatMap { a -> other.filter { a.isSameLabelAs(it) }.map { a to it } }
    return pairs.any { [a, b] -> a.field in telling && a.value() == b.value() } &&
        pairs.all { [a, b] -> a.value() == b.value() }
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
        // Asked first, as finding a label takes longer.
        if (!LOAN_WORDS.containsMatchIn(cell.text)) return@any false
        val found = LOAN_LABELS.find(cell.text) ?: LOAN_LABELS.startOf(cell.text)?.first
        found != null && found.value != LoanField.Name
    }
}

/** What a paper of a loan speaks of, and one of a gift to a loan fund doesn't. */
private val LOAN_TERMS = Regex(
    "(?<!\\p{L})[בלהומש]{0,2}(?:רי?בית|פי?רעון|סילוק|סילוקין)(?!\\p{L})|" +
        "\\b(?:interest|apr|amorti[sz]ation|payoff)\\b",
    RegexOption.IGNORE_CASE
)

/** What a loan fund says of itself, also on a receipt for a gift to it. */
private val INTEREST_FREE = Regex(
    "(?<!\\p{L})(?:ללא|בלי) (?:כל )?רי?בית(?!\\p{L})|" +
        "\\b(?:interest[ -]free|(?:without|no|zero)[ -]interest)\\b",
    RegexOption.IGNORE_CASE
)

/** A receipt for a gift may have the loan fund's name over its own title. */
private val DONATION_TITLE = Regex(
    "(?<!\\p{L})(?:קבלה (?:על|עבור|בגין) ה?תרומ(?:ה|תך|תכם)|תודה (?:רבה )?על ה?תרומ(?:ה|תך|תכם))" +
        "(?!\\p{L})|\\bdonation receipt\\b|" +
        "\\b(?:receipt|thank you) for (?:your |a )?(?:\\w+ )?(?:donation|gift|contribution)\\b",
    RegexOption.IGNORE_CASE
)

/** `קבלה מס' 1234`, which is nothing but the title of a receipt. */
private val RECEIPT_TITLE = Regex(
    "(?:קבלה|receipt)(?:(?: (?:מס['׳]?|מספר|no\\.?|number))? ?[:#]? ?\\d+)?",
    RegexOption.IGNORE_CASE
)

/** Whether it's surely about a loan, though not all it says of it may be understood. */
internal fun Paper.isLoanPaper(): Boolean = !isNamedOtherwise() && lines.none { line ->
    line.any { it.isTitle(DONATION_TITLE) } ||
        (line.size <= 2 && line.any { RECEIPT_TITLE.matches(it.text.trim()) })
} && isAboutLoan() &&
    texts.any { LOAN_TERMS.containsMatchIn(it.replace(INTEREST_FREE, "")) }

/** What a page that sums up a loan says of it, at least so many of them. */
private val TELLING_FIELDS = setOf(
    LoanField.Balance,
    LoanField.Rate,
    LoanField.Payment,
    LoanField.Borrowed,
    LoanField.PaidBack,
    LoanField.Count
)
private const val MIN_TELLING_FIELDS = 2

/**
 * The pages of a PDF's [cells] that most likely sum up what's owed, the likeliest first. A page of
 * a schedule says it of a single payment, and one of explanations names amounts and has none.
 */
internal fun loanPages(cells: List<PdfCell>): List<Int> = cells.groupBy { it.page }
    .mapNotNull { [page, on] ->
        val paper = paperOf(on)
        val fields = paper.tellingFields()
        (page to fields).takeIf { fields >= MIN_TELLING_FIELDS && !paper.hasSchedule() }
    }.sortedWith(compareByDescending<Pair<Int, Int>> { it.second }.thenBy { it.first })
    .map { it.first }

private fun Paper.tellingFields(): Int {
    val texts = lines.flatten().map { it.text }
    if (texts.none { text -> parseMoney(text)?.minor?.let { it != 0L } == true }) return 0
    return texts.mapNotNull { text ->
        val found = LOAN_LABELS.find(text)
            ?: text.takeIf { it.any(Char::isDigit) }?.let { LOAN_LABELS.startOf(it)?.first }
        found?.value
    }.filter { it in TELLING_FIELDS }.distinct().size
}

/** The order of the days that labels name; when nothing tells, only Hebrew has the day first. */
private fun Paper.dayOrder(ofSchedule: DateOrder?): DateOrder = dateOrder(
    datesIn(texts),
    otherwise = ofSchedule ?: if (hasHebrew) DateOrder.DayFirst else DateOrder.Unclear
)

/** Far more tracks than a mortgage has, so they're the rows of something else. */
private const val MAX_LOANS = 30

/** What [paper] says of loans, or null when it isn't a loan's paper as far as it can be told. */
fun readLoans(paper: Paper): ReadLoans? = paper.findLoans()?.takeIf { it.loans.size <= MAX_LOANS }

/** Whether it has a loan's payments, also when they can't be read. */
internal fun Paper.hasSchedule(): Boolean = schedule != null

/** The same by its titles, and not by its numbers alone. */
internal fun Paper.hasTitledSchedule(): Boolean = titledSchedule() != null

/** As many as there are, which may be more than can be loans. */
internal fun Paper.findLoans(): ReadLoans? = loans

/** The loans of a paper with these [payments], if it has a schedule. */
internal fun Paper.loansWith(payments: FoundSchedule?): ReadLoans? {
    val schedule = payments?.read
    val several = payments?.several.orEmpty()
    if (schedule == null && several.isEmpty() && !isAboutLoan()) return null
    val order = dayOrder(payments?.order)
    val found = labeled(LOAN_LABELS, ::isLoanValue).let { labeled ->
        // The heading of a letter begins with the loan too, and isn't its name.
        val named = labeled.filterNot {
            it.field == LoanField.Name && GIVEN.containsMatchIn(it.text)
        }
        if (payments == null) named + termsInLetter(named) else named
    }
    // The rows of a schedule that can't be read are payments all the same, and not loans.
    val beside = without(payments?.lines.orEmpty())
    val numbers = if (beside === this) found else beside.labeled(LOAN_LABELS, ::isLoanValue)
    val tracks = beside.trackTables(order, numbers.filter { it.field == LoanField.Number })
        // A schedule says all there is of its own loan, so beside it only balances count.
        ?.takeIf { payments == null || it.loans.any { loan -> loan.balance != null } }
    val scheduled = several.ifEmpty {
        listOfNotNull(
            schedule?.let { read ->
                LabeledSchedule(
                    read,
                    payments.name,
                    payments.lastDigits,
                    payments.heading,
                    // What the paper says of others isn't of this one.
                    isLinked = payments.hasLinkage ||
                        isLinked(payments.name ?: payments.heading)
                )
            }
        )
    }
    val [ofTracks, isLeftOver] = tracks?.loans.orEmpty().withSchedules(scheduled)
    val loans = when {
        tracks != null -> ofTracks.takeIf { loans -> loans.any { it.isEnough } }.orEmpty()

        several.isNotEmpty() -> several.map { one ->
            ReadLoan(one.name, one.lastDigits, isLinked = one.isLinked, schedule = one.read)
        }

        // Over the table are the loan's own details, and each row of it has amounts of its own.
        schedule != null -> listOf(
            loanOf(found, order).copy(balance = null, principal = null, schedule = schedule)
        )

        else -> blocks(found).map { loanOf(it.withoutAccounts(), order) }.filter { it.isEnough }
    }
    if (loans.isEmpty()) return null
    val isLinked = payments?.isLinked == true ||
        texts.any { it.length <= MAX_TITLE_CHARS && isLinked(it) }
    return ReadLoans(
        kind = when {
            loans.any { it.schedule != null } -> LoanPaperKind.Schedule
            tracks != null || loans.any { it.balance != null } -> LoanPaperKind.Balance
            else -> LoanPaperKind.Terms
        },
        holding = holdingKind(),
        institution = institutionIn(texts),
        day = tracks?.day ?: found.best(LoanField.Day)?.let { readDate(it, order) }
            ?: DATED.firstDayIn(texts, order),
        currency = currency(),
        loans = if (loans.size == 1) {
            loans.map { it.copy(isLinked = it.isLinked || isLinked) }
        } else {
            loans
        },
        total = tracks?.total,
        missing = maxOf(missingBeside(loans, found), tracks?.missing ?: 0),
        hasOtherSchedule = tracks != null && payments != null &&
            (isLeftOver || scheduled.isEmpty()),
        hasOtherBalances = tracks?.hasOtherBalances == true
    )
}

/** How many loans the paper counts or numbers that aren't among [loans]. */
private fun missingBeside(loans: List<ReadLoan>, found: List<LabeledLoan>): Int {
    val counted = found.best(LoanField.Tracks)?.let(::countIn) ?: 0
    // Where one has no number, any of these may be its.
    val known = loans.map { it.lastDigits }
    val numbered = if (null in known) {
        0
    } else {
        found.filter { it.field == LoanField.Number && !isOfWholeMortgage(it) }
            .mapNotNull { digitsOf(it.text) }.distinct().count { it !in known }
    }
    return maxOf(counted - loans.size, numbered, 0)
}

private enum class TermsColumn {
    Part,
    Count,
    FirstDay,
    LastDay,
    Often,
    First
}

/** Of the table in a bank's letter with a line for the principal and one for the interest. */
private val TERMS_LABELS = Labels(
    TermsColumn.Part to labels("תנאי הפרעון, תנאי הפירעון, תנאי פרעון, תנאי פירעון"),
    TermsColumn.Count to labels("מספר תשלומים, מספר התשלומים, מס תשלומים"),
    TermsColumn.FirstDay to labels("מועד תשלום ראשון, תאריך תשלום ראשון"),
    TermsColumn.LastDay to labels("מועד תשלום אחרון, תאריך תשלום אחרון"),
    TermsColumn.Often to labels("תדירות"),
    TermsColumn.First to labels("סכום תשלום ראשון")
)
private const val TERMS_LINES = 6

/** How often equal payments are made, when it's once a month. */
private val MONTHLY =
    Regex("(?:(?:כל|מדי|פעם ב) ?)?חודש(?:י|ית)?|monthly|every month", RegexOption.IGNORE_CASE)

/** Whether [row] is of payments, though how many may be unreadable, and not what's under the table. */
private fun isRepayment(row: Map<TermsColumn, String>): Boolean {
    val count = row[TermsColumn.Count].orEmpty()
    return countIn(count) != null || UNREADABLE_CELL in count ||
        listOf(TermsColumn.FirstDay, TermsColumn.LastDay).any { row[it]?.let(::isDate) == true }
}

/**
 * Whether [row] of the terms is of [count] payments once a month, as no others can be worked out.
 * The last of them may be a few days off, and so in the next month.
 */
private fun Paper.isMonthly(row: Map<TermsColumn, String>, count: Int): Boolean {
    val order = dayOrder(ofSchedule = null)
    val [first, last] = listOf(TermsColumn.FirstDay, TermsColumn.LastDay).map { column ->
        row[column]?.let { readDate(it, order) }?.let(YearMonth::from)
    }
    val often = row[TermsColumn.Often]?.trim().orEmpty()
    val isSaid = MONTHLY.matches(often)
    // Another time than a month goes before what the days look like.
    if (!isSaid && often.any(Char::isLetterOrDigit) && UNREADABLE_CELL !in often) return false
    if (first == null || last == null) {
        // A letter may say neither, as once a month is what's usual, but not have one unreadable.
        return isSaid || (often.isEmpty() && row[TermsColumn.LastDay].isNullOrBlank())
    }
    val off = abs(ChronoUnit.MONTHS.between(first, last) - (count - 1))
    return off == 0L || (off == 1L && isSaid)
}

/** `בסך 12,000.00`, on the line that says a loan was given or on the one after it. */
private val GIVEN = Regex("העמדנו|הועמד|העמדת|ניתנה|קיבלת")
private val SUM_OF = Regex(
    "(?:^|\\s)(?:בסך|על סך|בסכום)(?: של)? ([₪$€£]? ?\\d+(?:,\\d{3})*(?:\\.\\d{1,2})?)" +
        "(?!\\d|[,.]\\d| ?(?:%|תשלומים|חודשים|שנים))"
)

/** Right before a sum, that it's not the one that was lent. */
private val OTHER_SUM = Regex(
    "(?<!\\p{L})[ובלהמש]{0,3}(?:עמל(?:ה|ת|ות)|החזר(?:ים|י)?|תשלו(?:ם|מים|מי)|רי?בית)(?!\\p{L})"
)
private const val WORDS_BEFORE_SUM = 4
private val CLAUSE_END = Regex("[.,;:](?:\\s|$)")

/** `קבועה 6.0000`, under a title that says it's the interest. */
private val FIXED_RATE = Regex("^(?:ריבית )?קבועה (\\d{1,2}\\.\\d{1,4})(?![\\d,.])")
private val RATE_TITLE = Regex("(?:אחוז|שיעור) ה?רי?בית")

/**
 * The sums that the line [at] says were lent, as they're printed. What they're of may be at the end
 * of the line before.
 */
private fun List<String>.sumsOn(at: Int): List<String> {
    val text = this[at]
    return SUM_OF.findAll(text).filterNot { sum ->
        val before = "${getOrNull(at - 1).orEmpty()} ${text.take(sum.range.first)}"
            .replace(INTEREST_FREE, "").split(CLAUSE_END).last()
        before.split(' ').filter { it.isNotEmpty() }.takeLast(WORDS_BEFORE_SUM)
            .any(OTHER_SUM::containsMatchIn)
    }.map { it.groupValues[1] }.toList()
}

/**
 * What a bank's letter says of a new loan in sentences and small tables, beside its [labeled].
 * Nothing when it's of several loans, as a sentence doesn't tell which it's about.
 */
private fun Paper.termsInLetter(labeled: List<LabeledLoan>): List<LabeledLoan> {
    if (blocks(labeled).size > 1) return emptyList()
    val read = lines.map { line ->
        (if (isPrinted && hasHebrew) line.asReversed() else line).joinToString(" ") { it.text }
    }
    return buildList {
        fun add(field: LoanField, text: String?, line: Int) {
            if (text != null && labeled.none { it.field == field } && isLoanValue(field, text)) {
                add(Labeled(field, 0, text, line))
            }
        }
        val given = read.indices.filter { GIVEN.containsMatchIn(read[it]) }
            .filter { LOAN_WORDS.containsMatchIn(read[it]) }
            .flatMap { at -> listOf(at, at + 1).filter { it in read.indices } }
        val sums = given.flatMap { at -> read.sumsOn(at).map { at to it } }
        // Two loans, or a part of one, aren't told apart here.
        if (sums.distinctBy { parseMoney(it.second)?.minor }.size == 1) {
            add(LoanField.Borrowed, sums.first().second, sums.first().first)
        }
        val rates = read.mapIndexedNotNull { at, text ->
            val rate = FIXED_RATE.find(text)?.groupValues?.get(1) ?: return@mapIndexedNotNull null
            val isUnderTitle = (maxOf(at - TERMS_LINES, 0) until at)
                .any { RATE_TITLE.containsMatchIn(read[it]) }
            (at to rate).takeIf { isUnderTitle }
        }
        if (rates.distinctBy { rateIn(it.second) }.size == 1) {
            add(LoanField.Rate, rates.first().second, rates.first().first)
        }
        val header = lines.indices.firstNotNullOfOrNull { at ->
            headerAt(at, TERMS_LABELS) { TermsColumn.Count in it && TermsColumn.FirstDay in it }
        } ?: return@buildList
        val rows = (header.firstRow until minOf(header.firstRow + TERMS_LINES, lines.size))
            .filter { isInPlace(header, it) }.map { header.row(lines[it]) }
            .filter(::isRepayment)
        // With other times for the interest than for the principal, the payments aren't equal.
        val [count, day] = listOf(TermsColumn.Count, TermsColumn.FirstDay).map { column ->
            rows.map { it[column] }.distinct().singleOrNull()
        }
        val isMonthly = rows.all { row ->
            row[TermsColumn.Count]?.let(::countIn)?.let { isMonthly(row, it) } == true
        }
        if (count != null && day != null && isMonthly) {
            add(LoanField.Count, count, header.firstRow)
            add(LoanField.FirstDay, day, header.firstRow)
        }
    }
}

/** What a payslip or a receipt for one payment has none of, though it may name a loan too. */
private val ReadLoan.isTelling: Boolean
    get() = schedule != null || balance != null ||
        (yearlyRate != null && (borrowed ?: paidBack ?: total) != null) ||
        // A gift to a loan fund may have a sum and one payment too, or say how many it's paid in.
        (count != null && (borrowed != null || (paidBack != null && count > 1)))

private val NOT_LOANS = Regex(
    "(?<!\\p{L})(?:תלוש|קבלה)(?!\\p{L})|\\b(?:pay ?slip|pay ?stub|receipt)\\b",
    RegexOption.IGNORE_CASE
)

private const val MAX_WORDS_BEFORE = 3
private val IN_SENTENCE = Regex(
    "\\b(?:on|in|with|upon|until|after|not)\\b|" +
        "(?<!\\p{L})(?:על|עם|עד|לאחר|אחרי|לא|אין|אינ[הוםן])(?!\\p{L})",
    RegexOption.IGNORE_CASE
)

/** Whether its title says what else it is. What names a loan first may still speak of a receipt. */
private fun Paper.isNamedOtherwise(): Boolean {
    val naming =
        lines.indexOfFirst { line -> line.any { LOAN_WORDS.containsMatchIn(it.text) } }
    return lines.take(if (naming < 0) lines.size else naming + 1)
        .any { line -> line.any { it.isTitle(NOT_LOANS) } }
}

/** Whether it's a title that [names] what the paper is, and not a sentence that speaks of one. */
private fun PaperCell.isTitle(names: Regex): Boolean {
    val name = names.find(text) ?: return false
    val before = text.take(name.range.first)
    return text.length <= MAX_TITLE_CHARS && !IN_SENTENCE.containsMatchIn(before) &&
        before.split(' ').count { it.isNotEmpty() } <= MAX_WORDS_BEFORE
}

/**
 * Whether [paper] tells what someone owes, which must not be sent anywhere unasked. With [isPart]
 * it's only the start of a page, where naming a loan is enough.
 */
internal fun looksLikeLoan(paper: Paper, isPart: Boolean): Boolean {
    if (isPart) return paper.isAboutLoan()
    if (paper.isNamedOtherwise()) return false
    return paper.hasSchedule() || paper.isLoanPaper() ||
        paper.findLoans()?.loans.orEmpty().any { it.isTelling }
}

private val ReadLoan.isEnough: Boolean
    get() = balance != null ||
        ((borrowed ?: paidBack ?: total) != null && (count != null || yearlyRate != null))

internal fun Paper.holdingKind(): HoldingKind =
    if (texts.any(MORTGAGE_WORDS::containsMatchIn)) HoldingKind.Mortgage else HoldingKind.Loan

/** The currency of the amounts, when they or what's over them say one and all the same. */
internal fun Paper.currency(): String? {
    val cells = lines.flatten()
    return cells.mapNotNull { parseMoney(it.text)?.currency }
        .ifEmpty {
            cells.filter { it.text.length <= MAX_TITLE_CHARS && it.text.none(Char::isDigit) }
                .mapNotNull { currencyIn(it.text) }
        }.distinct().singleOrNull()
}

private val DATED = Regex(
    "(?:ליום|לתאריך|\\bas of\\b)[: ]{0,3}(\\d{1,2}[/.-]\\d{1,2}[/.-]\\d{2,4})(?![\\d?])",
    RegexOption.IGNORE_CASE
)

private fun Regex.firstDayIn(texts: List<String>, order: DateOrder): LocalDate? =
    texts.firstNotNullOfOrNull { text ->
        find(text)?.groupValues?.get(1)?.let { readDate(it, order) }
    }
