package com.tareimbursement.app.ui

import androidx.compose.material.icons.outlined.SwapHoriz
import androidx.compose.material.icons.outlined.Restaurant
import androidx.compose.material.icons.outlined.LocalTaxi
import androidx.compose.material.icons.outlined.Hotel
import androidx.compose.material.icons.outlined.ShoppingBag
import androidx.compose.material.icons.outlined.Celebration
import androidx.compose.material.icons.outlined.Payments
import androidx.compose.material.icons.outlined.PieChartOutline
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.automirrored.outlined.ReceiptLong
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.material3.FilledTonalButton
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Group
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import com.tareimbursement.app.container
import com.tareimbursement.app.core.Splits
import com.tareimbursement.app.core.UpiLink
import com.tareimbursement.app.data.SplitEntry
import com.tareimbursement.app.data.SplitEvent
import com.tareimbursement.app.data.SplitView
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import java.time.LocalDate

/** ₹ amount; paise are always shown when there are any, so a split never looks wrong. */
fun rupees(paise: Long): String {
    val s = com.tareimbursement.app.core.AmountWords.inr(kotlin.math.abs(paise) / 100.0, paiseShown = paise % 100 != 0L)
    return s.replace("₹ ", "₹")
}

@Composable internal fun getsColor(): Color = MaterialTheme.colorScheme.success
@Composable internal fun owesColor(): Color = MaterialTheme.colorScheme.tertiary

@Composable
private fun rememberViews(): List<SplitView>? {
    val dao = LocalContext.current.container.splits.dao
    return remember { combine(dao.observeGroups(), dao.observeMembers(), dao.observeEntries()) { g, m, e -> SplitView.all(g, m, e) } }.collectAsState(initial = null).value
}

/** Runs a change and shows its message when it is not possible. */
@Composable
internal fun rememberDoer(): (suspend () -> Unit) -> Unit {
    val ctx = LocalContext.current
    val scope = ctx.container.appScope
    return { block ->
        scope.launch(kotlinx.coroutines.Dispatchers.Main.immediate) {
            try { block() } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) {
                com.tareimbursement.app.service.AppLog.w("splits", "change not made", e)
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) { android.widget.Toast.makeText(ctx, e.message ?: "That didn't work. Please try again.", android.widget.Toast.LENGTH_LONG).show() }
            }
        }
    }
}

// ===================================================================== switch, tour, notice

/** Settings → Personal splits. */
@Composable
fun SplitsCard() {
    val c = LocalContext.current.container
    val ui by c.prefs.ui.collectAsState()
    var tour by rememberSaveable { mutableStateOf(false) }
    var upi by rememberSaveable { mutableStateOf(ui.upiId) }
    val run = rememberDoer()
    SectionCard(title = "Optional features", icon = Icons.Outlined.Group) {
        SettingLine("Personal splits", "Share personal expenses with your team and settle by UPI. Never part of a claim.") {
            Switch(ui.splits, { v ->
                c.prefs.updateUi { it.copy(splits = v, splitsNoticeSeen = false) }
                if (v) { if (!ui.splitsTourSeen) tour = true; c.syncSplits() }
            }, modifier = Modifier.semantics { contentDescription = "Personal splits" })
        }
        if (ui.splits) {
            SettingLine("Pay and request by UPI", "Opens your own UPI app. TA Reimburse never sees your PIN or bank account.") {
                Switch(ui.splitsUpi, { v -> c.prefs.updateUi { it.copy(splitsUpi = v) } }, modifier = Modifier.semantics { contentDescription = "Pay and request by UPI" })
            }
            if (ui.splitsUpi) {
                val ok = upi.isBlank() || UpiLink.isValidId(upi)
                OutlinedTextField(upi, { v ->
                    upi = v.trim().take(100)
                    if (upi.isBlank() || UpiLink.isValidId(upi)) { val id = upi; c.prefs.updateUi { it.copy(upiId = id) }; run { c.splits.applyMyUpi(id) } }
                }, label = { Text("My UPI ID (e.g. name@ybl)") }, singleLine = true, isError = !ok,
                    supportingText = { Text(if (ok) "People in your groups use this to pay you." else "A UPI ID looks like name@bank") }, modifier = Modifier.fillMaxWidth().padding(top = 4.dp))
            }
            SettingLine("Remind me of unpaid balances", "Every third day, while you owe someone") {
                Switch(ui.splitsReminders, { v -> c.prefs.updateUi { it.copy(splitsReminders = v) } }, modifier = Modifier.semantics { contentDescription = "Remind me of unpaid balances" })
            }
            TextButton(onClick = { tour = true }) { Text("Show the tour") }
        } else Text("Turning it off hides the tab. Your groups are kept.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    if (tour) SplitsTour { tour = false; c.prefs.updateUi { it.copy(splitsTourSeen = true) } }
}

@Composable
private fun SplitsTour(onDone: () -> Unit) {
    val steps = listOf(
        "Personal splits is on" to "You now have a Splits tab for expenses you share with your team. It is separate from claims and never appears in the Excel or PDF for the client.",
        "Make a group, add expenses" to "Say who paid and how to split it: equally, by amount, by percentage or by shares. The app works out who owes whom.",
        "Pay in one tap" to "Tap Pay. Your UPI app opens with the person and amount filled in. Check the name it shows, then enter your UPI PIN there. TA Reimburse never sees your PIN.",
        "Ask, and confirm" to "Send a request to someone who owes you. When they pay, check your bank and tap Received. Only then does the balance change.",
    )
    var i by rememberSaveable { mutableIntStateOf(0) }
    AlertDialog(
        onDismissRequest = onDone, title = { Text(steps[i].first) },
        text = { Column { Text("${i + 1} of ${steps.size}", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant); Text(steps[i].second, Modifier.padding(top = 6.dp)) } },
        confirmButton = { Button(onClick = { if (i == steps.lastIndex) onDone() else i++ }) { Text(if (i == steps.lastIndex) "Done" else "Next") } },
        dismissButton = { if (i < steps.lastIndex) TextButton(onClick = onDone) { Text("Skip") } },
    )
}

/** Shown at the top of the app after switching Personal splits on, until the person taps Got it. */
@Composable
fun SplitsNotice() {
    val c = LocalContext.current.container
    val ui by c.prefs.ui.collectAsState()
    if (!ui.splits || ui.splitsNoticeSeen) return
    Surface(color = MaterialTheme.colorScheme.inverseSurface, shape = MaterialTheme.shapes.medium, modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
        Row(Modifier.padding(start = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Personal splits is on. These expenses are only for your team and never go into a client claim.", style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f).padding(vertical = 10.dp))
            TextButton(onClick = { c.prefs.updateUi { it.copy(splitsNoticeSeen = true) } }) { Text("Got it", color = MaterialTheme.colorScheme.inverseOnSurface, fontWeight = FontWeight.Bold) }
        }
    }
}

// ===================================================================== groups

@Composable
fun SplitsScreen(nav: NavHostController, modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    val c = ctx.container
    val views = rememberViews()
    val problem by c.splitSync.problem.collectAsState()
    var creating by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(Unit) { c.syncSplits() }
    if (views == null) return
    val total = views.sumOf { it.mine }
    LazyColumn(modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item { PageTitle("Splits", "Personal expenses, never part of a claim.") }
        problem?.let { p -> item { Text(p, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) } }
        if (views.isEmpty()) item {
            EmptyState(Icons.Outlined.Group, "No groups yet", "Make a group for a trip, a project or a flat, then add what you spend together.") { Button(onClick = { creating = true }) { Text("New group") } }
        } else {
            item {
                HeroCard(if (total > 0) "Overall, you get back" else if (total < 0) "Overall, you owe" else "Overall", if (total == 0L) "All settled" else rupees(total))
            }
            items(views, key = { it.group.id }) { v ->
                val asks = v.requests.count { it.from == v.self?.uid } + v.sent.count { it.to == v.self?.uid }
                SectionCard(onClick = { nav.go(Routes.split(v.group.id)) }) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconBadge(Icons.Outlined.Group, 44.dp); Spacer(Modifier.width(14.dp))
                        Column(Modifier.weight(1f)) {
                            Text(v.group.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                            Text("${v.people.size} people · ${v.expenses.size} expense${if (v.expenses.size == 1) "" else "s"}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            if (asks > 0) Text("$asks waiting for you", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                        }
                        BalanceText(v.mine)
                    }
                }
            }
            item { FilledTonalButton(onClick = { creating = true }, modifier = Modifier.fillMaxWidth().height(56.dp)) { Text("New group") } }
        }
    }
    if (creating) NewGroupDialog({ creating = false }) { id -> creating = false; nav.go(Routes.split(id)) }
}

@Composable
private fun BalanceText(paise: Long) = Column(horizontalAlignment = Alignment.End) {
    if (paise == 0L) Text("settled", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    else {
        val col = if (paise > 0) getsColor() else owesColor()
        Text(if (paise > 0) "you get" else "you owe", style = MaterialTheme.typography.bodySmall, color = col)
        Text(rupees(paise), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = col)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun NewGroupDialog(onDismiss: () -> Unit, onCreated: (Long) -> Unit) {
    val c = LocalContext.current.container
    val scope = rememberCoroutineScope()
    var name by rememberSaveable { mutableStateOf("") }
    var people by rememberSaveable { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    // People already known from groups and claims, to save typing.
    val known by produceState(emptyList<Pair<String, String>>()) {
        val mine = c.prefs.profile.value.name
        val fromGroups = c.splits.dao.groups().flatMap { c.splits.dao.members(it.id) }.filter { !it.isSelf }.map { it.name to it.contact }
        val fromClaims = c.repo.trips.all().flatMap { c.repo.travellers.forTrip(it.id) }.filter { !it.isSelf }.map { it.name to it.contact }
        value = (fromGroups + fromClaims).filter { it.first.isNotBlank() && !it.first.equals(mine, true) }.sortedByDescending { it.second.isNotBlank() }.distinctBy { it.first.lowercase() }.take(8)
    }
    val names = people.split(',', '\n').map { it.trim() }.filter { it.isNotBlank() }
    AlertDialog(
        onDismissRequest = onDismiss, title = { Text("New group") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(name, { name = it.take(60) }, label = { Text("Group name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(people, { people = it.take(600) }, label = { Text("People, separated by commas") }, supportingText = { Text("You are added automatically.") }, modifier = Modifier.fillMaxWidth())
                if (known.isNotEmpty()) FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    known.forEach { (n, _) ->
                        val on = names.any { it.equals(n, true) }
                        FilterChip(on, { people = (if (on) names.filter { !it.equals(n, true) } else names + n).joinToString(", ") }, { Text(n) })
                    }
                }
            }
        },
        confirmButton = {
            Button(enabled = !busy && name.isNotBlank() && names.isNotEmpty(), onClick = {
                busy = true
                scope.launch(kotlinx.coroutines.Dispatchers.Main.immediate) { onCreated(c.splits.createGroup(name, names.map { n -> n to (known.firstOrNull { it.first.equals(n, true) }?.second.orEmpty()) })) }
            }) { Text("Create group") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

// ===================================================================== one group

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SplitGroupScreen(groupId: Long, nav: NavHostController) {
    val ctx = LocalContext.current
    val c = ctx.container
    val ui by c.prefs.ui.collectAsState()
    val views = rememberViews()
    val v = views?.firstOrNull { it.group.id == groupId }
    val problem by c.splitSync.problem.collectAsState()
    val run = rememberDoer()
    val me = currentEntry()
    var details by rememberSaveable { mutableStateOf<Long?>(null) }
    var deleting by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(groupId) { c.syncSplits() }
    LaunchedEffect(views != null && v == null) { if (views != null && v == null) nav.popIfTop(me) }
    val pay = rememberSplitPayer(v)
    Scaffold(topBar = {
        TopAppBar(title = { Text(v?.group?.name.orEmpty(), maxLines = 1) }, navigationIcon = { IconButton(onClick = { nav.back() }) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "Back") } }, actions = {
            if (v != null) {
                IconButton(onClick = { shareSplitText(ctx, summary(v)) }) { Icon(Icons.Outlined.Share, "Share summary") }
                IconButton(onClick = { nav.go(Routes.splitPeople(groupId)) }) { Icon(Icons.Outlined.Group, "People") }
            }
        })
    }) { pad ->
        if (v == null) return@Scaffold
        val self = v.self?.uid.orEmpty()
        val owner = !v.group.shared || v.group.ownerUid == c.supabase.session?.userId
        LazyColumn(Modifier.fillMaxSize().padding(pad), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (v.group.shared) problem?.let { p -> item { Text(p, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) } }
            if (v.self?.status == "REMOVED") item { Text("You are no longer in this group. This is your last copy, and changes stay on this phone.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
            else if (!v.group.shared) item {
                SectionCard {
                    Text("Only on this phone", style = MaterialTheme.typography.titleSmall)
                    Text("Invite the others so everyone sees the same balances and can pay or confirm from their own phone.", style = MaterialTheme.typography.bodySmall)
                    TextButton(onClick = { nav.go(Routes.splitPeople(groupId)) }) { Text("Invite people") }
                }
            }
            // What is waiting for me comes first.
            items(v.requests.filter { it.from == self }, key = { "r${it.id}" }) { r ->
                SectionCard {
                    Text("${v.name(r.to)} asked you for ${rupees(r.paise)}", style = MaterialTheme.typography.titleSmall)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { pay.start(r.to, minOf(r.paise, v.left(self, r.to))) }) { Text(pay.label(r.to, minOf(r.paise, v.left(self, r.to)))) }
                        TextButton(onClick = { run { c.splits.decline(r.id) } }) { Text("Decline") }
                    }
                }
            }
            items(v.sent.filter { it.to == self }, key = { "s${it.id}" }) { p ->
                SectionCard {
                    Text("${v.name(p.from)} says they paid you ${rupees(p.paise)}", style = MaterialTheme.typography.titleSmall)
                    Text("Check your bank or UPI app first.${if (p.ref.isBlank()) "" else " Reference: ${p.ref}"}", style = MaterialTheme.typography.bodySmall)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { run { c.splits.confirm(p.id) } }) { Text("Received") }
                        TextButton(onClick = { run { c.splits.reject(p.id) } }) { Text("Not received") }
                    }
                }
            }
            item {
                SectionCard(title = "Who owes whom", icon = Icons.Outlined.SwapHoriz) {
                    if (v.debts.isEmpty()) Text(if (v.expenses.isEmpty()) "Add your first expense." else "All settled.")
                    v.debts.sortedByDescending { (if (it.from == self) 2 else 0) + (if (it.to == self) 1 else 0) }.forEachIndexed { i, d ->
                        if (i > 0) HorizontalDivider(Modifier.padding(vertical = 14.dp), color = MaterialTheme.colorScheme.outlineVariant)
                        val left = v.left(d.from, d.to)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(if (d.from == self) "You owe ${v.name(d.to)}" else "${v.name(d.from)} owes ${if (d.to == self) "you" else v.name(d.to)}", Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                            Text(rupees(d.paise), style = MaterialTheme.typography.titleLarge, color = if (d.from == self) owesColor() else if (d.to == self) getsColor() else MaterialTheme.colorScheme.onSurface)
                        }
                        if (left < d.paise) Text("${rupees(d.paise - left)} sent, waiting for ${if (d.to == self) "you" else v.name(d.to)} to confirm", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        if (d.from == self && left > 0) Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = { pay.start(d.to, left) }, modifier = Modifier.weight(1f).heightIn(min = 48.dp)) { Text(pay.label(d.to, left), maxLines = 1) }
                            TextButton(onClick = { pay.options(d.to, left) }) { Text("Other ways") }
                        }
                        if (d.to == self && left > 0) Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilledTonalButton(onClick = { pay.ask(d.from, left) }, modifier = Modifier.weight(1f).heightIn(min = 48.dp)) { Text("Send request", maxLines = 1) }
                            TextButton(onClick = { pay.received(d.from, left) }) { Text("Mark received") }
                        }
                    }
                    if (owner && v.people.size > 2) Row(Modifier.padding(top = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("Fewer payments"); Text("Combine debts so fewer people have to pay", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Switch(v.group.combine, { on -> run { c.splits.saveGroup(v.group.copy(combine = on)) } }, modifier = Modifier.semantics { contentDescription = "Fewer payments" })
                    }
                }
            }
            item { FilledTonalButton(onClick = { nav.go(Routes.splitExpense(groupId, 0)) }, modifier = Modifier.fillMaxWidth().height(56.dp)) { Icon(Icons.Outlined.Add, null); Spacer(Modifier.width(8.dp)); Text("Add expense") } }
            if (v.expenses.isNotEmpty()) item { SectionHeader("Expenses") }
            items(v.expenses, key = { "e${it.id}" }) { e ->
                val mine = (e.paid[self] ?: 0) - (e.owed[self] ?: 0)
                SectionCard(onClick = { nav.go(Routes.splitExpense(groupId, e.id)) }) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconBadge(splitIcon(e.category)); Spacer(Modifier.width(14.dp))
                        Column(Modifier.weight(1f)) {
                            Text(e.title, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold)
                            Text("${Fmt.shortDate(e.date)} · ${if (e.paid.size == 1) v.name(e.paid.keys.first()) else "${e.paid.size} people"} paid ${rupees(e.paise)}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        if (mine == 0L) Text("not yours", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        else Column(horizontalAlignment = Alignment.End) {
                            Text(if (mine > 0) "you lent" else "you owe", style = MaterialTheme.typography.bodySmall, color = if (mine > 0) getsColor() else owesColor())
                            Text(rupees(mine), fontWeight = FontWeight.Bold, color = if (mine > 0) getsColor() else owesColor())
                        }
                    }
                }
            }
            if (v.payments.isNotEmpty()) item { SectionHeader("Payments") }
            items(v.payments, key = { "p${it.id}" }) { p ->
                SectionCard(onClick = { details = p.id }) {
                    Row {
                        Column(Modifier.weight(1f)) {
                            Text("${v.name(p.from)} → ${v.name(p.to)}", style = MaterialTheme.typography.bodyLarge)
                            Text("${Fmt.shortDate(p.date)} · ${statusLabel(p)}", style = MaterialTheme.typography.bodySmall, color = if (p.status == SplitEntry.REJECTED) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Text(rupees(p.paise), fontWeight = FontWeight.Bold)
                    }
                }
            }
            if (v.expenses.isNotEmpty()) item {
                SectionCard(title = "Spent together: ${rupees(v.expenses.sumOf { it.paise })}") {
                    v.expenses.groupBy { it.category }.mapValues { (_, l) -> l.sumOf { it.paise } }.entries.sortedByDescending { it.value }.forEach { (k, p) -> KeyValue(k, rupees(p)) }
                }
            }
            val events = v.entries.flatMap { e -> SplitEvent.parse(e.log).map { it to e } }.sortedByDescending { it.first.at }.take(15)
            if (events.isNotEmpty()) item {
                SectionCard(title = "History") {
                    events.forEach { (ev, e) ->
                        val what = when (e.kind) { SplitEntry.EXPENSE -> e.title; SplitEntry.PAYMENT -> "payment ${v.name(e.from)} → ${v.name(e.to)}"; else -> "request to ${v.name(e.from)}" }
                        Text("${ev.by} ${ev.what}: $what", style = MaterialTheme.typography.bodyMedium)
                        Text(Fmt.dateTime(ev.at), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        if (e.deleted && e.kind == SplitEntry.EXPENSE && ev == SplitEvent.parse(e.log).last()) TextButton(onClick = { run { c.splits.restore(e.id) } }) { Text("Bring back") }
                    }
                }
            }
            if (owner) item { TextButton(onClick = { deleting = true }) { Text("Delete group", color = MaterialTheme.colorScheme.error) } }
        }
        v.payments.firstOrNull { it.id == details }?.let { p ->
            // The receiver can take back a confirmation; the payer can remove a payment that was not confirmed.
            val may = p.to == self || p.status != SplitEntry.CONFIRMED && p.from == self || !v.group.shared || v.member(p.to)?.userUid.isNullOrBlank()
            AlertDialog(
                onDismissRequest = { details = null }, title = { Text("${v.name(p.from)} → ${v.name(p.to)}: ${rupees(p.paise)}") },
                text = {
                    Column {
                        Text(statusLabel(p)); if (p.ref.isNotBlank()) Text("Reference: ${p.ref}")
                        SplitEvent.parse(p.log).forEach { Text("${it.by} ${it.what} · ${Fmt.dateTime(it.at)}", style = MaterialTheme.typography.bodySmall) }
                    }
                },
                confirmButton = { TextButton(onClick = { details = null }) { Text("Close") } },
                dismissButton = { if (may) TextButton(onClick = { details = null; run { c.splits.delete(p.id) } }) { Text("Remove payment", color = MaterialTheme.colorScheme.error) } },
            )
        }
        if (deleting) AlertDialog(
            onDismissRequest = { deleting = false }, title = { Text("Delete ${v.group.name}?") },
            text = { Text(if (v.debts.isEmpty()) "It disappears for everyone in the group." else "Some balances are not settled yet. The group disappears for everyone in it, and this can't be undone.") },
            confirmButton = { TextButton(onClick = { deleting = false; run { c.splits.saveGroup(v.group.copy(deleted = true)) } }) { Text("Delete group", color = MaterialTheme.colorScheme.error) } },
            dismissButton = { TextButton(onClick = { deleting = false }) { Text("Cancel") } },
        )
        pay.Dialogs()
    }
}

private fun splitIcon(category: String) = when (category) {
    "Food" -> Icons.Outlined.Restaurant; "Travel" -> Icons.Outlined.LocalTaxi; "Stay" -> Icons.Outlined.Hotel
    "Shopping" -> Icons.Outlined.ShoppingBag; "Fun" -> Icons.Outlined.Celebration; else -> Icons.AutoMirrored.Outlined.ReceiptLong
}

private fun statusLabel(p: SplitEntry) = when (p.status) { SplitEntry.SENT -> "waiting for confirmation"; SplitEntry.REJECTED -> "not received"; else -> "received" }

private fun summary(v: SplitView): String = buildString {
    append("${v.group.name}\nSpent together: ${rupees(v.expenses.sumOf { it.paise })}\n")
    val me = v.self?.name.orEmpty()
    fun n(uid: String) = v.member(uid)?.let { if (it.isSelf) me else it.name } ?: "Someone"
    if (v.debts.isEmpty()) append("All settled") else v.debts.forEach { append("${n(it.from)} owes ${n(it.to)} ${rupees(it.paise)}\n") }
}.trim()

internal fun shareSplitText(ctx: android.content.Context, text: String) = safeLaunch(ctx) {
    ctx.startActivity(android.content.Intent.createChooser(android.content.Intent(android.content.Intent.ACTION_SEND).setType("text/plain").putExtra(android.content.Intent.EXTRA_TEXT, text), "Share"))
}

// ===================================================================== people

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SplitPeopleScreen(groupId: Long, nav: NavHostController) {
    val ctx = LocalContext.current
    val c = ctx.container
    val v = rememberViews()?.firstOrNull { it.group.id == groupId }
    val run = rememberDoer()
    var editing by rememberSaveable { mutableStateOf<Long?>(null) }
    var adding by rememberSaveable { mutableStateOf("") }
    val signedIn = c.supabase.signedIn
    Scaffold(topBar = { TopAppBar(title = { Text("People") }, navigationIcon = { IconButton(onClick = { nav.back() }) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "Back") } }) }) { pad ->
        if (v == null) return@Scaffold
        val owner = !v.group.shared || v.group.ownerUid == c.supabase.session?.userId
        LazyColumn(Modifier.fillMaxSize().padding(pad).imePadding(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (!signedIn) item {
                SectionCard(title = "Let everyone see the same balances") {
                    Text("Sign in to Team sharing to invite people. Until then this group is only on your phone.", style = MaterialTheme.typography.bodySmall)
                    OutlinedButton(onClick = { nav.go(Routes.ACCOUNT) }) { Text("Sign in") }
                }
            }
            items(v.people, key = { it.id }) { m ->
                SectionCard {
                    Text(if (m.isSelf) "${m.name} (you)" else m.name, style = MaterialTheme.typography.titleSmall)
                    Text(listOf(when { m.isSelf -> ""; m.status == "JOINED" -> "Joined"; m.status == "INVITED" -> "Invited: ${m.contact}"; else -> "Not invited" }, m.upiId.ifBlank { "No UPI ID" }).filter { it.isNotBlank() }.joinToString(" · "),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (m.isSelf) { if (m.upiId.isBlank()) Text("Add your UPI ID in Settings so others can pay you.", style = MaterialTheme.typography.bodySmall) }
                    else if (owner && m.userUid.isBlank()) TextButton(onClick = { editing = m.id }) { Text(if (m.status == "INVITED") "Edit or invite again" else if (signedIn) "Invite or add UPI ID" else "Add UPI ID") }
                    if (owner && !m.isSelf) TextButton(onClick = { run { c.splits.removeMember(m) } }) { Text("Remove", color = MaterialTheme.colorScheme.error) }
                }
            }
            if (owner) item {
                SectionCard(title = "Add a person") {
                    OutlinedTextField(adding, { adding = it.take(60) }, label = { Text("Name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    Button(enabled = adding.isNotBlank(), onClick = { val n = adding; run { c.splits.addMember(groupId, n); adding = "" } }) { Text("Add") }
                }
            } else item { Text("The person who made this group can add or remove people.", style = MaterialTheme.typography.bodySmall) }
        }
        v.people.firstOrNull { it.id == editing }?.let { m ->
            var contact by rememberSaveable(m.id) { mutableStateOf(m.contact) }
            var upi by rememberSaveable(m.id) { mutableStateOf(m.upiId) }
            val upiOk = upi.isBlank() || UpiLink.isValidId(upi)
            suspend fun saveUpi() { if (upi != m.upiId) c.splits.dao.member(m.id)?.let { c.splits.saveMember(it.copy(upiId = upi)) } }
            AlertDialog(
                onDismissRequest = { editing = null }, title = { Text(m.name) },
                text = {
                    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(upi, { upi = it.trim().take(100) }, label = { Text("UPI ID (optional)") }, isError = !upiOk, singleLine = true,
                            supportingText = { Text(if (upiOk) "When they join, they enter their own." else "A UPI ID looks like name@bank") }, modifier = Modifier.fillMaxWidth())
                        if (signedIn) OutlinedTextField(contact, { contact = it.take(100) }, label = { Text("E-mail or mobile to invite") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                            supportingText = { Text("The group is then saved on your team server, where only its members can see it.") })
                    }
                },
                confirmButton = {
                    if (signedIn && contact.isNotBlank()) Button(enabled = upiOk, onClick = {
                        editing = null
                        run { saveUpi(); val text = c.splitSync.invite(m.id, contact); kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) { shareSplitText(ctx, text) } }
                    }) { Text("Send invitation") } else Button(enabled = upiOk, onClick = { editing = null; run { saveUpi() } }) { Text("Save") }
                },
                dismissButton = { if (signedIn && contact.isNotBlank()) TextButton(enabled = upiOk, onClick = { editing = null; run { saveUpi() } }) { Text("Save only") } else TextButton(onClick = { editing = null }) { Text("Cancel") } },
            )
        }
    }
}

// ===================================================================== add / edit an expense

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun SplitExpenseScreen(groupId: Long, entryId: Long, nav: NavHostController) {
    val c = LocalContext.current.container
    val v = rememberViews()?.firstOrNull { it.group.id == groupId }
    Scaffold(topBar = { TopAppBar(title = { Text(if (entryId == 0L) "Add expense" else "Edit expense") }, navigationIcon = { IconButton(onClick = { nav.back() }) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "Back") } }) }) { pad ->
        val old = v?.entries?.firstOrNull { it.id == entryId }
        if (v == null || (entryId != 0L && old == null)) return@Scaffold
        val scope = rememberCoroutineScope()
        // Someone no longer in the group still shows on expenses they were part of.
        val people = v.members.filter { m -> m.status != "REMOVED" || old != null && (m.uid in old.paid || m.uid in old.owed) }
        var title by rememberSaveable { mutableStateOf(old?.title.orEmpty()) }
        var amount by rememberSaveable { mutableStateOf(old?.let { Splits.text(it.paise) }.orEmpty()) }
        var day by rememberSaveable { mutableLongStateOf(old?.epochDay ?: LocalDate.now().toEpochDay()) }
        var category by rememberSaveable { mutableStateOf(old?.category ?: "Food") }
        var note by rememberSaveable { mutableStateOf(old?.note.orEmpty()) }
        var mode by rememberSaveable { mutableStateOf(Splits.Mode.of(old?.mode ?: "EQUAL")) }
        var payer by rememberSaveable { mutableStateOf(old?.paid?.keys?.singleOrNull() ?: if (old != null) SEVERAL else v.self?.uid.orEmpty()) }
        // What was typed, per "mode|person" and "paid|person".
        var typed by rememberSaveable {
            val m = HashMap<String, String>()
            people.forEach { p -> m["EQUAL|${p.uid}"] = if (old == null || Splits.Mode.of(old.mode) != Splits.Mode.EQUAL || p.uid in old.owed) "1" else ""; m["SHARES|${p.uid}"] = "1" }
            if (old != null) { SplitEntry.mapOf(old.weights).forEach { (k, w) -> if (old.mode != "EQUAL") m["${old.mode}|$k"] = Splits.text(w) }; old.paid.forEach { (k, p) -> m["paid|$k"] = Splits.text(p) } }
            mutableStateOf(m)
        }
        fun put(k: String, s: String) { typed = HashMap(typed).apply { put(k, s) } }
        var error by remember { mutableStateOf<String?>(null) }
        var busy by remember { mutableStateOf(false) }
        var deleting by rememberSaveable { mutableStateOf(false) }

        val total = Splits.parsePaise(amount) ?: 0L
        val bad = people.any { Splits.scaled(typed["$mode|${it.uid}"].orEmpty().ifBlank { "0" }) == null }
        val weights = people.associate { it.uid to (Splits.scaled(typed["$mode|${it.uid}"].orEmpty().ifBlank { "0" }) ?: 0L) }.filterValues { it > 0 }
        val split = if (bad) Splits.Result(emptyMap(), "Use numbers with at most two decimals") else Splits.split(total, mode, weights)
        val paid = if (payer == SEVERAL) people.associate { it.uid to (Splits.parsePaise(typed["paid|${it.uid}"].orEmpty().ifBlank { "0" }) ?: 0L) }.filterValues { it > 0 } else mapOf(payer to total)

        LazyColumn(Modifier.fillMaxSize().padding(pad).imePadding(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item {
                FormSection("Expense", Icons.AutoMirrored.Outlined.ReceiptLong) {
                    OutlinedTextField(title, { title = it.take(100) }, label = { Text("What was it for?") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    MoneyField("Amount", amount, { amount = it }, isError = amount.isNotBlank() && Splits.parsePaise(amount) == null)
                    DateField("Date", LocalDate.ofEpochDay(day), { day = it.toEpochDay() })
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { Splits.CATEGORIES.forEach { k -> FilterChip(category == k, { category = k }, { Text(k) }) } }
                }
            }
            item {
                SectionCard(title = "Paid by", icon = Icons.Outlined.Payments) {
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
                SectionCard(title = "Split", icon = Icons.Outlined.PieChartOutline) {
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) { Splits.Mode.entries.forEach { m -> FilterChip(mode == m, { mode = m }, { Text(m.label) }) } }
                    people.forEach { p ->
                        val key = "$mode|${p.uid}"
                        Row(Modifier.fillMaxWidth().heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(v.name(p.uid), Modifier.weight(1f))
                            split.shares[p.uid]?.let { Text(rupees(it), Modifier.padding(end = 10.dp), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold) }
                            if (mode == Splits.Mode.EQUAL) Checkbox(typed[key] == "1", { put(key, if (it) "1" else "") }, modifier = Modifier.semantics { contentDescription = "Include ${v.name(p.uid)}" })
                            else OutlinedTextField(typed[key].orEmpty(), { s -> if (s.length <= 12 && s.all { it.isDigit() || it == '.' || it == ',' }) put(key, s) }, singleLine = true, modifier = Modifier.width(110.dp).semantics { contentDescription = "${mode.label}: ${v.name(p.uid)}" },
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), prefix = if (mode == Splits.Mode.AMOUNT) ({ Text("₹") }) else null, suffix = if (mode == Splits.Mode.PERCENT) ({ Text("%") }) else null)
                        }
                    }
                    if (total > 0) split.error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
                }
            }
            item { OutlinedTextField(note, { note = it.take(500) }, label = { Text("Note (optional)") }, modifier = Modifier.fillMaxWidth()) }
            error?.let { item { Text(it, color = MaterialTheme.colorScheme.error) } }
            item {
                Button(enabled = !busy, modifier = Modifier.fillMaxWidth().height(56.dp), onClick = {
                    error = if (title.isBlank()) "Say what it was for" else if (total <= 0) "Enter the amount" else split.error ?: if (paid.values.sum() != total) "What people paid must add up to ${rupees(total)}" else null
                    if (error == null) {
                        busy = true
                        val e = (old ?: SplitEntry(groupId = groupId, paise = 0, payers = "{}", shares = "{}")).copy(title = title, paise = total, epochDay = day, category = category, note = note, mode = mode.name,
                            payers = SplitEntry.json(paid), shares = SplitEntry.json(split.shares), weights = SplitEntry.json(weights))
                        scope.launch(kotlinx.coroutines.Dispatchers.Main.immediate) { try { c.splits.saveExpense(e); nav.back() } catch (x: IllegalArgumentException) { error = x.message; busy = false } }
                    }
                }) { Text("Save") }
            }
            if (old != null) {
                item { TextButton(onClick = { deleting = true }) { Icon(Icons.Outlined.Delete, null, tint = MaterialTheme.colorScheme.error); Text("Delete expense", color = MaterialTheme.colorScheme.error) } }
                item { SectionCard(title = "History") { SplitEvent.parse(old.log).reversed().forEach { Text("${it.by} ${it.what} · ${Fmt.dateTime(it.at)}", style = MaterialTheme.typography.bodySmall) } } }
            }
        }
        if (deleting) AlertDialog(
            onDismissRequest = { deleting = false }, title = { Text("Delete this expense?") }, text = { Text("Everyone's balance changes. You can bring it back from the group's History.") },
            confirmButton = { TextButton(onClick = { deleting = false; scope.launch(kotlinx.coroutines.Dispatchers.Main.immediate) { c.splits.delete(entryId); nav.back() } }) { Text("Delete", color = MaterialTheme.colorScheme.error) } },
            dismissButton = { TextButton(onClick = { deleting = false }) { Text("Cancel") } },
        )
    }
}

private const val SEVERAL = "several"
