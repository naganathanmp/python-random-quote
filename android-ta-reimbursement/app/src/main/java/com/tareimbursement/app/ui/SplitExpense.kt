package com.tareimbursement.app.ui

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.ReceiptLong
import androidx.compose.material.icons.outlined.Category
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Group
import androidx.compose.material.icons.outlined.Payments
import androidx.compose.material.icons.outlined.PhotoCamera
import androidx.compose.material.icons.outlined.PieChartOutline
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.navigation.NavHostController
import com.tareimbursement.app.container
import com.tareimbursement.app.core.Currencies
import com.tareimbursement.app.core.Splits
import com.tareimbursement.app.data.SplitEntry
import com.tareimbursement.app.data.SplitEvent
import com.tareimbursement.app.service.Media
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.time.LocalDate
import java.time.YearMonth

private const val SEVERAL = "several"

/** The picture, made smaller and without hidden details; null when it can't be read. */
private suspend fun smallJpeg(ctx: android.content.Context, uri: Uri): ByteArray? = withContext(Dispatchers.IO) {
    val tmp = File.createTempFile("split", ".img", ctx.cacheDir)
    try {
        ctx.contentResolver.openInputStream(uri)?.use { i -> tmp.outputStream().use { i.copyTo(it) } } ?: return@withContext null
        Media.decodeSampled(tmp, 1600)?.let { Media.toJpeg(it) }
    } catch (e: java.io.IOException) { null } catch (e: SecurityException) { null } finally {
        tmp.delete()
        if (uri.scheme == "file") uri.path?.let { p -> File(p).takeIf { it.parentFile == File(ctx.cacheDir, "camera") }?.delete() }
    }
}

/** A bill photo; tap to see it full size. */
@Composable
private fun SplitPhoto(name: String) {
    val c = LocalContext.current.container
    val synced by c.splitSync.syncedAt.collectAsState()
    var open by rememberSaveable { mutableStateOf(false) }
    var looked by remember(name) { mutableStateOf(false) }
    val bmp by produceState<android.graphics.Bitmap?>(null, name, synced) { value = withContext(Dispatchers.IO) { c.splits.photoFile(name)?.takeIf { it.exists() }?.let { Media.decodeSampled(it, 1600) } }; looked = true }
    val b = bmp
    if (b == null) Text(if (!looked) "Opening the photo…" else "The photo has not reached this phone yet.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    else Image(b.asImageBitmap(), "Bill photo", contentScale = ContentScale.Crop, modifier = Modifier.fillMaxWidth().height(200.dp).clip(MaterialTheme.shapes.medium).clickable(onClickLabel = "Open") { open = true })
    val locked by com.tareimbursement.app.service.AppLock.locked.collectAsState()
    if (open && b != null && !locked) Dialog(onDismissRequest = { open = false }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize(), color = Color.Black) {
            Box {
                ZoomableImage(b)
                IconButton(onClick = { open = false }, modifier = Modifier.padding(8.dp)) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "Close photo", tint = Color.White) }
            }
        }
    }
}

// ===================================================================== one expense

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SplitDetailScreen(groupId: Long, entryId: Long, nav: NavHostController) {
    val c = LocalContext.current.container
    val views = rememberViews()
    val v = views?.firstOrNull { it.group.id == groupId }
    val e = v?.entries?.firstOrNull { it.id == entryId && !it.deleted }
    val run = rememberDoer()
    val me = currentEntry()
    var deleting by rememberSaveable { mutableStateOf(false) }
    var text by rememberSaveable { mutableStateOf("") }
    // Deleted here or on someone else's phone: back to the group.
    LaunchedEffect(views != null && e == null) { if (views != null && e == null) nav.popIfTop(me) }
    Scaffold(topBar = {
        TopAppBar(title = { Text("Expense") }, navigationIcon = { IconButton(onClick = { nav.back() }) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "Back") } }, actions = {
            if (e != null) {
                IconButton(onClick = { nav.go(Routes.splitExpense(groupId, entryId)) }) { Icon(Icons.Outlined.Edit, "Edit expense") }
                IconButton(onClick = { deleting = true }) { Icon(Icons.Outlined.Delete, "Delete expense") }
            }
        })
    }) { pad ->
        if (v == null || e == null) return@Scaffold
        val self = v.self?.uid.orEmpty()
        val mine = (e.paid[self] ?: 0L) - (e.owed[self] ?: 0L)
        val log = SplitEvent.parse(e.log)
        LazyColumn(Modifier.fillMaxSize().padding(pad).imePadding(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item {
                HeroCard(e.title, rupees(e.paise), above = "${e.category} · ${Fmt.date(e.date)}") {
                    if (Currencies.isForeign(e.currency)) Text("${e.currency} ${e.foreignAmount} at ₹${e.rate}", style = MaterialTheme.typography.bodyMedium)
                    Text(when { self !in e.paid && self !in e.owed -> "You are not part of this"; mine > 0 -> "You lent ${rupees(mine)}"; mine < 0 -> "You owe ${rupees(mine)}"; else -> "You are even" }, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 8.dp))
                }
            }
            item {
                SectionCard(title = "Who paid", icon = Icons.Outlined.Payments) {
                    e.paid.forEach { (k, p) -> PersonLine(v.name(k), rupees(p)) }
                    HorizontalDivider(Modifier.padding(vertical = 10.dp), color = MaterialTheme.colorScheme.outlineVariant)
                    Text("Split " + when (Splits.Mode.of(e.mode)) {
                        Splits.Mode.EQUAL -> "equally"; Splits.Mode.AMOUNT -> "by exact amounts"; Splits.Mode.PERCENT -> "by percentage"; Splits.Mode.SHARES -> "by shares"; Splits.Mode.ADJUST -> "equally, with extras"
                    }, style = MaterialTheme.typography.titleSmall)
                    val typed = SplitEntry.mapOf(e.weights)
                    e.owed.forEach { (k, p) ->
                        val how = typed[k]?.takeIf { it > 0 }?.let { w -> when (Splits.Mode.of(e.mode)) { Splits.Mode.PERCENT -> "${Splits.text(w)}%"; Splits.Mode.SHARES -> "${Splits.text(w)} share${if (w == 100L) "" else "s"}"; Splits.Mode.ADJUST -> "${rupees(w)} extra"; else -> null } }
                        PersonLine(v.name(k) + if (how == null) "" else " ($how)", rupees(p))
                    }
                }
            }
            if (e.note.isNotBlank()) item { SectionCard(title = "Note") { Text(e.note) } }
            if (e.photo.isNotBlank()) item { SectionCard(title = "Photo", icon = Icons.Outlined.PhotoCamera) { SplitPhoto(e.photo) } }
            item {
                SectionCard(title = "Comments", icon = Icons.Outlined.ChatBubbleOutline, subtitle = if (v.group.shared) "Everyone in the group can read these" else "Only on this phone until you share the group") {
                    v.comments(e).forEach { m ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f).padding(vertical = 6.dp)) {
                                Text("${v.author(m)} · ${Fmt.dateTime(SplitEvent.parse(m.log).firstOrNull()?.at ?: m.updatedAt)}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Text(m.note)
                            }
                            if (v.mine(m)) IconButton(onClick = { run { c.splits.delete(m.id) } }) { Icon(Icons.Outlined.Delete, "Delete my comment") }
                        }
                    }
                    OutlinedTextField(text, { text = it.take(500) }, label = { Text("Write a comment") }, modifier = Modifier.fillMaxWidth())
                    TextButton(enabled = text.isNotBlank(), onClick = { val t = text; text = ""; run { c.splits.comment(e, t) } }) { Text("Add comment") }
                }
            }
            if (log.isNotEmpty()) item { SectionCard(title = "History") { log.reversed().forEach { Text("${it.by} ${it.what} · ${Fmt.dateTime(it.at)}", style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(vertical = 2.dp)) } } }
        }
        if (deleting) AlertDialog(
            onDismissRequest = { deleting = false }, title = { Text("Delete this expense?") }, text = { Text("Everyone's balance changes. You can bring it back from the group's History.") },
            confirmButton = { TextButton(onClick = { deleting = false; run { c.splits.delete(entryId) } }) { Text("Delete", color = MaterialTheme.colorScheme.error) } },
            dismissButton = { TextButton(onClick = { deleting = false }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun PersonLine(name: String, amount: String) = Row(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
    Text(name, Modifier.weight(1f)); Text(amount, fontWeight = FontWeight.SemiBold)
}

// ===================================================================== trends

/** Where the group's money went: by month, category and person. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SplitTrendsScreen(groupId: Long, nav: NavHostController) {
    val v = rememberViews()?.firstOrNull { it.group.id == groupId }
    Scaffold(topBar = { TopAppBar(title = { Text("Trends") }, navigationIcon = { IconButton(onClick = { nav.back() }) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "Back") } }) }) { pad ->
        if (v == null) return@Scaffold
        val self = v.self?.uid.orEmpty()
        val months = v.expenses.groupBy { YearMonth.from(it.date) }.toSortedMap(compareByDescending { it }).entries.take(6)
        val fmt = remember { java.time.format.DateTimeFormatter.ofPattern("MMM yyyy", java.util.Locale.ENGLISH) }
        LazyColumn(Modifier.fillMaxSize().padding(pad), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item {
                HeroCard("Spent together", rupees(v.spent), above = v.group.name) {
                    Row(Modifier.padding(top = 14.dp)) { HeroStat("Your share", rupees(v.shareOf(self)), Modifier.weight(1f)); HeroStat("You paid", rupees(v.paidBy(self)), Modifier.weight(1f)) }
                }
            }
            item {
                SectionCard(title = "By month", icon = Icons.Outlined.PieChartOutline) {
                    val max = months.maxOfOrNull { m -> m.value.sumOf { it.paise } } ?: 1L
                    months.forEach { (m, l) -> val t = l.sumOf { it.paise }; TrendRow(m.format(fmt), rupees(t), "Your share ${rupees(l.sumOf { it.owed[self] ?: 0L })}", t.toFloat() / max) }
                }
            }
            item {
                SectionCard(title = "By category", icon = Icons.Outlined.Category) {
                    val l = v.expenses.groupBy { it.category }.mapValues { (_, x) -> x.sumOf { it.paise } }.entries.sortedByDescending { it.value }
                    l.forEach { (k, t) -> TrendRow(k, rupees(t), "${Math.round(t * 100.0 / v.spent)}% of the total", t.toFloat() / l.first().value) }
                }
            }
            item {
                SectionCard(title = "By person", icon = Icons.Outlined.Group, subtitle = "Each person's share of the spending") {
                    val l = v.members.map { it to v.shareOf(it.uid) }.filter { (m, t) -> t > 0 || v.paidBy(m.uid) > 0 }.sortedByDescending { it.second }
                    val max = maxOf(1L, l.maxOfOrNull { it.second } ?: 1L)
                    l.forEach { (m, t) -> TrendRow(v.name(m.uid), rupees(t), "Paid ${rupees(v.paidBy(m.uid))}", t.toFloat() / max) }
                }
            }
        }
    }
}

@Composable
private fun TrendRow(label: String, amount: String, detail: String, part: Float) = Column(Modifier.padding(vertical = 6.dp)) {
    Row { Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium); Text(amount, style = MaterialTheme.typography.labelLarge) }
    Bar(part, MaterialTheme.colorScheme.primary)
    Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

// ===================================================================== add / edit an expense

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun SplitExpenseScreen(groupId: Long, entryId: Long, nav: NavHostController) {
    val ctx = LocalContext.current
    val c = ctx.container
    val v = rememberViews()?.firstOrNull { it.group.id == groupId }
    Scaffold(topBar = { TopAppBar(title = { Text(if (entryId == 0L) "Add expense" else "Edit expense") }, navigationIcon = { IconButton(onClick = { nav.back() }) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "Back") } }) }) { pad ->
        val old = v?.entries?.firstOrNull { it.id == entryId }
        if (v == null || (entryId != 0L && old == null)) return@Scaffold
        val scope = rememberCoroutineScope()
        // Someone no longer in the group still shows on expenses they were part of.
        val people = v.members.filter { m -> m.status != "REMOVED" || old != null && (m.uid in old.paid || m.uid in old.owed) }
        var title by rememberSaveable { mutableStateOf(old?.title.orEmpty()) }
        var currency by rememberSaveable { mutableStateOf(old?.currency ?: "INR") }
        var amount by rememberSaveable { mutableStateOf(old?.let { if (Currencies.isForeign(it.currency)) it.foreignAmount else Splits.text(it.paise) }.orEmpty()) }
        var rate by rememberSaveable { mutableStateOf(old?.rate.orEmpty()) }
        var day by rememberSaveable { mutableLongStateOf(old?.epochDay ?: LocalDate.now().toEpochDay()) }
        var category by rememberSaveable { mutableStateOf(old?.category ?: "Food") }
        var note by rememberSaveable { mutableStateOf(old?.note.orEmpty()) }
        var photo by rememberSaveable { mutableStateOf(old?.photo.orEmpty()) }
        var mode by rememberSaveable { mutableStateOf(Splits.Mode.of(old?.mode ?: "EQUAL")) }
        var payer by rememberSaveable { mutableStateOf(old?.paid?.keys?.singleOrNull() ?: if (old != null) SEVERAL else v.self?.uid.orEmpty()) }
        // What was typed, per "mode|person" and "paid|person". "EQUAL|person" is the tick, also used for Adjust.
        var typed by rememberSaveable {
            val m = HashMap<String, String>()
            val was = old?.let { Splits.Mode.of(it.mode) }; val weights = old?.let { SplitEntry.mapOf(it.weights) }.orEmpty()
            people.forEach { p ->
                val inIt = when (was) { Splits.Mode.EQUAL -> p.uid in old.owed; Splits.Mode.ADJUST -> p.uid in weights; else -> true }
                m["EQUAL|${p.uid}"] = if (inIt) "1" else ""; m["SHARES|${p.uid}"] = if (was == Splits.Mode.SHARES) "" else "1"
            }
            if (old != null) { weights.forEach { (k, w) -> if (was != Splits.Mode.EQUAL && w > 0) m["${old.mode}|$k"] = Splits.text(w) }; old.paid.forEach { (k, p) -> m["paid|$k"] = Splits.text(p) } }
            mutableStateOf(m)
        }
        fun put(k: String, s: String) { typed = HashMap(typed).also { it[k] = s } }
        var error by remember { mutableStateOf<String?>(null) }
        var busy by remember { mutableStateOf(false) }

        fun take(uri: Uri) {
            scope.launch {
                val jpeg = smallJpeg(ctx, uri)
                if (jpeg == null) { error = "That picture could not be read."; return@launch }
                val before = photo
                photo = withContext(Dispatchers.IO) { c.splits.addPhoto(jpeg) }
                if (before.isNotBlank()) c.splits.discardPhoto(before)
            }
        }
        val camera = rememberCamera { take(it) }
        val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { it?.let(::take) }

        val foreign = Currencies.isForeign(currency)
        val total = (if (foreign) Splits.convert(amount, rate) else Splits.parsePaise(amount)) ?: 0L
        fun raw(p: String) = Splits.scaled(typed["$mode|$p"].orEmpty().ifBlank { "0" })
        val ticks = mode == Splits.Mode.EQUAL || mode == Splits.Mode.ADJUST
        val bad = people.any { raw(it.uid) == null }
        val weights = if (mode == Splits.Mode.ADJUST) people.filter { typed["EQUAL|${it.uid}"] == "1" }.associate { it.uid to (raw(it.uid) ?: 0L) }
            else people.associate { it.uid to (raw(it.uid) ?: 0L) }.filterValues { it > 0 }
        val split = if (bad) Splits.Result(emptyMap(), "Use numbers with at most two decimals") else Splits.split(total, mode, weights)
        val paid = if (payer == SEVERAL) people.associate { it.uid to (Splits.parsePaise(typed["paid|${it.uid}"].orEmpty().ifBlank { "0" }) ?: 0L) }.filterValues { it > 0 } else mapOf(payer to total)

        LazyColumn(Modifier.fillMaxSize().padding(pad).imePadding(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item {
                FormSection("Expense", Icons.AutoMirrored.Outlined.ReceiptLong) {
                    OutlinedTextField(title, { title = it.take(100) }, label = { Text("What was it for?") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    MoneyField("Amount", amount, { amount = it }, isError = amount.isNotBlank() && !foreign && Splits.parsePaise(amount) == null, prefix = if (foreign) "$currency " else "₹ ")
                    CurrencyDropdown(currency, { k ->
                        currency = k
                        if (Currencies.isForeign(k)) rate = v.expenses.filter { it.currency == k }.maxByOrNull { it.id }?.rate.orEmpty()
                    })
                    if (foreign) MoneyField("Rupees for 1 $currency", rate, { rate = it }, isError = rate.isNotBlank() && amount.isNotBlank() && total == 0L,
                        supporting = if (total > 0) "= ${rupees(total)}. Balances are kept in rupees." else "Use the rate you were charged, for example 83.25")
                    DateField("Date", LocalDate.ofEpochDay(day), { day = it.toEpochDay() })
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { Splits.CATEGORIES.forEach { k -> FilterChip(category == k, { category = k }, { Text(k) }) } }
                }
            }
            item {
                SectionCard(title = "Who paid?", icon = Icons.Outlined.Payments) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        people.forEach { p -> FilterChip(payer == p.uid, { payer = p.uid }, { Text(v.name(p.uid)) }) }
                        FilterChip(payer == SEVERAL, { payer = SEVERAL }, { Text("Several people") })
                    }
                    if (payer == SEVERAL) {
                        people.forEach { p -> MoneyField("${v.name(p.uid)} paid", typed["paid|${p.uid}"].orEmpty(), { put("paid|${p.uid}", it) }) }
                        val gap = total - paid.values.sum()
                        if (gap != 0L) Text(if (gap > 0) "${rupees(gap)} left to assign" else "${rupees(gap)} too much", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
            item {
                SectionCard(title = "How is it split?", icon = Icons.Outlined.PieChartOutline) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { Splits.Mode.entries.forEach { m -> FilterChip(mode == m, { mode = m }, { Text(m.label) }) } }
                    Text(mode.hint, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(vertical = 4.dp))
                    people.forEach { p ->
                        val key = "$mode|${p.uid}"; val tick = "EQUAL|${p.uid}"
                        Row(Modifier.fillMaxWidth().heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically) {
                            if (ticks) Checkbox(typed[tick] == "1", { put(tick, if (it) "1" else "") }, modifier = Modifier.semantics { contentDescription = "Include ${v.name(p.uid)}" })
                            // The result sits under the name, so long names and large text still fit beside the box.
                            Column(Modifier.weight(1f).padding(end = 10.dp)) {
                                Text(v.name(p.uid))
                                split.shares[p.uid]?.let { Text(rupees(it), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold) }
                            }
                            if (mode != Splits.Mode.EQUAL && (mode != Splits.Mode.ADJUST || typed[tick] == "1")) OutlinedTextField(typed[key].orEmpty(), { s -> if (s.length <= 12 && s.all { it.isDigit() || it == '.' || it == ',' }) put(key, s) }, singleLine = true,
                                modifier = Modifier.width(110.dp).semantics { contentDescription = "${mode.label}: ${v.name(p.uid)}" }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                prefix = if (mode == Splits.Mode.AMOUNT) ({ Text("₹") }) else if (mode == Splits.Mode.ADJUST) ({ Text("+₹") }) else null, suffix = if (mode == Splits.Mode.PERCENT) ({ Text("%") }) else null)
                        }
                    }
                    if (total > 0) {
                        val self = v.self?.uid.orEmpty()
                        if (split.error != null) Text(split.error, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                        else if (paid.values.sum() == total) ((paid[self] ?: 0L) - (split.shares[self] ?: 0L)).let { Text(if (it > 0) "You get back ${rupees(it)}" else if (it < 0) "You will owe ${rupees(it)}" else "Nothing changes for you", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 6.dp)) }
                    }
                }
            }
            item {
                SectionCard(title = "Note and photo", icon = Icons.Outlined.PhotoCamera) {
                    OutlinedTextField(note, { note = it.take(500) }, label = { Text("Note (optional)") }, modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp))
                    if (photo.isNotBlank()) SplitPhoto(photo)
                    Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilledTonalButton(onClick = { camera() }) { Text("Take photo") }
                        FilledTonalButton(onClick = { safeLaunch(ctx) { picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) } }) { Text("Choose") }
                    }
                    if (photo.isNotBlank()) TextButton(onClick = { val p = photo; photo = ""; scope.launch { c.splits.discardPhoto(p) } }) { Text("Remove photo", color = MaterialTheme.colorScheme.error) }
                }
            }
            error?.let { item { Text(it, color = MaterialTheme.colorScheme.error) } }
            item {
                Button(enabled = !busy, modifier = Modifier.fillMaxWidth().height(56.dp), onClick = {
                    error = if (title.isBlank()) "Say what it was for" else if (total <= 0) (if (foreign) "Enter the amount and the exchange rate" else "Enter the amount") else split.error ?: if (paid.values.sum() != total) "What people paid must add up to ${rupees(total)}" else null
                    if (error == null) {
                        busy = true
                        val e = (old ?: SplitEntry(groupId = groupId, paise = 0, payers = "{}", shares = "{}")).copy(title = title, paise = total, epochDay = day, category = category, note = note, mode = mode.name,
                            payers = SplitEntry.json(paid), shares = SplitEntry.json(split.shares), weights = SplitEntry.json(weights),
                            currency = currency, foreignAmount = if (foreign) amount else "", rate = if (foreign) rate else "", photo = photo)
                        scope.launch(Dispatchers.Main.immediate) { try { c.splits.saveExpense(e); nav.back() } catch (x: IllegalArgumentException) { error = x.message; busy = false } }
                    }
                }) { Text("Save") }
            }
        }
    }
}
