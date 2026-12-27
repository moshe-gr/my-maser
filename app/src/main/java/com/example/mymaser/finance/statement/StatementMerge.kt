package com.example.mymaser.finance.statement

import com.example.mymaser.document.UNREADABLE_CELL
import com.example.mymaser.history.nameKey
import java.time.LocalDate

/** What's needed of a stored transaction to tell whether a statement lists it again. */
data class KnownRow(
    val id: Long,
    val day: LocalDate,
    val amount: Long,
    val currency: String,
    val description: String,
    val chargeDay: LocalDate? = null,
    val reference: String = "",
    val installment: Int? = null
)

enum class RowState {
    New,

    /** Already stored from an earlier statement. */
    Known,

    /** The same day and amount as a stored one that nothing else matches, but described differently. */
    Unsure
}

data class MergedRow(val row: StatementRow, val state: RowState, val known: KnownRow? = null)

/**
 * Tells which of [rows] are already [stored] for the same account, as statements overlap. Each
 * stored transaction stands for one row at most, so two equal purchases on one day both stay, and
 * importing a statement again adds nothing.
 */
fun mergeStatement(rows: List<StatementRow>, stored: List<KnownRow>): List<MergedRow> {
    val merged = rows.map { MergedRow(it, RowState.New) }.toMutableList()
    val storedByMove = stored.groupBy { Triple(it.day, it.amount, it.currency) }
    rows.withIndex().groupBy { Triple(it.value.day, it.value.amount, it.value.currency) }
        .forEach { [move, group] ->
            val known = storedByMove[move] ?: return@forEach
            val pairs = Pairing(group.map { it.value.traits() }, known.map { it.traits() })
            Likeness.entries.forEach(pairs::settle)
            group.forEachIndexed { index, [place, row] ->
                val [match, likeness] = pairs.of(index) ?: return@forEachIndexed
                val state = if (likeness.isSure) RowState.Known else RowState.Unsure
                merged[place] = MergedRow(row, state, known[match])
            }
        }
    return merged
}

/** What a row and a stored transaction of the same day and amount have in common, surest first. */
private enum class Likeness {
    Both,
    Name,

    /** Another kind of file may cut a description short, or write it otherwise. */
    Reference,

    /**
     * The same as far as is kept of a number they name, which may be two accounts' or people's, or as
     * could be read of a picture.
     */
    Masked,
    Neither;

    val isSure get() = this <= Reference
}

private class Traits(
    description: String,
    reference: String,
    val chargeDay: LocalDate?,
    val installment: Int?
) {
    val name = nameKey(description)

    /** Also when it's missing, such as one the user covered: two of those may be two purchases. */
    val isNameMasked = MASK in description || name.isEmpty() || name == UNREADABLE_CELL
    val reference = referenceKey(reference)

    /** The same if a slash inside it is part of the number, as in the account `12/345/67890`. */
    val joinedReference = referenceKey(reference.visible().replace(SLASH_INSIDE, ""))
    val referenceWords = WORD.findAll(reference.visible()).map { it.value.lowercase() }.toSet()
    val isReferenceMasked = MASK in reference
}

private fun StatementRow.traits() = Traits(description, reference, chargeDay, installment?.number)

private fun KnownRow.traits() = Traits(description, reference, chargeDay, installment)

private val WORD = Regex("\\p{L}+")
private val NUMBER = Regex("($MASK)?(\\d+)")

/**
 * Whether the numbers of two references may be the same in turn, as far as is kept of them. Only
 * one names an account in words the app knows, so they can't be the same all through.
 */
private fun agree(reference: String, other: String): Boolean {
    val [numbers, others] = listOf(reference, other).map { text ->
        NUMBER.findAll(text).map { it.groupValues[2] to it.groupValues[1].isNotEmpty() }.toList()
    }
    return numbers.size == others.size && numbers.zip(others).all { [mine, theirs] ->
        val [number, isCut] = mine
        val [their, isTheirsCut] = theirs
        when {
            isCut -> their.padStart(number.length, '0').endsWith(number)
            isTheirsCut -> number.padStart(their.length, '0').endsWith(their)
            else -> number == their
        }
    }
}

/** Null when both say something about themselves that can't be true of one transaction. */
private fun likeness(row: Traits, known: Traits): Likeness? {
    fun differ(mine: Any?, other: Any?) = mine != null && other != null && mine != other
    val areBothThere = row.reference.isNotEmpty() && known.reference.isNotEmpty()
    // What's kept of a masked one can tell that they differ, but not that they're the same.
    val isMasked = row.isReferenceMasked || known.isReferenceMasked
    val hasReferences = areBothThere && !isMasked
    val isOneMasked = areBothThere && row.isReferenceMasked != known.isReferenceMasked
    // One may say less, but words of its own may be another person's name.
    val maySayOther = isOneMasked && !row.referenceWords.containsAll(known.referenceWords) &&
        !known.referenceWords.containsAll(row.referenceWords)
    val areOthers = if (isOneMasked) {
        !agree(row.reference, known.reference) &&
            !agree(row.joinedReference, known.joinedReference)
    } else {
        row.reference != known.reference
    }
    return when {
        differ(row.chargeDay, known.chargeDay) || differ(row.installment, known.installment) ||
            (areBothThere && areOthers) -> null

        row.name == known.name -> when {
            hasReferences -> Likeness.Both

            // Nor does the balance after it tell: money back in between makes it the same.
            row.isNameMasked || maySayOther -> Likeness.Masked

            else -> Likeness.Name
        }

        hasReferences -> Likeness.Reference

        else -> Likeness.Neither
    }
}

/** Pairs as many [rows] as can be with a [stored] transaction of their own. */
private class Pairing(private val rows: List<Traits>, private val stored: List<Traits>) {
    private val storedOf = arrayOfNulls<Int>(rows.size)
    private val rowOf = arrayOfNulls<Int>(stored.size)

    fun of(row: Int): Pair<Int, Likeness>? =
        storedOf[row]?.let { it to likeness(rows[row], stored[it])!! }

    /** Finds a pair, at least [least] alike, for rows that have none yet. */
    fun settle(least: Likeness) {
        // What led nowhere for one row does for the next too, until a pair is made.
        var seen = BooleanArray(stored.size)
        rows.indices.filter { storedOf[it] == null }.forEach { row ->
            if (place(row, least, seen)) seen = BooleanArray(stored.size)
        }
    }

    /** A row paired earlier moves to another transaction when that leaves its own to this one. */
    private fun place(row: Int, least: Likeness, seen: BooleanArray): Boolean {
        val reachedFrom = IntArray(stored.size)
        val asking = ArrayDeque(listOf(row))
        while (asking.isNotEmpty()) {
            val asks = asking.removeFirst()
            // One that's surely known isn't put in doubt for another.
            val enough = if (of(asks)?.second?.isSure == true) {
                minOf(least, Likeness.Reference)
            } else {
                least
            }
            val fitting = stored.indices.filter { known ->
                !seen[known] && likeness(rows[asks], stored[known])?.let { it <= enough } == true
            }
            fitting.forEach {
                seen[it] = true
                reachedFrom[it] = asks
            }
            val free = fitting.firstOrNull { rowOf[it] == null }
            if (free != null) {
                shift(row, free, reachedFrom)
                return true
            }
            asking += fitting.mapNotNull { rowOf[it] }
        }
        return false
    }

    private fun shift(row: Int, free: Int, reachedFrom: IntArray) {
        var known: Int? = free
        while (known != null) {
            val mover = reachedFrom[known]
            val left = storedOf[mover]
            storedOf[mover] = known
            rowOf[known] = mover
            known = left.takeIf { mover != row }
        }
    }
}

private val SLASH_INSIDE = Regex("(?<=\\d)/(?=\\d)")
private val BETWEEN_DIGITS = Regex("[\\s\\-־–]")

/** One kind of file may write `account: ` where another has `account `. */
private val AFTER_LABEL = Regex("[:.#]+(?=$MASK)")

/** The same reference is `0012345` in a PDF and 12345 in Excel. Empty when there's none. */
private fun referenceKey(reference: String): String =
    reference.visible().replace(BETWEEN_DIGITS, "").replace(AFTER_LABEL, "").trimStart('0')
