package com.example.mymaser.records

import android.content.Context
import androidx.room3.withWriteTransaction
import com.example.mymaser.ai.review.AppliedChanges
import com.example.mymaser.ai.review.ChosenChanges
import com.example.mymaser.ai.review.addsToUndo
import com.example.mymaser.ai.review.editsToUndo
import com.example.mymaser.ai.review.splitsOf
import com.example.mymaser.data.HistoryDb
import com.example.mymaser.data.HistoryRepository
import com.example.mymaser.data.PendingImportDao
import com.example.mymaser.history.EntryEdit
import com.example.mymaser.history.History
import com.example.mymaser.history.NewEntry
import com.example.mymaser.history.applyEdit
import com.example.mymaser.history.toHistory
import com.example.mymaser.preferences.maserPercentageFlow
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex

/** Stores all that's done in it, or none; a transaction of the database in the app. */
interface AllOrNone {
    suspend fun <T> run(work: suspend () -> T): T
}

/** Saves changes to the records, and undoes them. To be used inside [start]. */
class RecordChanges internal constructor(
    /** Has to outlive the screens. */
    private val scope: CoroutineScope,
    private val records: HistoryRepository,
    private val emails: PendingImportDao,
    private val together: AllOrNone,
    private val percentage: suspend () -> Float,
    private val names: NameMemory
) {
    /** Held from looking whether something still waits until it's settled, so it's added once. */
    internal val settling = Mutex()

    /**
     * Runs [change] to its end even if the screen it was made on is closed meanwhile. An undo may
     * also be asked for once that screen is gone, so it has to be started here too.
     */
    fun start(change: suspend RecordChanges.() -> Unit) {
        scope.launch { change() }
    }

    /**
     * Saves [entries] together, so an import is never half stored. The [emailIds] they were read
     * from are marked reviewed in the same transaction, so an email is never settled without its entries.
     */
    suspend fun addEntries(
        entries: List<NewEntry>,
        emailIds: List<String> = emptyList()
    ): List<History> {
        val percentage = percentage()
        val added = entries.map { it.toHistory(percentage) }
        val ids = together.run {
            records.insertAll(added).also {
                if (emailIds.isNotEmpty()) emails.markDone(emailIds)
            }
        }
        return added.withIds(ids)
    }

    /**
     * Undoes [addEntries]: removes the [saved] entries, except those the user edited since, which it
     * returns. The [emailIds] are offered for review again, but for those that a kept entry was read
     * from, as it would be added twice. [entries] are what was saved, in the same order.
     */
    suspend fun undoSave(
        saved: List<History>,
        emailIds: List<String> = emptyList(),
        entries: List<NewEntry> = emptyList()
    ): List<History> = together.run {
        val stored = records.getAll().associateBy { it.id }
        val [unchanged, others] = saved.partition { stored[it.id] == it }
        records.deleteAll(unchanged)
        val kept = others.mapNotNull { stored[it.id] }
        val settled = saved.zip(entries).filter { [one, _] -> kept.any { it.id == one.id } }
            .mapNotNull { [_, entry] -> entry.emailId }.toSet()
        val again = emailIds - settled
        if (again.isNotEmpty()) emails.markPending(again)
        kept
    }

    /** Saves the changes the user chose from a chat answer, all of them or none. */
    suspend fun applyChanges(chosen: ChosenChanges): AppliedChanges {
        val percentage = percentage()
        val added = chosen.adds.map { it.toHistory(percentage) }
        val ids = together.run {
            records.updateAll(chosen.edits.map { it.after })
            records.deleteAll(chosen.deletes)
            records.insertAll(added)
        }
        // The entries are saved by now, so without the names the user still gets to undo that.
        val remembered = names.remember(chosen)
        val saved = added.withIds(ids)
        return AppliedChanges(
            added = saved,
            edits = chosen.edits,
            deleted = chosen.deletes,
            aliases = remembered?.added.orEmpty(),
            previousAliases = remembered?.previous.orEmpty(),
            links = if (remembered == null) 0 else chosen.links.size,
            splits = splitsOf(chosen, saved)
        )
    }

    /**
     * Undoes [applyChanges], putting every entry and remembered name back as it was, except an entry
     * the user edited again since, along with the rest of a split it's part of. Returns the ids of
     * the edited entries that were put back.
     */
    suspend fun undoChanges(applied: AppliedChanges): Set<Int> {
        val edits = together.run {
            val stored = records.getAll()
            val edits = editsToUndo(applied, stored)
            records.updateAll(edits)
            records.deleteAll(addsToUndo(applied, stored))
            records.insertAll(applied.deleted)
            edits
        }
        names.restore(RememberedNames(applied.aliases, applied.previousAliases))
        return edits.map { it.id }.toSet()
    }

    /** [stored] is the entry in its own currency, as for all of the below. */
    suspend fun editEntry(stored: History, edit: EntryEdit) = records.update(stored.applyEdit(edit))

    suspend fun setTaxCredit(ids: List<Int>, taxCredit: Boolean) =
        records.setTaxCredit(ids, taxCredit)

    suspend fun deleteEntry(stored: History) = records.delete(stored)

    /** Undoes [deleteEntry], under the id it had. */
    suspend fun restoreEntry(stored: History) {
        records.insertAll(listOf(stored))
    }

    private fun List<History>.withIds(ids: List<Int>) =
        zip(ids) { entry, id -> entry.copy(id = id) }

    companion object {
        @Volatile
        private var instance: RecordChanges? = null

        fun getInstance(context: Context): RecordChanges = instance ?: synchronized(this) {
            instance ?: create(context.applicationContext).also { instance = it }
        }

        private fun create(appContext: Context): RecordChanges {
            val db = HistoryDb.getInstance(appContext)
            return RecordChanges(
                CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
                HistoryRepository(db.getHistoryDao()),
                db.getPendingImportDao(),
                object : AllOrNone {
                    override suspend fun <T> run(work: suspend () -> T): T =
                        db.withWriteTransaction { work() }
                },
                percentage = { appContext.maserPercentageFlow().first() },
                names = StoredNames(appContext)
            )
        }
    }
}
