package com.kosh.app.core

import java.text.NumberFormat
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeFormatterBuilder
import java.util.Locale
import kotlin.math.abs

/** Money is kept in paise (Long) so sums never drift. */
object Money {
    private val AMOUNT = Regex("""(?i)(?:rs\.?|inr|₹)\s*([0-9][0-9,]*(?:\.\d{1,2})?)""")

    fun paise(s: String): Long? {
        val clean = s.replace(",", "").trim().removePrefix("(").removeSuffix(")")
        val v = clean.toBigDecimalOrNull() ?: return null
        return v.movePointRight(2).setScale(0, java.math.RoundingMode.HALF_UP).toLong()
    }

    /** Every "Rs 1,234.50" in [text] with the 24 characters before it (to tell balances and limits apart). */
    fun amounts(text: String): List<Pair<Long, String>> = AMOUNT.findAll(text).mapNotNull { m ->
        paise(m.groupValues[1])?.let { it to text.substring(maxOf(0, m.range.first - 24), m.range.first).lowercase() }
    }.toList()

    private val inr = NumberFormat.getCurrencyInstance(Locale("en", "IN")).apply { maximumFractionDigits = 0 }
    private val inr2 = NumberFormat.getCurrencyInstance(Locale("en", "IN")).apply { maximumFractionDigits = 2; minimumFractionDigits = 2 }

    /** ₹1,23,457 (Indian grouping). */
    fun fmt(paise: Long): String = inr.format(paise / 100.0)
    fun fmtExact(paise: Long): String = inr2.format(paise / 100.0)

    /** ₹1.2 L / ₹3.4 Cr for small tiles. */
    fun short(paise: Long): String {
        val r = abs(paise) / 100.0
        val sign = if (paise < 0) "-" else ""
        return when {
            r >= 1e7 -> "$sign₹%.2f Cr".format(r / 1e7)
            r >= 1e5 -> "$sign₹%.2f L".format(r / 1e5)
            r >= 1e3 -> "$sign₹%.1fk".format(r / 1e3)
            else -> "$sign₹%.0f".format(r)
        }
    }
}

enum class Direction { DEBIT, CREDIT }

enum class Channel(val label: String) { UPI("UPI"), CARD("Card"), NETBANKING("Net banking"), ATM("ATM"), TRANSFER("NEFT/IMPS"), WALLET("Wallet"), CASH("Cash"), OTHER("Other") }

enum class Category(val label: String, val essential: Boolean = false, val income: Boolean = false) {
    FOOD("Food & dining"), GROCERIES("Groceries", essential = true), SHOPPING("Shopping"), FUEL("Fuel & transport", essential = true),
    TRAVEL("Travel"), BILLS("Bills & utilities", essential = true), RENT("Rent & housing", essential = true), EMI("EMI & loans", essential = true),
    HEALTH("Health", essential = true), EDUCATION("Education", essential = true), ENTERTAINMENT("Entertainment"), SUBSCRIPTIONS("Subscriptions"),
    INSURANCE("Insurance", essential = true), INVESTMENT("Investments"), FEES("Fees & charges"), TRANSFER("Transfers"),
    CARD_PAYMENT("Card bill payment"), CASH("Cash withdrawal"), SALARY("Salary", income = true), DIVIDEND("Dividends", income = true),
    INTEREST("Interest", income = true), REFUND("Refunds & cashback", income = true), OTHER_INCOME("Other income", income = true), OTHER("Other");

    /** Money moved between your own pots: left out of spending and income totals. */
    val isMovement get() = this == TRANSFER || this == CARD_PAYMENT || this == INVESTMENT

    companion object { fun of(s: String?) = entries.firstOrNull { it.name == s } ?: OTHER }
}

data class ParsedTxn(
    val amountPaise: Long,
    val direction: Direction,
    val channel: Channel,
    val merchant: String,
    val account: String?,
    val date: LocalDate,
    val ref: String?,
    val balancePaise: Long?,
    val autopay: Boolean,
    val foreign: Boolean,
)

/** Reads bank, card, UPI and wallet alerts (SMS, e-mail or app notification) into a transaction. */
object TxnParser {
    private val IGNORE = Regex("""(?i)\b(otp|one[- ]time password|verification code)\b|will be debited|is due on|due by|collect request|has requested|requested money|pre-approved|\boffer\b|apply now|eligible for|credit limit (?:of|is)|loan (?:of|up ?to)|reward points? (?:balance|expir)|minimum amount due|statement (?:is|has been) generated""")
    private val DEBIT = Regex("""(?i)\b(debited|spent|paid|sent|withdrawn|withdrawal|purchase|charged|deducted|txn of|transaction of|used for|dr\.?)(?=\W|$)""")
    private val CREDIT = Regex("""(?i)\b(credited|received|deposited|refund(?:ed)?|reversed|reversal|cashback|cr\.?)(?=\W|$)""")
    private val ACCOUNT = Regex("""(?i)(?:a/?c|acct|account|card)(?:\s*(?:no\.?|number|ending(?:\s+(?:in|with))?))?\s*[:\-]?\s*[x*]*(\d{4})\b""")
    private val REF = Regex("""(?i)(?:upi\s*ref(?:\s*no)?|ref(?:erence)?(?:\s*no)?|rrn|txn\s*id|utr)\.?\s*[:#\-]?\s*([A-Za-z0-9]{6,})""")
    private val AUTOPAY = Regex("""(?i)e-?mandate|auto[- ]?pay|auto[- ]?debit|standing instruction|\bSI\b|\bnach\b|\becs\b|recurring|subscription""")
    private val FOREIGN = Regex("""(?i)\b(usd|eur|gbp|aed|sgd|jpy|aud|cad)\s*[0-9]|international|foreign currency""")
    private val MERCHANT_PATTERNS = listOf(
        Regex("""(?i)\binfo\s*[:\-]\s*([^\n.]+)"""),
        Regex("""(?i)\b(?:at|@)\s+([A-Za-z0-9&'*._\- ]{2,40}?)(?=\s+(?:on|via|for|using|ref|avl|txn|dated)\b|[.,;(]|$)"""),
        Regex("""(?i)\b(?:to|towards|trf to|transfer to|paid to|sent to)\s+(?:vpa\s+|a/c\s+)?([A-Za-z0-9@&'*._\- ]{2,40}?)(?=\s+(?:on|via|from|ref|upi|avl|dated)\b|[,;(]|\.(?:\s|$)|$)"""),
        Regex("""(?i)\b(?:from|by)\s+(?:vpa\s+)?([A-Za-z0-9@&'*._\- ]{2,40}?)(?=\s+(?:on|via|ref|upi|avl|dated)\b|[,;(]|\.(?:\s|$)|$)"""),
    )
    private val DATE_FORMATS: List<DateTimeFormatter> = listOf(
        "d-M-uuuu", "d/M/uuuu", "d-M-uu", "d/M/uu", "d-MMM-uuuu", "d-MMM-uu", "d MMM uuuu", "d MMM uu", "dMMMuu", "uuuu-M-d", "d.M.uuuu", "d.M.uu",
    ).map { DateTimeFormatterBuilder().parseCaseInsensitive().appendPattern(it).toFormatter(Locale.ENGLISH) }
    private val DATE = Regex("""\b(\d{4}-\d{1,2}-\d{1,2}|\d{1,2}[-/.]\d{1,2}[-/.]\d{2,4}|\d{1,2}[- ]?[A-Za-z]{3}[- ]?\d{2,4})\b""")

    fun parseDate(s: String): LocalDate? = DATE_FORMATS.firstNotNullOfOrNull { f -> try { LocalDate.parse(s.trim(), f) } catch (e: Exception) { null } }

    fun parse(text: String, received: LocalDate): ParsedTxn? {
        val t = text.replace(Regex("\\s+"), " ").trim()
        if (IGNORE.containsMatchIn(t)) return null
        val amounts = Money.amounts(t)
        val notBalance = { ctx: String -> !Regex("bal|limit|avl|available|outstanding").containsMatchIn(ctx) }
        val amount = amounts.firstOrNull { notBalance(it.second) }?.first ?: return null
        if (amount <= 0) return null
        val d = DEBIT.find(t)?.range?.first
        val c = CREDIT.find(t)?.range?.first
        val direction = when {
            d == null && c == null -> return null
            c == null -> Direction.DEBIT
            d == null -> Direction.CREDIT
            else -> if (d < c) Direction.DEBIT else Direction.CREDIT
        }
        val lower = t.lowercase()
        val channel = when {
            Regex("""\bupi\b|vpa|@ok|@ybl|@paytm|@axl|@ibl""").containsMatchIn(lower) -> Channel.UPI
            Regex("""\batm\b|cash withdrawal""").containsMatchIn(lower) -> Channel.ATM
            Regex("""credit card|debit card|\bcard\b""").containsMatchIn(lower) -> Channel.CARD
            Regex("""\b(neft|imps|rtgs)\b""").containsMatchIn(lower) -> Channel.TRANSFER
            Regex("""net ?banking""").containsMatchIn(lower) -> Channel.NETBANKING
            Regex("""wallet|amazon pay|paytm balance""").containsMatchIn(lower) -> Channel.WALLET
            else -> Channel.OTHER
        }
        val date = DATE.findAll(t).firstNotNullOfOrNull { parseDate(it.value) }
            ?.takeIf { !it.isAfter(received.plusDays(1)) && it.isAfter(received.minusYears(2)) } ?: received
        return ParsedTxn(
            amountPaise = amount, direction = direction, channel = channel,
            merchant = merchant(t, direction), account = ACCOUNT.find(t)?.groupValues?.get(1),
            date = date, ref = REF.find(t)?.groupValues?.get(1),
            balancePaise = amounts.firstOrNull { Regex("bal|available").containsMatchIn(it.second) }?.first,
            autopay = AUTOPAY.containsMatchIn(t), foreign = FOREIGN.containsMatchIn(t),
        )
    }

    private fun merchant(t: String, dir: Direction): String {
        val pats = if (dir == Direction.CREDIT) listOf(MERCHANT_PATTERNS[0], MERCHANT_PATTERNS[3], MERCHANT_PATTERNS[1]) else MERCHANT_PATTERNS.take(3)
        for (p in pats) for (m in p.findAll(t)) {
            val cand = clean(m.groupValues[1])
            if (cand.isNotBlank() && !Regex("""(?i)^(your|you|a/?c|acct|account|card|the|rs|inr|\d+)\b""").containsMatchIn(cand)) return cand
        }
        return "Unknown"
    }

    /** "zomato@hdfcbank" → "Zomato"; "UPI-SWIGGY-swiggy@icici-ICIC0000" → "Swiggy". */
    fun clean(raw: String): String {
        var s = raw.trim()
        if (s.startsWith("UPI", true)) s = s.split('-', '/').drop(1).firstOrNull { it.isNotBlank() && !it.all(Char::isDigit) } ?: s
        s = s.substringBefore('@').replace(Regex("""[*_.]+"""), " ").replace(Regex("""\s+\d{4,}.*$"""), "").trim()
        return s.split(' ').filter { it.isNotBlank() }.take(4).joinToString(" ") { w -> w.lowercase().replaceFirstChar(Char::titlecase) }
    }

    /** Stable key for grouping one merchant's payments ("Netflix Com" and "NETFLIX" match). */
    fun merchantKey(m: String) = m.lowercase().replace(Regex("""\b(com|in|pvt|ltd|private|limited|india|payments?|technologies|services)\b|[^a-z0-9]"""), "").take(24)
}

/** Keyword rules, then the person's own corrections (which always win). */
object Categorizer {
    private val RULES: List<Pair<Category, Regex>> = listOf(
        Category.SALARY to Regex("""salary|sal cr|payroll"""),
        Category.DIVIDEND to Regex("""dividend|\bdiv\b"""),
        Category.INTEREST to Regex("""interest (?:credit|paid)|int\.? ?pd|sb int|fd int"""),
        Category.REFUND to Regex("""refund|cashback|reversal|reversed"""),
        Category.CARD_PAYMENT to Regex("""credit card (?:bill|payment)|card ?payment|cc payment|bbps.*card|payment received.*card|thank you for (?:your )?payment"""),
        Category.FEES to Regex("""\bfees?\b|\bcharges?\b|penalty|late payment|finance charge|markup|surcharge|\bgst\b|non[- ]maint"""),
        Category.INVESTMENT to Regex("""zerodha|groww|upstox|kuvera|coin by|mutual fund|\bmf\b|\bsip\b|bse star|nse clearing|indian clearing|\bnps\b|\bppf\b|smallcase|paytm money|angel one|\bdhan\b"""),
        Category.SUBSCRIPTIONS to Regex("""netflix|spotify|prime video|amazon prime|hotstar|jiocinema|sonyliv|zee5|youtube premium|google one|icloud|apple\.com|apple services|chatgpt|openai|claude|anthropic|microsoft 365|adobe|canva|linkedin premium|notion|dropbox|audible|kindle unlimited|gaana|wynk"""),
        Category.INSURANCE to Regex("""insurance|\blic\b|policy ?bazaar|hdfc life|icici pru|max life|star health|acko|go digit"""),
        Category.EMI to Regex("""\bemi\b|loan|bajaj fin|home credit"""),
        Category.RENT to Regex("""\brent\b|nobroker|society|maintenance"""),
        Category.BILLS to Regex("""electricity|bescom|tneb|tangedco|mseb|tata power|adani elec|water bill|gas bill|indane|hp gas|bharat gas|airtel|\bjio\b|vodafone|bsnl|broadband|act fibernet|\bdth\b|tata play|recharge|bbps"""),
        Category.FOOD to Regex("""swiggy|zomato|restaurant|cafe|starbucks|domino|pizza|mcdonald|kfc|burger|eatsure|food|bakery|chai|dining|biryani"""),
        Category.GROCERIES to Regex("""bigbasket|blinkit|zepto|instamart|dmart|grocer|supermarket|more retail|reliance fresh|jiomart|nature'?s basket|dunzo"""),
        Category.FUEL to Regex("""petrol|fuel|hpcl|bpcl|iocl|indian oil|shell|uber|\bola\b|rapido|metro|fastag|parking|namma yatri"""),
        Category.TRAVEL to Regex("""irctc|makemytrip|goibibo|cleartrip|indigo|air india|vistara|akasa|spicejet|airbnb|\boyo\b|booking\.com|agoda|redbus|hotel|ixigo"""),
        Category.HEALTH to Regex("""pharma|apollo|medplus|1mg|netmeds|pharmeasy|hospital|clinic|diagnostic|doctor|practo|cult\.?fit|\bgym\b"""),
        Category.EDUCATION to Regex("""school|college|university|udemy|coursera|byju|unacademy|tuition|exam fee"""),
        Category.ENTERTAINMENT to Regex("""bookmyshow|\bpvr\b|inox|cinema|movie|steam|playstation|xbox"""),
        Category.SHOPPING to Regex("""amazon|flipkart|myntra|ajio|nykaa|meesho|tata cliq|croma|reliance digital|decathlon|ikea|lifestyle|westside|zara|h&m|shoppers stop|\bmall\b"""),
        Category.CASH to Regex("""\batm\b|cash withdrawal|cash wdl"""),
        Category.TRANSFER to Regex("""\bneft\b|\bimps\b|\brtgs\b|transfer|\bself\b|own account"""),
    )

    fun categorize(merchant: String, raw: String, direction: Direction, channel: Channel, userRules: Map<String, Category> = emptyMap()): Category {
        userRules[TxnParser.merchantKey(merchant)]?.let { return it }
        val text = "$merchant $raw".lowercase()
        val credit = direction == Direction.CREDIT
        val hit = RULES.firstOrNull { (cat, re) -> (cat.income == credit || cat.isMovement || cat == Category.FEES) && re.containsMatchIn(text) }?.first
        return hit ?: when {
            credit -> Category.OTHER_INCOME
            channel == Channel.ATM -> Category.CASH
            else -> Category.OTHER
        }
    }
}

/** Hidden and avoidable charges that banks and card issuers post quietly. */
object ChargeDetector {
    private val RULES = listOf(
        Regex("""(?i)late (?:payment )?fee|late charge|penal""") to "Late payment fee: pay the full card bill by auto-debit to stop these.",
        Regex("""(?i)finance charge|interest (?:charged|on (?:card|outstanding|revolving))|revolving""") to "Card interest (up to 42% a year): pay the full amount due, not the minimum.",
        Regex("""(?i)markup|forex|cross[- ]?currency|\bdcc\b|international transaction fee""") to "Foreign currency markup (1.5–3.5%): use a zero-forex card abroad and online.",
        Regex("""(?i)annual fee|membership fee|renewal fee|joining fee""") to "Card annual fee: ask for a waiver or check the spend-based waiver threshold.",
        Regex("""(?i)over ?limit""") to "Over-limit fee: ask the bank to turn off over-limit spending.",
        Regex("""(?i)cash advance|cash withdrawal (?:fee|charge)""") to "Cash advance on a credit card: fee plus interest from day one.",
        Regex("""(?i)convenience fee|platform fee|surcharge|handling fee|processing fee""") to "Convenience/processing fee: pay on the provider's own site or via UPI where it is free.",
        Regex("""(?i)non[- ]?maint|min(?:imum)? (?:avg |average )?bal|amb charge""") to "Minimum balance penalty: keep the average balance or move to a zero-balance account.",
        Regex("""(?i)atm (?:fee|charge|txn charge)|atm wdl chg|excess atm""") to "ATM fee: you crossed the free withdrawals for the month.",
        Regex("""(?i)sms (?:alert )?charge|alert charge""") to "SMS alert charge: e-mail alerts are free at most banks.",
        Regex("""(?i)cheque (?:return|bounce)|ecs return|nach return|mandate return|insufficient""") to "Bounced payment charge: keep enough balance on auto-debit dates.",
        Regex("""(?i)debit card (?:annual|fee|charge)|card replacement""") to "Debit card fee: many banks waive it on request.",
        Regex("""(?i)\bgst\b.*(?:fee|charge)|\bigst\b|\bcgst\b|\bsgst\b""") to "GST on a fee: it goes away when the fee does.",
        Regex("""(?i)emi processing|foreclosure|pre-?closure""") to "Loan/EMI processing or foreclosure charge.",
        Regex("""(?i)fuel surcharge""") to "Fuel surcharge: use a card with surcharge waiver at pumps.",
    )

    /** Why this transaction looks like a hidden charge, or null. */
    fun reason(merchant: String, raw: String, direction: Direction, foreign: Boolean): String? {
        if (direction != Direction.DEBIT) return null
        val text = "$merchant $raw"
        RULES.firstOrNull { it.first.containsMatchIn(text) }?.let { return it.second }
        return if (foreign) "Foreign currency spend: a markup of 1.5–3.5% is usually added on top." else null
    }
}
