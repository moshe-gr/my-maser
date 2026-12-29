package com.example.mymaser.finance

import android.content.Context
import com.example.mymaser.finance.data.DecidedTxns
import com.example.mymaser.finance.data.FinanceDao
import com.example.mymaser.finance.data.FinanceStore
import com.example.mymaser.finance.domain.SortedTxn
import com.example.mymaser.finance.domain.ruleKey
import com.example.mymaser.finance.domain.saysNoName
import com.example.mymaser.finance.domain.shopKey
import com.example.mymaser.history.History
import com.example.mymaser.history.NewEntry
import com.example.mymaser.records.RecordChanges

/**
 * Adds transactions to the maser records and remembers which entry is whose. They're in two
 * databases, so if the app is stopped in between, the entries are there without their link, and
 * [findMaserGaps] goes by their amount and day.
 */
internal class MaserLinker(
    private val changes: RecordChanges,
    private val keeper: ChangeKeeper,
    private val dataVersion: () -> Int
) {
    /**
     * Adds [entries], remembers the one added for each of the [reviewed] transactions, and that the
     * rest aren't for maser. The names the user gave stay with [all] the transactions, as names in
     * the app's settings are in Google's backup. Nothing is remembered once a backup was restored.
     */
    suspend fun add(
        entries: List<NewEntry>,
        reviewed: DecidedTxns,
        all: List<SortedTxn>
    ): List<History> {
        val saved = changes.addEntries(entries)
        val bySource = entries.zip(saved)
            .mapNotNull { [entry, stored] -> entry.sourceId?.let { it to stored } }.toMap()
        val names = all.mapNotNull { one ->
            val stored = bySource[one.txn.id] ?: return@mapNotNull null
            // One transfer's name would be put on the next, to someone else.
            if (saysNoName(shopKey(one.txn.description))) return@mapNotNull null
            one.txn.ruleKey(one.kind)?.let { it to stored.name }
        }.toMap()
        decide(reviewed, bySource.mapValues { it.value.id }, names)
        return saved
    }

    /**
     * Undoes [add]. An entry the user edited since is kept, with its transaction still linked to
     * it, and returned.
     */
    suspend fun undo(saved: List<History>, reviewed: DecidedTxns): List<History> {
        val kept = changes.undoSave(saved)
        val ids = kept.map { it.id }.toSet()
        keep { it.undecideMaser(reviewed, ids, dataVersion) }
        return kept
    }

    /** The user says none of [decided] are for the records. */
    fun ignore(decided: DecidedTxns) = decide(decided, emptyMap(), emptyMap())

    /** Does nothing once a backup was restored, whose transactions may have the same ids. */
    fun undoIgnore(decided: DecidedTxns) =
        keep { it.undecideMaser(decided, emptySet(), dataVersion) }

    private fun decide(decided: DecidedTxns, added: Map<Long, Int>, names: Map<String, String>) =
        keep { it.decideMaser(decided, added, names, dataVersion) }

    private fun keep(change: suspend (FinanceDao) -> Boolean) =
        keeper.keep(affectsImports = true, change)

    companion object {
        fun create(context: Context) = MaserLinker(
            RecordChanges.getInstance(context),
            ChangeKeeper.getInstance(context),
            FinanceStore.getInstance(context)::dataVersion
        )
    }
}
