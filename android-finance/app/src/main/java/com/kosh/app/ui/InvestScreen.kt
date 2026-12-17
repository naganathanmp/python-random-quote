package com.kosh.app.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.ui.Alignment
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.UploadFile
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.kosh.app.container
import com.kosh.app.core.AssetKind
import com.kosh.app.core.Category
import com.kosh.app.core.Gains
import com.kosh.app.core.Holding
import com.kosh.app.core.ManualKind
import com.kosh.app.core.Money
import com.kosh.app.data.AssetEntity
import java.time.LocalDate
import com.kosh.app.core.Side
import com.kosh.app.data.PriceEntity
import com.kosh.app.importUris
import com.kosh.app.service.SyncWorker
import kotlinx.coroutines.launch

@Composable
fun InvestScreen(f: Finance, modifier: Modifier) {
    val ctx = LocalContext.current
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var edit by remember { mutableStateOf<Holding?>(null) }
    var asset by remember { mutableStateOf<AssetEntity?>(null) }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { if (it.isNotEmpty()) importUris(ctx, it.take(20)) }
    val xirr = remember(f) {
        val flows = f.trades.map { it.date to (if (it.side == Side.BUY) -1 else 1) * it.qty * it.price } + (f.today to f.portfolioPaise / 100.0)
        Gains.xirr(flows)
    }
    val pnl = f.portfolioPaise - f.investedPaise
    val priced = f.prices.values.mapNotNull { it.asOf }.maxOrNull()
    LazyColumn(modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            SectionCard("Portfolio") {
                Row(Modifier.fillMaxWidth()) {
                    Stat("Current value", money(f.portfolioPaise, short = true), Modifier.weight(1f))
                    Stat("Invested", money(f.investedPaise, short = true), Modifier.weight(1f))
                }
                Spacer(Modifier.height(8.dp))
                Row(Modifier.fillMaxWidth()) {
                    Stat("Gain / loss", (if (pnl >= 0) "+" else "") + money(pnl, short = true), Modifier.weight(1f), color = gainColor(pnl),
                        sub = if (f.investedPaise > 0) "%.1f%%".format(pnl * 100.0 / f.investedPaise) else null)
                    Stat("XIRR", xirr?.let { "%.1f%%".format(it * 100) } ?: "—", Modifier.weight(1f), sub = "from trades in Kosh")
                }
                Text(priced?.let { "Prices as of $it" } ?: "Prices from your last statement", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 8.dp)) {
                    OutlinedButton(onClick = { pick.launch(arrayOf("application/pdf", "text/csv", "text/comma-separated-values")) }) {
                        Icon(Icons.Filled.UploadFile, null); Spacer(Modifier.padding(2.dp)); Text("Import CAS / tradebook")
                    }
                    TextButton(onClick = { SyncWorker.now(ctx) }) { Text("Update prices") }
                }
            }
        }
        item {
            SectionCard("Other assets & loans", action = { TextButton(onClick = { asset = AssetEntity(name = "", kind = ManualKind.FD, valuePaise = 0) }) { Text("Add") } }) {
                if (f.assets.isEmpty()) Empty("Add fixed and recurring deposits, PPF, EPF, NPS, gold, property, insurance policies and loans. They count in your net worth; you get a reminder before a renewal or maturity.")
                f.assets.forEach { a ->
                    val m = a.core()
                    val now = m.valueOn(f.today)
                    MoneyRow(
                        a.name,
                        listOfNotNull(
                            a.kind.label, if (a.kind == ManualKind.INSURANCE) "cover" else null,
                            a.due?.let { (if (a.kind == ManualKind.INSURANCE) "renews " else if (a.kind.liability) "ends " else "matures ") + it },
                            if (!a.include && a.kind.counts) "not in net worth" else null,
                        ).joinToString(" · "),
                        (if (a.kind.liability) "−" else "") + money(now), if (a.kind.liability) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
                        onClick = { asset = a },
                    )
                }
            }
        }
        item {
            TabRow(tab) { listOf("Holdings", "Exited", "Gains & dividends").forEachIndexed { i, s -> Tab(tab == i, { tab = i }, text = { Text(s) }) } }
        }
        when (tab) {
            0 -> {
                if (f.holdings.isEmpty()) item { Empty("No holdings yet. Import your CAS (CAMS/KFintech for mutual funds, NSDL/CDSL for shares) or your broker's tradebook CSV. Statements e-mailed to you are read automatically once e-mail is set up.") }
                AssetKind.entries.forEach { kind ->
                    val list = f.holdings.filter { it.kind == kind }
                    if (list.isNotEmpty()) {
                        item { Text("${kind.label} · ${money(list.sumOf { it.valuePaise }, short = true)}", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary) }
                        items(list, key = { it.key }) { h ->
                            val p = h.pnlPaise
                            MoneyRow(
                                h.name, "%s units · avg %s · now %s".format(fmtQty(h.qty), h.investedPaise?.let { money((it / h.qty).toLong()) } ?: "—", money((h.price * 100).toLong())),
                                money(h.valuePaise) + (p?.let { "\n" + (if (it >= 0) "+" else "") + "%.1f%%".format(it * 100.0 / (h.investedPaise ?: 1).coerceAtLeast(1)) } ?: ""),
                                amountColor = p?.let { gainColor(it) } ?: MaterialTheme.colorScheme.onSurface, onClick = { edit = h },
                            )
                        }
                    }
                }
            }
            1 -> {
                val sold = f.realized.groupBy { it.key }
                if (sold.isEmpty()) item { Empty("No exits yet. Sales appear here from tradebooks, contract notes and CAS redemptions.") }
                sold.forEach { (key, rs) ->
                    item(key = "x$key") {
                        val gain = rs.mapNotNull { it.gainPaise }.sum()
                        val unknown = rs.any { it.gainPaise == null }
                        MoneyRow(
                            rs.first().name,
                            "Sold ${fmtQty(rs.sumOf { it.qty })} units · last sale ${rs.maxOf { it.sellDate }}" + if (unknown) " · some purchases older than imported history" else "",
                            (if (gain >= 0) "+" else "") + money(gain), amountColor = gainColor(gain),
                        )
                    }
                }
            }
            else -> {
                val years = (f.realized.map { Gains.fy(it.sellDate) } + f.txns.filter { it.category == Category.DIVIDEND }.map { Gains.fy(it.date) }).distinct().sortedDescending()
                if (years.isEmpty()) item { Empty("Capital gains and dividends will appear here by financial year.") }
                years.forEach { y ->
                    item(key = "fy$y") {
                        val t = Gains.tax(f.realized, y)
                        val divs = f.txns.filter { it.category == Category.DIVIDEND && Gains.fy(it.date) == y }
                        SectionCard(Gains.fyLabel(y)) {
                            Row(Modifier.fillMaxWidth()) {
                                Stat("Short-term", money(t.stcgPaise), Modifier.weight(1f), color = gainColor(t.stcgPaise))
                                Stat("Long-term", money(t.ltcgPaise), Modifier.weight(1f), color = gainColor(t.ltcgPaise))
                            }
                            Spacer(Modifier.height(8.dp))
                            Row(Modifier.fillMaxWidth()) {
                                Stat("Estimated tax", money(t.taxPaise), Modifier.weight(1f), sub = "listed equity; before cess")
                                Stat("Dividends", money(divs.sumOf { it.amountPaise }), Modifier.weight(1f), color = MaterialTheme.colorScheme.secondary, sub = "${divs.size} credits")
                            }
                            divs.groupBy { it.merchant }.entries.sortedByDescending { e -> e.value.sumOf { it.amountPaise } }.take(8).forEach { (who, l) ->
                                MoneyRow(who, "${l.size} payment${if (l.size > 1) "s" else ""}", money(l.sumOf { it.amountPaise }), MaterialTheme.colorScheme.secondary)
                            }
                            Text("Rough guide only: tax depends on your slab, surcharge, grandfathering and set-off of losses. Check with your CA or the AIS.", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }
        item { Spacer(Modifier.height(24.dp)) }
    }
    asset?.let { AssetDialog(it) { asset = null } }
    edit?.let { h -> SymbolDialog(h, f.prices[h.key]) { edit = null } }
}

private fun fmtQty(q: Double) = if (q == Math.floor(q)) "%.0f".format(q) else "%.3f".format(q)

/** The NSE symbol used for live prices (only this symbol is sent to the price service). */
@Composable
private fun SymbolDialog(h: Holding, p: PriceEntity?, onClose: () -> Unit) {
    val c = LocalContext.current.container
    val scope = rememberCoroutineScope()
    var sym by remember { mutableStateOf(p?.symbol.orEmpty()) }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(h.name) },
        text = {
            if (h.key.startsWith("INF")) Text("Mutual fund NAVs come from AMFI by ISIN ${h.key}; nothing to set.")
            else OutlinedTextField(sym, { sym = it.uppercase().filter { ch -> ch.isLetterOrDigit() || ch == '&' || ch == '-' }.take(20) }, label = { Text("NSE symbol (e.g. INFY)") }, singleLine = true)
        },
        confirmButton = {
            TextButton(onClick = { scope.launch { c.repo.db.invest().upsertPrice(PriceEntity(h.key, sym, p?.price, p?.asOf)); onClose() } }) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onClose) { Text("Close") } },
    )
}

@Composable
private fun AssetDialog(start: AssetEntity, onClose: () -> Unit) {
    val repo = LocalContext.current.container.repo
    val scope = rememberCoroutineScope()
    var kind by remember { mutableStateOf(start.kind) }
    var name by remember { mutableStateOf(start.name) }
    var value by remember { mutableStateOf(if (start.valuePaise > 0) (start.valuePaise / 100).toString() else "") }
    var monthly by remember { mutableStateOf(if (start.monthlyPaise > 0) (start.monthlyPaise / 100).toString() else "") }
    var startDate by remember { mutableStateOf(start.start?.toString() ?: LocalDate.now().toString()) }
    var due by remember { mutableStateOf(start.due?.toString().orEmpty()) }
    var include by remember { mutableStateOf(start.include) }
    val v = Money.paise(value)?.takeIf { it in 0..1_000_000_000_00 }
    val mo = if (monthly.isBlank()) 0 else Money.paise(monthly)
    val sd = runCatching { LocalDate.parse(startDate) }.getOrNull()
    val dd = if (due.isBlank()) null else runCatching { LocalDate.parse(due) }.getOrNull()
    val ok = name.isNotBlank() && v != null && mo != null && sd != null && (due.isBlank() || dd != null)
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(if (start.id == 0L) "Add to net worth" else start.name) },
        text = {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                item {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) { items(ManualKind.entries) { k -> FilterChip(kind == k, { kind = k }, { Text(k.label) }) } }
                    OutlinedTextField(name, { name = it.take(60) }, label = { Text("Name (e.g. SBI FD, Star Health)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value, { value = it.filter { c -> c.isDigit() || c == '.' }.take(12) }, label = { Text(kind.hint + " (₹)") }, singleLine = true,
                        modifier = Modifier.fillMaxWidth(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
                    if (kind.accrues || kind == ManualKind.INSURANCE) OutlinedTextField(monthly, { monthly = it.filter { c -> c.isDigit() || c == '.' }.take(12) },
                        label = { Text(when { kind == ManualKind.INSURANCE -> "Yearly premium (₹)"; kind.liability -> "Repaid per month (₹, principal)"; else -> "Added every month (₹)" }) },
                        singleLine = true, modifier = Modifier.fillMaxWidth(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
                    if (kind.accrues) OutlinedTextField(startDate, { startDate = it.take(10) }, label = { Text("As of (YYYY-MM-DD)") }, isError = sd == null, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(due, { due = it.take(10) }, label = { Text(when { kind == ManualKind.INSURANCE -> "Renewal date"; kind.liability -> "Last EMI date"; else -> "Maturity date" } + " (YYYY-MM-DD, optional)") },
                        isError = due.isNotBlank() && dd == null, singleLine = true, modifier = Modifier.fillMaxWidth())
                    if (kind.counts) Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.heightIn(min = 48.dp)) {
                        Checkbox(include, { include = it }); Text("Count in net worth")
                    }
                    if (kind.accrues) Text("Kosh adds (or for a loan, subtracts) the monthly amount each month. Interest isn't added; update the value now and then.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (start.id != 0L) TextButton(onClick = { scope.launch { repo.db.misc().deleteAsset(start.id) }; onClose() }) { Text("Remove", color = MaterialTheme.colorScheme.error) }
                }
            }
        },
        confirmButton = {
            TextButton(enabled = ok, onClick = {
                scope.launch {
                    repo.db.misc().upsertAsset(start.copy(name = name.trim(), kind = kind, valuePaise = v!!, monthlyPaise = mo!!, start = if (kind.accrues) sd else null,
                        due = dd, include = include, remindedFor = if (dd == start.due) start.remindedFor else null))
                }
                onClose()
            }) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onClose) { Text("Cancel") } },
    )
}
