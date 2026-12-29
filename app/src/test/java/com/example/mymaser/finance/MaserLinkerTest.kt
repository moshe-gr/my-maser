package com.example.mymaser.finance

import com.example.mymaser.finance.data.DecidedTxns
import com.example.mymaser.finance.data.FinanceDao
import com.example.mymaser.finance.data.ShopRule
import com.example.mymaser.finance.data.Txn
import com.example.mymaser.finance.domain.SortedTxn
import com.example.mymaser.finance.statement.StatementKind
import com.example.mymaser.history.History
import com.example.mymaser.history.NewEntry
import com.example.mymaser.records.FakeRecords
import java.lang.reflect.Proxy
import java.time.LocalDate
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

private val DAY = LocalDate.of(2026, 12, 1)
private val NOTHING_ELSE = Proxy.newProxyInstance(
    FinanceDao::class.java.classLoader,
    arrayOf(FinanceDao::class.java)
) { _, method, _ -> error("Not used: ${method.name}") } as FinanceDao

/** Keeps only what was decided for the maser records; how it decides is the real one's. */
private class FakeFinanceDao : FinanceDao by NOTHING_ELSE {
    /** The entry of each transaction decided about, null for one that isn't for maser. */
    val decided = mutableMapOf<Long, Int?>()
    val names = mutableMapOf<String, String?>()

    override suspend fun setMaser(id: Long, entry: Int?, isNotMaser: Boolean) {
        assertEquals(entry == null, isNotMaser)
        decided[id] = entry
    }

    override suspend fun undecideMaser(ids: Set<Long>, kept: Set<Int>) {
        decided -= ids.filter { decided[it] !in kept }.toSet()
    }

    override suspend fun rule(key: String): ShopRule? = null

    override suspend fun saveRules(rules: List<ShopRule>) {
        rules.forEach { names[it.key] = it.maserName }
    }

    override suspend fun decideMaser(
        added: Map<Long, Int>,
        others: Set<Long>,
        names: Map<String, String>
    ) = super.decideMaser(added, others, names)

    override suspend fun decideMaser(
        decided: DecidedTxns,
        added: Map<Long, Int>,
        names: Map<String, String>,
        dataVersion: () -> Int
    ) = super.decideMaser(decided, added, names, dataVersion)

    override suspend fun undecideMaser(
        decided: DecidedTxns,
        kept: Set<Int>,
        dataVersion: () -> Int
    ) = super.undecideMaser(decided, kept, dataVersion)
}

class MaserLinkerTest {
    private val fake = FakeRecords()
    private val dao = FakeFinanceDao()
    private var version = 1
    private val scope = CoroutineScope(Dispatchers.Unconfined)
    private val keeper = ChangeKeeper(
        scope,
        save = { _, change -> change(dao) },
        dataVersion = { version },
        onSaved = {},
        retryDelayMs = 0
    )
    private val linker = MaserLinker(fake.changes(scope), keeper) { version }

    private val all = listOf(
        txn(1, "Invented Grocer"),
        txn(2, "Another Shop"),
        txn(3, "Bank transfer")
    )

    private fun txn(id: Long, description: String) = SortedTxn(
        Txn(id, 1, 1, DAY, amount = -5_000, currency = "ILS", description = description),
        StatementKind.Bank,
        category = null
    )

    private fun entry(source: Long?, name: String) =
        NewEntry(name, 50.0, "ILS", isDonation = true, sourceId = source)

    @Test
    fun `each transaction is linked to its own entry, and the rest aren't for maser`() =
        runBlocking {
            val reviewed = DecidedTxns(setOf(1, 2), version)
            fake.changes(scope).addEntries(listOf(entry(null, "Before")))
            val saved = linker.add(listOf(entry(1, "My Charity")), reviewed, all)
            assertEquals(mapOf(1L to saved.single().id, 2L to null), dao.decided)
            assertEquals(mapOf<String, String?>("-invented grocer" to "My Charity"), dao.names)
        }

    @Test
    fun `several are linked each to its own, in any order and beside one of no transaction`() =
        runBlocking {
            val entries = listOf(
                entry(2, "Second Charity"),
                entry(null, "By Hand"),
                entry(1, "My Charity")
            )
            val saved = linker.add(entries, DecidedTxns(setOf(1, 2, 3), version), all)
            assertEquals(entries.map { it.name }, saved.map { it.name })
            assertEquals(mapOf(1L to saved[2].id, 2L to saved[0].id, 3L to null), dao.decided)
            assertEquals(
                mapOf<String, String?>(
                    "-invented grocer" to "My Charity",
                    "-another shop" to "Second Charity"
                ),
                dao.names
            )
        }

    @Test
    fun `an undo takes away the entries and the decisions`() = runBlocking {
        val reviewed = DecidedTxns(setOf(1, 2), version)
        val saved = linker.add(listOf(entry(1, "My Charity")), reviewed, all)
        linker.undo(saved, reviewed)
        assertEquals(emptyList<History>(), fake.entries)
        assertEquals(emptyMap<Long, Int?>(), dao.decided)
    }

    @Test
    fun `an undo keeps an entry edited since, still linked to its transaction`() = runBlocking {
        val reviewed = DecidedTxns(setOf(1, 2, 3), version)
        val saved =
            linker.add(listOf(entry(1, "My Charity"), entry(2, "Other")), reviewed, all)
        val edited = saved.first().copy(amount = 60.0)
        fake.stored.value += edited.id to edited

        assertEquals(listOf(edited), linker.undo(saved, reviewed))
        assertEquals(listOf(edited), fake.entries)
        assertEquals(mapOf<Long, Int?>(1L to edited.id), dao.decided)
    }

    @Test
    fun `a transfer's name isn't kept for the next one`() = runBlocking {
        linker.add(listOf(entry(3, "My Charity")), DecidedTxns(setOf(3), version), all)
        assertEquals(setOf(3L), dao.decided.keys)
        assertEquals(emptyMap<String, String?>(), dao.names)
    }

    @Test
    fun `nothing is linked or undone in the data of a restored backup`() = runBlocking {
        val reviewed = DecidedTxns(setOf(1, 2), version)
        version++
        val saved = linker.add(listOf(entry(1, "My Charity")), reviewed, all)
        assertEquals(1, fake.entries.size)
        assertEquals(emptyMap<Long, Int?>(), dao.decided)

        val now = DecidedTxns(setOf(2), version)
        linker.ignore(now)
        assertEquals(mapOf<Long, Int?>(2L to null), dao.decided)
        linker.undo(saved, reviewed)
        assertEquals(mapOf<Long, Int?>(2L to null), dao.decided)
        linker.undoIgnore(now)
        assertEquals(emptyMap<Long, Int?>(), dao.decided)
    }
}
