package com.example.mymaser.gui.screens

import androidx.lifecycle.ViewModel
import com.example.mymaser.history.HistoryQuery
import com.example.mymaser.history.Prefill
import com.example.mymaser.history.TypeFilter
import com.example.mymaser.reminders.AppDestination
import com.example.mymaser.reminders.DeepLink
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Holds what a notification, card or quick add asked to open until the screen opens it. */
class NavigationViewModel : ViewModel() {

    private val _prefill = MutableStateFlow<Prefill?>(null)

    /** A form to open filled in, from a prediction card, a quick add or a notification. */
    val prefill: StateFlow<Prefill?> = _prefill.asStateFlow()

    private val _destinationRequest = MutableStateFlow<AppDestination?>(null)

    /** A screen a notification asked to open. */
    val destinationRequest: StateFlow<AppDestination?> = _destinationRequest.asStateFlow()

    private val _historyFilter = MutableStateFlow<HistoryQuery?>(null)

    /** What History should open filtered by, from a card on Home or an answer. */
    val historyFilter: StateFlow<HistoryQuery?> = _historyFilter.asStateFlow()

    fun requestHistory(filter: HistoryQuery) {
        _historyFilter.value = filter
        _destinationRequest.value = AppDestination.History
    }

    fun consumeHistoryFilter() {
        _historyFilter.value = null
    }

    private val _inboxRequest = MutableStateFlow(false)

    /** The user wants to see what Muse sent, from the card on Home. */
    val inboxRequest: StateFlow<Boolean> = _inboxRequest.asStateFlow()

    fun requestInbox() {
        _inboxRequest.value = true
    }

    fun consumeInbox() {
        _inboxRequest.value = false
    }

    private val _entry = MutableStateFlow<Int?>(null)

    /** The entry whose summary History should open, from the recent ones on Home. */
    val entry: StateFlow<Int?> = _entry.asStateFlow()

    fun requestEntry(id: Int) {
        _entry.value = id
        _destinationRequest.value = AppDestination.History
    }

    fun consumeEntry() {
        _entry.value = null
    }

    fun requestPrefill(prefill: Prefill) {
        _prefill.value = prefill
    }

    fun consumePrefill() {
        _prefill.value = null
    }

    fun openLink(link: DeepLink) {
        when (link) {
            is DeepLink.OpenForm -> requestPrefill(link.prefill)

            is DeepLink.Open -> if (link.destination == AppDestination.FollowUps) {
                requestHistory(HistoryQuery(type = TypeFilter.FollowUp))
            } else {
                _destinationRequest.value = link.destination
            }
        }
    }

    fun consumeDestination() {
        _destinationRequest.value = null
    }
}
