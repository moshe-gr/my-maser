package com.example.mymaser.finance

import com.example.mymaser.document.BotDocumentType
import com.example.mymaser.finance.data.BalancePoint
import com.example.mymaser.finance.data.Holding
import com.example.mymaser.finance.data.PayslipWithDeposits
import com.example.mymaser.finance.domain.typedToMinor
import com.example.mymaser.finance.paper.ScheduleCheck
import com.example.mymaser.finance.paper.labelKey
import com.example.mymaser.finance.statement.RowState
import com.example.mymaser.finance.statement.StatementKind
import com.example.mymaser.finance.statement.SumCheck
import java.time.LocalDate
import java.time.YearMonth

/** Why the user has to look at something themselves before it's saved. */
enum class LookAt {
    NewAccount,
    NewEmployer,
    NewLoan,
    NewSaving,

    /** It has the number of one that's kept, and another name. */
    OtherName,
    DoesNotAddUp,

    /** It says nothing that its numbers could be checked by. */
    Unchecked,
    MayRepeat,
    ImportedBefore,
    SameMonth,

    /** What's kept has a newer balance, or another one of the same day. */
    OlderBalance,
    Incomplete
}

/** Whether something a bot sent can be saved together with others, by one tap. */
sealed interface BatchState {
    data object Ready : BatchState

    data class Look(val reasons: Set<LookAt>) : BatchState

    /** All of it is there already. */
    data object NothingNew : BatchState
}

/** What a line in the list says of a document. */
data class BotSummary(
    val type: BotDocumentType,
    val name: String,
    val lastDigits: String? = null,
    /** The day a balance is of, or the last one of a statement. */
    val day: LocalDate? = null,
    val month: YearMonth? = null,
    val amount: Long? = null,
    val currency: String,
    /** How many transactions saving it adds. */
    val added: Int? = null
)

/** What the data holds that a document's state goes by. */
internal class Kept(
    val holdings: List<Holding>,
    val balances: List<BalancePoint>,
    val payslips: List<PayslipWithDeposits>
)

/**
 * Only what every check says is right is ready: anything a web page may have talked a bot into, such
 * as an account nobody heard of, is for the user to look at.
 */
internal fun StatementImport.batchState(kept: Kept, today: LocalDate): BatchState {
    if (this is StatementImport.Review && !isNewAccount &&
        rows.all { it.state == RowState.Known }
    ) {
        return BatchState.NothingNew
    }
    val reasons = when (this) {
        is StatementImport.Review -> looks()
        is StatementImport.PayslipReview -> looks(kept)
        is StatementImport.LoanReview -> looks(kept, today)
        is StatementImport.SavingReview -> looks(kept)
        else -> setOf(LookAt.Incomplete)
    }
    return if (reasons.isEmpty()) BatchState.Ready else BatchState.Look(reasons)
}

private fun StatementImport.Review.looks(): Set<LookAt> = buildSet {
    if (isNewAccount) add(LookAt.NewAccount)
    // A card's has no balance to be checked by.
    when (parsed.sums) {
        SumCheck.AddsUp -> Unit
        SumCheck.None -> if (parsed.kind == StatementKind.Bank) add(LookAt.Unchecked)
        is SumCheck.Off -> add(LookAt.DoesNotAddUp)
    }
    if (rows.any { it.state == RowState.Unsure }) add(LookAt.MayRepeat)
    if (importedBefore != null) add(LookAt.ImportedBefore)
    if (isAskingOfSigns) {
        add(LookAt.Unchecked)
    } else if (!canSave) {
        add(LookAt.Incomplete)
    }
}

private fun StatementImport.PayslipReview.looks(kept: Kept): Set<LookAt> = buildSet {
    val employer = labelKey(draft.employer)
    if (kept.payslips.none { labelKey(it.payslip.employer) == employer }) add(LookAt.NewEmployer)
    val checks = draft.checkedBy(totals)
    if (checks.values.any { it != 0L }) add(LookAt.DoesNotAddUp)
    // Without a fund the app has no place for, its totals wouldn't agree.
    val hasOtherFunds = totals.otherFunds != 0L && totals.funds != null
    if (PayCheck.Net !in checks || hasOtherFunds) add(LookAt.Unchecked)
    if (draft.sameAmong(kept.payslips).isNotEmpty()) {
        add(LookAt.SameMonth)
    } else if (toSave(kept.payslips) == null) {
        add(LookAt.Incomplete)
    }
}

private fun StatementImport.LoanReview.looks(kept: Kept, today: LocalDate): Set<LookAt> = buildSet {
    val loan = loans.single()
    if (loan.target == null) add(LookAt.NewLoan)
    if (kept.isNamedOtherwise(loan.target, loan.name)) add(LookAt.OtherName)
    val check = loan.schedule?.check
    if (check is ScheduleCheck.Off || hasOtherBalances) add(LookAt.DoesNotAddUp)
    if (check == ScheduleCheck.None) add(LookAt.Unchecked)
    if (loan.hasGap(today)) add(LookAt.Incomplete)
    // An older schedule too: it would take the place of the plan, and of what's owed today.
    if (kept.isOlder(loan.target, loan.day, loan.balance)) add(LookAt.OlderBalance)
    if (updates(kept.holdings, today) == null) add(LookAt.Incomplete)
}

private fun StatementImport.SavingReview.looks(kept: Kept): Set<LookAt> = buildSet {
    if (draft.target == null) add(LookAt.NewSaving)
    if (kept.isNamedOtherwise(draft.target, draft.name)) add(LookAt.OtherName)
    if (kept.isOlder(draft.target, draft.day, draft.balance) || kept.hasOther(draft)) {
        add(LookAt.OlderBalance)
    }
    if (draft.toUpdate(kept.holdings) == null) add(LookAt.Incomplete)
}

private fun Kept.isNamedOtherwise(holding: Long?, name: String): Boolean =
    holdings.any { it.id == holding && it.name != name }

/** Whether its earlier balances have another amount for a day than what's kept. */
private fun Kept.hasOther(draft: SavingDraft): Boolean {
    val known = balances.filter { it.holdingId == draft.target }.associate { it.day to it.amount }
    return draft.history.any { known.getOrDefault(it.day, it.amount) != it.amount } ||
        draft.history.any { draft.day != null && it.day >= draft.day }
}

private fun Kept.isOlder(holding: Long?, day: LocalDate?, typed: String): Boolean {
    val latest = balances.filter { it.holdingId == holding }.maxByOrNull { it.day } ?: return false
    if (day == null) return false
    return day < latest.day || (day == latest.day && typedToMinor(typed) != latest.amount)
}

/** For a line in the list, or null for what's none of a bot's. */
internal fun StatementImport.summary(): BotSummary? = when (this) {
    is StatementImport.Review -> BotSummary(
        BotDocumentType.Statement,
        account.name.ifBlank { parsed.institution.orEmpty() },
        parsed.lastDigits,
        day = extras?.to ?: parsed.rows.maxOf { it.day },
        currency = account.currency,
        added = chosen.size
    )

    is StatementImport.PayslipReview -> BotSummary(
        BotDocumentType.Payslip,
        draft.employer,
        month = draft.month,
        amount = typedToMinor(draft.net),
        currency = draft.currency
    )

    is StatementImport.LoanReview -> loans.first().let {
        BotSummary(
            BotDocumentType.Loan,
            it.name,
            it.lastDigits,
            it.day,
            amount = typedToMinor(it.balance) ?: it.schedule?.opening,
            currency = it.currency
        )
    }

    is StatementImport.SavingReview -> BotSummary(
        BotDocumentType.Saving,
        draft.name,
        draft.lastDigits,
        draft.day,
        amount = typedToMinor(draft.balance),
        currency = draft.currency
    )

    else -> null
}
