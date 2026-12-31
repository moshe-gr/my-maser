package com.example.mymaser.finance

import com.example.mymaser.finance.data.BalancePoint
import com.example.mymaser.finance.data.DocumentDetail
import com.example.mymaser.finance.data.Holding
import com.example.mymaser.finance.data.HoldingKind
import com.example.mymaser.finance.data.LoanUpdate
import com.example.mymaser.finance.domain.minorToTyped
import com.example.mymaser.finance.domain.typedToMinor
import java.time.LocalDate

/** Something saved, as a bot told of it and as the user corrects it. */
data class SavingDraft(
    val name: String = "",
    val kind: HoldingKind = HoldingKind.Savings,
    val currency: String,
    val lastDigits: String? = null,
    /** The bank or fund company. */
    val institution: String? = null,
    /** The one it's of, when it's there already. */
    val target: Long? = null,
    /** As it's typed. */
    val balance: String = "",
    val day: LocalDate? = null,
    /** What it came to on other days. */
    val history: List<BalancePoint> = emptyList(),
    val more: List<DocumentDetail> = emptyList()
) {
    /** What to save, or null while something is missing. */
    fun toUpdate(holdings: List<Holding>): LoanUpdate? {
        val known = holdings.savingsIn(currency).firstOrNull { it.id == target }
        if (known == null && name.isBlank()) return null
        val amount = typedToMinor(balance)?.takeIf { it >= 0 } ?: return null
        val holding = known?.copy(
            lastDigits = known.lastDigits ?: lastDigits,
            institution = known.institution ?: institution
        ) ?: Holding(
            kind = kind,
            name = name.trim(),
            currency = currency,
            lastDigits = lastDigits,
            institution = institution
        )
        return LoanUpdate(
            holding,
            BalancePoint(0, day ?: return null, amount),
            history = history,
            more = more
        )
    }
}

/** Those that what's saved may be of. */
internal fun List<Holding>.savingsIn(currency: String): List<Holding> =
    filter { !it.kind.isOwed && it.currency == currency }

internal fun ReadSaving.toDraft(holdings: List<Holding>) = SavingDraft(
    name = name,
    kind = kind,
    currency = currency,
    lastDigits = lastDigits,
    institution = institution,
    balance = minorToTyped(balance),
    day = day,
    history = history,
    more = more
).matchedWith(holdings)

/**
 * With the one of [holdings] it surely is of: the only one of its kind with its number, or else
 * with its name, unless their numbers tell them apart.
 */
internal fun SavingDraft.matchedWith(holdings: List<Holding>): SavingDraft {
    val alike = holdings.savingsIn(currency).filter { it.kind == kind }
    val numbered = alike.filter { lastDigits != null && it.lastDigits == lastDigits }
    val found = numbered.singleOrNull { it.name == name } ?: numbered.singleOrNull()
        ?: alike.singleOrNull {
            it.name == name && (it.lastDigits == null || lastDigits == null)
        }
    return copy(target = found?.id)
}
