package com.example.mymaser.mailbox

import android.content.Context
import android.util.Log
import com.example.mymaser.records.SaveOrigin
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.security.GeneralSecurityException
import java.security.ProviderException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

private const val LOG_TAG = "MyMaserMailbox"

/** How the phone stands with the mailbox, as far as the user has to know. */
sealed interface MailboxStatus {
    data object Disconnected : MailboxStatus

    /** The mailbox has to be given [setupCode] before the phone can claim it. */
    data class SettingUp(val setupCode: String) : MailboxStatus

    data class Connected(
        val address: String,
        /** Until the user says that Muse was given its key. */
        val hasNewMuseKey: Boolean,
        /** Muse's key was to be replaced, and the mailbox never said whether it was. */
        val isMuseKeyUnsure: Boolean = false,
        /** The mailbox doesn't know this phone any more, so nothing comes. */
        val isRefused: Boolean = false
    ) : MailboxStatus

    /** The phone's keystore didn't answer, which may pass by itself. */
    data object Unavailable : MailboxStatus
}

enum class MailboxProblem {
    BadAddress,

    /** There's no internet, or nothing at the address yet. */
    Unreachable,

    /** Something else answers there. */
    NotAMailbox,
    NoSetupCode,
    WrongCode,

    /** The code was used by another claim, so a new one has to be set. */
    UsedCode,

    /** The mailbox doesn't know this phone any more. */
    NotOurs,
    NotSaved,

    /** Muse has as many requests open as the mailbox keeps. */
    TooManyRequests,

    /** The phone has no storage left for what waits. */
    PhoneFull,

    /** The phone keeps as much as it may until the user has decided on some of it. */
    InboxFull,

    /** The phone's keystore didn't answer. */
    NoKey,

    /** Including what passes by itself, such as a mailbox that's overloaded. */
    Other
}

/** How asking the mailbox went: how many items are [added], and what stopped it, if anything did. */
data class Collected(val added: Int, val problem: MailboxProblem? = null)

private const val ASK_AGAIN_MS = 5 * 60 * 1000L

/** The biggest file it takes, and what sealing it adds. */
private const val MAX_ITEM_BYTES = 14 * 1024 * 1024 + 4096

/** One item that fails doesn't hold up the others, but so many tell of the mailbox itself. */
private const val MAX_FAILED = 3

/** Showing what came opens all that waits again, so it isn't done for each. */
private const val SHOW_EVERY_MS = 2000L

/** What a server says when it can't now, whoever it is: Cloudflare has pages of its own for that. */
private val MailboxRefusal.isPassing: Boolean
    get() = code == null &&
        (status >= HttpURLConnection.HTTP_INTERNAL_ERROR || status == TOO_MANY_REQUESTS)

private const val TOO_MANY_REQUESTS = 429

/** Storing an item failed, not getting it. */
private class NotStored(cause: IOException) : IOException(cause)

/** What the mailbox's answer to a claim means for the user. */
internal fun MailboxRefusal.claimProblem(): MailboxProblem = when (code) {
    "no-setup-code" -> MailboxProblem.NoSetupCode
    "wrong-code" -> MailboxProblem.WrongCode
    "used-code" -> MailboxProblem.UsedCode
    null, "not-found" -> if (isPassing) MailboxProblem.Other else MailboxProblem.NotAMailbox
    else -> MailboxProblem.Other
}

/** The same for all else that's asked of it. */
internal fun MailboxRefusal.problem(): MailboxProblem = when {
    status == HttpURLConnection.HTTP_UNAUTHORIZED -> MailboxProblem.NotOurs
    isPassing -> MailboxProblem.Other
    code == null -> MailboxProblem.NotAMailbox
    code == "too-many-requests" -> MailboxProblem.TooManyRequests
    else -> MailboxProblem.Other
}

/** What Muse sent and what it's asked, as the screens use it, which is in memory in tests. */
interface MuseItems {
    val status: StateFlow<MailboxStatus?>

    /** What waits for the user on this phone, oldest first. Null until it's known. */
    val items: StateFlow<List<WaitingItem>?>

    /** The requests as the mailbox had them last. Null until it was asked. */
    val requests: StateFlow<List<MuseRequest>?>

    suspend fun collect(): Collected

    /** Null when it isn't here any more, or the phone's keystore doesn't answer. */
    suspend fun open(item: WaitingItem): OpenedItem?

    /** Held from looking whether something still waits until it's settled, so it's saved once. */
    val deciding: Mutex

    /** The user decided on them, so they aren't shown again. */
    suspend fun settle(ids: Collection<String>)

    /** What was decided on was undone. */
    suspend fun bringBack(ids: Collection<String>)

    /** Asks Muse, who sees it the next time it looks. With the same [id] it isn't asked twice. */
    suspend fun ask(id: String, question: MuseQuestion): MailboxProblem?

    suspend fun cancel(request: MuseRequest): MailboxProblem?
}

/** Whether all of [ids] are still to be decided on, as far as it's known. */
private fun MuseItems.areWaiting(ids: List<String>): Boolean =
    items.value?.mapTo(HashSet()) { it.id }?.containsAll(ids) ?: true

/** To settle [ids] once entries from them are saved, and to bring them back when that's undone. */
fun MuseItems.originOf(ids: List<String>) = SaveOrigin(
    deciding,
    isWaiting = { areWaiting(ids) },
    settle = { settle(ids) },
    bringBack = { bringBack(ids) }
)

/**
 * The one connection to the user's mailbox. What's on the phone is touched by one at a time, and
 * nothing waits for the internet meanwhile. What changes the connection goes one after another.
 */
class Mailbox internal constructor(
    directory: File,
    private val vault: ConnectionVault = MailboxVault(directory),
    private val callsTo: (address: String, appKey: String) -> MailboxCalls = ::MailboxApi,
    private val now: () -> Long = System::currentTimeMillis
) : MuseItems {
    private val inbox = Inbox(directory)

    /** Held only for what's on the phone. */
    private val turn = Mutex()

    /** For changes of the connection, which take several steps. It's taken before [turn]. */
    private val changing = Mutex()

    /** It's taken before [turn]. */
    override val deciding = Mutex()

    /** One at a time, or both would fetch the same. */
    private val collecting = Mutex()

    private val current = MutableStateFlow<MailboxStatus?>(null)

    /** Null until it's known. */
    override val status: StateFlow<MailboxStatus?> = current.asStateFlow()

    private val currentItems = MutableStateFlow<List<WaitingItem>?>(null)

    override val items: StateFlow<List<WaitingItem>?> = currentItems.asStateFlow()

    private val currentRequests = MutableStateFlow<List<MuseRequest>?>(null)

    override val requests: StateFlow<List<MuseRequest>?> = currentRequests.asStateFlow()

    /** Kept while the app runs, as each reading asks the keystore. */
    private var known: Connection? = null

    /** Whether the mailbox said last that it doesn't know this phone. */
    private var isRefused = false

    /** When collecting last went well while the app was open, by a clock that only runs forward. */
    private var askedAt: Long? = null

    /** For each time the app is opened, which may be often. One that was stopped is done again. */
    suspend fun collectIfDue(now: Long) {
        load()
        if (current.value !is MailboxStatus.Connected) return
        collecting.withLock {
            if (askedAt?.let { now - it < ASK_AGAIN_MS } == true) return
            if (collectAll().problem == null) askedAt = now
        }
    }

    /** Looks again only as long as it isn't known. */
    suspend fun load() = locked {
        connection()
        if (currentItems.value == null) showItems()
    }

    /**
     * Brings what waits in the mailbox to the phone and deletes it there, item by item, so nothing
     * is lost if it stops in between.
     */
    override suspend fun collect(): Collected = collecting.withLock { collectAll() }

    private suspend fun collectAll(): Collected {
        load()
        val connection = locked { connection() }
        val address = connection?.address ?: return Collected(0, whyNone())
        val api = callsTo(address, connection.appKey)
        var waiting: Waiting? = null
        val problem = talk(connection) { waiting = api.waiting() }
        val found = waiting ?: return Collected(0, problem)
        locked {
            if (isStill(connection)) currentRequests.value = found.requests
            inbox.tidy(now())
        }
        val fetching = Fetching(connection, api)
        try {
            fetching.all(found.items)
        } finally {
            withContext(NonCancellable) { locked { showItems() } }
        }
        Log.i(LOG_TAG, "Collected ${fetching.added} of ${found.items.size}")
        return Collected(fetching.added, fetching.problem)
    }

    /** One collecting of what waits, and how it went so far. */
    private inner class Fetching(
        private val connection: Connection,
        private val api: MailboxCalls
    ) {
        var added = 0
            private set
        var problem: MailboxProblem? = null
            private set
        private var shownAt = now()

        suspend fun all(items: List<WaitingItem>) {
            var failed = 0
            for (item in items) {
                val stopped = talk(connection) { fetch(item) } ?: continue
                problem = problem ?: stopped
                val isOver = when (stopped) {
                    MailboxProblem.Unreachable, MailboxProblem.NotOurs,
                    MailboxProblem.NotAMailbox, MailboxProblem.PhoneFull -> true

                    else -> ++failed == MAX_FAILED
                }
                if (isOver) return
            }
        }

        private suspend fun fetch(item: WaitingItem) {
            // What was here so long ago isn't known any more, so it could be sent again. The mailbox
            // deletes it by itself, and it may only be this phone's clock that's wrong.
            if (now() - item.envelope.at > KEEP_SEEN) return
            // What isn't new is only deleted there, as the last time that failed.
            val isNew = item.bytes <= MAX_ITEM_BYTES && !locked { inbox.hasSeen(item.id) }
            if (isNew && !bring(item)) return
            api.delete(item.id)
        }

        /** Returns whether it's on the phone now. */
        private suspend fun bring(item: WaitingItem): Boolean {
            if (!locked { inbox.hasRoomFor(item.bytes) }) {
                problem = problem ?: MailboxProblem.InboxFull
                return false
            }
            if (!locked { inbox.hasStorageFor(item.bytes) }) {
                throw NotStored(IOException("No storage is left"))
            }
            val sealed = try {
                api.download(item)
            } catch (e: MailboxRefusal) {
                // It expired since the list was made.
                if (e.status == HttpURLConnection.HTTP_NOT_FOUND && e.code != null) return false
                throw e
            }
            return locked {
                // Disconnected meanwhile, and nothing could open it.
                if (!isStill(connection)) return@locked false
                try {
                    inbox.put(item, sealed, now())
                } catch (e: IOException) {
                    throw NotStored(e)
                }
                added++
                if (now() - shownAt >= SHOW_EVERY_MS) {
                    showItems()
                    shownAt = now()
                }
                true
            }
        }
    }

    override suspend fun open(item: WaitingItem): OpenedItem? = locked {
        val keys = connection()?.keys ?: return@locked null
        inbox.sealed(item.id)?.let { keys.openItem(item, it) }
    }

    override suspend fun settle(ids: Collection<String>) = locked {
        inbox.settle(ids, now())
        showItems()
    }

    override suspend fun bringBack(ids: Collection<String>) = locked {
        inbox.bringBack(ids)
        showItems()
    }

    private fun showItems() {
        currentItems.value = inbox.waiting()
    }

    override suspend fun ask(id: String, question: MuseQuestion): MailboxProblem? =
        changeRequests({ it.ask(id, question) }) { before ->
            before.filterNot { it.id == id } + MuseRequest(id, question, now())
        }

    override suspend fun cancel(request: MuseRequest): MailboxProblem? =
        changeRequests({ it.cancel(request.id) }) { before ->
            before.filterNot { it.id == request.id }
        }

    /** When only looking at them again fails, the [change] was still made. */
    private suspend fun changeRequests(
        change: suspend (MailboxCalls) -> Unit,
        shown: (List<MuseRequest>) -> List<MuseRequest>
    ): MailboxProblem? {
        val connection = locked { connection() }
        val address = connection?.address ?: return whyNone()
        val api = callsTo(address, connection.appKey)
        talk(connection) { change(api) }?.let { return it }
        var requests: List<MuseRequest>? = null
        talk(connection) { requests = api.waiting().requests }
        locked {
            if (isStill(connection)) {
                currentRequests.value = requests ?: shown(currentRequests.value.orEmpty())
            }
        }
        return null
    }

    /** What went wrong with the [work], which tells too whether the mailbox still knows the phone. */
    private suspend fun talk(connection: Connection, work: suspend () -> Unit): MailboxProblem? {
        val problem = asking({ it.problem() }, work)
        if (problem == null || problem == MailboxProblem.NotOurs) {
            locked {
                // What it says of an earlier connection isn't about the one there is now.
                if (!isStill(connection)) return@locked
                val wasRefused = isRefused
                isRefused = problem != null
                if (wasRefused != isRefused) known?.let(::show)
            }
        }
        return problem
    }

    /** Why there's no connection. */
    private fun whyNone(): MailboxProblem = if (current.value == MailboxStatus.Unavailable) {
        MailboxProblem.NoKey
    } else {
        MailboxProblem.Other
    }

    /** Whether the phone wasn't disconnected, or connected anew, since it had this [connection]. */
    private fun isStill(connection: Connection) = known?.appKey == connection.appKey

    /** Makes the keys and a code to set up a mailbox with, unless that was begun. */
    suspend fun startSetup(): MailboxProblem? = changing.withLock {
        locked {
            if (current.value is MailboxStatus.Disconnected) keep(Connection.create()) else null
        }
    }

    /** Forgets a setup that was begun. */
    suspend fun cancelSetup() = changing.withLock {
        locked { if (current.value is MailboxStatus.SettingUp) forget() }
    }

    /** Claims the mailbox at the address the user [typed]. Null when the phone is connected. */
    suspend fun connect(typed: String): MailboxProblem? = changing.withLock {
        val address = mailboxAddress(typed) ?: return MailboxProblem.BadAddress
        val connection = locked { connection() } ?: return whyNone()
        // Asked for twice, as when the settings were left meanwhile.
        if (connection.address == address) return null
        val museKey = connection.museKey?.takeIf { connection.address == null }
            ?: return MailboxProblem.Other
        asking({ it.claimProblem() }) {
            callsTo(address, connection.appKey).claim(connection, museKey)
        } ?: locked { keep(connection.with(address = address)) }
    }

    /**
     * Gives Muse another key. The old one stops working at once. The new one is kept before it's
     * sent: without an answer nobody knows which of them works, until this is done again.
     */
    suspend fun replaceMuseKey(): MailboxProblem? = changing.withLock {
        val connection = locked { connection() } ?: return whyNone()
        val address = connection.address ?: return MailboxProblem.Other
        val museKey = connection.nextMuseKey ?: newKey()
        val next = connection.with(nextMuseKey = museKey)
        locked { keep(next) }?.let { return it }
        talk(connection) { callsTo(address, connection.appKey).replaceMuseKey(museKey) }
            ?: locked { keep(next.with(museKey = museKey, nextMuseKey = null)) }
    }

    /** What the user has to give Muse, while it's kept. */
    suspend fun museKey(): String? = locked { connection()?.museKey }

    /** The phone has no more use for Muse's key once Muse has it. */
    suspend fun museKeyGiven() = changing.withLock {
        locked { connection()?.let { keep(it.with(museKey = null)) } }
    }

    /**
     * Deletes everything in the mailbox and forgets it. When the mailbox can't be told, nothing
     * changes unless the user wants it [anyway].
     */
    suspend fun disconnect(anyway: Boolean = false): MailboxProblem? = changing.withLock {
        val connection = locked { connection() }
        val address = connection?.address
        val problem = when {
            address != null ->
                talk(connection) { callsTo(address, connection.appKey).disconnect() }

            // There may be one that can't be read now.
            current.value == MailboxStatus.Unavailable -> MailboxProblem.NoKey

            else -> null
        }
        // One that doesn't know the phone has nothing of it left to delete.
        val isGone = problem == null || problem == MailboxProblem.NotOurs
        if (!isGone && !anyway) return problem
        locked { forget() }
        null
    }

    /** What went wrong with a [call], or null. The log says nothing of the address or an answer. */
    private suspend fun asking(
        meaning: (MailboxRefusal) -> MailboxProblem,
        call: suspend () -> Unit
    ): MailboxProblem? = try {
        call()
        null
    } catch (e: MailboxRefusal) {
        Log.w(LOG_TAG, "The mailbox answered ${e.status}")
        meaning(e)
    } catch (e: NotStored) {
        Log.w(LOG_TAG, "An item wasn't stored: ${e.cause?.javaClass?.simpleName}")
        MailboxProblem.PhoneFull
    } catch (e: IOException) {
        Log.w(LOG_TAG, "The mailbox couldn't be reached: ${e.javaClass.simpleName}")
        MailboxProblem.Unreachable
    }

    private suspend fun <T> locked(work: suspend () -> T): T =
        turn.withLock { withContext(Dispatchers.IO) { work() } }

    private fun connection(): Connection? = known ?: when (val read = vault.read()) {
        is VaultRead.Found -> read.connection.also { show(it) }

        VaultRead.Empty -> null.also { current.value = MailboxStatus.Disconnected }

        VaultRead.Lost -> {
            Log.w(LOG_TAG, "The connection's key is gone")
            forget()
            null
        }

        VaultRead.Unavailable -> null.also { current.value = MailboxStatus.Unavailable }
    }

    private fun keep(connection: Connection): MailboxProblem? = try {
        vault.write(connection)
        show(connection)
        null
    } catch (e: IOException) {
        notSaved(e)
    } catch (e: GeneralSecurityException) {
        notSaved(e)
    } catch (e: ProviderException) {
        notSaved(e)
    }

    private fun notSaved(e: Exception): MailboxProblem {
        Log.w(LOG_TAG, "The connection wasn't saved: ${e.javaClass.simpleName}")
        return MailboxProblem.NotSaved
    }

    private fun forget() {
        vault.clear()
        // Nothing here could be opened without its key.
        inbox.clear()
        known = null
        isRefused = false
        askedAt = null
        currentRequests.value = null
        showItems()
        current.value = MailboxStatus.Disconnected
    }

    private fun show(connection: Connection) {
        known = connection
        current.value = when (val address = connection.address) {
            null -> MailboxStatus.SettingUp(connection.setupCode)

            else -> MailboxStatus.Connected(
                address,
                hasNewMuseKey = connection.museKey != null,
                isMuseKeyUnsure = connection.nextMuseKey != null,
                isRefused = isRefused
            )
        }
    }

    companion object {
        @Volatile
        private var instance: Mailbox? = null

        fun getInstance(context: Context): Mailbox = instance ?: synchronized(this) {
            instance ?: Mailbox(context.applicationContext.noBackupFilesDir).also { instance = it }
        }
    }
}
