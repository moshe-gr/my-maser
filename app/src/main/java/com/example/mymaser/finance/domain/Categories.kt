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

/** What a transaction is for. The names are stored, so they're never changed. */
enum class Category(val flow: CategoryFlow) {
    Groceries(Out),
    EatingOut(Out),
    Home(Out),
    Bills(Out),
    Transport(Out),
    Health(Out),
    Children(Out),
    Clothing(Out),
    Shopping(Out),
    Leisure(Out),
    Insurance(Out),
    Taxes(Out),
    Loans(Out),
    Fees(Out),
    Donations(Out),
    Cash(Out),
    OtherSpending(Out),
    Salary(In),
    Benefits(In),
    OtherIncome(In),
    Savings(Neither),

    /** To or from someone, when nothing tells what for. */
    Transfer(Moved),
    LoanReceived(Moved),

    /** A bank's line for a card's bill, whose purchases count in its place as far as they're here. */
    CardPayment(Out);

    companion object {
        /** Null for one a later version made up. */
        fun fromName(name: String?): Category? = entries.firstOrNull { it.name == name }

        /** What the user may choose for [amount]. Money back from a shop is less spent on it. */
        fun choices(amount: Long, kind: StatementKind): Map<CategoryFlow, List<Category>> {
            val flows = if (isMoneyIn(amount, kind)) {
                listOf(In, Moved, Neither, Out)
            } else {
                listOf(Out, Moved, Neither)
            }
            val all = entries.filter {
                it != CardPayment && (it != LoanReceived || isMoneyIn(amount, kind))
            }
            return flows.associateWith { flow -> all.filter { it.flow == flow } }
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
 * account has rules of its own: a transfer from someone says nothing about one to someone.
 */
internal fun Txn.ruleKey(kind: StatementKind): String? {
    val key = shopKey(description).ifEmpty { return null }
    return (if (isMoneyIn(amount, kind)) "+" else "-") + key
}

/** Words of banks and shops in Israel that tell what money out, or money back to a card, is for. */
private val OUT_WORDS: Map<Category, String> = mapOf(
    Category.Groceries to "שופרסל,רמי לוי,אושר עד,יינות ביתן,יוחננוף,ויקטורי,טיב טעם,קרפור," +
        "חצי חינם,נתיב החסד,יש חסד,ברכל,בר כל,שערי רווחה,זול ובגדול,מחסני השוק,סופר," +
        "סופרמרקט,מכולת,מאפיית,מאפייה,פירות וירקות,carrefour,supermarket,grocery",
    Category.EatingOut to "מסעדת,מסעדה,קפה,פיצה,פיצריה,פלאפל,שווארמה,בורגר,ארומה,קופיקס," +
        "גלידה,גלידת,וולט,תן ביס,סיבוס,מקדונלדס,wolt,cibus,mcdonalds,restaurant,cafe,coffee," +
        "pizza,burger",
    Category.Home to "שכר דירה,שכד,ועד בית,משכנתא,משכנתאות,איקאה,הום סנטר,ikea,rent,mortgage",
    Category.Bills to "חברת חשמל,חברת החשמל,חשמל,מים,הגיחון,מי אביבים,גז,סופרגז,אמישראגז,פזגז," +
        "בזק,סלקום,פלאפון,פרטנר,הוט,הוט מובייל,גולן טלקום,רמי לוי תקשורת,ארנונה,עיריית," +
        "מועצה מקומית,מועצה אזורית,electricity,water,pelephone,cellcom,yes,hot mobile",
    Category.Transport to "רב קו,רכבת ישראל,הרכבת הקלה,אגד,מטרופולין,סופרבוס,מונית,מוניות,פז," +
        "סונול,דלק,דור אלון,פנגו,סלופארק,חניון,חניה,חנייה,דרך ארץ,מוסך,רישוי רכב,gett,uber," +
        "yango,moovit,pango,cellopark,parking,taxi,fuel",
    Category.Health to "סופר פארם,סופרפארם,ניו פארם,גוד פארם,בית מרקחת,מכבי,כללית,מאוחדת,לאומית," +
        "קופת חולים,מרפאת,מרפאה,שיניים,אופטיקה,super pharm,pharmacy,clinic,dental",
    Category.Children to "שכר לימוד,גני ילדים,צהרון,תלמוד תורה,סמינר,בית ספר,מעון,מעונות,קייטנה," +
        "קייטנת,חוג,חוגים,אוניברסיטה,אוניברסיטת,מכללה,מכללת,שילב,tuition,school,university",
    Category.Clothing to "קסטרו,פוקס,זארה,רנואר,דלתא,ביגוד,הלבשה,אופנה,אופנת,נעלי,נעליים,הנעלה," +
        "שיין,zara,shein,fox",
    Category.Shopping to "עליאקספרס,מחסני חשמל,אייבורי,סטימצקי,צומת ספרים,מקס סטוק,max stock," +
        "amazon,amzn,aliexpress,ebay,temu,ksp,ivory",
    Category.Leisure to "נטפליקס,ספוטיפיי,סינמה,מלון,אל על,ישראייר,ארקיע,נופש,מוזיאון,תיאטרון," +
        "netflix,spotify,cinema,hotel,booking,airbnb,el al,wizz,ryanair",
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

private fun Map<Category, String>.byWords(): List<Pair<String, Category>> =
    flatMap { [category, words] -> words.split(",").map { " $it " to category } }
        // The longest says the most: a pharmacy may have the word for a grocery in its name.
        .sortedByDescending { it.first.length }

private val IN_BY_WORDS = IN_WORDS.byWords()
private val OUT_BY_WORDS = OUT_WORDS.byWords()
private val BANK_OUT_BY_WORDS = (OUT_WORDS + (Category.CardPayment to CARD_WORDS)).byWords()

/** What the words of a [shopKey] tell, or null. */
internal fun categoryByWords(shopKey: String, amount: Long, kind: StatementKind): Category? {
    val words = when {
        isMoneyIn(amount, kind) -> IN_BY_WORDS
        kind == StatementKind.Bank -> BANK_OUT_BY_WORDS
        else -> OUT_BY_WORDS
    }
    val text = " $shopKey "
    return words.firstOrNull { it.first in text }?.second
}

private val TRANSFER_WORDS = listOf("העברה", "העברת", "העב", "הע", "transfer", "trf")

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

private val BANK_WORDS = setOf(
    "בנק", "הפועלים", "פועלים", "לאומי", "דיסקונט", "מזרחי", "טפחות", "הבינלאומי", "בעמ", "bank"
)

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
    saysTransfer(shopKey) || shopKey.split(" ").all { it.length == 1 || it in PAYING_WORDS }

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
