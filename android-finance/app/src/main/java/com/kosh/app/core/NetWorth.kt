package com.kosh.app.core

import java.time.LocalDate
import java.time.temporal.ChronoUnit

/**
 * Things added by hand to net worth (Fold's "custom entries"): deposits, retirement accounts,
 * property, insurance policies and loans that no statement reports.
 */
enum class ManualKind(val label: String, val hint: String, val liability: Boolean = false, val accrues: Boolean = false, val counts: Boolean = true) {
    FD("Fixed deposit", "Amount deposited"),
    RD("Recurring deposit", "Balance on the start date", accrues = true),
    PPF("PPF", "Balance on the start date", accrues = true),
    EPF("EPF", "Balance on the start date", accrues = true),
    NPS("NPS", "Balance on the start date", accrues = true),
    GOLD("Gold", "Current value"),
    PROPERTY("Property", "Current value"),
    CASH("Cash / wallet", "Amount"),
    INSURANCE("Insurance policy", "Sum insured (cover)", counts = false),
    LOAN("Loan", "Outstanding on the start date", liability = true, accrues = true),
    DEBT("Other debt", "Amount owed", liability = true),
    OTHER("Other asset", "Current value"),
}

data class ManualAsset(
    val name: String,
    val kind: ManualKind,
    /** Value (or amount owed) on [start]. */
    val valuePaise: Long,
    /** Monthly deposit for RD/PPF/EPF/NPS, principal repaid per month for a loan, yearly premium for insurance. */
    val monthlyPaise: Long = 0,
    val start: LocalDate? = null,
    /** Maturity (FD/RD), renewal (insurance) or loan end. */
    val due: LocalDate? = null,
    /** A loan can be left out of net worth, as Fold allows. */
    val include: Boolean = true,
) {
    // shortcut: deposits grow by the monthly amount only and loans shrink by it; interest isn't added. Edit the value now and then to keep it exact.
    fun valueOn(today: LocalDate): Long {
        if (!kind.accrues || monthlyPaise <= 0 || start == null || today.isBefore(start)) return valuePaise
        val months = ChronoUnit.MONTHS.between(start.withDayOfMonth(1), today.withDayOfMonth(1))
        return if (kind.liability) (valuePaise - monthlyPaise * months).coerceAtLeast(0) else valuePaise + monthlyPaise * months
    }

    /** What this adds to (or takes from) net worth. */
    fun netWorthPaise(today: LocalDate): Long = when {
        !include || !kind.counts -> 0
        kind.liability -> -valueOn(today)
        else -> valueOn(today)
    }
}
