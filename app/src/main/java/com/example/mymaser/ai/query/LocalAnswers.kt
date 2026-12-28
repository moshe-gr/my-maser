package com.example.mymaser.ai.query

import com.example.mymaser.core.roundedToCents
import com.example.mymaser.history.TaxYearCredit
import com.example.mymaser.history.YearEndForecast
import com.example.mymaser.history.forecastYearEnd
import com.example.mymaser.history.localDate
import com.example.mymaser.history.projectedTaxCredit
import com.example.mymaser.history.taxYearCredit
import com.example.mymaser.history.taxYearDonations
import java.time.YearMonth

/** The questions Ask suggests. They're answered on the phone, without Gemini. */
enum class SuggestedQuestion { GivenThisYear, MaserLeft, TaxCredit, BestMonth }

/** The figures that answer a [SuggestedQuestion]. */
sealed interface LocalAnswer {
    /** Entries left out of the figures until their exchange rates arrive. */
    val waitingForRates: Int

    /** [total] is every donation, [taxOnly] the part of it that doesn't count toward the maser. */
    data class GivenThisYear(
        val year: Int,
        val total: Double,
        val taxOnly: Double,
        val count: Int,
        override val waitingForRates: Int = 0
    ) : LocalAnswer

    /** [balance] is owed, or given ahead when it's below zero. */
    data class MaserLeft(
        val balance: Double,
        val forecast: YearEndForecast?,
        override val waitingForRates: Int = 0
    ) : LocalAnswer

    /** In shekels; [projected] is with the recurring entries still expected this year. */
    data class TaxCredit(
        val current: TaxYearCredit,
        val projected: TaxYearCredit,
        /** The year is over, so nothing can be added to it. */
        val isOver: Boolean = false,
        override val waitingForRates: Int = 0
    ) : LocalAnswer

    /** The latest of the months with the highest total; [month] is null without any donations. */
    data class BestMonth(
        val month: YearMonth?,
        val total: Double,
        val count: Int,
        override val waitingForRates: Int = 0
    ) : LocalAnswer
}

fun answerLocally(question: SuggestedQuestion, data: ChatData): LocalAnswer = when (question) {
    SuggestedQuestion.GivenThisYear -> {
        val year = taxYearDonations(data.entries, data.now)
        val count = data.entries.count {
            it.isDonation && it.localDate(data.now.zone).year == year.year
        }
        LocalAnswer.GivenThisYear(year.year, year.total, year.taxOnly, count, data.waitingForRates)
    }

    SuggestedQuestion.MaserLeft ->
        LocalAnswer.MaserLeft(data.balance, data.forecast, data.waitingForRates)

    SuggestedQuestion.TaxCredit -> LocalAnswer.TaxCredit(
        taxYearCredit(data.shekelEntries, data.now.year, data.now),
        data.projectedTaxCredit(),
        waitingForRates = data.shekelsWaitingForRates
    )

    SuggestedQuestion.BestMonth -> {
        val best = data.entries.filter { it.isDonation }
            .groupBy { YearMonth.from(it.localDate(data.now.zone)) }
            .map { [month, donations] ->
                Triple(month, donations.sumOf { it.amount }, donations.size)
            }
            // As they are shown, as equal sums may differ by a hair.
            .maxWithOrNull(compareBy({ it.second.roundedToCents() }, { it.first }))
        LocalAnswer.BestMonth(
            best?.first,
            best?.second ?: 0.0,
            best?.third ?: 0,
            data.waitingForRates
        )
    }
}

/** As on Home's tax credit card: donations can recur without any recurring income. */
internal fun ChatData.projectedTaxCredit(): TaxYearCredit {
    val forecast = forecastYearEnd(
        shekelEntries,
        currentBalance = 0.0,
        now = now,
        dismissed = dismissedPredictions,
        requireRecurringIncome = false
    )
    return projectedTaxCredit(shekelEntries, forecast, now)
}
