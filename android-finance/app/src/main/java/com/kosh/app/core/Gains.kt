package com.kosh.app.core

import java.time.LocalDate
import java.time.temporal.ChronoUnit
import kotlin.math.abs
import kotlin.math.pow

data class Position(val key: String, val name: String, val kind: AssetKind, val qty: Double, val investedPaise: Long, val firstBuy: LocalDate?) {
    val avgPrice get() = if (qty > 0) investedPaise / 100.0 / qty else 0.0
}

/** One sale matched against the purchase it came from (first in, first out). */
data class Realized(
    val key: String, val name: String, val kind: AssetKind, val buyDate: LocalDate?, val sellDate: LocalDate,
    val qty: Double, val buyPrice: Double?, val sellPrice: Double,
) {
    /** Null when the purchase is older than the imported history. */
    val gainPaise: Long? get() = buyPrice?.let { ((sellPrice - it) * qty * 100).toLong() }

    /** Equity and equity funds: long term after 12 months. Others: after 24 months.
     * shortcut: debt funds bought from 1 Apr 2023 are always taxed at slab rate; that split needs the fund type, add it when CAS gives it. */
    val longTerm: Boolean get() = buyDate != null && ChronoUnit.DAYS.between(buyDate, sellDate) > if (kind == AssetKind.OTHER) 730 else 365
}

data class Holding(val key: String, val name: String, val kind: AssetKind, val qty: Double, val price: Double, val investedPaise: Long?) {
    val valuePaise get() = (qty * price * 100).toLong()
    val pnlPaise get() = investedPaise?.let { valuePaise - it }
}

object Portfolio {
    /**
     * One list from two sources: the trade history (exact cost) and the latest statement snapshot
     * (units the depository or registrar holds). The newer of the two decides the quantity.
     * [snaps] carry the best price known (live price where fetched).
     */
    fun combine(trades: List<Trade>, positions: List<Position>, snaps: List<Snapshot>): List<Holding> {
        val lastTrade = trades.groupBy { it.key }.mapValues { (_, v) -> v.maxOf { it.date } }
        val pos = positions.associateBy { it.key }
        val snap = snaps.associateBy { it.key }
        return (pos.keys + snap.keys).mapNotNull { k ->
            val p = pos[k]; val s = snap[k]
            val useSnap = s != null && (p == null || !s.asOf.isBefore(lastTrade[k] ?: s.asOf))
            val qty = if (useSnap) s!!.units else p!!.qty
            if (qty <= 1e-6) return@mapNotNull null
            val invested = when {
                p != null && kotlin.math.abs(p.qty - qty) < 1e-3 -> p.investedPaise
                s?.costPaise != null -> s.costPaise
                p != null -> (p.avgPrice * qty * 100).toLong()
                else -> null
            }
            Holding(k, s?.name ?: p!!.name, s?.kind ?: p!!.kind, qty, s?.price ?: p!!.avgPrice, invested)
        }.sortedByDescending { it.valuePaise }
    }
}

data class TaxEstimate(val stcgPaise: Long, val ltcgPaise: Long, val ltcgExemptPaise: Long, val taxPaise: Long)

object Gains {
    private class Lot(val date: LocalDate, var qty: Double, val price: Double)

    /** Replays every buy and sell in date order. Returns open positions and realised sales. */
    fun run(trades: List<Trade>): Pair<List<Position>, List<Realized>> {
        val positions = mutableListOf<Position>()
        val realized = mutableListOf<Realized>()
        trades.groupBy { it.key }.forEach { (key, list) ->
            val lots = ArrayDeque<Lot>()
            val sorted = list.sortedWith(compareBy<Trade> { it.date }.thenBy { it.side }) // buys before sells on the same day
            for (t in sorted) if (t.side == Side.BUY) lots.addLast(Lot(t.date, t.qty, t.price)) else {
                var left = t.qty
                while (left > 1e-9) {
                    val lot = lots.firstOrNull()
                    if (lot == null) { realized += Realized(key, t.name, t.kind, null, t.date, left, null, t.price); break }
                    val take = minOf(left, lot.qty)
                    realized += Realized(key, t.name, t.kind, lot.date, t.date, take, lot.price, t.price)
                    lot.qty -= take; left -= take
                    if (lot.qty <= 1e-9) lots.removeFirst()
                }
            }
            val qty = lots.sumOf { it.qty }
            if (qty > 1e-6) positions += Position(key, list.last().name, list.first().kind, qty, (lots.sumOf { it.qty * it.price } * 100).toLong(), lots.firstOrNull()?.date)
        }
        return positions.sortedByDescending { it.investedPaise } to realized.sortedByDescending { it.sellDate }
    }

    /** Indian financial year that [d] falls in, by its starting year (FY 2026-27 → 2026). */
    fun fy(d: LocalDate) = if (d.monthValue >= 4) d.year else d.year - 1
    fun fyLabel(start: Int) = "FY $start-${(start + 1) % 100}"

    private val BUDGET_2024 = LocalDate.of(2024, 7, 23)

    /**
     * Rough tax on listed equity gains for one financial year (before cess and surcharge):
     * from 23 Jul 2024 STCG 20%, LTCG 12.5% above ₹1.25 lakh; earlier 15% and 10% above ₹1 lakh.
     * Other assets are left to the person's slab rate and not included.
     */
    fun tax(realized: List<Realized>, fyStart: Int): TaxEstimate {
        val inFy = realized.filter { fy(it.sellDate) == fyStart && it.kind != AssetKind.OTHER && it.gainPaise != null }
        val st = inFy.filter { !it.longTerm }; val lt = inFy.filter { it.longTerm }
        val newRules = fyStart >= 2024
        val exempt = if (newRules) 125_000_00L else 100_000_00L
        val stTax = st.sumOf { r -> r.gainPaise!! * (if (r.sellDate >= BUDGET_2024) 20 else 15) / 100 }
        val ltGain = lt.sumOf { it.gainPaise!! }
        val ltTaxable = (ltGain - exempt).coerceAtLeast(0)
        val ltRate = if (newRules) 12.5 else 10.0
        return TaxEstimate(st.sumOf { it.gainPaise!! }, ltGain, minOf(exempt, ltGain.coerceAtLeast(0)), (stTax.coerceAtLeast(0) + (ltTaxable * ltRate / 100).toLong()))
    }

    /** Annualised return of dated cash flows (money out negative, current value positive), or null. */
    fun xirr(flows: List<Pair<LocalDate, Double>>): Double? {
        if (flows.size < 2 || flows.none { it.second > 0 } || flows.none { it.second < 0 }) return null
        val t0 = flows.minOf { it.first }
        val years = flows.map { ChronoUnit.DAYS.between(t0, it.first) / 365.0 }
        fun npv(r: Double) = flows.indices.sumOf { flows[it].second / (1 + r).pow(years[it]) }
        var lo = -0.99; var hi = 10.0
        if (npv(lo) * npv(hi) > 0) return null
        repeat(200) {
            val mid = (lo + hi) / 2
            if (npv(lo) * npv(mid) <= 0) hi = mid else lo = mid
            if (abs(hi - lo) < 1e-7) return mid
        }
        return (lo + hi) / 2
    }
}
