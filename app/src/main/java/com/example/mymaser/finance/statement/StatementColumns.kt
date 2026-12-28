package com.example.mymaser.finance.statement

import com.example.mymaser.history.nameKey
import java.security.MessageDigest

/** What a column of a statement holds. */
enum class StatementColumn {
    Date,

    /** The day a card purchase was charged, or a bank transaction's value date. */
    ChargeDate,
    Description,
    Details,
    Reference,
    Debit,
    Credit,

    /** One column for money in and out, told apart by its sign. */
    Amount,

    /** What a card took for a purchase, where money out has no minus. */
    Charged,

    /** What the purchase itself cost, maybe in another currency or before installments. */
    Original,
    Currency,
    OriginalCurrency,
    Balance,

    /** The last digits of the card a purchase was made with. */
    Card
}

typealias ColumnMap = Map<Int, StatementColumn>

/** What a title may have beside it. Declared first, as [TITLES] is built with them. */
private val BESIDE_TITLE = Regex("\\([^)]*\\)|[₪$€£:*]|(?<!\\p{L})[בל]?ש[\"״'׳]{1,2}ח(?!\\p{L})")
private val QUOTES_AND_DOTS = Regex("[\"״'׳.]")

private fun headerKey(title: String): String =
    nameKey(title.visible().replace(BESIDE_TITLE, " ").replace(QUOTES_AND_DOTS, ""))

/** Column titles seen on statements, without their currency, quotes or brackets. */
private val TITLES: Map<String, StatementColumn> = buildMap {
    fun titles(column: StatementColumn, vararg titles: String) =
        titles.forEach { put(headerKey(it), column) }
    titles(
        StatementColumn.Date,
        "תאריך", "תאריך עסקה", "תאריך העסקה", "תאריך רכישה", "תאריך פעולה", "תאריך הפעולה",
        "תאריך תנועה", "תאריך ביצוע", "תאריך קניה", "תאריך קנייה",
        "date", "transaction date", "purchase date", "booking date"
    )
    titles(
        StatementColumn.ChargeDate,
        "תאריך חיוב", "מועד חיוב", "תאריך החיוב", "תאריך ערך", "יום ערך", "ערך", "charge date",
        "billing date", "value date"
    )
    titles(
        StatementColumn.Description,
        "תיאור", "תאור", "תאור פעולה", "תאור הפעולה", "תאור תנועה", "תאור התנועה",
        "תיאור פעולה", "תיאור הפעולה", "תיאור התנועה", "תיאור תנועה", "הפעולה",
        "פעולה", "סוג פעולה", "סוג תנועה", "פרטים", "בית עסק", "שם בית עסק", "שם בית העסק",
        "שם בית העסק/העסקה",
        "description", "transaction", "merchant", "merchant name", "business name", "payee"
    )
    titles(
        StatementColumn.Details,
        "פירוט", "פירוט נוסף", "הערות", "הערה", "מידע נוסף", "תיאור מורחב", "תאור מורחב",
        "סוג עסקה", "סוג העסקה", "לטובת",
        "notes", "details", "additional details", "extended description"
    )
    titles(
        StatementColumn.Reference,
        "אסמכתא", "אסמכתה", "מספר אסמכתא", "מס אסמכתא", "מספר שובר", "שובר", "reference",
        "reference number", "ref", "voucher"
    )
    titles(StatementColumn.Debit, "חובה", "בחובה", "סכום חובה", "משיכה", "debit", "withdrawal")
    titles(StatementColumn.Credit, "זכות", "בזכות", "סכום זכות", "הפקדה", "credit", "deposit")
    titles(
        StatementColumn.Amount,
        "סכום",
        "סכום פעולה",
        "סכום הפעולה",
        "סכום תנועה",
        "זכות/חובה",
        "חובה/זכות",
        "amount"
    )
    titles(
        StatementColumn.Charged,
        "סכום חיוב", "סכום החיוב", "סכום לחיוב", "חיוב", "charged amount", "charge amount",
        "billed amount", "amount charged"
    )
    titles(
        StatementColumn.Original,
        "סכום עסקה", "סכום העסקה", "סכום עסקה מקורי", "סכום מקורי", "סכום קניה", "סכום קנייה",
        "original amount", "transaction amount", "purchase amount"
    )
    titles(StatementColumn.Currency, "מטבע", "מטבע חיוב", "currency", "charge currency")
    titles(
        StatementColumn.OriginalCurrency,
        "מטבע עסקה",
        "מטבע מקור",
        "מטבע עסקה מקורי",
        "original currency",
        "transaction currency"
    )
    titles(
        StatementColumn.Balance,
        "יתרה",
        "היתרה",
        "יתרה משוערכת",
        "יתרה מצטברת",
        "יתרה לאחר פעולה",
        "balance",
        "running balance"
    )
    titles(
        StatementColumn.Card,
        "כרטיס",
        "מספר כרטיס",
        "4 ספרות אחרונות של כרטיס האשראי",
        "4 ספרות אחרונות",
        "card",
        "card number"
    )
}

internal fun columnOf(title: String): StatementColumn? = TITLES[headerKey(title)]

/** What some banks call the description, though elsewhere it's something beside one. */
private val SOURCE_TITLE = headerKey("מקור")

internal val MONEY_COLUMNS = setOf(
    StatementColumn.Debit,
    StatementColumn.Credit,
    StatementColumn.Amount,
    StatementColumn.Charged,
    StatementColumn.Original
)

/** Those that hold an amount of any kind. */
internal val AMOUNT_COLUMNS = MONEY_COLUMNS + StatementColumn.Balance

/** Whether these are enough to tell what moved, when and why. */
val ColumnMap.isEnough: Boolean
    get() = StatementColumn.Date in values && StatementColumn.Description in values &&
        values.any { it in MONEY_COLUMNS }

/** The columns [row] names if it's a table's title row; null for any other row. */
fun headerIn(row: List<String>): ColumnMap? {
    val found = mutableMapOf<Int, StatementColumn>()
    val keys = row.map(::headerKey)
    keys.forEachIndexed { index, key ->
        val column = TITLES[key]
        if (column != null && column !in found.values) found[index] = column
    }
    if (StatementColumn.Description !in found.values) {
        val source = keys.indexOf(SOURCE_TITLE)
        if (source >= 0) found[source] = StatementColumn.Description
    }
    return found.takeIf { it.isEnough }
}

/** Tells one layout of columns from another, without keeping what it says. */
fun layoutKey(titles: List<String>): String = MessageDigest.getInstance("SHA-256")
    .digest(titles.joinToString("|", transform = ::headerKey).encodeToByteArray())
    .joinToString("") { "%02x".format(it) }
