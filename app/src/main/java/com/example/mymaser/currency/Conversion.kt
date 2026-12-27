package com.example.mymaser.currency

import java.time.LocalDate
import java.util.TreeMap
import org.json.JSONObject

/** Exchange rates by currency and day; lookups use the latest rate on or before the day. */
class RateTable(rates: List<ExchangeRate>) {

    private val byCurrency: Map<String, TreeMap<Long, Double>> = rates
        .groupBy { it.currency }
        .mapValues { [_, list] -> TreeMap(list.associate { it.epochDay to it.ratePerEur }) }

    fun ratePerEur(currency: String, epochDay: Long): Double? =
        if (currency == BASE_CURRENCY) 1.0 else byCurrency[currency]?.floorEntry(epochDay)?.value

    /** Converts [amount] using the rates of [epochDay], or null if either rate is unknown. */
    fun convert(amount: Double, from: String, to: String, epochDay: Long): Double? {
        if (from == to) return amount
        val fromRate = ratePerEur(from, epochDay) ?: return null
        val toRate = ratePerEur(to, epochDay) ?: return null
        return amount / fromRate * toRate
    }

    companion object {
        val EMPTY = RateTable(emptyList())
    }
}

/** Parses a Frankfurter response, either a single day or a date range, into per-euro rates. */
fun parseRates(json: String): List<ExchangeRate> {
    val root = JSONObject(json)
    val rates = root.getJSONObject("rates")

    fun ratesOf(day: LocalDate, values: JSONObject) = values.keys().asSequence().map { currency ->
        ExchangeRate(day.toEpochDay(), currency, values.getDouble(currency))
    }

    return if (root.has("start_date")) {
        rates.keys().asSequence()
            .flatMap { date -> ratesOf(LocalDate.parse(date), rates.getJSONObject(date)) }
            .toList()
    } else {
        ratesOf(LocalDate.parse(root.getString("date")), rates).toList()
    }
}
