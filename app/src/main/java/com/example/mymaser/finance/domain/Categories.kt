package com.example.mymaser.finance.domain

import com.example.mymaser.finance.data.Txn
import com.example.mymaser.finance.domain.CategoryFlow.In
import com.example.mymaser.finance.domain.CategoryFlow.Moved
import com.example.mymaser.finance.domain.CategoryFlow.Neither
import com.example.mymaser.finance.domain.CategoryFlow.Out
import com.example.mymaser.finance.statement.StatementKind
import com.example.mymaser.finance.statement.visible
import java.util.Locale

/** Which of a month's totals a category is part of. */
enum class CategoryFlow {
    In,
    Out,

    /** Neither earned nor spent, as far as is known, but the account has more or less for it. */
    Moved,

    /** Money that only changed places. */
    Neither
}

/** What spending is chosen under, as there's too much of it for one list. */
enum class SpendingGroup { Home, Everyday, Family, Money }

/** What a transaction is for. The names are stored, so they're never changed. */
enum class Category(val flow: CategoryFlow, val group: SpendingGroup? = null) {
    Home(Out, SpendingGroup.Home),
    Mortgage(Out, SpendingGroup.Home),
    HomeGoods(Out, SpendingGroup.Home),
    Bills(Out, SpendingGroup.Home),
    Communication(Out, SpendingGroup.Home),
    Groceries(Out, SpendingGroup.Everyday),
    EatingOut(Out, SpendingGroup.Everyday),
    Transport(Out, SpendingGroup.Everyday),
    Car(Out, SpendingGroup.Everyday),
    Health(Out, SpendingGroup.Everyday),
    PersonalCare(Out, SpendingGroup.Everyday),
    Clothing(Out, SpendingGroup.Everyday),
    Shopping(Out, SpendingGroup.Everyday),
    Children(Out, SpendingGroup.Family),
    Education(Out, SpendingGroup.Family),
    Leisure(Out, SpendingGroup.Family),
    Gifts(Out, SpendingGroup.Family),
    Judaica(Out, SpendingGroup.Family),
    Donations(Out, SpendingGroup.Family),
    Insurance(Out, SpendingGroup.Money),
    Taxes(Out, SpendingGroup.Money),
    Loans(Out, SpendingGroup.Money),
    Fees(Out, SpendingGroup.Money),
    Cash(Out, SpendingGroup.Money),
    OtherSpending(Out, SpendingGroup.Money),
    Salary(In),
    Benefits(In),
    OtherIncome(In),
    Savings(Neither),

    /** Between the user's own accounts, one of which may not be here. */
    Transfer(Neither),

    /** To or from someone, when nothing tells what for. */
    OtherTransfer(Moved),
    LoanReceived(Moved),

    /** A bank's line for a card's bill, whose purchases count in its place as far as they're here. */
    CardPayment(Out);

    companion object {
        /** Null for one a later version made up. */
        fun fromName(name: String?): Category? = entries.firstOrNull { it.name == name }

        /** What the user may choose for [amount]. Money back from a shop is less spent on it. */
        fun choices(amount: Long, kind: StatementKind): List<Category> {
            val flows = if (isMoneyIn(amount, kind)) {
                listOf(In, Moved, Neither, Out)
            } else {
                listOf(Out, Moved, Neither)
            }
            val all = entries.filter {
                it != CardPayment && (it != LoanReceived || isMoneyIn(amount, kind))
            }
            return flows.flatMap { flow -> all.filter { it.flow == flow } }
        }
    }
}

/** Money into a bank account. What comes into a card is money back for a purchase. */
internal fun isMoneyIn(amount: Long, kind: StatementKind) = amount > 0 && kind == StatementKind.Bank

private val QUOTES = Regex("[\"'`״׳]")
private val LETTERS = Regex("\\p{L}+")

/**
 * The words of a [description], the same for all purchases of one shop: branches, dates and
 * references differ in their numbers.
 */
internal fun shopKey(description: String): String =
    LETTERS.findAll(description.visible().lowercase(Locale.ROOT).replace(QUOTES, ""))
        .joinToString(" ") { it.value }

/**
 * What a `ShopRule` for this transaction goes by, or null when it has no words. Money into a bank
 * account has rules of its own: a transfer from someone says nothing about one to someone. [name]
 * is its [shopKey], for a caller that has it already.
 */
internal fun Txn.ruleKey(kind: StatementKind, name: String = shopKey(description)): String? {
    if (name.isEmpty()) return null
    return (if (isMoneyIn(amount, kind)) "+" else "-") + name
}

/** What a bank adds to some names and leaves out another time, as in `חברת החשמל-י`. */
private const val BANK_MARK = " י"

/** The [ruleKey], and that of the same name with a bank's mark or without it. */
internal fun Txn.ruleKeys(kind: StatementKind): List<String> =
    ruleKey(kind)?.let(::ruleKeys).orEmpty()

/** The same for a [key] that's known already. */
internal fun ruleKeys(key: String): List<String> {
    val bare = key.removeSuffix(BANK_MARK)
    return listOf(key, if (bare == key) key + BANK_MARK else bare)
}

/** Words of banks and shops in Israel that tell what money out, or money back to a card, is for. */
private val OUT_WORDS: Map<Category, String> = mapOf(
    Category.Groceries to "שופרסל,רמי לוי,אושר עד,יינות ביתן,יוחננוף,ויקטורי,טיב טעם,קרפור," +
        "חצי חינם,נתיב החסד,יש חסד,ברכל,בר כל,שערי רווחה,זול ובגדול,מחסני השוק,סופר," +
        "סופרמרקט,מכולת,מאפיית,מאפייה,פירות וירקות,carrefour,supermarket,grocery",
    Category.EatingOut to "מסעדת,מסעדה,קפה,פיצה,פיצריה,פלאפל,שווארמה,בורגר,ארומה,קופיקס," +
        "גלידה,גלידת,וולט,תן ביס,סיבוס,מקדונלדס,wolt,cibus,mcdonalds,restaurant,cafe,coffee," +
        "pizza,burger",
    Category.Home to "שכר דירה,שכד,ועד בית,rent",
    Category.Mortgage to "משכנתא,משכנתאות,mortgage",
    Category.HomeGoods to "איקאה,הום סנטר,רהיטי,רהיטים,ריהוט,מזרנים,כלי בית,טמבור,אינסטלטור," +
        "אינסטלציה,חשמלאי,נגרות,שיפוצים,ikea,home center,furniture",
    Category.Bills to "חברת חשמל,חברת החשמל,חשמל,מים,הגיחון,מי אביבים,גז,סופרגז,אמישראגז,פזגז," +
        "ארנונה,עיריית,מועצה מקומית,מועצה אזורית,electricity,water",
    Category.Communication to "בזק,סלקום,פלאפון,פרטנר,הוט,הוט מובייל,גולן טלקום," +
        "רמי לוי תקשורת,אקספון,bezeq,pelephone,cellcom,yes,hot mobile",
    Category.Transport to "רב קו,רכבת ישראל,הרכבת הקלה,אגד,מטרופולין,סופרבוס,מונית,מוניות,gett," +
        "uber,yango,moovit,taxi",
    Category.Car to "פז,סונול,דלק,דור אלון,פנגו,סלופארק,חניון,חניה,חנייה,דרך ארץ,מוסך,צמיגים," +
        "צמיגי,רישוי רכב,pango,cellopark,parking,fuel",
    Category.Health to "סופר פארם,סופרפארם,ניו פארם,גוד פארם,בית מרקחת,מכבי,כללית,מאוחדת,לאומית," +
        "קופת חולים,מרפאת,מרפאה,שיניים,אופטיקה,super pharm,pharmacy,clinic,dental",
    Category.PersonalCare to "מספרה,מספרת,קוסמטיקה,קוסמטיקאית,מניקור,סלון יופי,barber,cosmetics",
    Category.Children to "גן ילדים,גני ילדים,צהרון,מעון,מעונות,קייטנה,קייטנת,חוג,חוגים,שילב," +
        "צעצועים,צעצועי,toys",
    Category.Education to "שכר לימוד,תלמוד תורה,סמינר,בית ספר,אוניברסיטה,אוניברסיטת,מכללה," +
        "מכללת,tuition,school,university,college",
    Category.Clothing to "קסטרו,פוקס,זארה,רנואר,דלתא,ביגוד,הלבשה,אופנה,אופנת,נעלי,נעליים,הנעלה," +
        "שיין,zara,shein,fox",
    Category.Shopping to "עליאקספרס,מחסני חשמל,אייבורי,מקס סטוק,max stock," +
        "amazon,amzn,aliexpress,ebay,temu,ksp,ivory",
    Category.Leisure to "נטפליקס,ספוטיפיי,סינמה,מלון,אל על,ישראייר,ארקיע,נופש,מוזיאון,תיאטרון," +
        "netflix,spotify,cinema,hotel,booking,airbnb,el al,wizz,ryanair",
    Category.Gifts to "מתנה,מתנות,פרחי,פרחים,אולמי,אולם אירועים,gift,gifts,flowers,buyme",
    Category.Judaica to "יודאיקה,תשמישי קדושה,ספרי קודש,תפילין,מזוזות,סטימצקי,צומת ספרים," +
        "judaica,books",
    Category.Insurance to "ביטוח,בטוח,ביטוח ישיר,הפניקס,מנורה מבטחים,שירביט,ליברה,insurance,aig",
    Category.Taxes to "מס הכנסה,רשות המסים,רשות המיסים,מעמ,ביטוח לאומי,בטוח לאומי,מס רכישה,קנס",
    Category.Loans to "הלוואה,הלואה,הלוואות,הלואות,loan",
    Category.Fees to "עמלה,עמלת,עמלות,דמי כרטיס,דמי כרטיס אשראי,עמלת כרטיס אשראי,דמי ניהול,ריבית," +
        "הקצאת אשראי,fee,commission,interest",
    Category.Donations to "תרומה,תרומות,תרומת,צדקה,קרן צדקה,נדרים,נדרים פלוס,קופת העיר,עמותה," +
        "עמותת,ועד הרבנים,מגבית,יד שרה,עזר מציון,עזרה למרפא,זכרון מנחם,איחוד הצלה,donation," +
        "donations,donate,charity,jgive",
    Category.Cash to "כספומט,מכספומט,בכספומט,בנקט,מבנקט,משיכת מזומן,משיכת מזומנים," +
        "משיכה ממכשיר,atm,cash withdrawal",
    Category.Savings to "פיקדון,פקדון,פיקדונות,פקדונות,פקמ,חיסכון,חסכון,תוכנית חיסכון," +
        "ניירות ערך,קרן השתלמות,קופת גמל,savings",
    Category.Transfer to "העברה עצמית"
)

/**
 * The same for money into a bank account. An organisation's name alone says little there: a clinic
 * or a school may be paying a salary.
 */
private val IN_WORDS: Map<Category, String> = mapOf(
    Category.Salary to "משכורת,משכורות,שכר,שכר עבודה,salary,payroll,wages",
    Category.Benefits to "ביטוח לאומי,בטוח לאומי,קצבה,קצבת,מענק,מילואים",
    Category.OtherIncome to "שכר דירה,דיבידנד,ריבית,ריבית על,ריבית זכות,interest,dividend",
    Category.Taxes to "מס הכנסה,רשות המסים,רשות המיסים",
    Category.Savings to "פיקדון,פקדון,פיקדונות,פקדונות,פקמ,חיסכון,חסכון,ניירות ערך," +
        "קרן השתלמות,קופת גמל,savings",
    Category.Transfer to "העברה עצמית",
    Category.LoanReceived to "הלוואה,הלואה,loan"
)

/** What a bank calls a card's bill. */
private const val CARD_WORDS = "ישראכרט,כאל,ויזה כאל,ויזה,מקס,מקס איט,לאומי קארד,לאומיקארד," +
    "אמריקן אקספרס,דיינרס,מסטרקארד,כרטיס אשראי,כרטיסי אשראי,חיוב כרטיס,isracard,cal,visa,max," +
    "max it,amex,american express,diners,mastercard,credit card"

private val CARD_NAMES = CARD_WORDS.split(",")

/** Of the banks themselves, which say nothing of what a line is for. */
private val BANK_WORDS = setOf(
    "בנק", "הפועלים", "פועלים", "לאומי", "דיסקונט", "מזרחי", "טפחות", "הבינלאומי", "בעמ", "bank"
)

/** Hebrew writes these as part of the word after them: to, in, from, the, and. */
private const val PREFIXES = "לבמהושכ"

/** With a letter less, a shorter word may be another one: `שמים` isn't `מים`. */
private const val MIN_AFTER_PREFIX = 4

/** What isn't one of those letters and a known word: a name, `the national` and `the general`. */
private val WORDS_OF_THEIR_OWN = setOf("שמעון", "הלאומית", "הכללית")

/** Of a word cut short, this much has to be there. */
private const val MIN_CUT = 5

/** A shorter text than this surely had room for all of its last word. */
private const val MIN_CUT_TEXT = 10

/** Words, or several of them in a row, that tell what a transaction is for. */
private class KnownWords(words: Map<Category, String>) {
    private class Known(val text: String, val category: Category)

    // The longest says the most: a pharmacy may have the word for a grocery in its name.
    private val all = words.flatMap { [category, list] ->
        list.split(",").map { Known(it, category) }
    }.sortedByDescending { it.text.length }

    /** With each of the letters it may come after. */
    private val afterPrefix = all.filter {
        it.text.length >= MIN_AFTER_PREFIX && it.text.first() in 'א'..'ת'
    }.map { known ->
        known to PREFIXES.map { "$it${known.text}" }.filter { it !in WORDS_OF_THEIR_OWN }
            .map { " $it " }
    }

    fun categoryOf(shopKey: String): Category? {
        val text = " $shopKey "
        all.firstOrNull { " ${it.text} " in text }?.let { return it.category }
        val found = afterPrefix.filter { [_, texts] -> texts.any { it in text } }.map { it.first }
        return if (found.isEmpty()) cutShort(shopKey) else agreed(found)
    }

    /**
     * Banks give a name only so much room, so the end of it may be the start of a known one. Never
     * a card's: what's taken for its bill is matched with its purchases. Nor a transfer to the
     * user's own account, as any transfer starts with the same word. The first word alone of a name
     * of several is also a word of its own: any insurance isn't the National Insurance.
     */
    private fun cutShort(shopKey: String): Category? {
        val words = shopKey.split(" ").dropLastWhile { it.length == 1 }
        val shown = words.joinToString(" ")
        val mayBeCut = shown != shopKey || shown.length >= MIN_CUT_TEXT
        if (!mayBeCut || words.lastOrNull() in BANK_WORDS) return null
        return words.indices.firstNotNullOfOrNull { from ->
            val end = words.drop(from).joinToString(" ")
            val hasPrefix = end.first() in PREFIXES && words[from] !in WORDS_OF_THEIR_OWN
            val starts = listOfNotNull(end, end.drop(1).takeIf { hasPrefix })
                .filter { it.length >= MIN_CUT }
            val matches = all.filter { known -> starts.any(known.text::startsWith) }
            val isOneWord = from == words.lastIndex
            matches.takeIf { it.any { known -> !isOneWord || ' ' !in known.text } }
        }?.let(::agreed)?.takeIf { it != Category.CardPayment && it != Category.Transfer }
    }

    /** What all of [found] tell, but those that are only a part of another. Else it's a guess. */
    private fun agreed(found: List<Known>): Category? = found.filter { one ->
        found.none { it.text != one.text && " ${one.text} " in " ${it.text} " }
    }.map { it.category }.distinct().singleOrNull()
}

private val IN_KNOWN = KnownWords(IN_WORDS)
private val OUT_KNOWN = KnownWords(OUT_WORDS)
private val BANK_OUT_KNOWN = KnownWords(OUT_WORDS + (Category.CardPayment to CARD_WORDS))

/** What the words of a [shopKey] tell, or null. */
internal fun categoryByWords(shopKey: String, amount: Long, kind: StatementKind): Category? = when {
    isMoneyIn(amount, kind) -> IN_KNOWN
    kind == StatementKind.Bank -> BANK_OUT_KNOWN
    else -> OUT_KNOWN
}.categoryOf(shopKey)

private val TRANSFER_WORDS =
    listOf("העברה", "העברת", "בהעברה", "מהעברה", "העב", "הע", "transfer", "trf")

/** Said of a transfer to anyone, so it isn't the name of a shop either. */
internal fun saysTransfer(shopKey: String): Boolean =
    shopKey.split(" ").any { it in TRANSFER_WORDS }

private val PAYING_APPS = setOf("ביט", "פייבוקס", "bit", "paybox")

/**
 * Whether all it says is that money went from one to another. An app's line may name a bank beside
 * it, but with any other name it's known to whom.
 */
internal fun saysOnlyMoved(shopKey: String): Boolean {
    val words = shopKey.split(" ")
    return saysTransfer(shopKey) ||
        (words.any { it in PAYING_APPS } && words.all { it in PAYING_APPS || it in BANK_WORDS })
}

/**
 * Whether money in may be a refund of a card. Its company also pays businesses what was bought from
 * them, so the name alone doesn't tell, and someone who sends a transfer may have the same one.
 */
internal fun namesCard(shopKey: String): Boolean =
    !saysTransfer(shopKey) && CARD_NAMES.any { " $it " in " $shopKey " }

/** Ways of paying, which say as little about who was paid as a transfer does. */
private val PAYING_WORDS = setOf(
    "שיק", "שק", "צק", "המחאה", "המחאת", "הפקדה", "הפקדת", "משיכה", "משיכת", "זיכוי", "חיוב",
    "תשלום", "הוראת", "קבע", "הוק", "ביט", "פייבוקס", "מזומן", "מזומנים", "במזומן", "בנקאית",
    "bit", "paybox", "cheque", "check", "deposit", "credit", "debit", "payment", "cash"
)

/** Whether the next one of the same words may be to or from someone else. */
internal fun saysNoName(shopKey: String): Boolean =
    saysOnlyMoved(shopKey) || shopKey.split(" ").all { it.length == 1 || it in PAYING_WORDS }

private val CASH_WORDS = OUT_WORDS.getValue(Category.Cash).split(",", " ").toSet()

/** Whether a name the user gave a donation may be any other's too, as `cash` or a card's. */
private fun saysOnlyHowPaid(shopKey: String): Boolean =
    shopKey in CARD_NAMES || shopKey.split(" ").all { it in CASH_WORDS || saysNoName(it) }

/** From this many letters on, one word of a name says enough. */
private const val MIN_ONE_WORD = 5

/** The names the user gives maser to, to find in what a bank or a card calls them. */
class DonationNames(names: List<String>) {
    private val keys = names.map(::shopKey)
        .filter { it.length >= MIN_ONE_WORD && !saysOnlyHowPaid(it) }.distinct()

    /** Whether all the words of one of them are in [shopKey]. */
    fun isIn(shopKey: String): Boolean {
        val words = shopKey.split(" ").toSet()
        return keys.any { words.containsAll(it.split(" ")) }
    }
}
