package com.example.mymaser.settings

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.mymaser.core.runChange
import com.example.mymaser.mailbox.Mailbox
import com.example.mymaser.mailbox.MailboxProblem
import com.example.mymaser.mailbox.MailboxScheduler
import com.example.mymaser.mailbox.MailboxStatus
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** What connecting Muse shows beside how it stands. */
data class MailboxWork(
    val isBusy: Boolean = false,
    val problem: MailboxProblem? = null,
    /** The mailbox couldn't be told that the phone leaves it. */
    val canLeaveAnyway: Boolean = false
)

class MailboxViewModel(app: Application) : AndroidViewModel(app) {
    private val mailbox = Mailbox.getInstance(app)
    private val currentWork = MutableStateFlow(MailboxWork())

    val status: StateFlow<MailboxStatus?> = mailbox.status
    val work: StateFlow<MailboxWork> = currentWork.asStateFlow()

    init {
        viewModelScope.launch { mailbox.load() }
    }

    fun startSetup() = run { mailbox.startSetup() }

    fun cancelSetup() = run {
        mailbox.cancelSetup()
        null
    }

    fun connect(address: String) = run { mailbox.connect(address) }

    fun replaceMuseKey() = run { mailbox.replaceMuseKey() }

    fun museKeyGiven() = run {
        mailbox.museKeyGiven()
        null
    }

    fun disconnect(anyway: Boolean) = run(isLeaving = true) { mailbox.disconnect(anyway) }

    suspend fun museKey(): String? = mailbox.museKey()

    /** One at a time, and to its end also when the screen is left. */
    private fun run(isLeaving: Boolean = false, change: suspend () -> MailboxProblem?) {
        if (currentWork.value.isBusy) return
        currentWork.value = MailboxWork(isBusy = true)
        runChange {
            val problem = change()
            MailboxScheduler.sync(getApplication())
            currentWork.value =
                MailboxWork(problem = problem, canLeaveAnyway = isLeaving && problem != null)
        }
    }
}
