package com.example.mymaser.gui.finance

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.example.mymaser.R
import com.example.mymaser.finance.data.DocumentDetail
import com.example.mymaser.finance.domain.typedToMinor
import com.example.mymaser.gui.components.LabelValueRow
import com.example.mymaser.gui.components.Note
import com.example.mymaser.gui.components.SectionHeader
import com.example.mymaser.gui.components.isolated
import com.example.mymaser.gui.theme.MaserPreview
import com.example.mymaser.gui.theme.ScreenPreviews
import java.math.BigDecimal
import java.text.NumberFormat
import java.time.LocalDate
import java.time.format.DateTimeParseException
import java.util.Locale

/** The format allows no more decimals than these. */
private const val MAX_DECIMALS = 8
private const val LINES_AT_ONCE = 20

internal enum class DetailType { Amount, Day, Percent, Number, Text, Word }

/** The fields that are only shown, by their name in the format. */
internal enum class DetailField(
    val key: String,
    @param:StringRes val label: Int,
    val type: DetailType
) {
    Opening("opening", R.string.finance_more_opening, DetailType.Amount),
    Closing("closing", R.string.finance_more_closing, DetailType.Amount),
    CreditLimit("creditLimit", R.string.finance_more_credit_limit, DetailType.Amount),
    NextChargeAmount(
        "nextChargeAmount",
        R.string.finance_more_next_charge_amount,
        DetailType.Amount
    ),
    NextChargeDate("nextChargeDate", R.string.finance_more_next_charge_date, DetailType.Day),
    TotalFees("totalFees", R.string.finance_more_total_fees, DetailType.Amount),
    TotalInterest("totalInterest", R.string.finance_more_total_interest, DetailType.Amount),
    ExchangeRate("exchangeRate", R.string.finance_more_exchange_rate, DetailType.Number),
    Fee("fee", R.string.finance_more_fee, DetailType.Amount),
    Category("category", R.string.finance_more_category, DetailType.Text),
    TransactionType("transactionType", R.string.finance_more_transaction_type, DetailType.Text),
    City("city", R.string.finance_more_city, DetailType.Text),
    CardLastDigits("cardLastDigits", R.string.finance_more_card_last_digits, DetailType.Text),
    PayDate("payDate", R.string.finance_more_pay_date, DetailType.Day),
    TotalDeductions("totalDeductions", R.string.finance_more_total_deductions, DetailType.Amount),
    TotalTaxes("totalTaxes", R.string.finance_more_total_taxes, DetailType.Amount),
    TotalFunds("totalFunds", R.string.finance_more_total_funds, DetailType.Amount),
    Hours("hours", R.string.finance_more_hours, DetailType.Number),
    WorkDays("workDays", R.string.finance_more_work_days, DetailType.Number),
    HourlyRate("hourlyRate", R.string.finance_more_hourly_rate, DetailType.Amount),
    JobPercent("jobPercent", R.string.finance_more_job_percent, DetailType.Percent),
    CreditPoints("creditPoints", R.string.finance_more_credit_points, DetailType.Number),
    MarginalTax("marginalTax", R.string.finance_more_marginal_tax, DetailType.Percent),
    Kind("kind", R.string.finance_more_kind, DetailType.Word),
    Unit("unit", R.string.finance_more_unit, DetailType.Word),
    Before("before", R.string.finance_more_before, DetailType.Number),
    Added("added", R.string.finance_more_added, DetailType.Number),
    Used("used", R.string.finance_more_used, DetailType.Number),
    Left("left", R.string.finance_more_left, DetailType.Number),
    Fund("fund", R.string.finance_more_fund, DetailType.Text),
    Employee("employee", R.string.finance_more_employee, DetailType.Amount),
    Employer("employer", R.string.finance_more_employer, DetailType.Amount),
    Severance("severance", R.string.finance_more_severance, DetailType.Amount),
    Mortgage("mortgage", R.string.finance_more_mortgage, DetailType.Text),
    Balance("balance", R.string.finance_more_balance, DetailType.Amount),
    Date("date", R.string.finance_more_date, DetailType.Day),
    Payment("payment", R.string.finance_more_payment, DetailType.Amount),
    YearlyRate("yearlyRate", R.string.finance_more_yearly_rate, DetailType.Percent),
    RateType("rateType", R.string.finance_more_rate_type, DetailType.Word),
    RateMargin("rateMargin", R.string.finance_more_rate_margin, DetailType.Percent),
    LinkedTo("linkedTo", R.string.finance_more_linked_to, DetailType.Text),
    PaidBack("paidBack", R.string.finance_more_paid_back, DetailType.Amount),
    PaymentCount("paymentCount", R.string.finance_more_payment_count, DetailType.Number),
    PaymentsLeft("paymentsLeft", R.string.finance_more_payments_left, DetailType.Number),
    MonthsBetweenPayments(
        "monthsBetweenPayments",
        R.string.finance_more_months_between_payments,
        DetailType.Number
    ),
    FirstDate("firstDate", R.string.finance_more_first_date, DetailType.Day),
    LastDate("lastDate", R.string.finance_more_last_date, DetailType.Day),
    Arrears("arrears", R.string.finance_more_arrears, DetailType.Amount),
    EarlyRepaymentFee(
        "earlyRepaymentFee",
        R.string.finance_more_early_repayment_fee,
        DetailType.Amount
    ),
    ScheduleOpening("scheduleOpening", R.string.finance_more_schedule_opening, DetailType.Amount),
    Number("number", R.string.finance_more_number, DetailType.Number),
    Principal("principal", R.string.finance_more_principal, DetailType.Amount),
    Interest("interest", R.string.finance_more_interest, DetailType.Amount),
    Indexation("indexation", R.string.finance_more_indexation, DetailType.Amount),
    Track("track", R.string.finance_more_track, DetailType.Text),
    Deposits("deposits", R.string.finance_more_deposits, DetailType.Amount),
    Withdrawals("withdrawals", R.string.finance_more_withdrawals, DetailType.Amount),
    Returns("returns", R.string.finance_more_returns, DetailType.Amount),
    ReturnPercent("returnPercent", R.string.finance_more_return_percent, DetailType.Percent),
    FeeOfBalance("feeOfBalance", R.string.finance_more_fee_of_balance, DetailType.Percent),
    FeeOfDeposits("feeOfDeposits", R.string.finance_more_fee_of_deposits, DetailType.Percent),
    AvailableDate("availableDate", R.string.finance_more_available_date, DetailType.Day),
    Label("label", R.string.finance_more_name, DetailType.Text),
    Name("name", R.string.finance_more_name, DetailType.Text),
    Amount("amount", R.string.finance_more_amount, DetailType.Amount),
    Quantity("quantity", R.string.finance_more_quantity, DetailType.Number),
    Rate("rate", R.string.finance_more_rate, DetailType.Number),
    Symbol("symbol", R.string.finance_more_symbol, DetailType.Text),
    Units("units", R.string.finance_more_units, DetailType.Number),
    Price("price", R.string.finance_more_price, DetailType.Number),
    Currency("currency", R.string.finance_more_currency, DetailType.Text),
    Value("value", R.string.finance_more_value, DetailType.Amount);

    companion object {
        val byKey: Map<String, DetailField> = entries.associateBy { it.key }
    }
}

/** The lists they come in, in the order they're shown. */
internal enum class DetailList(val key: String, @param:StringRes val label: Int) {
    Earnings("earnings", R.string.finance_more_list_earnings),
    Deductions("deductions", R.string.finance_more_list_deductions),
    EmployerCosts("employerCosts", R.string.finance_more_list_employer_costs),
    Leave("leave", R.string.finance_more_list_leave),
    YearToDate("yearToDate", R.string.finance_more_list_year_to_date),
    Deposits("deposits", R.string.finance_more_list_deposits),
    Schedule("schedule", R.string.finance_more_list_schedule),
    Components("components", R.string.finance_more_list_components),
    Positions("positions", R.string.finance_more_list_positions),
    Insurance("insurance", R.string.finance_more_list_insurance),
    Extra("extra", R.string.finance_more_list_extra)
}

@StringRes
internal fun detailWord(key: String): Int? = when (key) {
    "vacation" -> R.string.finance_more_word_vacation
    "sick" -> R.string.finance_more_word_sick
    "days" -> R.string.finance_more_word_days
    "hours" -> R.string.finance_more_word_hours
    "fixed" -> R.string.finance_more_word_fixed
    "variable" -> R.string.finance_more_word_variable
    "prime" -> R.string.finance_more_word_prime
    "other" -> R.string.finance_more_word_other
    "pension" -> R.string.finance_more_word_pension
    "studyFund" -> R.string.finance_more_word_study_fund
    else -> null
}

/** What names one of a list, and what it comes to. */
private val TITLES = listOf("label", "name", "fund", "kind", "date", "number")
private val RESULTS = listOf("amount", "value", "left")

/** What else a document said, folded until it's asked for. Nothing when there's none. */
@Composable
internal fun DocumentDetails(
    details: List<DocumentDetail>,
    currency: String,
    @StringRes title: Int = R.string.finance_more
) {
    if (details.isEmpty()) return
    var isOpen by rememberSaveable { mutableStateOf(false) }
    TextButton(onClick = { isOpen = !isOpen }) {
        Text(
            stringResource(if (isOpen) R.string.finance_more_hide else title)
        )
    }
    if (!isOpen) return
    val lists = remember(details) { details.groupBy { it.section } }
    // A statement may be in another currency than its account.
    val own = lists[""]?.firstOrNull { it.field == DetailField.Currency.key }?.value ?: currency
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        lists[""].orEmpty().forEach { detail ->
            Detail(fieldLabel(detail.field), shown(detail.field, detail.value, own))
        }
        DetailList.entries.forEach { list ->
            val items = lists[list.key] ?: return@forEach
            val ofEach = remember(items) {
                items.groupBy { it.item }.values
                    .map { one -> one.associate { it.field to it.value } }
            }
            SectionHeader(stringResource(list.label))
            InParts(ofEach) { ListedDetail(it, list, own) }
        }
    }
}

/** A long list, a part of it at a time: hundreds of lines at once would hold up the screen. */
@Composable
internal fun <T> InParts(items: List<T>, line: @Composable (T) -> Unit) {
    var shown by remember(items) { mutableIntStateOf(LINES_AT_ONCE) }
    items.take(shown).forEach { line(it) }
    if (shown < items.size) {
        TextButton(onClick = { shown += LINES_AT_ONCE }) {
            Text(stringResource(R.string.finance_more_rest))
        }
    }
}

@Composable
private fun Detail(label: String, value: String) =
    LabelValueRow(label, value, MaterialTheme.typography.bodyLarge, wraps = true)

@Composable
private fun ListedDetail(one: Map<String, String>, list: DetailList, currency: String) {
    val title = TITLES.firstOrNull { it in one }
    val result = RESULTS.firstOrNull { it in one }
    // An investment may be in another currency than what it's in.
    val own = one["currency"] ?: currency
    val label = title?.let { shown(it, one.getValue(it), own) }.orEmpty()
    when {
        result == null -> Text(
            label,
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        // Of any other thing the document says, as it's written there.
        list == DetailList.Extra -> Detail(label, isolated(one.getValue(result)))

        else -> Detail(label, shown(result, one.getValue(result), own))
    }
    val rest = one.filterKeys { it != title && it != result }
    if (rest.isEmpty()) return
    Note(
        rest.map { [field, value] ->
            stringResource(
                R.string.labelled_value,
                fieldLabel(field),
                shown(field, value, own)
            )
        }.joinToString(" · ")
    )
}

@Composable
private fun fieldLabel(key: String): String =
    DetailField.byKey[key]?.let { stringResource(it.label) } ?: key

@Composable
private fun shown(field: String, value: String, currency: String): String {
    val number = remember(value) { value.toBigDecimalOrNull() }
    return when (DetailField.byKey[field]?.type) {
        DetailType.Amount -> typedToMinor(value)?.let { formatMinor(it, currency) }
        DetailType.Day -> remember(value) { dayOrNull(value) }?.shortLabel()
        DetailType.Percent -> number?.let { isolated(formatted(it) + "%") }
        DetailType.Number -> number?.let { isolated(formatted(it)) }
        DetailType.Word -> detailWord(value)?.let { stringResource(it) }
        DetailType.Text, null -> null
    } ?: isolated(value)
}

private fun dayOrNull(value: String): LocalDate? = try {
    LocalDate.parse(value)
} catch (_: DateTimeParseException) {
    null
}

/** With the minus that amounts have. */
private fun formatted(number: BigDecimal): String =
    (if (number.signum() < 0) "−" else "") + NumberFormat.getNumberInstance(Locale.getDefault())
        .apply { maximumFractionDigits = MAX_DECIMALS }.format(number.abs())

@ScreenPreviews
@Composable
private fun DocumentDetailsPreview() {
    MaserPreview {
        Column {
            DocumentDetails(
                listOf(
                    DocumentDetail(field = "jobPercent", value = "100"),
                    DocumentDetail(field = "payDate", value = "2026-12-01"),
                    DocumentDetail(section = "earnings", field = "label", value = "Base pay"),
                    DocumentDetail(section = "earnings", field = "amount", value = "9000.00"),
                    DocumentDetail(section = "earnings", field = "quantity", value = "180"),
                    DocumentDetail(section = "extra", field = "label", value = "ותק"),
                    DocumentDetail(section = "extra", field = "value", value = "4 years")
                ),
                "ILS"
            )
        }
    }
}
