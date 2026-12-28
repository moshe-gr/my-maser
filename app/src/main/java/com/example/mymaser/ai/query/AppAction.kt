package com.example.mymaser.ai.query

import com.example.mymaser.ai.review.ChatProposal
import com.example.mymaser.history.HistoryQuery
import com.example.mymaser.history.Prefill

/** Something a button can start. None of them saves anything without the user confirming it. */
sealed interface AppAction {
    data class OpenForm(val prefill: Prefill) : AppAction

    /** Opens [proposal] for the user to go over. */
    data class Review(val proposal: ChatProposal) : AppAction

    data class ShowHistory(val query: HistoryQuery) : AppAction

    /** Asks for a day to be reminded about the stored entry [id], then opens that for review. */
    data class Remind(val id: Int) : AppAction
}
