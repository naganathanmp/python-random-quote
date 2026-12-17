package com.kosh.app.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.UploadFile
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuAnchorType
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.kosh.app.container
import com.kosh.app.core.Category
import com.kosh.app.core.Direction
import com.kosh.app.core.Money
import com.kosh.app.data.TxnEntity
import com.kosh.app.importUris
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.format.DateTimeFormatter

private enum class Filter(val label: String) { ALL("All"), SPENT("Spent"), RECEIVED("Received"), CHARGES("Fees & charges"), AUTOPAY("Auto-debits") }
private enum class Range(val label: String, val days: Long) { MONTH("30 days", 30), QUARTER("90 days", 90), YEAR("1 year", 365), ALL("All", 36500) }

@Composable
fun ActivityScreen(f: Finance, modifier: Modifier) {
    val ctx = LocalContext.current
    var query by rememberSaveable { mutableStateOf("") }
    var filter by rememberSaveable { mutableStateOf(Filter.ALL) }
    var range by rememberSaveable { mutableStateOf(Range.QUARTER) }
    var open by remember { mutableStateOf<TxnEntity?>(null) }
    var adding by remember { mutableStateOf(false) }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { if (it.isNotEmpty()) importUris(ctx, it.take(20)) }
    val shown = remember(f, query, filter, range) {
        val from = f.today.minusDays(range.days)
        f.txns.filter { t ->
            !t.date.isBefore(from) &&
                (query.isBlank() || t.merchant.contains(query, true) || t.category.label.contains(query, true) || t.note.contains(query, true)) &&
                when (filter) {
                    Filter.ALL -> true; Filter.SPENT -> t.direction == Direction.DEBIT; Filter.RECEIVED -> t.direction == Direction.CREDIT
                    Filter.CHARGES -> t.chargeReason != null; Filter.AUTOPAY -> t.autopay
                }
        }
    }
    val fmt = remember { DateTimeFormatter.ofPattern("EEE, d MMM yyyy") }
    Box(modifier.fillMaxSize()) {
        LazyColumn(Modifier.padding(horizontal = 16.dp)) {
            item {
                OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth(), placeholder = { Text("Search merchant, category or note") }, leadingIcon = { Icon(Icons.Filled.Search, null) }, singleLine = true)
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(vertical = 8.dp)) {
                    items(Filter.entries) { x -> FilterChip(x == filter, { filter = x }, { Text(x.label) }) }
                }
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { items(Range.entries) { x -> FilterChip(x == range, { range = x }, { Text(x.label) }) } }
                val out = shown.filter { it.direction == Direction.DEBIT && !it.category.isMovement }.sumOf { it.amountPaise }
                val inn = shown.filter { it.direction == Direction.CREDIT && it.category.income }.sumOf { it.amountPaise }
                Text("${shown.size} entries · out ${money(out)} · in ${money(inn)}", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(vertical = 8.dp))
                if (shown.isEmpty()) Empty(if (f.txns.isEmpty()) "Nothing yet. Turn on e-mail, SMS or UPI app alerts in Settings, or import a statement with the button below." else "Nothing matches.")
            }
            shown.groupBy { it.date }.forEach { (date, list) ->
                item(key = "d$date") {
                    Text(if (date == f.today) "Today" else date.format(fmt), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(top = 12.dp, bottom = 2.dp).semantics { heading() })
                }
                items(list, key = { it.id }) { t -> TxnRow(t) { open = t } }
            }
            item { Spacer(Modifier.height(96.dp)) }
        }
        Column(Modifier.align(Alignment.BottomEnd).padding(16.dp), horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(12.dp)) {
            SmallFloatingActionButton(onClick = { pick.launch(arrayOf("application/pdf", "text/csv", "text/comma-separated-values", "text/plain")) }) { Icon(Icons.Filled.UploadFile, contentDescription = "Import a statement") }
            FloatingActionButton(onClick = { adding = true }) { Icon(Icons.Filled.Add, contentDescription = "Add a cash expense or income") }
        }
    }
    open?.let { t -> TxnSheet(t) { open = null } }
    if (adding) AddDialog { adding = false }
}

@Composable
fun TxnRow(t: TxnEntity, onClick: () -> Unit) {
    val credit = t.direction == Direction.CREDIT
    MoneyRow(
        title = t.merchant,
        subtitle = listOfNotNull(t.category.label, t.channel.label, t.account?.let { "··$it" }, if (t.autopay) "Auto-debit" else null, t.chargeReason?.let { "⚠ Charge" }).joinToString(" · "),
        amount = (if (credit) "+" else "−") + money(t.amountPaise),
        amountColor = if (credit) MaterialTheme.colorScheme.secondary else if (t.chargeReason != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
        lead = { CategoryBadge(t.category) }, onClick = onClick,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CategoryPicker(value: Category, onPick: (Category) -> Unit, modifier: Modifier = Modifier) {
    var exp by remember { mutableStateOf(false) }
    ExposedDropdownMenuBox(exp, { exp = it }, modifier) {
        OutlinedTextField(value.label, {}, readOnly = true, label = { Text("Category") }, trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(exp) },
            modifier = Modifier.fillMaxWidth().menuAnchor(MenuAnchorType.PrimaryNotEditable))
        ExposedDropdownMenu(exp, { exp = false }) {
            Category.entries.forEach { c -> DropdownMenuItem(text = { Text(c.label) }, leadingIcon = { Icon(c.icon(), null, tint = c.color()) }, onClick = { onPick(c); exp = false }) }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TxnSheet(t: TxnEntity, onClose: () -> Unit) {
    val repo = LocalContext.current.container.repo
    val scope = rememberCoroutineScope()
    var cat by remember { mutableStateOf(t.category) }
    var everywhere by remember { mutableStateOf(true) }
    var note by remember { mutableStateOf(t.note) }
    var confirmDelete by remember { mutableStateOf(false) }
    ModalBottomSheet(onDismissRequest = onClose) {
        Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 32.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                CategoryBadge(t.category, 48)
                Column(Modifier.padding(start = 12.dp).weight(1f)) {
                    Text(t.merchant, style = MaterialTheme.typography.titleLarge)
                    Text("${t.date} · ${t.channel.label} · from ${t.source.label}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Text((if (t.direction == Direction.CREDIT) "+" else "−") + money(t.amountPaise).let { if (LocalHide.current) it else Money.fmtExact(t.amountPaise) },
                style = MaterialTheme.typography.headlineMedium.merge(Num), fontWeight = FontWeight.Bold)
            t.chargeReason?.let { SectionCard("Why this is flagged") { Text(it, style = MaterialTheme.typography.bodyMedium) } }
            CategoryPicker(cat, { cat = it })
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.heightIn(min = 48.dp)) {
                Checkbox(everywhere, { everywhere = it }); Text("Use for every payment to ${t.merchant}", style = MaterialTheme.typography.bodyMedium)
            }
            OutlinedTextField(note, { note = it.take(200) }, Modifier.fillMaxWidth(), label = { Text("Note") })
            if (t.raw.isNotBlank()) Text("Original message: ${t.raw}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            listOfNotNull(t.account?.let { "Account ··$it" }, t.ref?.let { "Reference $it" }, t.balancePaise?.let { "Balance after: ${Money.fmt(it)}" }).forEach {
                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedButton(onClick = { confirmDelete = true }) { Text("Delete") }
                Spacer(Modifier.weight(1f))
                androidx.compose.material3.Button(onClick = {
                    scope.launch {
                        if (cat != t.category) repo.setCategory(t, cat, everywhere)
                        if (note != t.note) repo.update((repo.db.txns().get(t.id) ?: t).copy(note = note))
                        onClose()
                    }
                }) { Text("Save") }
            }
        }
    }
    if (confirmDelete) AlertDialog(
        onDismissRequest = { confirmDelete = false },
        title = { Text("Delete this entry?") },
        text = { Text("It will be removed from your totals. A message read again later won't bring it back unless it is new.") },
        confirmButton = { TextButton(onClick = { scope.launch { repo.delete(t.id); onClose() } }) { Text("Delete") } },
        dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel") } },
    )
}

@Composable
private fun AddDialog(onClose: () -> Unit) {
    val repo = LocalContext.current.container.repo
    val scope = rememberCoroutineScope()
    var amount by remember { mutableStateOf("") }
    var merchant by remember { mutableStateOf("") }
    var income by remember { mutableStateOf(false) }
    var cat by remember { mutableStateOf(Category.FOOD) }
    var date by remember { mutableStateOf(LocalDate.now().toString()) }
    val paise = Money.paise(amount)?.takeIf { it in 1..1_000_000_000_00 }
    val day = runCatching { LocalDate.parse(date) }.getOrNull()?.takeIf { !it.isAfter(LocalDate.now()) }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Add cash entry") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row { FilterChip(!income, { income = false; cat = Category.FOOD }, { Text("Expense") }); Spacer(Modifier.padding(4.dp)); FilterChip(income, { income = true; cat = Category.OTHER_INCOME }, { Text("Income") }) }
                OutlinedTextField(amount, { amount = it.filter { ch -> ch.isDigit() || ch == '.' }.take(12) }, label = { Text("Amount (₹)") }, isError = amount.isNotEmpty() && paise == null,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), singleLine = true)
                OutlinedTextField(merchant, { merchant = it.take(60) }, label = { Text(if (income) "From" else "Paid to") }, singleLine = true)
                OutlinedTextField(date, { date = it.take(10) }, label = { Text("Date (YYYY-MM-DD)") }, isError = day == null, singleLine = true)
                CategoryPicker(cat, { cat = it })
            }
        },
        confirmButton = {
            TextButton(enabled = paise != null && day != null, onClick = {
                scope.launch { repo.addManual(day!!, paise!!, if (income) Direction.CREDIT else Direction.DEBIT, merchant, cat, ""); onClose() }
            }) { Text("Add") }
        },
        dismissButton = { TextButton(onClick = onClose) { Text("Cancel") } },
    )
}
