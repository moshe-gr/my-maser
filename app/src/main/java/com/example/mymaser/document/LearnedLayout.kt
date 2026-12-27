package com.example.mymaser.document

import com.example.mymaser.preferences.MaserBasis

/** What a document's amount is. A payslip's pay is only read for a user who counts that one. */
enum class LearnedAmount { Paid, Gross, Net }

/** Where a value is, seen from its label: in the same text, to one side of it, or under it. */
enum class LabelSide { Same, Left, Right, Under }

/** The value beside [label], a hash. In the label's own text it's the number at [index]. */
data class ValuePlace(val label: String, val side: LabelSide, val index: Int = 0)

/**
 * Where one organisation's documents print what an entry needs, learned from one Gemini read and the
 * user confirmed. Words of the document are kept only as hashes, and none of its amounts, dates or
 * numbers are. A value printed in several places has them all, as long as each document agreed.
 */
data class LearnedLayout(
    val isDonation: Boolean,
    val amountIs: LearnedAmount,
    /** The organisation's name as printed, a hash, and how many letters it has. */
    val name: String,
    val nameLength: Int,
    val currency: String?,
    /** All currencies on the page, so a receipt in another one isn't taken for the same. */
    val currenciesShown: Set<String>,
    val taxCredit: Boolean,
    /** The page's own words, all of which another document needs to be read the same way. */
    val words: Set<String>,
    val amount: Set<ValuePlace>,
    val date: Set<ValuePlace> = emptySet(),
    /** Only for a payslip without a [date]. */
    val payMonth: Set<ValuePlace> = emptySet(),
    val receipt: Set<ValuePlace> = emptySet(),
    /** Tells the same document read twice from two that agree. */
    val lastDocument: String,
    val confirmations: Int = 1
) {
    val isTrusted get() = confirmations >= TRUSTED_AFTER

    fun suits(basis: MaserBasis) = when (amountIs) {
        LearnedAmount.Paid -> true
        LearnedAmount.Gross -> basis == MaserBasis.Gross
        LearnedAmount.Net -> basis == MaserBasis.Net
    }

    private fun isAbout(other: LearnedLayout) =
        isDonation == other.isDonation && amountIs == other.amountIs && name == other.name

    /** Leaves only what this and a [newer] document agree on; null when that isn't enough. */
    private fun confirmedBy(newer: LearnedLayout): LearnedLayout? {
        val isSameKind = isAbout(newer) && currency == newer.currency &&
            currenciesShown == newer.currenciesShown && taxCredit == newer.taxCredit
        if (!isSameKind) return null
        if (lastDocument == newer.lastDocument) return this

        fun shared(places: (LearnedLayout) -> Set<ValuePlace>): Set<ValuePlace>? {
            val both = places(this) intersect places(newer)
            return both.takeIf {
                it.isNotEmpty() || (places(this).isEmpty() && places(newer).isEmpty())
            }
        }
        return copy(
            words = (words intersect newer.words).takeIf { it.size >= MIN_WORDS } ?: return null,
            amount = shared { it.amount } ?: return null,
            date = shared { it.date } ?: return null,
            payMonth = shared { it.payMonth } ?: return null,
            receipt = shared { it.receipt } ?: return null,
            lastDocument = newer.lastDocument,
            confirmations = confirmations + 1
        )
    }

    companion object {
        /** The [stored] layouts once the user confirmed what [seen] is from. */
        internal fun learning(
            stored: List<LearnedLayout>,
            seen: LearnedLayout
        ): List<LearnedLayout> {
            stored.forEachIndexed { index, layout ->
                layout.confirmedBy(seen)?.let {
                    return stored.filterIndexed { other, _ -> other != index } + it
                }
            }
            return (stored + seen).takeLast(MAX_LAYOUTS)
        }

        /** Without any layout that may have read a document the way [wrong] did. */
        internal fun forgetting(
            stored: List<LearnedLayout>,
            wrong: LearnedLayout
        ): List<LearnedLayout> = stored.filterNot { it.isAbout(wrong) }
    }
}

/** What saving a reviewed entry says about the layout it was read with. */
data class LayoutLesson(val layout: LearnedLayout, val wasRight: Boolean, val wasOnPhone: Boolean)

/** A wrong reading by Gemini teaches nothing; a wrong one by the phone undoes what it learned. */
internal fun List<LearnedLayout>.after(lessons: List<LayoutLesson>): List<LearnedLayout> =
    lessons.fold(this) { layouts, lesson ->
        when {
            lesson.wasRight && !lesson.wasOnPhone ->
                LearnedLayout.learning(layouts, lesson.layout)

            !lesson.wasRight && lesson.wasOnPhone ->
                LearnedLayout.forgetting(layouts, lesson.layout)

            // One still in use is the last to make room for others.
            lesson.layout in layouts -> layouts - lesson.layout + lesson.layout

            else -> layouts
        }
    }

/** The first document teaches a layout, and the second has to agree with it. */
private const val TRUSTED_AFTER = 2

private const val MAX_LAYOUTS = 50

/** Fewer words in common don't show that two documents have the same layout. */
internal const val MIN_WORDS = 3
