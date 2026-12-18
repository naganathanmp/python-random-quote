package com.kosh.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.kosh.app.container
import com.kosh.app.core.Insights
import com.kosh.app.service.SyncWorker
import com.kosh.app.service.toLocalDate
import java.time.YearMonth
import java.time.format.TextStyle
import java.util.Locale

@Composable
fun HomeScreen(f: Finance, modifier: Modifier, openSettings: () -> Unit, goTo: (Tab) -> Unit) {
    val ctx = LocalContext.current
    val c = ctx.container
    val ui by c.prefs.ui.collectAsState()
    val month = YearMonth.from(f.today)
    val m = remember(f) { f.lite.filter { YearMonth.from(it.date) == month } }
    val spent = m.filter { it.isSpend }.sumOf { it.amountPaise }
    val earned = m.filter { it.isIncome }.sumOf { it.amountPaise }
    val lastSpent = remember(f) { f.lite.filter { it.isSpend && YearMonth.from(it.date) == month.minusMonths(1) && it.date.dayOfMonth <= f.today.dayOfMonth }.sumOf { it.amountPaise } }
    val cats = remember(f) { Insights.byCategory(m) }
    val bars = remember(f) { Insights.monthly(f.lite, 6, f.today).map { Triple(it.month.month.getDisplayName(TextStyle.SHORT, Locale.ENGLISH), it.spendPaise, it.incomePaise) } }
    val charges = remember(f) { f.txns.filter { it.chargeReason != null && !it.date.isBefore(f.today.minusDays(30)) } }
    val upcoming = remember(f) {
        (f.bills.filter { !it.paid && !it.dueDate.isAfter(f.today.plusDays(14)) && !it.dueDate.isBefore(f.today.minusDays(3)) }.map { Triple(it.name + " card bill", it.dueDate, it.totalDuePaise) } +
            f.recurring.filter { it.active && !it.nextDue.isBefore(f.today) && !it.nextDue.isAfter(f.today.plusDays(14)) }.map { Triple(it.merchant + if (it.autopay) " (auto-debit)" else "", it.nextDue, it.lastAmountPaise) })
            .sortedBy { it.second }
    }
    val setUp = ui.mailOn || ui.smsOn || ui.notificationsOn || f.txns.isNotEmpty()

    LazyColumn(modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item { NetWorthCard(f) }
        if (!setUp) item {
            SectionCard("Set up automatic tracking") {
                Text("Connect your e-mail, turn on bank SMS and UPI app alerts, and add statement passwords for your banks, cards and brokers. Everything is read and kept on this phone, encrypted.", style = MaterialTheme.typography.bodyMedium)
                TextButton(onClick = openSettings) { Text("Open set-up") }
            }
        }
        item {
            SectionCard(month.month.getDisplayName(TextStyle.FULL, Locale.ENGLISH) + " so far") {
                Row(Modifier.fillMaxWidth()) {
                    Stat("Spent", money(spent), Modifier.weight(1f), sub = if (lastSpent > 0) "${if (spent >= lastSpent) "▲" else "▼"} ${kotlin.math.abs(spent - lastSpent) * 100 / lastSpent}% vs last month" else null)
                    Stat("Earned", money(earned), Modifier.weight(1f), color = MaterialTheme.colorScheme.secondary)
                    Stat("Saved", money(earned - spent), Modifier.weight(1f), color = gainColor(earned - spent))
                }
            }
        }
        if (charges.isNotEmpty()) item {
            Alert("${charges.size} fee${if (charges.size > 1) "s" else ""} or hidden charge${if (charges.size > 1) "s" else ""} in 30 days",
                "${money(charges.sumOf { it.amountPaise })} · tap to see how to avoid them") { goTo(Tab.INSIGHTS) }
        }
        if (f.duplicates.isNotEmpty()) item {
            Alert("${f.duplicates.size} possible double charge${if (f.duplicates.size > 1) "s" else ""}",
                "Same merchant and amount twice within a day · tap to check") { goTo(Tab.CARDS) }
        }
        if (upcoming.isNotEmpty()) item {
            SectionCard("Coming up in 14 days") {
                upcoming.take(6).forEach { (name, date, amt) -> MoneyRow(name, if (date == f.today) "Today" else date.toString(), money(amt)) }
            }
        }
        item {
            SectionCard("Where it went", action = { TextButton(onClick = { goTo(Tab.INSIGHTS) }) { Text("Details") } }) {
                if (cats.isEmpty()) Empty("No spending captured this month yet.") else Row(verticalAlignment = Alignment.CenterVertically) {
                    Donut(cats.take(6), money(spent, short = true))
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        cats.take(6).forEach { (cat, amt) ->
                            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 3.dp)) {
                                Spacer(Modifier.width(10.dp).height(10.dp).background(cat.color(), MaterialTheme.shapes.small))
                                Spacer(Modifier.width(8.dp))
                                Text(cat.label, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f), maxLines = 1)
                                Text(money(amt, short = true), style = MaterialTheme.typography.bodySmall.merge(Num))
                            }
                        }
                    }
                }
            }
        }
        item { SectionCard("Last 6 months") { MonthBars(bars) } }
        item {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(bottom = 16.dp)) {
                val last = c.prefs.lastSync
                Text(
                    if (last == 0L) "Not synced yet" else "Last synced ${last.toLocalDate()}" + c.prefs.lastSyncNote.takeIf { it.isNotBlank() }?.let { " · $it" }.orEmpty(),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f),
                )
                TextButton(onClick = { SyncWorker.now(ctx) }) { Icon(Icons.Filled.Sync, contentDescription = null); Spacer(Modifier.width(4.dp)); Text("Sync now") }
            }
        }
    }
}

@Composable
private fun NetWorthCard(f: Finance) {
    val bank = f.balances.values.sum()
    val net = f.netWorthPaise
    val pnl = f.portfolioPaise - f.investedPaise
    Card(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large) {
        Column(
            Modifier.fillMaxWidth().background(Brush.linearGradient(listOf(Color(0xFF1E3A8A), Color(0xFF1E40AF), Color(0xFF0E7490)))).padding(20.dp),
        ) {
            Text("Net worth", color = Color(0xFFDCE6FF), style = MaterialTheme.typography.labelLarge)
            Text(money(net), color = Color.White, style = MaterialTheme.typography.headlineMedium.merge(Num), fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(12.dp))
            Row {
                Column(Modifier.weight(1f)) {
                    Text("Investments", color = Color(0xFFDCE6FF), style = MaterialTheme.typography.labelMedium)
                    Text(money(f.portfolioPaise, short = true), color = Color.White, style = MaterialTheme.typography.titleMedium.merge(Num))
                    if (f.investedPaise > 0) Text((if (pnl >= 0) "+" else "") + money(pnl, short = true) + " (%.1f%%)".format(pnl * 100.0 / f.investedPaise), color = if (pnl >= 0) Color(0xFF6EE7B7) else Color(0xFFFCA5A5), style = MaterialTheme.typography.labelMedium.merge(Num))
                }
                Column(Modifier.weight(1f)) {
                    Text("Bank balance", color = Color(0xFFDCE6FF), style = MaterialTheme.typography.labelMedium)
                    Text(money(bank, short = true), color = Color.White, style = MaterialTheme.typography.titleMedium.merge(Num))
                    Text("${f.balances.size} account${if (f.balances.size == 1) "" else "s"}", color = Color(0xFFDCE6FF), style = MaterialTheme.typography.labelMedium)
                }
            }
            if (f.manualPaise != 0L || f.cardDuePaise > 0) Text(
                listOfNotNull(
                    if (f.manualPaise != 0L) "Other assets & loans ${money(f.manualPaise, short = true)}" else null,
                    if (f.cardDuePaise > 0) "card dues −${money(f.cardDuePaise, short = true)}" else null,
                ).joinToString(" · "),
                color = Color(0xFFDCE6FF), style = MaterialTheme.typography.labelMedium.merge(Num), modifier = Modifier.padding(top = 8.dp),
            )
        }
    }
}

@Composable
private fun Alert(title: String, sub: String, onClick: () -> Unit) {
    Card(onClick = onClick, modifier = Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.Warning, contentDescription = null, tint = MaterialTheme.colorScheme.onErrorContainer)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(title, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onErrorContainer)
                Text(sub, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onErrorContainer)
            }
        }
    }
}
