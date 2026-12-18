package com.kosh.app.core

import java.time.LocalDate
import java.time.YearMonth
import java.time.temporal.ChronoUnit
import kotlin.math.abs

/** The fields the analysis needs from a stored transaction. */
data class TxnLite(
    val merchant: String,
    val date: LocalDate,
    val amountPaise: Long,
    val direction: Direction,
    val category: Category,
    val autopay: Boolean = false,
    val chargeReason: String? = null,
    val id: Long = 0,
    val account: String? = null,
) {
    val isSpend get() = direction == Direction.DEBIT && !category.isMovement
    val isIncome get() = direction == Direction.CREDIT && category.income && category != Category.REFUND
}

enum class Period(val days: Int, val label: String, val perYear: Double, val min: Int, val max: Int) {
    WEEKLY(7, "Weekly", 52.0, 6, 8), MONTHLY(30, "Monthly", 12.0, 26, 35), QUARTERLY(91, "Quarterly", 4.0, 80, 100), YEARLY(365, "Yearly", 1.0, 350, 380);

    companion object { fun of(gap: Long) = entries.firstOrNull { gap in it.min..it.max } }
}

data class Recurring(
    val merchant: String,
    val category: Category,
    val period: Period,
    val lastAmountPaise: Long,
    val lastDate: LocalDate,
    val nextDue: LocalDate,
    val count: Int,
    val autopay: Boolean,
    /** Last payment vs the one before, in percent, when it changed by more than 2%. */
    val priceChangePct: Double?,
    val active: Boolean,
) {
    val annualPaise get() = (lastAmountPaise * period.perYear).toLong()
}

/** Finds subscriptions, auto-pays, EMIs and other repeating payments from the history alone. */
object RecurringDetector {
    private val EXPECTED = setOf(Category.SUBSCRIPTIONS, Category.INSURANCE, Category.EMI, Category.RENT, Category.BILLS, Category.INVESTMENT)

    fun detect(txns: List<TxnLite>, today: LocalDate): List<Recurring> =
        txns.filter { it.direction == Direction.DEBIT && it.merchant != "Unknown" && it.category != Category.TRANSFER && it.category != Category.CASH }
            .groupBy { TxnParser.merchantKey(it.merchant) }
            .filterKeys { it.length >= 3 }
            .mapNotNull { (_, list) -> analyse(list.sortedBy { it.date }.distinctBy { it.date }, today) }
            .sortedWith(compareByDescending<Recurring> { it.active }.thenByDescending { it.annualPaise })

    private fun analyse(list: List<TxnLite>, today: LocalDate): Recurring? {
        if (list.size < 2) return null
        val gaps = list.zipWithNext { a, b -> ChronoUnit.DAYS.between(a.date, b.date) }
        val period = Period.of(gaps.sorted()[gaps.size / 2]) ?: return null
        if (gaps.count { it in period.min..period.max } < gaps.size * 0.7) return null
        val last = list.last()
        val autopay = list.any { it.autopay }
        val expected = autopay || last.category in EXPECTED
        if (list.size < 3 && !expected) return null
        val median = list.map { it.amountPaise }.sorted()[list.size / 2]
        val spread = if (last.category == Category.BILLS) 0.6 else 0.3
        if (list.count { abs(it.amountPaise - median) <= median * spread } < list.size * 0.7) return null
        val prev = list[list.size - 2].amountPaise
        val change = (last.amountPaise - prev) * 100.0 / prev
        val next = last.date.plusDays(period.days.toLong())
        return Recurring(
            merchant = last.merchant, category = last.category, period = period, lastAmountPaise = last.amountPaise,
            lastDate = last.date, nextDue = next, count = list.size, autopay = autopay,
            priceChangePct = change.takeIf { abs(it) > 2.0 }, active = !today.isAfter(last.date.plusDays((period.days * 1.6).toLong())),
        )
    }
}

data class Suggestion(val title: String, val detail: String, val yearlySavingPaise: Long = 0)

data class MonthTotals(val month: YearMonth, val spendPaise: Long, val incomePaise: Long)

object Insights {
    fun byCategory(txns: List<TxnLite>): List<Pair<Category, Long>> =
        txns.filter { it.isSpend }.groupBy { it.category }.mapValues { (_, v) -> v.sumOf { it.amountPaise } }
            .toList().sortedByDescending { it.second }

    fun topMerchants(txns: List<TxnLite>, n: Int = 8): List<Pair<String, Long>> =
        txns.filter { it.isSpend }.groupBy { it.merchant }.mapValues { (_, v) -> v.sumOf { it.amountPaise } }
            .toList().sortedByDescending { it.second }.take(n)

    fun monthly(txns: List<TxnLite>, months: Int, today: LocalDate): List<MonthTotals> {
        val now = YearMonth.from(today)
        return (months - 1 downTo 0).map { back ->
            val m = now.minusMonths(back.toLong())
            val inMonth = txns.filter { YearMonth.from(it.date) == m }
            MonthTotals(m, inMonth.filter { it.isSpend }.sumOf { it.amountPaise }, inMonth.filter { it.isIncome }.sumOf { it.amountPaise })
        }
    }

    /** Plain advice from the last 90 days, the recurring list and the flagged charges. */
    fun suggestions(txns: List<TxnLite>, recurring: List<Recurring>, today: LocalDate): List<Suggestion> {
        val out = mutableListOf<Suggestion>()
        val q = txns.filter { it.isSpend && !it.date.isBefore(today.minusDays(90)) }
        val delivery = q.filter { Regex("(?i)swiggy|zomato|eatsure|dominos|blinkit|zepto|instamart").containsMatchIn(it.merchant) }.sumOf { it.amountPaise }
        if (delivery > 600_000) out += Suggestion(
            "Delivery apps: ${Money.fmt(delivery)} in 90 days",
            "Delivery and platform fees add 15–30% to the bill. Ordering a third less often saves about this much a year.",
            delivery * 4 / 3,
        )
        val subs = recurring.filter { it.active && it.category == Category.SUBSCRIPTIONS }
        val ott = subs.filter { Regex("(?i)netflix|prime|hotstar|jiocinema|sonyliv|zee5|youtube|spotify|gaana|wynk|apple").containsMatchIn(it.merchant) }
        if (ott.size >= 2) out += Suggestion(
            "${ott.size} streaming services: ${Money.fmt(ott.sumOf { it.annualPaise })} a year",
            ott.joinToString { it.merchant } + ". Keep the one you watch most and rotate the others month by month.",
            ott.sortedBy { it.annualPaise }.dropLast(1).sumOf { it.annualPaise },
        )
        recurring.filter { it.active && (it.priceChangePct ?: 0.0) > 2.0 }.forEach {
            out += Suggestion("${it.merchant} went up ${"%.0f".format(it.priceChangePct)}%", "Now ${Money.fmt(it.lastAmountPaise)} ${it.period.label.lowercase()}. Check for a cheaper plan or annual billing.")
        }
        val yearCharges = txns.filter { it.chargeReason != null && !it.date.isBefore(today.minusDays(365)) }
        if (yearCharges.isNotEmpty()) out += Suggestion(
            "Fees and hidden charges: ${Money.fmt(yearCharges.sumOf { it.amountPaise })} in 12 months",
            yearCharges.groupBy { it.chargeReason }.entries.sortedByDescending { e -> e.value.sumOf { it.amountPaise } }.take(3).joinToString(" ") { it.key.orEmpty() },
            yearCharges.sumOf { it.amountPaise },
        )
        val atm = q.count { it.category == Category.CASH }
        if (atm > 8) out += Suggestion("$atm cash withdrawals in 90 days", "Most banks charge ₹21+GST after 3–5 free ATM uses a month. Withdraw larger amounts less often or pay by UPI.")
        val small = q.filter { it.amountPaise < 20_000 && !it.date.isBefore(today.minusDays(30)) }
        if (small.size > 30) out += Suggestion(
            "${small.size} small payments under ₹200 this month",
            "Together ${Money.fmt(small.sumOf { it.amountPaise })}. Small spends add up; a weekly limit for them helps.",
        )
        val thisMonth = YearMonth.from(today)
        byCategory(txns.filter { YearMonth.from(it.date) == thisMonth }).forEach { (cat, amt) ->
            val avg = (1..3L).sumOf { b -> txns.filter { it.isSpend && it.category == cat && YearMonth.from(it.date) == thisMonth.minusMonths(b) }.sumOf { it.amountPaise } } / 3
            if (avg > 200_000 && amt > avg * 3 / 2 && !cat.essential) out += Suggestion("${cat.label} is up ${(amt - avg) * 100 / avg}% this month", "${Money.fmt(amt)} so far against a 3-month average of ${Money.fmt(avg)}.")
        }
        return out.sortedByDescending { it.yearlySavingPaise }
    }
}

/** Same merchant, same amount, charged twice within a day: often a double debit worth disputing (as CRED flags). */
object Duplicates {
    fun find(txns: List<TxnLite>): List<Pair<TxnLite, TxnLite>> =
        txns.filter { it.isSpend && it.amountPaise >= 20_000 && it.merchant != "Unknown" }
            .groupBy { TxnParser.merchantKey(it.merchant) to it.amountPaise }.values
            .flatMap { same -> same.sortedBy { it.date }.zipWithNext().filter { (a, b) -> ChronoUnit.DAYS.between(a.date, b.date) <= 1 && a.account == b.account } }
}

/** One credit card's current cycle, like Fold's and CRED's card view. */
data class CardCycle(val statementDate: LocalDate?, val unbilledPaise: Long, val byCategory: List<Pair<Category, Long>>)

object Cards {
    // shortcut: the statement date is taken as 20 days before the last due date (most Indian cards give 18–25 days); read it from the statement when the parser learns that line.
    fun cycle(cardTxns: List<TxnLite>, lastDue: LocalDate?, today: LocalDate): CardCycle {
        val from = lastDue?.minusDays(20) ?: today.withDayOfMonth(1)
        val open = cardTxns.filter { it.direction == Direction.DEBIT && it.date.isAfter(from) }
        val refunds = cardTxns.filter { it.direction == Direction.CREDIT && it.category != Category.CARD_PAYMENT && it.date.isAfter(from) }.sumOf { it.amountPaise }
        return CardCycle(lastDue?.minusDays(20), (open.sumOf { it.amountPaise } - refunds).coerceAtLeast(0), Insights.byCategory(open))
    }
}
