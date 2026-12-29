package com.example.mymaser.records

import com.example.mymaser.ai.review.ChosenChanges
import com.example.mymaser.ai.review.aliasesFrom
import com.example.mymaser.currency.RateTable
import com.example.mymaser.data.HistoryRepository
import com.example.mymaser.data.PendingImport
import com.example.mymaser.data.PendingImportDao
import com.example.mymaser.history.BalanceSetup
import com.example.mymaser.history.History
import com.example.mymaser.history.HistoryDao
import java.io.IOException
import java.time.ZoneId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map

/** What the user set, other than the default. */
internal const val PERCENTAGE = 20f

/** The records in memory, with a transaction that takes back what failed halfway. */
internal class FakeRecords : AllOrNone {
    val stored = MutableStateFlow(emptyMap<Int, History>())
    val settledEmails = MutableStateFlow(emptySet<String>())
    val pendingEmails = MutableStateFlow(emptyList<PendingImport>())
    val names = mutableMapOf<String, String>()

    /** The phone is full, for the entries' emails or for the names. */
    var failsOnEmails = false
    var failsOnNames = false

    private var lastId = 0
    private var transactions = 0
    private var transaction: Int? = null

    /** The number of the transaction each write was made in, null for one outside of any. */
    val writes = mutableListOf<Int?>()

    val entries get() = stored.value.values.toList()

    fun changes(scope: CoroutineScope) = RecordChanges(
        scope,
        HistoryRepository(historyDao),
        emailDao,
        this,
        percentage = { PERCENTAGE },
        names = nameMemory
    )

    /** Them as the screens see them, in shekels and as no rate is known. */
    fun source(scope: CoroutineScope) = RecordsSource(
        stored.map { it.values.toList() },
        flowOf("ILS"),
        flowOf(RateTable.EMPTY),
        flowOf(BalanceSetup(null)),
        flowOf(emptySet()),
        flowOf(ZoneId.of("Asia/Jerusalem")),
        scope
    )

    override suspend fun <T> run(work: suspend () -> T): T {
        val before = stored.value to settledEmails.value
        transaction = ++transactions
        try {
            return work()
        } catch (e: IOException) {
            stored.value = before.first
            settledEmails.value = before.second
            throw e
        } finally {
            transaction = null
        }
    }

    private fun write(change: (Map<Int, History>) -> Map<Int, History>) {
        writes += transaction
        stored.value = change(stored.value)
    }

    val historyDao = object : HistoryDao {
        override suspend fun insertAll(entries: List<History>): List<Long> {
            val added = entries.map { if (it.id == 0) it.copy(id = ++lastId) else it }
            write { it + added.associateBy { entry -> entry.id } }
            return added.map { it.id.toLong() }
        }

        override suspend fun delete(history: History) = deleteAll(listOf(history))

        override suspend fun deleteAll(entries: List<History>) =
            write { it - entries.map { entry -> entry.id }.toSet() }

        override suspend fun update(history: History) = updateAll(listOf(history))

        override suspend fun updateAll(entries: List<History>) =
            write { it + entries.filter { e -> e.id in it }.associateBy { e -> e.id } }

        override fun observeAll(): Flow<List<History>> = stored.map { it.values.toList() }

        override suspend fun getAll() = entries

        override suspend fun setTaxCredit(ids: List<Int>, taxCredit: Boolean) = write { all ->
            all.mapValues { [id, e] -> if (id in ids) e.copy(taxCredit = taxCredit) else e }
        }

        override suspend fun setCurrencyForAll(currency: String) = error("Not used")
    }

    val emailDao = object : PendingImportDao {
        override suspend fun markDone(ids: List<String>) {
            if (failsOnEmails) throw IOException()
            writes += transaction
            settledEmails.value += ids
        }

        override suspend fun markPending(ids: List<String>) {
            writes += transaction
            settledEmails.value -= ids.toSet()
        }

        override suspend fun insert(item: PendingImport) = error("Not used")

        override suspend fun knownIds(ids: List<String>) = error("Not used")

        override suspend fun retryIds(ids: List<String>) = error("Not used")

        override fun observePending(): Flow<List<PendingImport>> =
            combine(pendingEmails, settledEmails) { all, settled ->
                all.filterNot { it.messageId in settled }
            }

        override suspend fun countPending() = error("Not used")

        override suspend fun deleteSettled(before: Long) = error("Not used")

        override suspend fun clearSubjects() = error("Not used")
    }

    private val nameMemory = object : NameMemory {
        override suspend fun remember(chosen: ChosenChanges): RememberedNames? {
            if (failsOnNames) return null
            val added = aliasesFrom(chosen, names)
            val previous = names.filterKeys { it in added }
            names += added
            return RememberedNames(added, previous)
        }

        override suspend fun restore(names: RememberedNames) {
            this@FakeRecords.names -= names.added.keys
            this@FakeRecords.names += names.previous
        }
    }
}
