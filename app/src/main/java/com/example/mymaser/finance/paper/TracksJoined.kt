package com.example.mymaser.finance.paper

import java.time.LocalDate

/** The loans or tracks of a table that says what's owed, as of [day] when it says so. */
internal class OwedTable(val loans: List<ReadLoan>, val day: LocalDate?)

internal class JoinedTracks(
    val loans: List<ReadLoan>,
    /** One of them has another balance in another table, or may be the same as another one here. */
    val hasOtherBalances: Boolean,
    /** The newest day, when the tables tell of the same loans on several. */
    val day: LocalDate?,
    /** How many loans each of the tables has that weren't in one before it. */
    val added: List<Int>
) {
    val sum: Long get() = loans.sumOf { it.balance ?: 0L }
}

/** A loan with what tells it from others, worked out once as each is held against all of them. */
private class Track(val loan: ReadLoan, val day: LocalDate? = null) {
    val key: String? = loan.name?.let(::labelKey)

    /** Whether [other], out of another table, may be the same loan by its name and its number. */
    fun mayBe(other: Track): Boolean = isSame(key, other.key) &&
        isSame(loan.lastDigits, other.loan.lastDigits) &&
        ((key != null && other.key != null) || hasNumberOf(other))

    fun hasNumberOf(other: Track) =
        loan.lastDigits != null && loan.lastDigits == other.loan.lastDigits

    fun hasBalanceOf(other: Track) = loan.balance != null && loan.balance == other.loan.balance

    /** An interest that isn't the same is another track's, unless it changed since. */
    fun mayHaveRateOf(other: Track) =
        isSame(loan.yearlyRate, other.loan.yearlyRate) || isOfOtherDay(other)

    fun isOfOtherDay(other: Track) = day != null && other.day != null && day != other.day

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
    fun with(other: Track): Track {
        if (!isOfOtherDay(other)) return Track(loan.with(other.loan), day ?: other.day)
        val [newer, older] =
            listOf(this, other).sortedByDescending { it.day }
        // What was owed on another day doesn't stand for a balance that can't be read.
        return Track(newer.loan.with(older.loan).copy(balance = newer.loan.balance), newer.day)
    }

    /** Whether it's another balance, or can't be told to be the same. */
    fun differsFrom(other: Track): Boolean {
        val [one, two] = listOf(loan.balance, other.loan.balance)
        if (one == null && two == null) return false
        if (one == null || two == null) return !hasNumberOf(other) || isOfOtherDay(other)
        return !isNear(one, two)
    }
}

private fun isSame(one: Any?, other: Any?) = one == null || other == null || one == other

/** What [this] doesn't say and [other] does, when nothing they both say differs but the balance. */
private fun ReadLoan.with(other: ReadLoan) = copy(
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
 * surely two.
 */
internal fun joinedTracks(tables: List<OwedTable>, printed: List<Long>): JoinedTracks {
    val joined = joined(tables, byName = true)
    if (!joined.hasOtherBalances) return joined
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
        val places = tracks.map { track -> known.placeOf(track, tracks) }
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
                if (byName && options.any { it.isNotEmpty() }) hasOthers = true
                all += left
            }
        }
        if (byName && areSame) 0 else left.size
    }
    return JoinedTracks(all.map { it.loan }, hasOthers, newest, added)
}

/** The place of the only one here that [track], one of [all] in its table, surely is. */
private fun List<Track>.placeOf(track: Track, all: List<Track>): Int? {
    val places = indices.filter { this[it].isSurely(track) }
    return places.singleOrNull()?.takeIf { all.count { it.mayBe(track) } == 1 }
        ?: places.singleOrNull { this[it].hasBalanceOf(track) }?.takeIf { at ->
            all.count { this[at].isSurely(it) && this[at].hasBalanceOf(it) } == 1
        }
}

/** These with what [details] says of them, each of its loans told by its number or its name. */
internal fun List<ReadLoan>.withDetails(details: List<ReadLoan>): List<ReadLoan> {
    val all = map { Track(it) }.toMutableList()
    val tracks = details.map { Track(it) }
    tracks.forEach { track ->
        // Two of one name can't be told apart.
        all.indices.singleOrNull { all[it].mayBe(track) }
            ?.takeIf { tracks.count { it.mayBe(track) } == 1 }
            ?.let { all[it] = all[it].with(track) }
    }
    return all.map { it.loan }
}

/** How many loans [details] tells of that are none of these, as far as it can be told. */
internal fun List<ReadLoan>.missingOf(details: List<ReadLoan>): Int {
    val all = map { Track(it) }
    val tracks = details.map { Track(it) }.distinctBy { it.key to it.loan.lastDigits }
    val [others, known] = tracks.partition { track -> all.none { it.mayBe(track) } }
    val numbered = others.count { track ->
        track.loan.lastDigits != null && all.all { it.loan.lastDigits != null }
    }
    // The same track may be called otherwise in each table, unless others are called the same.
    val isByName = known.isNotEmpty() && all.all { it.key != null }
    val named = if (isByName) {
        others.count { it.loan.lastDigits == null && it.key != null }
    } else {
        0
    }
    return maxOf(numbered + named, tracks.size - size, 0)
}
