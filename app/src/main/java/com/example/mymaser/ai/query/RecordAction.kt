package com.example.mymaser.ai.query

import com.example.mymaser.ai.reading.receiptNumber
import com.example.mymaser.ai.review.EntryPatch
import com.example.mymaser.core.usableAmount
import com.example.mymaser.document.normalizeCurrency
import java.time.DateTimeException
import java.time.LocalDate
import kotlinx.serialization.json.JsonObject

/** What a request asks to do with the records. [key] is how the form Gemini fills in says it. */
enum class ActionKind(val key: String) {
    Add("add"),
    AddUsual("add_usual"),
    Change("change"),
    Delete("delete")
}

/** Which entries a request is about. */
sealed interface ActionTarget {
    /** "This" or "these": what the answer before it was about, or those of the kind [of]. */
    data class LastAnswer(val of: QuerySubject = QuerySubject.Everything) : ActionTarget

    /** With [every], all that match rather than one of them. */
    data class Matching(val query: RecordQuery, val every: Boolean = false) : ActionTarget
}

/**
 * A request to change the records in a fixed form, which Gemini fills in from the request alone.
 * The phone prepares it, see [prepareAction], and nothing is saved until the user has reviewed it.
 */
sealed interface RecordAction {
    /** [of] is null when the request doesn't say whether it's income or a donation. */
    data class Add(
        val name: String,
        val amount: Double,
        val of: QuerySubject? = null,
        val currency: String? = null,
        val date: LocalDate? = null,
        val note: String = "",
        val followUp: Boolean = false,
        val remindOn: LocalDate? = null
    ) : RecordAction

    /** This month's monthly entries that aren't logged yet. */
    data class AddUsual(val of: QuerySubject, val name: String? = null) : RecordAction

    /** [currency] is the one the new amount was said in, if it was. */
    data class Change(
        val target: ActionTarget,
        val patch: EntryPatch,
        val currency: String? = null
    ) : RecordAction

    data class Delete(val target: ActionTarget) : RecordAction
}

/** The form's fields for a request, besides those of [QueryFields] that choose the entries. */
internal object ActionFields {
    const val ACTION = "action"
    const val LAST_ANSWER = "last_answer"
    const val EVERY = "every_match"
    const val CURRENCY = "currency"
    const val SET_NAME = "set_name"
    const val SET_AMOUNT = "set_amount"
    const val SET_DATE = "set_date"
    const val SET_TYPE = "set_type"
    const val SET_TAX_CREDIT = "set_tax_credit"
    const val SET_RECEIPT = "set_receipt_number"
    const val SET_NOTE = "set_note"
    const val TAKE_CARE = "take_care"
    const val REMIND_ON = "remind_on"

    const val MASER = "maser"
    const val TAX_ONLY = "tax_only"
    const val YES = "yes"
    const val NO = "no"

    /** An entry the user is finished with. */
    const val DONE = "done"

    /** These say something a question's form can't express; [EVERY] in one changes nothing. */
    val ONLY_FOR_REQUESTS = listOf(
        LAST_ANSWER, CURRENCY, SET_NAME, SET_AMOUNT, SET_DATE, SET_TYPE, SET_TAX_CREDIT,
        SET_RECEIPT, SET_NOTE, TAKE_CARE, REMIND_ON
    )
}

private const val MAX_NOTE = 500
private const val MAX_REMIND_YEARS = 2L

/** Reads a request's form as strictly as [parseQuery] reads a question's. */
internal fun parseAction(form: JsonObject, today: LocalDate): RecordAction? = try {
    ActionReader(form, today).action()
} catch (_: IllegalArgumentException) {
    null
} catch (_: DateTimeException) {
    null
}

private class ActionReader(form: JsonObject, private val today: LocalDate) {

    private val fields = FormReader(form)

    fun action(): RecordAction {
        val kind = fields.choice(ActionFields.ACTION, ActionKind.entries) { it.key }
        val patch = patch()
        val currency = fields.text(ActionFields.CURRENCY)?.let {
            requireNotNull(normalizeCurrency(it))
        }
        // The currency is a new amount's, and a new entry isn't one the last answer showed.
        require(currency == null || patch.amount != null)
        require(
            !fields.flag(ActionFields.LAST_ANSWER) ||
                kind == ActionKind.Change || kind == ActionKind.Delete
        )
        return when (requireNotNull(kind)) {
            ActionKind.Add -> add(patch, currency)

            ActionKind.AddUsual -> {
                require(patch == EntryPatch())
                val period = query().copy(name = null).also { require(it.isWide(it.period)) }.period
                require(period == QueryPeriod.AllTime || period == QueryPeriod.ThisMonth)
                val of = of() ?: QuerySubject.Everything
                require(of in KINDS)
                RecordAction.AddUsual(of, fields.name())
            }

            ActionKind.Change -> {
                require(patch != EntryPatch())
                RecordAction.Change(target(), patch, currency)
            }

            ActionKind.Delete -> {
                require(patch == EntryPatch())
                RecordAction.Delete(target().also { require(!it.isWholeHistory()) })
            }
        }
    }

    private fun of() = fields.choice(QueryFields.OF, QuerySubject.entries) { it.key }

    private fun add(patch: EntryPatch, currency: String?): RecordAction.Add {
        val of = of().takeIf { it != QuerySubject.Everything }
        require(of != QuerySubject.MaserFromIncome)
        // What a new entry can't have yet, or has in other fields.
        require(patch.name == null && patch.receipt == null && patch.followUp != false)
        require(patch.isTaxOnly == null && patch.taxCredit == null)
        // The day it happened may be said as a period too, but not another one.
        val period = query().copy(name = null).also { require(it.isWide(it.period)) }.period
        val date = patch.date ?: today.takeIf { period == QueryPeriod.Today }
        require(period == QueryPeriod.AllTime || period.range(today) == DayRange(date, date))
        return RecordAction.Add(
            name = requireNotNull(fields.name()),
            amount = requireNotNull(patch.amount),
            of = of,
            currency = currency,
            date = date,
            note = patch.note.orEmpty(),
            followUp = patch.followUp == true,
            remindOn = patch.remindOn
        )
    }

    private fun query() = fields.query(today, QueryMeasure.Entries)

    private fun target(): ActionTarget {
        val query = query().also { require(it.makesSense(today)) }
        if (fields.flag(ActionFields.LAST_ANSWER)) {
            require(query.isWide())
            return ActionTarget.LastAnswer(query.of)
        }
        return ActionTarget.Matching(query, fields.flag(ActionFields.EVERY))
    }

    private fun patch(): EntryPatch {
        val followUp = when (yesOr(ActionFields.TAKE_CARE, ActionFields.DONE)) {
            ActionFields.YES -> true
            ActionFields.DONE -> false
            else -> null
        }
        val remindOn = fields.day(ActionFields.REMIND_ON)?.also {
            require(it.isAfter(today) && !it.isAfter(today.plusYears(MAX_REMIND_YEARS)))
            require(followUp != false)
        }
        val type = fields.choice(
            ActionFields.SET_TYPE,
            listOf(ActionFields.MASER, ActionFields.TAX_ONLY)
        ) { it }
        return EntryPatch(
            name = fields.name(ActionFields.SET_NAME),
            amount = fields.amount(ActionFields.SET_AMOUNT)?.let {
                requireNotNull(usableAmount(it))
            },
            date = fields.day(ActionFields.SET_DATE)?.also { require(!it.isAfter(today)) },
            isTaxOnly = type?.let { it == ActionFields.TAX_ONLY },
            taxCredit = yesOr(ActionFields.SET_TAX_CREDIT, ActionFields.NO)
                ?.let { it == ActionFields.YES },
            receipt = fields.text(ActionFields.SET_RECEIPT)?.let {
                requireNotNull(receiptNumber(it)?.takeIf { it.any(Char::isDigit) })
            },
            note = fields.text(ActionFields.SET_NOTE)?.also { require(it.length <= MAX_NOTE) },
            followUp = followUp,
            remindOn = remindOn
        )
    }

    private fun yesOr(key: String, other: String): String? =
        fields.choice(key, listOf(ActionFields.YES, other)) { it }

    private companion object {
        val KINDS = setOf(QuerySubject.Everything, QuerySubject.Income, QuerySubject.Donations)
    }
}

/** Nothing but the kind of entry, and [within], narrows it down. */
private fun RecordQuery.isWide(within: QueryPeriod = QueryPeriod.AllTime) = name == null &&
    period == within && groupBy == null && compareWith == null && min == null && max == null &&
    sort == null &&
    limit == null

private fun ActionTarget.isWholeHistory() = this is ActionTarget.Matching && every && query.isWide()

/** The request with its names, and its note, put through [change]. */
internal fun RecordAction.mapText(change: (String) -> String): RecordAction = when (this) {
    is RecordAction.Add -> copy(name = change(name), note = change(note))

    is RecordAction.AddUsual -> copy(name = name?.let(change))

    is RecordAction.Change -> copy(
        target = target.mapName(change),
        patch = patch.copy(name = patch.name?.let(change), note = patch.note?.let(change))
    )

    is RecordAction.Delete -> copy(target = target.mapName(change))
}

private fun ActionTarget.mapName(change: (String) -> String): ActionTarget = when (this) {
    is ActionTarget.LastAnswer -> this
    is ActionTarget.Matching -> copy(query = query.copy(name = query.name?.let(change)))
}

/** The request about [name] instead, which the user picked from the suggestions. */
internal fun RecordAction.about(name: String): RecordAction = when (this) {
    is RecordAction.Add -> copy(name = name)
    is RecordAction.AddUsual -> copy(name = name)
    is RecordAction.Change -> copy(target = target.about(name))
    is RecordAction.Delete -> copy(target = target.about(name))
}

private fun ActionTarget.about(name: String): ActionTarget = when (this) {
    is ActionTarget.LastAnswer -> this
    is ActionTarget.Matching -> copy(query = query.copy(name = name))
}
