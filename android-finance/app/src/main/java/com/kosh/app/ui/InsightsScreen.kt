package com.kosh.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.kosh.app.container
import com.kosh.app.core.Category
import com.kosh.app.core.Insights
import com.kosh.app.core.Money
import com.kosh.app.data.BudgetEntity
import kotlinx.coroutines.launch
import java.time.YearMonth

private enum class Span(val label: String, val months: Long) { MONTH("This month", 0), QUARTER("3 months", 2), YEAR("12 months", 11) }

@Composable
fun InsightsScreen(f: Finance, modifier: Modifier) {
    val repo = LocalContext.current.container.repo
    val scope = rememberCoroutineScope()
    var span by rememberSaveable { mutableStateOf(Span.MONTH) }
    var budgetFor by remember { mutableStateOf<Category?>(null) }
    val from = YearMonth.from(f.today).minusMonths(span.months).atDay(1)
    val inSpan = remember(f, span) { f.lite.filter { !it.date.isBefore(from) } }
    val cats = remember(inSpan) { Insights.byCategory(inSpan) }
    val total = cats.sumOf { it.second }
    val merchants = remember(inSpan) { Insights.topMerchants(inSpan) }
    val tips = remember(f) { Insights.suggestions(f.lite, f.recurring, f.today) }
    val active = f.recurring.filter { it.active }
    val charges = remember(f) { f.txns.filter { it.chargeReason != null && !it.date.isBefore(f.today.minusDays(365)) } }
    val budgets = f.budgets.associate { it.category to it.limitPaise }
    val thisMonth = remember(f) { Insights.byCategory(f.lite.filter { YearMonth.from(it.date) == YearMonth.from(f.today) }).toMap() }

    LazyColumn(modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item { LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { items(Span.entries) { s -> FilterChip(s == span, { span = s }, { Text(s.label) }) } } }
        if (tips.isNotEmpty()) item {
            SectionCard("Ways to save") {
                tips.forEach { t ->
                    Column(Modifier.padding(vertical = 6.dp)) {
                        Text(t.title, fontWeight = FontWeight.SemiBold)
                        Text(t.detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        if (t.yearlySavingPaise > 0) Text("Could save up to ${money(t.yearlySavingPaise)} a year", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.secondary)
                    }
                }
            }
        }
        item {
            SectionCard("Where your money goes") {
                if (cats.isEmpty()) Empty("No spending in this period.")
                else {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) { Donut(cats.take(8), money(total, short = true)) }
                    Text("Tap a category to set a monthly budget.", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    cats.forEach { (c, amt) ->
                        val limit = budgets[c]
                        MoneyRow(
                            c.label,
                            "${amt * 100 / total.coerceAtLeast(1)}% of spending" + (limit?.let { " · this month ${money(thisMonth[c] ?: 0)} of ${money(it)}" } ?: ""),
                            money(amt), lead = { CategoryBadge(c) }, onClick = { budgetFor = c },
                        )
                        if (limit != null) BudgetBar(thisMonth[c] ?: 0, limit)
                    }
                }
            }
        }
        if (merchants.isNotEmpty()) item {
            SectionCard("Top merchants") { merchants.forEach { (m, a) -> MoneyRow(m, "", money(a)) } }
        }
        item {
            SectionCard("Subscriptions & auto-debits") {
                if (active.isEmpty()) Empty("Repeating payments (subscriptions, EMIs, SIPs, bills) are found automatically after two or three occurrences.")
                else {
                    Text("${active.size} active · ${money(active.sumOf { it.annualPaise })} a year", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                    active.forEach { r ->
                        MoneyRow(
                            r.merchant,
                            "${r.period.label}${if (r.autopay) " · auto-debit" else ""} · next ${r.nextDue}" + (r.priceChangePct?.let { " · " + (if (it > 0) "▲" else "▼") + "%.0f%%".format(kotlin.math.abs(it)) } ?: ""),
                            money(r.lastAmountPaise), amountColor = if ((r.priceChangePct ?: 0.0) > 2) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
                            lead = { CategoryBadge(r.category) },
                        )
                    }
                    val stopped = f.recurring.filter { !it.active }
                    if (stopped.isNotEmpty()) Text("Stopped: " + stopped.joinToString { it.merchant }, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        item {
            SectionCard("Fees & hidden charges (12 months)") {
                if (charges.isEmpty()) Empty("None found. Kosh checks every alert and statement line for late fees, interest, forex markup, convenience fees, minimum-balance and ATM charges.")
                else {
                    Text("Total ${money(charges.sumOf { it.amountPaise })}", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.error)
                    charges.take(30).forEach { t -> MoneyRow(t.merchant, "${t.date} · ${t.chargeReason}", money(t.amountPaise), MaterialTheme.colorScheme.error) }
                }
            }
        }
        item {
            SectionCard("Credit card bills") {
                if (f.bills.isEmpty()) Empty("Bills appear when a card statement is read (e-mail or import).")
                f.bills.take(12).forEach { b ->
                    Row {
                        Column(Modifier.weight(1f)) {
                            MoneyRow(b.name, "Due ${b.dueDate}" + (b.minDuePaise?.let { " · min ${money(it)}" } ?: "") + if (b.paid) " · paid" else "", money(b.totalDuePaise))
                        }
                        if (!b.paid) AssistChip(onClick = { scope.launch { repo.db.misc().upsertBill(b.copy(paid = true)) } }, label = { Text("Mark paid") }, modifier = Modifier.padding(start = 8.dp, top = 10.dp))
                    }
                }
            }
        }
        item { Spacer(Modifier.height(24.dp)) }
    }
    budgetFor?.let { c -> BudgetDialog(c, budgets[c]) { budgetFor = null } }
}

@Composable
private fun BudgetDialog(c: Category, current: Long?, onClose: () -> Unit) {
    val repo = LocalContext.current.container.repo
    val scope = rememberCoroutineScope()
    var text by remember { mutableStateOf(current?.let { (it / 100).toString() }.orEmpty()) }
    val paise = Money.paise(text)?.takeIf { it > 0 }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Monthly budget: ${c.label}") },
        text = { OutlinedTextField(text, { text = it.filter(Char::isDigit).take(9) }, label = { Text("Amount (₹)") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), singleLine = true) },
        confirmButton = { TextButton(enabled = paise != null, onClick = { scope.launch { repo.db.misc().upsertBudget(BudgetEntity(c, paise!!)); onClose() } }) { Text("Save") } },
        dismissButton = {
            Row {
                if (current != null) TextButton(onClick = { scope.launch { repo.db.misc().deleteBudget(c); onClose() } }) { Text("Remove") }
                TextButton(onClick = onClose) { Text("Cancel") }
            }
        },
    )
}
