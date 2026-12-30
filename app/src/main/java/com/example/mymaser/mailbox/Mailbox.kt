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

    /** [hasNewMuseKey] until the user says that Muse was given its key. */
    data class Connected(val address: String, val hasNewMuseKey: Boolean) : MailboxStatus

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
    Other
}

/** How asking the mailbox went: how many items are [added], and what stopped it, if anything did. */
data class Collected(val added: Int, val problem: MailboxProblem? = null)

private const val ASK_AGAIN_MS = 5 * 60 * 1000L

/** The biggest file it takes, and what sealing it adds. */
private const val MAX_ITEM_BYTES = 14 * 1024 * 1024 + 4096

/** What the mailbox's answer to a claim means for the user. */
internal fun MailboxRefusal.claimProblem(): MailboxProblem = when (code) {
    "no-setup-code" -> MailboxProblem.NoSetupCode
    "wrong-code" -> MailboxProblem.WrongCode
    "used-code" -> MailboxProblem.UsedCode
    null, "not-found" -> MailboxProblem.NotAMailbox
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

    /** The user decided on them, so they aren't shown again. */
    suspend fun settle(ids: Collection<String>)

    /** What was decided on was undone. */
    suspend fun bringBack(ids: Collection<String>)

    /** Asks Muse, who sees it the next time it looks. With the same [id] it isn't asked twice. */
    suspend fun ask(id: String, question: MuseQuestion): MailboxProblem?

    suspend fun cancel(request: MuseRequest): MailboxProblem?
}

/** To settle [ids] once entries from them are saved, and to bring them back when that's undone. */
fun MuseItems.originOf(ids: List<String>) = SaveOrigin(
    onSaved = { settle(ids) },
    onUndone = { bringBack(ids) }
)

/** The one connection to the user's mailbox. All that changes it goes one after another. */
class Mailbox private constructor(directory: File) : MuseItems {
    private val vault = MailboxVault(directory)
    private val inbox = Inbox(directory)
    private val turn = Mutex()
    private val current = MutableStateFlow<MailboxStatus?>(null)

    /** Null until it's known. */
    override val status: StateFlow<MailboxStatus?> = current.asStateFlow()

    private val currentItems = MutableStateFlow<List<WaitingItem>?>(null)

    override val items: StateFlow<List<WaitingItem>?> = currentItems.asStateFlow()

    private val currentRequests = MutableStateFlow<List<MuseRequest>?>(null)

    override val requests: StateFlow<List<MuseRequest>?> = currentRequests.asStateFlow()

    /** Kept while the app runs, as each reading asks the keystore. */
    private var known: Connection? = null

    /** When it was last asked while the app was open, by a clock that only runs forward. */
    @Volatile
    private var askedAt: Long? = null

    /** For each time the app is opened, which may be often. */
    suspend fun collectIfDue(now: Long) {
        load()
        if (current.value !is MailboxStatus.Connected) return
        if (askedAt?.let { now - it < ASK_AGAIN_MS } == true) return
        askedAt = now
        collect()
    }

    /** One at a time, or both would fetch the same. */
    private val collecting = Mutex()

    /** Looks again only as long as it isn't known. */
    suspend fun load() = locked {
        if (current.value == null || current.value == MailboxStatus.Unavailable) stored()
        if (currentItems.value == null) showItems()
    }

    /**
     * Brings what waits in the mailbox to the phone and deletes it there, item by item, so nothing
     * is lost if it stops in between. In turns with all else, so the user doesn't wait for it.
     */
    override suspend fun collect(): Collected = collecting.withLock {
        load()
        var waiting: Waiting? = null
        val problem = connected { waiting = it.waiting() }
        val found = waiting ?: return@withLock Collected(0, problem)
        currentRequests.value = found.requests
        locked { inbox.tidy(System.currentTimeMillis()) }
        var added = 0
        for (item in found.items) {
            val stopped = connected {
                if (fetch(it, item)) added++
            }
            if (stopped != null) return@withLock Collected(added, stopped)
        }
        Log.i(LOG_TAG, "Collected $added of ${found.items.size}")
        Collected(added)
    }

    /** Returns whether it's new. What isn't is only deleted there, as the last time that failed. */
    private suspend fun fetch(api: MailboxApi, item: WaitingItem): Boolean {
        val now = System.currentTimeMillis()
        // What was here so long ago isn't known any more, so it could be sent again.
        val isOld = now - item.envelope.at > KEEP_SEEN
        val isNew = !isOld && item.bytes <= MAX_ITEM_BYTES && !inbox.hasSeen(item.id)
        if (isNew) {
            if (!inbox.hasRoomFor(item.bytes)) return false
            inbox.put(item, api.download(item), now)
            showItems()
        }
        api.delete(item.id)
        return isNew
    }

    override suspend fun open(item: WaitingItem): OpenedItem? = locked {
        val keys = (known ?: stored())?.keys ?: return@locked null
        inbox.sealed(item.id)?.let { keys.openItem(item, it) }
    }

    override suspend fun settle(ids: Collection<String>) = locked {
        inbox.settle(ids, System.currentTimeMillis())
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
        connected { it.ask(id, question) } ?: refreshRequests()

    override suspend fun cancel(request: MuseRequest): MailboxProblem? =
        connected { it.cancel(request.id) } ?: refreshRequests()

    private suspend fun refreshRequests(): MailboxProblem? =
        connected { currentRequests.value = it.waiting().requests }

    /** Does [work] with the mailbox, if the phone has one. */
    private suspend fun connected(work: suspend (MailboxApi) -> Unit): MailboxProblem? = locked {
        val connection = known ?: stored()
        val address = connection?.address ?: return@locked MailboxProblem.Other
        asking({ it.problem() }) { work(MailboxApi(address, connection.appKey)) }
    }

    /** Makes the keys and a code to set up a mailbox with, unless that was begun. */
    suspend fun startSetup(): MailboxProblem? = locked {
        if (current.value is MailboxStatus.Disconnected) keep(Connection.create()) else null
    }

    /** Forgets a setup that was begun. */
    suspend fun cancelSetup() = locked {
        if (current.value is MailboxStatus.SettingUp) forget()
    }

    /** Claims the mailbox at the address the user [typed]. Null when the phone is connected. */
    suspend fun connect(typed: String): MailboxProblem? = locked {
        val address = mailboxAddress(typed) ?: return@locked MailboxProblem.BadAddress
        val connection = stored()?.takeIf { it.address == null }
            ?: return@locked MailboxProblem.Other
        val museKey = connection.museKey ?: return@locked MailboxProblem.Other
        val problem = asking({ it.claimProblem() }) {
            MailboxApi(address, connection.appKey).claim(connection, museKey)
        }
        problem ?: keep(connection.with(address = address))
    }

    /** Gives Muse another key. The old one stops working at once. */
    suspend fun replaceMuseKey(): MailboxProblem? = locked {
        val connection = stored() ?: return@locked MailboxProblem.Other
        val address = connection.address ?: return@locked MailboxProblem.Other
        val museKey = newKey()
        val problem = asking({ it.problem() }) {
            MailboxApi(address, connection.appKey).replaceMuseKey(museKey)
        }
        problem ?: keep(connection.with(museKey = museKey))
    }

    /** What the user has to give Muse, while it's kept. */
    suspend fun museKey(): String? = locked { stored()?.museKey }

    /** The phone has no more use for Muse's key once Muse has it. */
    suspend fun museKeyGiven() = locked {
        stored()?.let { keep(it.with(museKey = null)) }
    }

    /**
     * Deletes everything in the mailbox and forgets it. When the mailbox can't be told, nothing
     * changes unless the user wants it [anyway].
     */
    suspend fun disconnect(anyway: Boolean = false): MailboxProblem? = locked {
        val connection = stored()
        val address = connection?.address
        val problem = if (address == null) {
            null
        } else {
            asking({ it.problem() }) { MailboxApi(address, connection.appKey).disconnect() }
        }
        // One that doesn't know the phone has nothing of it left to delete.
        val isGone = problem == null || problem == MailboxProblem.NotOurs
        if (isGone || anyway) {
            forget()
            null
        } else {
            problem
        }
    }

    private fun MailboxRefusal.problem() = when {
        status == HttpURLConnection.HTTP_UNAUTHORIZED -> MailboxProblem.NotOurs
        code == null -> MailboxProblem.NotAMailbox
        code == "too-many-requests" -> MailboxProblem.TooManyRequests
        else -> MailboxProblem.Other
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
    } catch (e: IOException) {
        Log.w(LOG_TAG, "The mailbox couldn't be reached: ${e.javaClass.simpleName}")
        MailboxProblem.Unreachable
    }

    private suspend fun <T> locked(work: suspend () -> T): T =
        turn.withLock { withContext(Dispatchers.IO) { work() } }

    private fun stored(): Connection? = when (val read = vault.read()) {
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
        currentRequests.value = null
        showItems()
        current.value = MailboxStatus.Disconnected
    }

    private fun show(connection: Connection) {
        known = connection
        current.value = when (val address = connection.address) {
            null -> MailboxStatus.SettingUp(connection.setupCode)
            else -> MailboxStatus.Connected(address, hasNewMuseKey = connection.museKey != null)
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
