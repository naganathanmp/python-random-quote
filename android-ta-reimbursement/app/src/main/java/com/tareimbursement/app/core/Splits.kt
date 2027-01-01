package com.tareimbursement.app.core

import java.math.BigDecimal
import java.math.RoundingMode

/**
 * Personal splits (v2.6): who owes whom for shared spending that is never claimed from a client.
 * All money is whole paise, so nothing is lost or invented by rounding.
 */
object Splits {
    enum class Mode(val label: String, val hint: String) {
        EQUAL("Equally", "Tick everyone who shares this. Each pays the same."),
        AMOUNT("Amounts", "Type exactly what each person owes."),
        PERCENT("Percent", "Type each person's percentage. It must come to 100%."),
        SHARES("Shares", "For example, 2 shares for a couple and 1 for one person."),
        ADJUST("Adjust", "Type only what someone owes on top. The rest is split equally.");
        companion object { fun of(s: String) = entries.firstOrNull { it.name == s } ?: EQUAL }
    }

    val CATEGORIES = listOf("Food", "Travel", "Stay", "Fun", "Shopping", "Other")

    /** Largest amount for one entry: ₹1 crore. */
    const val MAX_PAISE = 1_00_00_000L * 100

    /** One expense or payment: what each person put in and what each person's part is (same total). */
    data class Flow(val paid: Map<String, Long>, val owed: Map<String, Long>)
    data class Debt(val from: String, val to: String, val paise: Long)
    data class Result(val shares: Map<String, Long>, val error: String? = null)

    /** "1,250.50" → 125050; null when it is not a money amount with at most two decimals. */
    fun parsePaise(s: String): Long? = scaled(s)?.takeIf { it <= MAX_PAISE }

    /** A number with up to two decimals, times 100 (used for rupees, percentages and shares). */
    fun scaled(s: String): Long? = try {
        BigDecimal(s.replace(",", "").replace("₹", "").trim()).takeIf { it.signum() >= 0 && it.precision() - it.scale() <= 9 }
            ?.setScale(2, RoundingMode.UNNECESSARY)?.unscaledValue()?.toLong()
    } catch (e: ArithmeticException) { null } catch (e: NumberFormatException) { null }

    fun text(paise: Long): String = if (paise % 100 == 0L) (paise / 100).toString() else BigDecimal.valueOf(paise, 2).toPlainString()

    /** A foreign amount in paise at [rate] rupees each; null when either is missing or out of range. */
    fun convert(amount: String, rate: String): Long? {
        fun n(s: String, scale: Int) = s.replace(",", "").trim().toBigDecimalOrNull()?.takeIf { it.signum() > 0 && it.scale() <= scale && it.precision() - it.scale() <= 9 }
        val a = n(amount, 3) ?: return null; val r = n(rate, 6) ?: return null
        return a.multiply(r).movePointRight(2).setScale(0, RoundingMode.HALF_UP).takeIf { it <= BigDecimal.valueOf(MAX_PAISE) }?.toLong()?.takeIf { it > 0 }
    }

    /** Divides [total] by weight; the odd paise go to the largest remainders, so the parts always add up. */
    fun allocate(total: Long, weights: Map<String, Long>): Map<String, Long> {
        val w = weights.filterValues { it > 0 }
        val sum = w.values.sum()
        if (sum <= 0) return emptyMap()
        val base = w.mapValues { (_, v) -> Math.multiplyExact(total, v) / sum }
        val left = (total - base.values.sum()).toInt()
        val extra = w.entries.sortedByDescending { (total * it.value) % sum }.take(left).map { it.key }.toSet()
        return base.mapValues { (k, v) -> if (k in extra) v + 1 else v }
    }

    /** [input] is per person: paise, hundredths of a percent, or hundredths of a share, depending on [mode].
     *  For [Mode.ADJUST] it holds everyone who takes part, with what they owe on top (0 for nothing extra). */
    fun split(total: Long, mode: Mode, input: Map<String, Long>): Result {
        val used = if (mode == Mode.ADJUST) input.filterValues { it >= 0 } else input.filterValues { it > 0 }
        if (total <= 0) return Result(emptyMap(), "Enter the amount")
        if (used.isEmpty()) return Result(emptyMap(), "Choose at least one person")
        val sum = used.values.sum()
        return when (mode) {
            Mode.EQUAL -> Result(allocate(total, used.mapValues { 1L }))
            Mode.SHARES -> if (used.values.any { it > 1000_00L }) Result(emptyMap(), "Use at most 1,000 shares each") else Result(allocate(total, used))
            Mode.AMOUNT -> if (sum == total) Result(used) else Result(emptyMap(), if (sum < total) "₹${text(total - sum)} left to assign" else "₹${text(sum - total)} too much")
            Mode.ADJUST -> if (sum > total) Result(emptyMap(), "₹${text(sum - total)} too much")
                else allocate(total - sum, used.mapValues { 1L }).let { even -> Result(used.mapValues { (k, extra) -> extra + (even[k] ?: 0L) }.filterValues { it > 0 }) }
            Mode.PERCENT -> if (sum == 100_00L) Result(allocate(total, used)) else Result(emptyMap(), if (sum < 100_00L) "${text(100_00 - sum)}% left to assign" else "${text(sum - 100_00)}% too much")
        }
    }

    /** Per person: positive = gets money back, negative = owes. Always adds up to zero. */
    fun net(flows: List<Flow>): Map<String, Long> {
        val m = LinkedHashMap<String, Long>()
        for (f in flows) {
            f.paid.forEach { (k, v) -> m[k] = (m[k] ?: 0) + v }
            f.owed.forEach { (k, v) -> m[k] = (m[k] ?: 0) - v }
        }
        return m.filterValues { it != 0L }
    }

    fun debts(flows: List<Flow>, combine: Boolean): List<Debt> = if (combine) combined(net(flows)) else pairwise(flows)

    /** Fewer payments: people whose amounts match exactly pay each other, then the largest debts go to the largest credits. */
    private fun combined(net: Map<String, Long>): List<Debt> {
        val owe = net.filterValues { it < 0 }.mapValues { -it.value }.toMutableMap()
        val get = net.filterValues { it > 0 }.toMutableMap()
        val out = mutableListOf<Debt>()
        for (d in owe.keys.sorted()) {
            val c = get.entries.filter { it.value == owe[d] }.minByOrNull { it.key } ?: continue
            out += Debt(d, c.key, c.value); get.remove(c.key); owe.remove(d)
        }
        while (owe.isNotEmpty() && get.isNotEmpty()) {
            val d = owe.entries.sortedWith(compareBy({ -it.value }, { it.key })).first().key
            val c = get.entries.sortedWith(compareBy({ -it.value }, { it.key })).first().key
            val a = minOf(owe.getValue(d), get.getValue(c))
            out += Debt(d, c, a)
            owe[d] = owe.getValue(d) - a; get[c] = get.getValue(c) - a
            if (owe[d] == 0L) owe.remove(d); if (get[c] == 0L) get.remove(c)
        }
        return out
    }

    /** Each person repays exactly the people who paid for them. */
    private fun pairwise(flows: List<Flow>): List<Debt> {
        val m = LinkedHashMap<Pair<String, String>, Long>()
        for (f in flows) {
            val n = net(listOf(f))
            val get = n.filterValues { it > 0 }.toSortedMap().toMutableMap()
            for ((d, v) in n.filterValues { it < 0 }.toSortedMap()) {
                var left = -v
                for (c in get.keys.toList()) {
                    val a = minOf(left, get.getValue(c)); if (a == 0L) continue
                    val (key, sign) = if (d < c) (d to c) to 1 else (c to d) to -1
                    m[key] = (m[key] ?: 0) + sign * a
                    left -= a; get[c] = get.getValue(c) - a
                }
            }
        }
        return m.filterValues { it != 0L }.map { (k, v) -> if (v > 0) Debt(k.first, k.second, v) else Debt(k.second, k.first, -v) }
    }
}

/** UPI payment links and replies (NPCI UPI linking specification). Pure text, no Android. */
object UpiLink {
    enum class Outcome { SUCCESS, PENDING, FAILED, UNKNOWN }
    data class Reply(val outcome: Outcome, val ref: String = "")

    private val VPA = Regex("^[A-Za-z0-9][A-Za-z0-9._-]{1,254}@[A-Za-z][A-Za-z0-9]{1,63}$")
    fun isValidId(s: String) = VPA.matches(s.trim())

    private fun enc(s: String) = java.net.URLEncoder.encode(s, "UTF-8").replace("+", "%20")

    /**
     * Only the fields a person-to-person payment needs. Merchant fields (tr, mc, mode, sign) are left out
     * on purpose: with a personal UPI ID they make UPI apps more likely to refuse the payment.
     */
    fun build(upiId: String, name: String, paise: Long, note: String): String {
        require(isValidId(upiId)) { "Not a valid UPI ID" }
        require(paise in 1..Splits.MAX_PAISE) { "Not a valid amount" }
        val clean = note.filter { it.isLetterOrDigit() || it == ' ' }.trim().take(40)
        return "upi://pay?pa=${enc(upiId.trim()).replace("%40", "@")}&pn=${enc(name.trim().take(50))}&am=${BigDecimal.valueOf(paise, 2).toPlainString()}&cu=INR" +
            if (clean.isBlank()) "" else "&tn=${enc(clean)}"
    }

    /** Reads "txnId=…&responseCode=00&Status=SUCCESS&ApprovalRefNo=…". Apps differ in case and in what they send. */
    fun parseReply(s: String?): Reply {
        val m = s.orEmpty().split('&').mapNotNull { p -> p.split('=', limit = 2).takeIf { it.size == 2 }?.let { it[0].trim().lowercase() to it[1].trim() } }.toMap()
        fun clean(v: String?) = v.orEmpty().filter { it.isLetterOrDigit() }.take(40).takeIf { !it.equals("null", true) && !it.equals("undefined", true) }.orEmpty()
        val ref = clean(m["approvalrefno"]).ifBlank { clean(m["txnid"]) }
        return when (m["status"].orEmpty().lowercase()) {
            "success" -> Reply(Outcome.SUCCESS, ref)
            "submitted", "pending" -> Reply(Outcome.PENDING, ref)
            "failure", "failed" -> Reply(Outcome.FAILED, ref)
            else -> Reply(Outcome.UNKNOWN, ref)
        }
    }
}
