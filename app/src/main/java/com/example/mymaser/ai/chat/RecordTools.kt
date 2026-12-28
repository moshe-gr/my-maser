package com.example.mymaser.ai.chat

import com.example.mymaser.ai.chat.ChatTools.GROUPED
import com.example.mymaser.ai.chat.ToolSpecs.BY_MONTH
import com.example.mymaser.ai.chat.ToolSpecs.BY_NAME
import com.example.mymaser.ai.chat.ToolSpecs.CATEGORIES
import com.example.mymaser.ai.chat.ToolSpecs.CATEGORY_MASER
import com.example.mymaser.ai.chat.ToolSpecs.CATEGORY_TAX_ONLY
import com.example.mymaser.ai.chat.ToolSpecs.DEFAULT_ROWS
import com.example.mymaser.ai.chat.ToolSpecs.FOLLOW_UP
import com.example.mymaser.ai.chat.ToolSpecs.GROUPINGS
import com.example.mymaser.ai.chat.ToolSpecs.KINDS
import com.example.mymaser.ai.chat.ToolSpecs.KIND_DONATION
import com.example.mymaser.ai.chat.ToolSpecs.KIND_INCOME
import com.example.mymaser.ai.chat.ToolSpecs.MAX_GROUPS
import com.example.mymaser.ai.chat.ToolSpecs.MAX_ROWS
import com.example.mymaser.ai.chat.ToolSpecs.RECEIPT_NUMBER
import com.example.mymaser.ai.chat.ToolSpecs.SORTS
import com.example.mymaser.ai.chat.ToolSpecs.TOP_NAMES
import com.example.mymaser.ai.chat.ToolSpecs.YES
import com.example.mymaser.ai.chat.ToolSpecs.YES_NO
import com.example.mymaser.ai.query.ChatData
import com.example.mymaser.ai.query.DayRange
import com.example.mymaser.ai.query.EntryFilter
import com.example.mymaser.ai.query.QuerySubject
import com.example.mymaser.ai.query.projectedTaxCredit
import com.example.mymaser.ai.query.recurringSources
import com.example.mymaser.ai.reading.receiptKey
import com.example.mymaser.ai.reading.receiptNumber
import com.example.mymaser.ai.review.spellingKey
import com.example.mymaser.currency.SupportedCurrency
import com.example.mymaser.history.History
import com.example.mymaser.history.TAX_CLAIM_YEARS
import com.example.mymaser.history.TAX_CREDIT_INCOME_CAP
import com.example.mymaser.history.TAX_CREDIT_RATE
import com.example.mymaser.history.isMaserDonation
import com.example.mymaser.history.isTaxCreditDonation
import com.example.mymaser.history.isTaxOnlyDonation
import com.example.mymaser.history.localDate
import com.example.mymaser.history.maserDelta
import com.example.mymaser.history.nameKey
import com.example.mymaser.history.taxYearCredit
import java.time.LocalDate
import java.time.Month
import java.time.YearMonth
import kotlinx.serialization.json.JsonElement

/** The tools that look at the records alone. */
internal object RecordTools {
    private fun Map<String, JsonElement>.filter(data: ChatData): EntryFilter {
        val year = year()
        val from = text("from")?.let(::date) ?: year?.let { LocalDate.of(it, 1, 1) }
        val to = text("to")?.let(::date) ?: year?.let { LocalDate.of(it, 12, 31) }
            ?: data.now.toLocalDate()
        return EntryFilter(
            range = DayRange(from, to),
            subjects = listOfNotNull(
                choice("kind", KINDS)?.let {
                    if (it == KIND_DONATION) QuerySubject.Donations else QuerySubject.Income
                },
                when (choice("category", CATEGORIES)) {
                    null -> null
                    CATEGORY_MASER -> QuerySubject.MaserDonations
                    CATEGORY_TAX_ONLY -> QuerySubject.TaxOnlyDonations
                    else -> QuerySubject.TaxCreditDonations
                }
            ),
            name = text("name"),
            min = number("min_amount"),
            max = number("max_amount"),
            receipt = text(RECEIPT_NUMBER)?.let {
                // Its empty key would match every entry without a receipt.
                requireNotNull(receiptNumber(it)) { "$it isn't a readable receipt number" }
            }?.let(::receiptKey),
            followUp = choice(FOLLOW_UP, YES_NO) == YES
        )
    }

    fun totals(args: Map<String, JsonElement>, data: ChatData): Map<String, Any?> {
        val filter = args.filter(data)
        val [donations, incomes] = filter.select(data).partition { it.isDonation }
        val maser = donations.filter { it.isMaserDonation }
        val taxOnly = donations.filter { it.isTaxOnlyDonation }
        val taxCredit = donations.filter { it.isTaxCreditDonation }
        val sources = incomes.distinctBy { spellingKey(it.name) }.size
        val recipients = donations.distinctBy { spellingKey(it.name) }.size
        return mapOf(
            "currency" to data.currency,
            "from" to (filter.range.from?.toString() ?: "all records"),
            "to" to filter.range.to?.toString(),
            "income_total" to incomes.total(),
            "income_count" to incomes.size,
            "maser_from_income" to round(incomes.sumOf { it.maserDelta }),
            "all_donations_total_including_tax_only" to donations.total(),
            "all_donations_count" to donations.size,
            "maser_donations_total" to maser.total(),
            "maser_donations_count" to maser.size,
            "tax_only_donations_total" to taxOnly.total(),
            "tax_only_donations_count" to taxOnly.size,
            "tax_credit_donations_total" to taxCredit.total(),
            "tax_credit_donations_count" to taxCredit.size,
            "income_sources_count" to sources,
            "top_income_sources" to incomes.topNames(),
            "donation_recipients_count" to recipients,
            "top_donation_recipients" to donations.topNames()
        ) + noteIf(maxOf(sources, recipients) > TOP_NAMES) {
            "The top lists hold only the $TOP_NAMES biggest names; $GROUPED has all of them."
        } + data.waitingNote()
    }

    fun grouped(args: Map<String, JsonElement>, data: ChatData): Map<String, Any?> {
        val first = args.choice("group_by", GROUPINGS)
        requireNotNull(first) { "group_by must be one of $GROUPINGS" }
        val groupings = listOfNotNull(first, args.choice("then_by", GROUPINGS)).distinct()
        val filter = args.filter(data)
        val matching = filter.select(data)
        val groups =
            matching.groupBy { entry -> groupings.map { entry.groupKey(it, data) } }.toList()
        val time = groups.sortedBy { [_, group] -> group.minOf { it.timeStamp } }
        val byAmount = compareByDescending<Pair<List<String>, List<History>>> { it.second.total() }
        val sorted = when {
            BY_NAME !in groupings -> time

            groupings.size == 1 -> groups.sortedWith(byAmount)

            first == BY_NAME -> {
                val nameTotals = groups.groupBy({ it.first.first() }, { it.second })
                    .mapValues { it.value.flatten().total() }
                time.sortedWith(
                    compareByDescending<Pair<List<String>, *>> {
                        nameTotals.getValue(it.first.first())
                    }.thenBy { it.first.first() }
                )
            }

            else -> groups.sortedWith(
                compareBy<Pair<List<String>, List<History>>> { it.first.first() }.then(byAmount)
            )
        }
        return mapOf(
            "currency" to data.currency,
            "from" to (filter.range.from?.toString() ?: "all records"),
            "to" to filter.range.to?.toString(),
            "overall" to matching.sums(data),
            "groups_count" to sorted.size,
            "groups" to sorted.take(MAX_GROUPS).map { [key, group] ->
                buildMap {
                    putAll(groupings.zip(key))
                    if (BY_NAME in groupings) putAll(group.spellings())
                } + group.sums(data)
            }
        ) + noteIf(sorted.size > MAX_GROUPS) {
            "Partial: only $MAX_GROUPS of ${sorted.size} groups are listed here. Narrow the " +
                "filter, or tell the user."
        } + data.waitingNote()
    }

    /** The latest spelling of a group's name, and any others it's logged under. */
    private fun List<History>.spellings(): Map<String, Any> {
        val names = sortedByDescending { it.timeStamp }.map { it.name.trim() }.distinctBy(::nameKey)
        val others = names.drop(1)
        return mapOf(BY_NAME to names.first()) +
            if (others.isEmpty()) emptyMap() else mapOf("also_logged_as" to others)
    }

    /** Sorts by time for months and years. A name that both pays and receives is two groups. */
    private fun History.groupKey(grouping: String, data: ChatData): String {
        val day = localDate(data.now.zone)
        return when (grouping) {
            BY_NAME -> (if (isDonation) KIND_DONATION else KIND_INCOME) + spellingKey(name)
            BY_MONTH -> YearMonth.from(day).toString()
            else -> day.year.toString()
        }
    }

    private fun List<History>.sums(data: ChatData): Map<String, Any?> {
        val [donations, incomes] = partition { it.isDonation }
        val days = map { it.localDate(data.now.zone) }
        return sums(donations, incomes, days)
    }

    private fun sums(
        donations: List<History>,
        incomes: List<History>,
        days: List<LocalDate>
    ): Map<String, Any?> = buildMap {
        if (incomes.isNotEmpty()) {
            put("income_total", incomes.total())
            put("income_count", incomes.size)
            put("income_average", incomes.average())
            put("maser_from_income", round(incomes.sumOf { it.maserDelta }))
        }
        if (donations.isNotEmpty()) {
            put("donations_total", donations.total())
            put("donations_count", donations.size)
            put("donations_average", donations.average())
            put("of_which_maser", donations.filter { it.isMaserDonation }.total())
            put("of_which_tax_only", donations.filter { it.isTaxOnlyDonation }.total())
            put("of_which_marked_tax_credit", donations.filter { it.isTaxCreditDonation }.total())
        }
        if (days.isNotEmpty()) {
            put("first_date", days.min().toString())
            put("last_date", days.max().toString())
        }
    }

    private fun List<History>.average() = round(sumOf { it.amount } / size)

    fun find(args: Map<String, JsonElement>, data: ChatData): Map<String, Any?> {
        val matching = args.filter(data).select(data)
        val sorted = when (args.choice("sort", SORTS)) {
            "oldest" -> matching.sortedBy { it.timeStamp }
            "largest" -> matching.sortedByDescending { it.amount }
            "smallest" -> matching.sortedBy { it.amount }
            else -> matching.sortedByDescending { it.timeStamp }
        }
        val limit = (args.wholeNumber("limit") ?: DEFAULT_ROWS).coerceIn(1, MAX_ROWS)
        return mapOf(
            "currency" to data.currency,
            "total_matching" to matching.size,
            "sum_matching" to matching.total(),
            "rows" to sorted.take(limit).map { it.row(data) },
            "truncated" to (matching.size > limit)
        ) + noteIf(matching.size > limit) {
            "Partial: only $limit of ${matching.size} are listed here. If the user asked for " +
                "more than these, pass a higher limit (up to $MAX_ROWS), narrow the filter, use " +
                "$GROUPED for sums, or tell the user."
        } + data.waitingNote()
    }

    /** Signed balances are split into plain amounts, so the model never reports "-₪500 left". */
    fun balance(data: ChatData): Map<String, Any?> {
        val projected = data.forecast?.balance
        return mapOf(
            "currency" to data.currency,
            "maser_left_to_give" to round(data.balance.coerceAtLeast(0.0)),
            "given_ahead" to round((-data.balance).coerceAtLeast(0.0)),
            "projected_left_to_give_on_december_31" to
                projected?.let { round(it.coerceAtLeast(0.0)) },
            "projected_given_ahead_on_december_31" to
                projected?.let { round((-it).coerceAtLeast(0.0)) },
            "extra_monthly_beyond_recurring_donations_to_finish_at_zero" to
                data.forecast?.monthlyToClear?.let { round(it.coerceAtLeast(0.0)) }
        ) + data.waitingNote()
    }

    fun monthly(args: Map<String, JsonElement>, data: ChatData): Map<String, Any?> {
        val year = args.year() ?: data.now.year
        val zone = data.now.zone
        val inYear = data.entries.groupBy { it.localDate(zone) }.filterKeys { it.year == year }
        val months = Month.entries.map { month ->
            val entries = inYear.filterKeys { it.month == month }.values.flatten()
            val [donations, incomes] = entries.partition { it.isDonation }
            mapOf(
                "month" to month.value,
                "income" to incomes.total(),
                "maser_donations" to donations.filter { it.isMaserDonation }.total(),
                "tax_only_donations" to donations.filter { it.isTaxOnlyDonation }.total(),
                "tax_credit_donations" to donations.filter { it.isTaxCreditDonation }.total(),
                "maser_from_income" to round(incomes.sumOf { it.maserDelta })
            )
        }
        return mapOf("currency" to data.currency, "year" to year, "months" to months) +
            data.waitingNote()
    }

    fun recurring(data: ChatData): Map<String, Any?> = mapOf(
        "currency" to data.currency,
        "recurring" to recurringSources(data.entries, data).map {
            mapOf(
                "name" to it.name,
                "kind" to if (it.isDonation) KIND_DONATION else KIND_INCOME,
                "usual_day_of_month" to it.typicalDay,
                "last_amount" to round(it.lastAmount),
                "last_date" to it.lastDate.toString(),
                "next_expected" to it.nextExpected.toString()
            )
        }
    )

    fun taxCredit(args: Map<String, JsonElement>, data: ChatData): Map<String, Any?> {
        val year = args.year() ?: data.now.year
        val credit = taxYearCredit(data.shekelEntries, year, data.now)
        val result = mutableMapOf<String, Any?>(
            "currency" to SupportedCurrency.ILS.code,
            "year" to year,
            "eligible_donations" to round(credit.eligible),
            "income_logged" to round(credit.income),
            "minimum_donations_for_any_credit_in_shekels" to credit.minimum,
            "reached_minimum" to credit.reachedMinimum,
            "income_cap_percent" to (TAX_CREDIT_INCOME_CAP * 100).toInt(),
            "income_cap" to credit.cap?.let(::round),
            "eligible_over_cap" to round(credit.overCap),
            "credit_rate_percent" to (TAX_CREDIT_RATE * 100).toInt(),
            "estimated_credit" to round(credit.credit),
            "marked_as_claimed" to (year in data.claimedTaxYears),
            "can_still_be_claimed" to
                (year < data.now.year && year >= data.now.year - TAX_CLAIM_YEARS)
        )
        if (year == data.now.year) {
            val projected = data.projectedTaxCredit()
            result["projected_eligible_by_december_31"] = round(projected.eligible)
            result["projected_credit"] = round(projected.credit)
        }
        return result + waitingNote(data.shekelsWaitingForRates)
    }

    fun settings(data: ChatData): Map<String, Any?> = mapOf(
        "maser_percentage" to data.maserPercentage.toDouble(),
        "maser_counted_from" to data.countedFrom,
        "currency" to data.currency
    )

    private fun List<History>.topNames(): List<Map<String, Any>> =
        groupBy { spellingKey(it.name) }.values
            .map { group -> Triple(group.first().name.trim(), group.total(), group.size) }
            .sortedByDescending { it.second }
            .take(TOP_NAMES)
            .map { [name, total, count] ->
                mapOf("name" to name, "total" to total, "count" to count)
            }
}
