package com.example.mymaser.finance.domain

import com.example.mymaser.finance.data.Account
import com.example.mymaser.finance.data.ShopRule
import com.example.mymaser.finance.data.Statement
import com.example.mymaser.finance.data.Txn
import com.example.mymaser.finance.statement.StatementKind
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import kotlin.math.abs

/** A transaction with what it's for and how much of it counts in a month's totals. */
data class SortedTxn(
    val txn: Txn,
    val kind: StatementKind,
    /** Null when nothing tells. */
    val category: Category?,
    /** Installments count when they're charged, as the purchase may be of a year ago. */
    val countedOn: LocalDate = txn.day,
    /** Of the amount; less than all for a card's bill, as its purchases count themselves. */
    val counted: Long = txn.amount,
    /** By the user, for it alone or for all of its name. */
    val isDecided: Boolean = false,
    /** The bank's line for the same one as this card's, which the user may have decided about. */
    val twin: Txn? = null,
    /** Whether it's known to be between the user's own accounts, so nothing came in or out. */
    val isBetweenOwn: Boolean = false
) {
    val flow: CategoryFlow
        get() = when {
            isBetweenOwn -> CategoryFlow.Neither
            category != null -> category.flow
            isMoneyIn(txn.amount, kind) -> CategoryFlow.In
            else -> CategoryFlow.Out
        }
}

/** A bank may show a transfer or a bill a few days after it was made, over a weekend or holiday. */
private const val MATCH_DAYS = 3L

/** How long after a card's statement its bill is paid, when it doesn't say when. */
private const val BILL_WITHIN_DAYS = 40L

/** From this many bills on, trying which of them add up to a payment takes too long. */
private const val MAX_BILLS_TOGETHER = 10

/**
 * Tells what each of [txns] is for: what the user chose, else a rule they taught, what it's
 * matched with, or its words. For what two statements list, a choice for either goes for both.
 * [isDonationName] knows the names the user gives maser to.
 *
 * Nothing of this is stored but the user's own choices, so it's right again by itself when a
 * statement is added or undone.
 */
fun sortTxns(
    accounts: List<Account>,
    statements: List<Statement>,
    txns: List<Txn>,
    rules: List<ShopRule>,
    isDonationName: (String) -> Boolean = { false }
): List<SortedTxn> {
    val kinds = accounts.associate { it.id to it.kind }
    val lastDays = statements.associate { it.id to it.lastDay }
    val taught = rules.associate { it.key to Category.fromName(it.category) }
    val byWords = mutableMapOf<Pair<String, StatementKind>, Category?>()
    val donations = mutableMapOf<String, Boolean>()
    val drafts = txns.mapNotNull { txn ->
        val kind = kinds[txn.accountId] ?: return@mapNotNull null
        val key = txn.ruleKey(kind)
        val name = shopKey(txn.description)
        val lastDay = lastDays[txn.statementId]
        Draft(
            txn = txn,
            kind = kind,
            chargedOn = txn.chargeDay ?: lastDay,
            countedOn = txn.countedOn(lastDay),
            chosen = Category.fromName(txn.category),
            rule = txn.ruleKeys(kind).firstNotNullOfOrNull(taught::get),
            words = key?.let {
                byWords.getOrPut(key to kind) { categoryByWords(name, txn.amount, kind) }
            },
            isDonation = !isMoneyIn(txn.amount, kind) &&
                donations.getOrPut(name) { isDonationName(name) }
        )
    }
    val sure = matchTransfers(drafts, accounts)
    val debits = matchDebits(drafts)
    val unpaid = drafts.filter { it.txn.id !in debits && it.txn.id !in sure }
    val payments = matchCardBills(unpaid, accounts, isMoneyBack = false) +
        matchCardBills(unpaid, accounts, isMoneyBack = true)
    // People may be called as a card is, so what settles nothing of a bill may be a transfer.
    val unsettled = unpaid.filter { (payments[it.txn.id] ?: it.txn.amount) == it.txn.amount }
    val transfers = sure + matchTransfers(unsettled, accounts, mayNameCard = true)
    return drafts.map { draft ->
        val id = draft.txn.id
        val payment = payments[id]
        val twin = debits[id]
        SortedTxn(
            txn = draft.txn,
            kind = draft.kind,
            category = when {
                id in transfers -> Category.Transfer

                // Of money in, what no refunds come to may be income.
                payment != null && (payment == 0L || draft.txn.amount < 0) -> Category.CardPayment

                draft.kind == StatementKind.Card && twin != null -> draft.categoryWith(twin)

                // Not sooner, as what says only that may still be a card's bill or cash.
                else -> draft.category ?: Category.Transfer.takeIf {
                    saysOnlyMoved(shopKey(draft.txn.description))
                }
            },
            countedOn = draft.countedOn,
            counted = when {
                draft.kind == StatementKind.Bank && twin != null -> 0
                else -> payment ?: draft.txn.amount
            },
            isDecided = draft.isDecided,
            twin = twin?.txn?.takeIf { draft.kind == StatementKind.Card },
            isBetweenOwn = id in transfers || draft.saysOwn
        )
    }
}

/** An installment's day is that of a purchase maybe long past, and it's paid when it's charged. */
private fun Txn.countedOn(lastDayOfStatement: LocalDate?): LocalDate =
    (chargeDay ?: lastDayOfStatement).takeIf { installment != null } ?: day

private class Draft(
    val txn: Txn,
    val kind: StatementKind,
    val chargedOn: LocalDate?,
    val countedOn: LocalDate,
    /** By the user, for it alone. */
    val chosen: Category?,
    /** By the user, for all of its name. */
    val rule: Category?,
    val words: Category?,
    /** Whether it's to one the user gives maser to. */
    val isDonation: Boolean
) {
    /** Which no match overrules. */
    val isDecided = chosen != null || rule != null

    /** A whole name of the user's own says more than one word that many names have. */
    val category = chosen ?: rule ?: if (isDonation) Category.Donations else words

    val isCash get() = words == Category.Cash

    /** Whether the bank calls it a transfer to the user's own account, which may not be here. */
    val saysOwn get() = !isDecided && category == Category.Transfer

    /** Whether a card company is on the other side. */
    val namesCard = category == Category.CardPayment ||
        (category == null && isMoneyIn(txn.amount, kind) && namesCard(shopKey(txn.description)))

    /** What it's for when [twin] is the same one in another statement. */
    fun categoryWith(twin: Draft): Category? =
        chosen ?: twin.chosen ?: rule ?: twin.rule ?: category

    /** Whether it names an account or card by the last [digits] of it, as all there is or masked. */
    fun mentions(digits: String?): Boolean {
        val number = Regex("(?<!\\d)${digits ?: return false}(?!\\d)")
        return listOf(txn.description, txn.details, txn.reference).any(number::containsMatchIn)
    }
}

private fun daysBetween(a: LocalDate, b: LocalDate) = abs(ChronoUnit.DAYS.between(a, b))

/**
 * The two sides of transfers between the user's own bank accounts: the same amount out of one and
 * into another around one day. One of them has to say it's a transfer, or name the other account,
 * as a rent may be as much as a salary.
 */
private fun matchTransfers(
    drafts: List<Draft>,
    accounts: List<Account>,
    mayNameCard: Boolean = false
): Set<Long> {
    val digits = accounts.associate { it.id to it.lastDigits }

    fun Draft.saysTransfer() = saysTransfer(shopKey(txn.description))
    val open = drafts.filter {
        it.kind == StatementKind.Bank && !it.isDecided && if (it.namesCard) {
            mayNameCard && it.saysTransfer()
        } else {
            it.category == null || it.category == Category.Transfer
        }
    }
    val incoming = open.filter { it.txn.amount > 0 }.groupBy { it.txn.currency to it.txn.amount }
    val pairs = open.filter { it.txn.amount < 0 }.flatMap { out ->
        incoming[out.txn.currency to -out.txn.amount].orEmpty().filter { into ->
            into.txn.accountId != out.txn.accountId &&
                daysBetween(into.txn.day, out.txn.day) <= MATCH_DAYS &&
                (
                    out.saysTransfer() || into.saysTransfer() ||
                        out.mentions(digits[into.txn.accountId]) ||
                        into.mentions(digits[out.txn.accountId])
                    )
        }.map { out to it }
    }
    val matched = mutableSetOf<Long>()
    pairs.sortedBy { [out, into] -> daysBetween(out.txn.day, into.txn.day) }
        .forEach { [out, into] ->
            if (out.txn.id in matched || into.txn.id in matched) return@forEach
            matched += out.txn.id
            matched += into.txn.id
        }
    return matched
}

/**
 * Cash, purchases charged at once and their refunds, which both the bank and the card list one by
 * one: the other side of each, by its id. The card's counts, and it's part of no bill. Cash goes by
 * its words, as what the user makes of one side doesn't make it two.
 */
private fun matchDebits(drafts: List<Draft>): Map<Long, Draft> {
    val [cards, banks] = drafts.partition { it.kind == StatementKind.Card }
    val onCards = cards.groupBy { it.txn.currency to it.txn.amount }
    val pairs = banks.filter { it.category != Category.CardPayment }.flatMap { bank ->
        onCards[bank.txn.currency to bank.txn.amount].orEmpty().map { card ->
            Triple(bank, card, daysBetween(bank.txn.day, card.txn.chargeDay ?: card.txn.day))
        }.filter { [_, card, days] ->
            val key = shopKey(bank.txn.description)
            days <= MATCH_DAYS && (
                (key.isNotEmpty() && key == shopKey(card.txn.description)) ||
                    (bank.isCash && card.isCash)
                )
        }
    }
    val matched = mutableMapOf<Long, Draft>()
    pairs.sortedBy { it.third }.forEach { [bank, card, _] ->
        if (bank.txn.id in matched || card.txn.id in matched) return@forEach
        matched[bank.txn.id] = card
        matched[card.txn.id] = bank
    }
    return matched
}

/** What a card's statement says is charged, or given back, at once. */
private class Bill(
    val accountId: Long,
    val currency: String,
    /** What of it no payment was found for yet, whichever way it goes. */
    var left: Long,
    val purchases: Int,
    /** Null when the statement gives no charge day, and then it's paid between the other two. */
    val day: LocalDate?,
    val from: LocalDate,
    val until: LocalDate
) {
    fun isDueAround(paidOn: LocalDate): Boolean = left > 0 && if (day != null) {
        daysBetween(day, paidOn) <= MATCH_DAYS
    } else {
        paidOn in from..until.plusDays(BILL_WITHIN_DAYS)
    }

    fun distance(paidOn: LocalDate) = daysBetween(day ?: until, paidOn)
}

/**
 * [purchases] are those charged together. Null when it's unknown when, or when it doesn't go the
 * way asked for: [isMoneyBack] is for refunds that come to more than the purchases.
 */
private fun billOf(purchases: List<Draft>, isMoneyBack: Boolean): Bill? {
    val txn = purchases.first().txn
    val sum = purchases.sumOf { it.txn.amount }
    val total = if (isMoneyBack) sum else -sum
    val until = purchases.first().chargedOn
    if (until == null || total <= 0) return null
    // A statement of several months, with no charge days, is paid month by month.
    val firstDay = purchases.filter { it.txn.installment == null }.minOfOrNull { it.txn.day }
    return Bill(
        accountId = txn.accountId,
        currency = txn.currency,
        left = total,
        purchases = purchases.size,
        day = txn.chargeDay,
        from = minOf(until, firstDay?.plusMonths(1) ?: until),
        until = until
    )
}

/**
 * How much still counts of each bank line that settles a card's bill, by its id: nothing when the
 * card's purchases add up to it, and what's missing of them otherwise, all of it for a card that
 * wasn't imported. So what's spent adds up to what left the bank, whatever was imported.
 */
private fun matchCardBills(
    drafts: List<Draft>,
    accounts: List<Account>,
    isMoneyBack: Boolean
): Map<Long, Long> {
    val cards = accounts.filter { it.kind == StatementKind.Card }
    val bills = drafts.filter { it.kind == StatementKind.Card }.groupBy {
        // Without a charge day all that one statement brought is one bill.
        val statement = it.txn.statementId.takeIf { _ -> it.txn.chargeDay == null }
        listOf(it.txn.accountId, it.txn.currency, it.txn.chargeDay, statement)
    }.values.mapNotNull { billOf(it, isMoneyBack) }

    val lines = drafts.filter {
        it.kind == StatementKind.Bank && it.txn.amount > 0 == isMoneyBack && !it.isDecided &&
            (it.category == null || it.category == Category.CardPayment)
    }
    val [named, others] = lines.partition { it.namesCard }
    val counted = mutableMapOf<Long, Long>()

    /** Only of the card the [line] names, if it's one of the user's. */
    fun billsFor(line: Draft): List<Bill> {
        val due = bills.filter { it.currency == line.txn.currency && it.isDueAround(line.txn.day) }
        val mentioned = cards.filter { line.mentions(it.lastDigits) }.map { it.id }
        return if (mentioned.isEmpty()) due else due.filter { it.accountId in mentioned }
    }

    fun settle(line: Draft, paid: List<Bill>) {
        var missing = abs(line.txn.amount)
        paid.forEach { bill ->
            val part = minOf(missing, bill.left)
            bill.left -= part
            missing -= part
        }
        counted[line.txn.id] = if (isMoneyBack) missing else -missing
    }

    fun settleAll(lines: List<Draft>) {
        lines.forEach { line ->
            val exact = billsFor(line).filter {
                // One purchase as much as a line that doesn't name a card proves nothing.
                it.left == abs(line.txn.amount) && (line in named || it.purchases > 1)
            }
            val bill = exact.minByOrNull { it.distance(line.txn.day) } ?: return@forEach
            settle(line, listOf(bill))
        }

        fun open() = lines.filter { it in named && it.txn.id !in counted }
        // One line may pay the bills of several cards.
        open().forEach { line ->
            billsAddingUpTo(abs(line.txn.amount), billsFor(line))?.let { settle(line, it) }
        }
        open().sortedBy { it.txn.day }.forEach { settle(it, billsFor(it)) }
    }

    // A line that names its card goes first, or another could take the only bill it can pay.
    val mentioning = named.filter { line -> cards.any { line.mentions(it.lastDigits) } }.toSet()
    settleAll(mentioning.toList())
    settleAll(named.filter { it !in mentioning } + others)
    return counted
}

private fun billsAddingUpTo(amount: Long, bills: List<Bill>): List<Bill>? {
    if (bills.size !in 2..MAX_BILLS_TOGETHER) return null
    return (1 until (1 shl bills.size)).asSequence()
        .map { choice -> bills.filterIndexed { index, _ -> choice shr index and 1 == 1 } }
        .firstOrNull { chosen -> chosen.sumOf { it.left } == amount }
}
