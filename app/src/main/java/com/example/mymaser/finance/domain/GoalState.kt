package com.example.mymaser.finance.domain

import com.example.mymaser.finance.data.Goal
import java.time.LocalDate
import java.time.temporal.ChronoUnit

/** Where a [Goal] stands. */
sealed interface GoalState {
    data object Reached : GoalState

    /** No day was set, so nothing says how much to save each month. */
    data class Open(val left: Long) : GoalState

    data class OnTheWay(val left: Long, val monthly: Long) : GoalState

    /** Its day has passed. */
    data class Late(val left: Long) : GoalState
}

/** Only whole months until its day count, so it asks for a little more rather than too little. */
fun goalState(goal: Goal, today: LocalDate): GoalState {
    val left = goal.target - goal.saved
    val byDay = goal.byDay
    return when {
        left <= 0 -> GoalState.Reached

        byDay == null -> GoalState.Open(left)

        byDay < today -> GoalState.Late(left)

        else -> {
            val months = ChronoUnit.MONTHS.between(today, byDay).coerceAtLeast(1)
            GoalState.OnTheWay(left, monthly = (left + months - 1) / months)
        }
    }
}
