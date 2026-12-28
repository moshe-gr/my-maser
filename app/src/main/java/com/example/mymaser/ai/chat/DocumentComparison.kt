package com.example.mymaser.ai.chat

import com.example.mymaser.ai.chat.ToolSpecs.DOCUMENT
import com.example.mymaser.ai.chat.ToolSpecs.DOCUMENT_TYPE
import com.example.mymaser.ai.chat.ToolSpecs.DOCUMENT_TYPES
import com.example.mymaser.ai.chat.ToolSpecs.ITEMS
import com.example.mymaser.ai.chat.ToolSpecs.MAX_GROUPS
import com.example.mymaser.ai.chat.ToolSpecs.MAX_ROWS
import com.example.mymaser.ai.chat.ToolSpecs.RECEIPTS
import com.example.mymaser.ai.chat.ToolSpecs.RECORD_SET
import com.example.mymaser.ai.chat.ToolSpecs.STATED_TOTAL
import com.example.mymaser.ai.chat.ToolSpecs.STATEMENT
import com.example.mymaser.ai.query.ChatData
import com.example.mymaser.ai.query.includes
import com.example.mymaser.ai.reading.receiptNumber
import com.example.mymaser.ai.review.searchKey
import com.example.mymaser.core.usableAmount
import com.example.mymaser.currency.SupportedCurrency
import com.example.mymaser.document.normalizeCurrency
import com.example.mymaser.document.parseDate
import com.example.mymaser.history.History
import com.example.mymaser.history.localDate
import com.example.mymaser.history.nameKey
import kotlin.math.abs
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

/** The entries a document is compared with, all in [currency]. */
internal class Compared(val currency: String, val entries: List<History>, val waiting: Int)

/** A document's items lined up with the records. */
internal class Comparison(
    val given: List<JsonObject>,
    val items: List<DocumentItem>,
    val unusable: List<Map<String, Any?>>,
    val set: RecordSet,
    val receipts: Boolean,
    val hasReceiptNumbers: Boolean,
    val compared: Compared,
    val result: Reconciliation
) {
    /** Whether it lists everything in its period, so records it lacks mean something. */
    val isComplete: Boolean get() = !receipts && (result.from != null || result.to != null)

    fun splitMoney(data: ChatData): Map<DocumentItem, SplitMoney> = result.splitMoney(
        records = compared.entries.filter {
            it.currency == compared.currency &&
                (set.includes(it) || (set == RecordSet.TaxCredit && it.isDonation))
        },
        aliases = data.aliases,
        isDonation = set != RecordSet.Income,
        zone = data.now.zone,
        complete = isComplete,
        receiptNumbers = hasReceiptNumbers
    )
}

/** Compares what was read from a document with the records. */
internal object DocumentComparison {
    /** What a later call about the same document may leave out, besides its items. */
    private val DOCUMENT_DETAILS = setOf(STATED_TOTAL, DOCUMENT_TYPE)

    /** What a document was last compared with, so changes come from the differences just told. */
    private val COMPARED_WITH = setOf(RECORD_SET, "from", "to")

    /** Documents often print a total rounded to a whole shekel. */
    private const val STATED_TOTAL_TOLERANCE = 1.01

    private const val NO_PERIOD_NOTE =
        "Only entries matching the document's items were looked for; records_total is their " +
            "total. If the document covers a period, compare again with from and to to find " +
            "records missing from it."

    private const val RECEIPTS_NOTE =
        "Only the organisations on the receipts were compared, over the period. Their other " +
            "donations may have receipts of their own: say those weren't attached, not that " +
            "they're missing."

    /**
     * [args] for a call about a document, completed with what was [read] from it before: its items
     * when they have none, so follow-up questions don't depend on the model reading the whole
     * document again, its printed total and its type. With at most one of [files] in the
     * conversation, any name means that one; otherwise a name not used before gets nothing, since
     * a file that wasn't compared yet may be meant.
     */
    fun withDocument(
        args: Map<String, JsonElement>,
        read: DocumentReads,
        files: Int
    ): Map<String, JsonElement> {
        val named = read[args.documentKey()]
        val passed = args.filterKeys { it in DOCUMENT_DETAILS && args.text(it) != null }
        if (args.items(ITEMS).isNotEmpty()) {
            return args + named.orEmpty().filterKeys { it in DOCUMENT_DETAILS } + passed
        }
        val document = args.documentIn(read, files).orEmpty().filterKeys { it !in COMPARED_WITH }
        return args + document + passed
    }

    fun Map<String, JsonElement>.documentIn(
        read: DocumentReads,
        files: Int
    ): Map<String, JsonElement>? =
        read[documentKey()] ?: read.values.singleOrNull()?.takeIf { files <= 1 }

    /**
     * [read] with the document [args] are about, once they were compared. When a total is printed on
     * it, items further from that total than the ones read before are only some of the document's,
     * so the earlier ones are kept.
     */
    fun remember(args: Map<String, JsonElement>, read: DocumentReads): DocumentReads {
        val key = args.documentKey()
        val latest = args.filterKeys {
            it == DOCUMENT || it == ITEMS || it in DOCUMENT_DETAILS || it in COMPARED_WITH
        }
        val earlier = read[key]?.items(ITEMS)
        val stated = args.number(STATED_TOTAL)
        val worse = earlier != null && stated != null &&
            abs(earlier.sum() - stated) < abs(args.items(ITEMS).sum() - stated)
        return read + (key to if (worse) latest + (ITEMS to JsonArray(earlier)) else latest)
    }

    private fun Map<String, JsonElement>.documentKey() = searchKey(text(DOCUMENT).orEmpty())

    /** Refunds and other items that can't be compared count too, since the printed total has them. */
    private fun List<JsonObject>.sum(): Double = sumOf { item ->
        item.text("amount")?.replace(",", "")?.toDoubleOrNull()?.takeIf(Double::isFinite) ?: 0.0
    }

    /** Set when the items don't add up to the total printed on the document. */
    fun readingWarning(items: List<JsonObject>, stated: Double?): String? {
        stated ?: return null
        val read = items.sum()
        if (abs(read - stated) <= STATED_TOTAL_TOLERANCE) return null
        return "The items passed add up to ${round(read)}, but the document prints " +
            "${round(stated)}: some may be missed, misread or repeated. Read the document once " +
            "more and call again with every item; if it's still off, tell the user."
    }

    /**
     * The currency to compare [items] in, with the entries in it. Tax credit comparisons are in
     * shekels, like tax reports and the credit itself. The others are in the document's currency, so
     * entries logged in it are compared by the exact amounts, not converted ones; or in the one the
     * app shows when the document has none, or no entry can be converted to it yet.
     */
    private fun comparedIn(items: List<DocumentItem>, set: RecordSet, data: ChatData): Compared {
        if (set == RecordSet.TaxCredit) {
            return Compared(
                SupportedCurrency.ILS.code,
                data.shekelEntries,
                data.shekelsWaitingForRates
            )
        }
        val shown = Compared(data.currency, data.entries, data.waitingForRates)
        val currency = items.groupingBy { it.currency ?: data.currency }.eachCount()
            .maxBy { it.value }.key
        if (currency == data.currency) return shown
        val converted = data.inCurrency(currency)
        return Compared(currency, converted.countable(currency), converted.unconverted)
            .takeIf { it.entries.isNotEmpty() } ?: shown
    }

    /** A statement's references are the bank's own, whatever it's compared with. */
    private fun hasReceiptNumbers(set: RecordSet, documentType: String?): Boolean = when (set) {
        RecordSet.Income -> false
        RecordSet.TaxCredit -> documentType != STATEMENT
        else -> documentType == RECEIPTS
    }

    fun comparison(args: Map<String, JsonElement>, data: ChatData): Comparison {
        val given = args.items(ITEMS)
        require(given.isNotEmpty()) {
            "items is empty: pass every item read from the document this question is about, or " +
                "the exact $DOCUMENT of an earlier call about it"
        }
        val set = RecordSet.fromKey(args.text(RECORD_SET).orEmpty())
        requireNotNull(set) { "$RECORD_SET must be one of ${RecordSet.entries.map { it.key }}" }
        val firstDay = args.text("from")?.let(::date)
        val lastDay = args.text("to")?.let(::date)
        require((firstDay == null) == (lastDay == null)) { "pass both from and to, or neither" }
        require(firstDay == null || !firstDay.isAfter(lastDay)) { "from must not be after to" }

        val items = mutableListOf<DocumentItem>()
        val unusable = mutableListOf<Map<String, Any?>>()
        given.forEach { item ->
            try {
                items += item.toDocumentItem()
            } catch (e: IllegalArgumentException) {
                unusable += mapOf(
                    "name" to item.text("name"),
                    "amount" to item.text("amount"),
                    "reason" to e.message
                )
            }
        }
        require(items.isNotEmpty()) { "no usable items: ${unusable.first()["reason"]}" }

        val documentType = args.choice(DOCUMENT_TYPE, DOCUMENT_TYPES)
        val receipts = documentType == RECEIPTS
        val receiptNumbers = hasReceiptNumbers(set, documentType)
        val compared = comparedIn(items, set, data)
        val result = reconcile(
            items = items,
            records = compared.entries,
            set = set,
            currency = compared.currency,
            aliases = data.aliases,
            zone = data.now.zone,
            from = firstDay,
            to = lastDay,
            receipts = receipts,
            receiptNumbers = receiptNumbers
        )
        return Comparison(given, items, unusable, set, receipts, receiptNumbers, compared, result)
    }

    fun compare(args: Map<String, JsonElement>, data: ChatData): Map<String, Any?> =
        with(comparison(args, data)) { report(args, data) }

    private fun Comparison.report(
        args: Map<String, JsonElement>,
        data: ChatData
    ): Map<String, Any?> {
        val currency = compared.currency
        val truncated = mutableListOf<String>()
        return buildMap {
            fun <T> rows(key: String, list: List<T>, row: (T) -> Map<String, Any?>) {
                put("${key}_count", list.size)
                put(key, list.take(MAX_ROWS).map(row))
                if (list.size > MAX_ROWS) truncated += key
            }

            fun pairs(key: String, list: List<ItemMatch>) = rows(key, list) {
                buildMap {
                    put("document", it.item.row())
                    put("record", it.record.row(data))
                    if (!result.covers(it.record.localDate(data.now.zone))) {
                        put("record_outside_period_and_records_total", true)
                    }
                }
            }

            put("currency", currency)
            put("compared_with", set.key)
            if (set == RecordSet.Income) put("maser_counted_from", data.countedFrom)
            args.text(DOCUMENT)?.let { put(DOCUMENT, it) }
            put("document_items", given.size)
            readingWarning(given, args.number(STATED_TOTAL))?.let { put("reading_warning", it) }
            if (items.any { it.currency == null }) {
                put("items_without_a_currency_taken_as", currency)
            }
            with(result) {
                put("document_total", round(documentTotal))
                put("records_total", round(recordsTotal))
                put("difference_document_minus_records", round(documentTotal - recordsTotal))
                put("by_name_count", byName.size)
                put("by_name", byName.take(MAX_GROUPS).map { it.row() })
                if (byName.size > MAX_GROUPS) truncated += "by_name"
                put("matched_count", matched.size)
                put("only_in_document_total", round(onlyInDocument.sumOf { it.amount }))
                rows("only_in_document", onlyInDocument) { it.row() }
                if (from == null && to == null) {
                    put("note", NO_PERIOD_NOTE)
                } else {
                    put("from", from?.toString())
                    put("to", to?.toString())
                    if (receipts) put("note", RECEIPTS_NOTE)
                    put("only_in_records_total", onlyInRecords.total())
                    rows("only_in_records", onlyInRecords) { it.row(data) }
                }
                pairs("amount_differs", amountDiffers)
                pairs("date_differs", dateDiffers)
                pairs("name_differs_same_amount_and_date", nameDiffers)
                put(
                    "in_records_but_not_marked_tax_credit_total",
                    round(notMarkedTaxCredit.sumOf { it.record.amount })
                )
                pairs("in_records_but_not_marked_tax_credit", notMarkedTaxCredit)
                if (hasReceiptNumbers) {
                    put(
                        "receipt_numbers_not_saved_yet_count",
                        pairs.count { it.newReceipt != null }
                    )
                    pairs("receipt_number_differs", pairs.filter { it.receiptDiffers })
                }
                rows("follow_up_now_in_document", pairs.filter { it.record.followUp }) {
                    it.record.row(data)
                }
                rows("other_currency_not_compared", otherCurrency) { it.row() }
                rows("outside_period_not_compared", outsidePeriod) { it.row() }
            }
            rows("items_not_compared", unusable) { it }
            put("truncated_lists", truncated)
            putAll(waitingNote(compared.waiting))
        }
    }

    private fun NameComparison.row(): Map<String, Any?> = buildMap {
        put("name", name)
        val written = items.map { it.name.trim() }.distinctBy(::nameKey)
        if (written.any { nameKey(it) != nameKey(name) }) put("names_in_document", written)
        put("document_total", round(documentTotal))
        put("document_count", items.size)
        put("app_total", records.total())
        put("app_count", records.size)
        val difference = round(documentTotal - recordsTotal)
        put("difference", abs(difference))
        put(
            "higher_side",
            when {
                difference > 0 -> "document"
                difference < 0 -> "app"
                else -> "equal"
            }
        )
        if (notMarkedTaxCredit.isNotEmpty()) {
            put("in_app_but_not_marked_tax_credit_total", notMarkedTaxCredit.total())
            put("in_app_but_not_marked_tax_credit_count", notMarkedTaxCredit.size)
        }
    }

    private fun DocumentItem.row(): Map<String, Any?> = buildMap {
        put("date", date?.toString())
        put("name", name)
        put("amount", round(amount))
        currency?.let { put("currency", it) }
        reference?.let { put("reference", it) }
    }

    private fun JsonObject.toDocumentItem(): DocumentItem {
        val name = text("name")
        requireNotNull(name) { "every item needs a name" }
        val amount = number("amount")?.let(::usableAmount)
        requireNotNull(amount) { "every item needs a positive amount" }
        return DocumentItem(
            date = text("date")?.let { inRange(parseDate(it) ?: date(it)) },
            name = name,
            amount = amount,
            currency = text("currency")?.let { normalizeCurrency(it) ?: it.uppercase() },
            reference = receiptNumber(text("reference"))
        )
    }
}
