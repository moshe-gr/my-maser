package com.example.mymaser.mailbox

import android.content.Context
import android.util.Log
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
    Other
}

/** What the mailbox's answer to a claim means for the user. */
internal fun MailboxRefusal.claimProblem(): MailboxProblem = when (code) {
    "no-setup-code" -> MailboxProblem.NoSetupCode
    "wrong-code" -> MailboxProblem.WrongCode
    "used-code" -> MailboxProblem.UsedCode
    null, "not-found" -> MailboxProblem.NotAMailbox
    else -> MailboxProblem.Other
}

/** The one connection to the user's mailbox. All that changes it goes one after another. */
class Mailbox private constructor(directory: File) {
    private val vault = MailboxVault(directory)
    private val turn = Mutex()
    private val current = MutableStateFlow<MailboxStatus?>(null)

    /** Null until it's known. */
    val status: StateFlow<MailboxStatus?> = current.asStateFlow()

    /** Looks again only as long as it isn't known. */
    suspend fun load() = locked {
        if (current.value == null || current.value == MailboxStatus.Unavailable) stored()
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
        current.value = MailboxStatus.Disconnected
    }

    private fun show(connection: Connection) {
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
