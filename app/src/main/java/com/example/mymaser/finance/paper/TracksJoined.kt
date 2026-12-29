package com.example.mymaser.finance.paper

import java.time.LocalDate

/**
 * The loans or tracks of a table and the day it's of. One that doesn't say it is of the day of the
 * balances, so the day is null only when no balance has one.
 */
internal class OwedTable(val loans: List<ReadLoan>, val day: LocalDate?)

internal class JoinedTracks(
    val tracks: List<Track>,
    /** One of them has another balance in another table, or may be the same as another one here. */
    val hasOtherBalances: Boolean,
    /** The newest day, when the tables tell of the same loans on several. */
    val day: LocalDate?,
    /** How many loans each of the tables has that weren't in one before it. */
    val added: List<Int>
) {
    val loans: List<ReadLoan> get() = tracks.map { it.loan }
    val sum: Long get() = loans.sumOf { it.balance ?: 0L }
}

/** What one table says of a loan, and of which day. */
private class Said(val loan: ReadLoan, val day: LocalDate?)

/**
 * A loan as all of the tables that tell of it say, with what's owed on it as of [day]. What tells
 * it from others is worked out once, as each is held against all of them.
 */
internal class Track private constructor(private val said: List<Said>, val day: LocalDate?) {
    constructor(loan: ReadLoan, day: LocalDate?) : this(listOf(Said(loan, day)), day)

    /** What's said of the balance's own day stands before the rest, and then what's newest. */
    val loan: ReadLoan = said
        .sortedWith(compareByDescending<Said> { it.day == day }.thenByDescending { it.day })
        .map { it.loan }
        .reduce { one, other -> one.with(other) }
        .let { loan ->
            // What was owed on another day doesn't stand for a balance that can't be read.
            val now = said.filter { it.day == day }.map { it.loan }
            loan.copy(
                balance = now.firstNotNullOfOrNull { it.balance },
                principal = now.firstNotNullOfOrNull { it.principal }
            )
        }
    val key: String? = loan.name?.let(::labelKey)

    /** Whether [other], out of another table, may be the same loan by its name and its number. */
    fun mayBe(other: Track): Boolean = isSame(key, other.key) &&
        isSame(loan.lastDigits, other.loan.lastDigits) &&
        ((key != null && other.key != null) || hasNumberOf(other))

    fun hasNumberOf(other: Track) =
        loan.lastDigits != null && loan.lastDigits == other.loan.lastDigits

    fun hasBalanceOf(other: Track) = loan.balance != null && loan.balance == other.loan.balance

    /** Whether [other] may be the same one by another name, as it owes just as much at its rate. */
    fun isLike(other: Track) = hasBalanceOf(other) && loan.balance != 0L &&
        loan.yearlyRate != null && loan.yearlyRate == other.loan.yearlyRate &&
        isSame(loan.lastDigits, other.loan.lastDigits)

    /** An interest that isn't the same is another track's, unless it's of another day. */
    fun mayHaveRateOf(other: Track) = said.all { one ->
        other.said.all {
            isSame(one.loan.yearlyRate, it.loan.yearlyRate) || isOtherDay(one.day, it.day)
        }
    }

    fun mayHaveDetailsOf(other: Track) = mayBe(other) && mayHaveRateOf(other)

    fun isOfOtherDay(other: Track) = isOtherDay(day, other.day)

    /**
     * Whether they surely are one: tracks of two loans may have one name, but not one number too,
     * or the same amount.
     */
    fun isSurely(other: Track): Boolean {
        val isByNumber = hasNumberOf(other) && mayHaveRateOf(other)
        val isByBalance =
            hasBalanceOf(other) && isSame(loan.yearlyRate, other.loan.yearlyRate)
        return mayBe(other) && (isByNumber || isByBalance)
    }

    /** Both in one, with the balance of the newer. */
    fun with(other: Track) = Track(said + other.said, listOfNotNull(day, other.day).maxOrNull())

    /** This one with what [details] says of it too. */
    fun withDetails(details: Track) = Track(said + details.said, day)

    /** Whether it's another balance, or can't be told to be the same. */
    fun differsFrom(other: Track): Boolean {
        val [one, two] = listOf(loan.balance, other.loan.balance)
        if (one == null && two == null) return false
        if (one == null || two == null) return !hasNumberOf(other) || isOfOtherDay(other)
        return !isNear(one, two)
    }
}

internal fun isSame(one: Any?, other: Any?) = one == null || other == null || one == other

private fun isOtherDay(one: LocalDate?, other: LocalDate?) = !isSame(one, other)

/** What [this] doesn't say and [other] does, when nothing they both say differs but the balance. */
internal fun ReadLoan.with(other: ReadLoan) = copy(
    name = name ?: other.name,
    lastDigits = lastDigits ?: other.lastDigits,
    balance = balance ?: other.balance,
    yearlyRate = yearlyRate ?: other.yearlyRate,
    payment = payment ?: other.payment,
    isLinked = isLinked || other.isLinked,
    borrowed = borrowed ?: other.borrowed,
    paidBack = paidBack ?: other.paidBack,
    total = total ?: other.total,
    count = count ?: other.count,
    firstDay = firstDay ?: other.firstDay,
    lastDay = lastDay ?: other.lastDay,
    nextRateDay = nextRateDay ?: other.nextRateDay
)

/**
 * The loans of all [tables], each of them once. A table whose every track is in one before it by
 * name tells of the same ones, on another day or in another way. That's said, as two loans may have
 * tracks of the same names too; only when one of the [printed] totals is of all of them, they're
 * surely two. Nothing is a total of what was owed on several days.
 */
internal fun joinedTracks(tables: List<OwedTable>, printed: List<Long>): JoinedTracks {
    val joined = joined(tables, byName = true)
    val isOfOneDay = tables.mapNotNull { it.day }.distinct().size <= 1
    if (!joined.hasOtherBalances || !isOfOneDay) return joined
    val apart = joined(tables, byName = false)
    val isAll = apart.loans.all { it.balance != null } && printed.any { isNear(it, apart.sum) }
    return if (isAll) apart else joined
}

/** With [byName] false, those that are the same by name alone are taken for two. */
private fun joined(tables: List<OwedTable>, byName: Boolean): JoinedTracks {
    val all = mutableListOf<Track>()
    var hasOthers = false
    var newest: LocalDate? = null

    fun join(place: Int, track: Track) {
        val known = all[place]
        if (known.differsFrom(track)) hasOthers = true
        if (known.isOfOtherDay(track)) {
            newest = listOfNotNull(newest, known.day, track.day).max()
        }
        all[place] = known.with(track)
    }
    val added = tables.map { table ->
        // Only those that were there before, as each row of one table is a loan of its own.
        val known = all.toList()
        val tracks = table.loans.map { Track(it, table.day) }
        val found = tracks.map { track -> known.placeOf(track, tracks) }
        // Two of one table can't both be the same one.
        val places = found.map { at -> at?.takeIf { found.count { it == at } == 1 } }
        val taken = places.filterNotNull().toSet()
        val left = tracks.filterIndexed { at, _ -> places[at] == null }
        val options = left.map { track ->
            known.indices.filter { it !in taken && known[it].mayBe(track) }
        }
        val named = options.mapNotNull { it.singleOrNull() }.distinct()
        val areSame = named.size == left.size &&
            left.indices.all { known[named[it]].mayHaveRateOf(left[it]) }
        tracks.forEachIndexed { at, track -> places[at]?.let { join(it, track) } }
        when {
            byName && areSame -> left.forEachIndexed { at, track -> join(named[at], track) }

            else -> {
                val isLikeOthers = left.any { track ->
                    known.indices.any { it !in taken && known[it].isLike(track) }
                }
                if (byName && (isLikeOthers || options.any { it.isNotEmpty() })) hasOthers = true
                all += left
            }
        }
        if (byName && areSame) 0 else left.size
    }
    return JoinedTracks(all, hasOthers, newest, added)
}

/** The place of the only one here that [track], one of [all] in its table, surely is. */
private fun List<Track>.placeOf(track: Track, all: List<Track>): Int? {
    val places = indices.filter { this[it].isSurely(track) }
    return places.singleOrNull()?.takeIf { all.count { it.mayBe(track) } == 1 }
        ?: places.singleOrNull { this[it].hasBalanceOf(track) }
}

/**
 * These with what [details] says of them, each of them told by its number or its name, and by its
 * rate where both say it.
 */
internal fun List<Track>.withDetails(details: OwedTable): List<Track> {
    val tracks = details.loans.map { Track(it, details.day) }
    return map { one ->
        // Two of one name can't be told apart.
        val own = tracks.singleOrNull { one.mayHaveDetailsOf(it) }
            ?.takeIf { track -> count { it.mayHaveDetailsOf(track) } == 1 }
        if (own == null) one else one.withDetails(own)
    }
}

/** How many loans [details] tells of that are none of these, as far as it can be told. */
internal fun List<Track>.missingOf(details: OwedTable): Int {
    val tracks = details.loans.map { Track(it, details.day) }
        .distinctBy { Triple(it.key, it.loan.lastDigits, it.loan.yearlyRate) }
    val others = tracks.filter { track -> none { it.mayHaveDetailsOf(track) } }
    val isNumbered = all { it.loan.lastDigits != null }
    // The same track may be called otherwise in each table, unless others are called the same.
    val isByName = all { it.key != null } && tracks.any { track -> any { it.mayBe(track) } }
    val missing = others.count { track ->
        // One of the same name and another rate is another one.
        any { it.mayBe(track) } ||
            if (track.loan.lastDigits != null) isNumbered else isByName && track.key != null
    }
    return maxOf(missing, tracks.size - size, 0)
}
