package com.kosh.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.kosh.app.container
import com.kosh.app.core.Cards
import com.kosh.app.core.Money
import com.kosh.app.data.InstitutionEntity
import com.kosh.app.data.InstitutionType
import kotlinx.coroutines.launch

/** Every credit card side by side (Fold's Cards tab, CRED's card view): due, unbilled, limit used and where the money went. */
@Composable
fun CardsScreen(f: Finance, modifier: Modifier) {
    val repo = LocalContext.current.container.repo
    val scope = rememberCoroutineScope()
    var limitFor by remember { mutableStateOf<InstitutionEntity?>(null) }
    val cards = f.institutions.filter { it.type == InstitutionType.CARD }
    val cardNames = cards.map { it.name }.toSet()
    val otherBills = f.bills.filter { it.name !in cardNames }
    LazyColumn(modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (cards.isEmpty()) item {
            SectionCard("Your cards") { Empty("Add each credit card in Settings → Banks, cards & brokers, with its last 4 digits. Its alerts, statements and bills then show up here.") }
        }
        items(cards, key = { it.id }) { card ->
            val bills = f.bills.filter { it.name == card.name }
            val open = bills.filter { !it.paid }.maxByOrNull { it.dueDate }
            val last = bills.maxByOrNull { it.dueDate }
            val cycle = remember(f, card) { Cards.cycle(f.lite.filter { card.last4.isNotBlank() && it.account == card.last4 }, last?.dueDate, f.today) }
            val overdue = open != null && open.dueDate.isBefore(f.today)
            SectionCard(card.name + if (card.last4.isNotBlank()) " ··${card.last4}" else "") {
                Row(Modifier.fillMaxWidth()) {
                    Stat(if (overdue) "Overdue" else "Due", open?.let { money(it.totalDuePaise) } ?: "—", Modifier.weight(1f),
                        color = if (overdue) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
                        sub = open?.let { b -> "by ${b.dueDate}" + (b.minDuePaise?.let { " · min ${money(it)}" } ?: "") })
                    Stat("Unbilled", money(cycle.unbilledPaise), Modifier.weight(1f), sub = cycle.statementDate?.let { "since ~$it" } ?: "this month")
                }
                val limit = card.creditLimitPaise
                if (limit != null && limit > 0) {
                    val used = cycle.unbilledPaise + (open?.totalDuePaise ?: 0)
                    val pct = used * 100 / limit
                    Text("Limit used: $pct% of ${money(limit)}" + if (pct > 30) " · keeping it under 30% helps your credit score" else "",
                        style = MaterialTheme.typography.labelMedium, color = if (pct > 30) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 8.dp))
                    BudgetBar(used, limit)
                }
                if (cycle.byCategory.isNotEmpty()) {
                    Text("This cycle", style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 8.dp))
                    cycle.byCategory.take(4).forEach { (c, a) -> MoneyRow(c.label, "", money(a), lead = { CategoryBadge(c) }) }
                }
                Row {
                    if (open != null) TextButton(onClick = { scope.launch { repo.db.misc().upsertBill(open.copy(paid = true)) } }) { Text("Mark bill paid") }
                    TextButton(onClick = { limitFor = card }) { Text(if (limit == null) "Set card limit" else "Change limit") }
                }
                if (card.last4.isBlank()) Text("Add the last 4 digits in Settings to see unbilled spends.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        if (otherBills.isNotEmpty()) item {
            SectionCard("Other bills") {
                otherBills.take(12).forEach { b ->
                    MoneyRow(b.name, "Due ${b.dueDate}" + if (b.paid) " · paid" else " · tap when paid", money(b.totalDuePaise),
                        onClick = if (b.paid) null else ({ scope.launch { repo.db.misc().upsertBill(b.copy(paid = true)) } }))
                }
            }
        }
        item {
            SectionCard("Possible double charges (60 days)") {
                if (f.duplicates.isEmpty()) Empty("None found. Kosh checks for the same merchant charging the same amount twice within a day.")
                f.duplicates.forEach { (a, b) ->
                    MoneyRow(b.merchant, "${a.date} and ${b.date}" + (b.account?.let { " · ··$it" } ?: ""), "2 × ${money(b.amountPaise)}", MaterialTheme.colorScheme.error)
                }
                if (f.duplicates.isNotEmpty()) Text(
                    "If you paid only once, ask the merchant or raise a dispute with your bank. Card disputes usually need to be raised within 30 days of the statement.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        item { Spacer(Modifier.height(24.dp)) }
    }
    limitFor?.let { card ->
        var text by remember(card) { mutableStateOf(card.creditLimitPaise?.let { (it / 100).toString() }.orEmpty()) }
        val paise = Money.paise(text)?.takeIf { it > 0 }
        AlertDialog(
            onDismissRequest = { limitFor = null },
            title = { Text("Credit limit: ${card.name}") },
            text = { OutlinedTextField(text, { text = it.filter(Char::isDigit).take(9) }, label = { Text("Limit (₹)") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), singleLine = true) },
            confirmButton = { TextButton(enabled = paise != null, onClick = { scope.launch { repo.db.misc().upsertInstitution(card.copy(creditLimitPaise = paise)) }; limitFor = null }) { Text("Save") } },
            dismissButton = { TextButton(onClick = { limitFor = null }) { Text("Cancel") } },
        )
    }
}
