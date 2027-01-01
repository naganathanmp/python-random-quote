package com.tareimbursement.app.ui

import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.PhoneAndroid
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.InputChip
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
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
internal fun rememberViews(): List<SplitView>? {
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
        "Make a group, add expenses" to "Say who paid and how to split it: equally, by amount, percentage or shares, or with something extra for one person. You can add a photo and comments. The app works out who owes whom.",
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
    var creating by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(Unit) { c.syncSplits() }
    if (views == null) return
    val total = views.sumOf { it.mine }
    val people = remember(views) { SplitView.people(views) }
    var person by rememberSaveable { mutableStateOf<String?>(null) }
    LazyColumn(modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item { PageTitle("Splits", "Personal expenses, never part of a claim.") }
        if (views.isEmpty()) item { SplitStatus(null, nav) }
        if (views.isEmpty()) item {
            EmptyState(Icons.Outlined.Group, "No groups yet", "Make a group for a trip, a project or a flat, then add what you spend together.") { Button(onClick = { creating = true }) { Text("New group") } }
        } else {
            item {
                HeroCard(if (total > 0) "Overall, you get back" else if (total < 0) "Overall, you owe" else "Overall", if (total == 0L) "All settled" else rupees(total)) {
                    val get = people.filter { it.paise > 0 }.sumOf { it.paise }; val owe = people.filter { it.paise < 0 }.sumOf { it.paise }
                    if (get != 0L && owe != 0L) Row(Modifier.padding(top = 14.dp)) { HeroStat("You get", rupees(get), Modifier.weight(1f)); HeroStat("You owe", rupees(owe), Modifier.weight(1f)) }
                }
            }
            if (people.isNotEmpty()) item {
                SectionCard(title = "Between you and others", icon = Icons.Outlined.SwapHoriz) {
                    people.forEach { p ->
                        Row(Modifier.fillMaxWidth().clickable { if (p.groups.size == 1) nav.go(Routes.split(p.groups[0].first.group.id)) else person = p.name }.heightIn(min = 52.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(p.name, style = MaterialTheme.typography.bodyLarge)
                                Text(p.groups.joinToString { it.first.group.name }, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            BalanceText(p.paise)
                        }
                    }
                }
            }
            item { SplitStatus(null, nav) }
            item { SectionHeader("Groups") }
            items(views, key = { it.group.id }) { v ->
                val asks = v.requests.count { it.from == v.self?.uid } + v.sent.count { it.to == v.self?.uid }
                SectionCard(onClick = { nav.go(Routes.split(v.group.id)) }) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconBadge(Icons.Outlined.Group, 44.dp); Spacer(Modifier.width(14.dp))
                        Column(Modifier.weight(1f)) {
                            Text(v.group.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                            Text("${v.people.size} people · ${v.expenses.size} expense${if (v.expenses.size == 1) "" else "s"}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            val mine = v.debts.filter { it.from == v.self?.uid || it.to == v.self?.uid }
                            mine.take(2).forEach { d -> Text(debtLine(v, d) + " " + rupees(d.paise), style = MaterialTheme.typography.bodySmall) }
                            if (mine.size > 2) Text("and ${mine.size - 2} more", style = MaterialTheme.typography.bodySmall)
                            if (asks > 0) Text("$asks waiting for you", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                        }
                        BalanceText(v.mine)
                    }
                }
            }
            item { FilledTonalButton(onClick = { creating = true }, modifier = Modifier.fillMaxWidth().height(56.dp)) { Text("New group") } }
        }
    }
    people.firstOrNull { it.name == person && it.groups.size > 1 }?.let { p ->
        AlertDialog(onDismissRequest = { person = null }, title = { Text(p.name) }, text = {
            Column { p.groups.forEach { (v, a) -> TextButton(onClick = { person = null; nav.go(Routes.split(v.group.id)) }) { Text("${v.group.name}: ${if (a > 0) "you get" else "you owe"} ${rupees(a)}") } } }
        }, confirmButton = { TextButton(onClick = { person = null }) { Text("Close") } })
    }
    if (creating) NewGroupDialog({ creating = false }) { id -> creating = false; nav.go(Routes.split(id)) }
}

internal fun debtLine(v: SplitView, d: Splits.Debt): String {
    val me = v.self?.uid
    return if (d.from == me) "You owe ${v.name(d.to)}" else "${v.name(d.from)} owes ${if (d.to == me) "you" else v.name(d.to)}"
}

/** Says plainly where the groups are kept and whether others can see them. [v] is one group, or null for the overview. */
@Composable
internal fun SplitStatus(v: SplitView?, nav: NavHostController, invite: Boolean = true) {
    val c = LocalContext.current.container
    val problem by c.splitSync.problem.collectAsState()
    val setup by c.splitSync.setupNeeded.collectAsState()
    val synced by c.splitSync.syncedAt.collectAsState()
    val signedIn = c.supabase.signedIn
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        when {
            v != null && v.group.shared -> Text(
                if (v.unsent > 0) "Shared group · ${v.unsent} change${if (v.unsent == 1) "" else "s"} waiting to be sent" else "Shared group · " + if (synced > 0) "up to date, ${Fmt.dateTime(synced)}" else "checking for changes",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            v == null && signedIn && !setup -> {}
            else -> SectionCard(title = "Only on this phone", icon = Icons.Outlined.PhoneAndroid) {
                Text(when {
                    !signedIn -> "Nobody else can see ${if (v == null) "your groups" else "this group"} yet. To share, sign in to Team sharing and invite people."
                    setup && v == null -> "Your team server isn't set up for Personal splits yet, so groups can't be shared. Expenses, balances and payments all work on this phone.\n\nThe person who runs your team server needs to run splits-setup.sql once. After that you can invite people, and everything you entered is shared with them."
                    setup -> "You can invite people once your team server is set up for Personal splits. Until then, send them the summary with the share button above."
                    else -> "Invite the others so everyone sees the same balances and can pay or confirm from their own phone."
                }, style = MaterialTheme.typography.bodySmall)
                if (!signedIn) TextButton(onClick = { nav.go(Routes.ACCOUNT) }) { Text("Sign in") }
                else if (!setup && v != null && invite) TextButton(onClick = { nav.go(Routes.splitPeople(v.group.id)) }) { Text("Invite people") }
            }
        }
        if (signedIn && (v == null || v.group.shared)) problem?.takeIf { it != com.tareimbursement.app.service.sync.SplitSync.SETUP }?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
    }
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
    var added by rememberSaveable { mutableStateOf(arrayListOf<String>()) }
    var typing by rememberSaveable { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    // People already known from groups and claims, to save typing.
    val known by produceState(emptyList<Pair<String, String>>()) {
        val mine = c.prefs.profile.value.name
        val fromGroups = c.splits.dao.groups().flatMap { c.splits.dao.members(it.id) }.filter { !it.isSelf }.map { it.name to it.contact }
        val fromClaims = c.repo.trips.all().flatMap { c.repo.travellers.forTrip(it.id) }.filter { !it.isSelf }.map { it.name to it.contact }
        value = (fromGroups + fromClaims).filter { it.first.isNotBlank() && !it.first.equals(mine, true) }.sortedByDescending { it.second.isNotBlank() }.distinctBy { it.first.lowercase() }.take(8)
    }
    // A pasted list with commas is understood too, and a name that was typed but not added still counts.
    val names = (added + typing.split(',', '\n').map { it.trim().take(60) }).filter { it.isNotBlank() }.distinctBy { it.lowercase() }
    fun add() { added = ArrayList(names); typing = "" }
    AlertDialog(
        onDismissRequest = onDismiss, title = { Text("New group") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(name, { name = it.take(60) }, label = { Text("Group name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(typing, { typing = it.take(600) }, label = { Text("Add a person") }, singleLine = true, supportingText = { Text("You are in the group already.") }, modifier = Modifier.fillMaxWidth(),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done), keyboardActions = KeyboardActions(onDone = { add() }),
                    trailingIcon = { IconButton(enabled = typing.isNotBlank(), onClick = { add() }) { Icon(Icons.Outlined.Add, "Add person") } })
                if (added.isNotEmpty()) FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    added.forEach { n -> InputChip(true, { added = ArrayList(added.filter { it != n }) }, { Text(n) }, trailingIcon = { Icon(Icons.Outlined.Close, "Remove $n") }) }
                }
                val more = known.filter { (n, _) -> added.none { it.equals(n, true) } }
                if (more.isNotEmpty()) {
                    Text("People you know from your groups and claims", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { more.forEach { (n, _) -> FilterChip(false, { added = ArrayList(added + n) }, { Text(n) }) } }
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
    val run = rememberDoer()
    val me = currentEntry()
    var details by rememberSaveable { mutableStateOf<Long?>(null) }
    var recording by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(groupId) { c.syncSplits() }
    LaunchedEffect(views != null && v == null) { if (views != null && v == null) nav.popIfTop(me) }
    val pay = rememberSplitPayer(v)
    Scaffold(topBar = {
        TopAppBar(title = { Text(v?.group?.name.orEmpty(), maxLines = 1) }, navigationIcon = { IconButton(onClick = { nav.back() }) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "Back") } }, actions = {
            if (v != null) {
                IconButton(onClick = { shareSplitText(ctx, summary(v)) }) { Icon(Icons.Outlined.Share, "Share summary") }
                IconButton(onClick = { nav.go(Routes.splitPeople(groupId)) }) { Icon(Icons.Outlined.Settings, "Group settings") }
            }
        })
    }) { pad ->
        if (v == null) return@Scaffold
        val self = v.self?.uid.orEmpty()
        LazyColumn(Modifier.fillMaxSize().padding(pad), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (v.self?.status == "REMOVED") item { Text("You are no longer in this group. This is your last copy, and changes stay on this phone.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
            else if (v.group.shared) item { SplitStatus(v, nav) }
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
            if (v.expenses.isNotEmpty()) item {
                HeroCard(if (v.mine > 0) "You get back" else if (v.mine < 0) "You owe" else "Your balance", if (v.mine == 0L) "All settled" else rupees(v.mine), above = if (v.group.shared) null else "Only on this phone") {
                    Row(Modifier.padding(top = 14.dp)) { HeroStat("Spent together", rupees(v.spent), Modifier.weight(1f)); HeroStat("Your share", rupees(v.shareOf(self)), Modifier.weight(1f)) }
                }
            }
            item {
                SectionCard(title = "Who owes whom", icon = Icons.Outlined.SwapHoriz) {
                    if (v.debts.isEmpty()) Text(if (v.expenses.isEmpty()) "Add your first expense." else "Nobody owes anything.")
                    v.debts.sortedByDescending { (if (it.from == self) 2 else 0) + (if (it.to == self) 1 else 0) }.forEachIndexed { i, d ->
                        if (i > 0) HorizontalDivider(Modifier.padding(vertical = 14.dp), color = MaterialTheme.colorScheme.outlineVariant)
                        val left = v.left(d.from, d.to)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(debtLine(v, d), Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                            Text(rupees(d.paise), style = MaterialTheme.typography.titleLarge, color = if (d.from == self) owesColor() else if (d.to == self) getsColor() else MaterialTheme.colorScheme.onSurface)
                        }
                        if (left < d.paise) Text("${rupees(d.paise - left)} sent, waiting for ${if (d.to == self) "you" else v.name(d.to)} to confirm", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        if (d.from == self && left > 0) Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = { pay.start(d.to, left) }, contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp), modifier = Modifier.weight(1f).heightIn(min = 48.dp)) { Text(pay.label(d.to, left), textAlign = TextAlign.Center) }
                            TextButton(onClick = { pay.options(d.to, left) }) { Text("Other ways") }
                        }
                        if (d.to == self && left > 0) Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilledTonalButton(onClick = { pay.ask(d.from, left) }, contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp), modifier = Modifier.weight(1f).heightIn(min = 48.dp)) { Text("Send request", textAlign = TextAlign.Center) }
                            TextButton(onClick = { pay.received(d.from, left) }) { Text("Mark received") }
                        }
                    }
                    if (v.group.combine && v.people.size > 2 && v.debts.isNotEmpty()) Text("Debts are combined so fewer people have to pay. You can change this in Group settings.", Modifier.padding(top = 14.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { nav.go(Routes.splitExpense(groupId, 0)) }, modifier = Modifier.fillMaxWidth().height(56.dp)) { Icon(Icons.Outlined.Add, null); Spacer(Modifier.width(8.dp)); Text("Add expense") }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilledTonalButton(onClick = { recording = true }, contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp), modifier = Modifier.weight(1f).heightIn(min = 48.dp)) { Text("Record payment", textAlign = TextAlign.Center) }
                        FilledTonalButton(enabled = v.expenses.isNotEmpty(), onClick = { nav.go(Routes.splitTrends(groupId)) }, contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp), modifier = Modifier.weight(1f).heightIn(min = 48.dp)) { Text("Trends", maxLines = 1) }
                    }
                }
            }
            if (!v.group.shared && v.self?.status != "REMOVED") item { SplitStatus(v, nav) }
            v.feed.groupBy { java.time.YearMonth.from(it.date) }.forEach { (month, list) ->
                item(key = "m$month") { SectionHeader(month.format(MONTH)) }
                items(list, key = { "e${it.id}" }) { e -> if (e.kind == SplitEntry.PAYMENT) PaymentRow(v, e) { details = e.id } else ExpenseRow(v, e) { nav.go(Routes.splitEntry(groupId, e.id)) } }
            }
            val events = v.entries.flatMap { e -> SplitEvent.parse(e.log).map { it to e } }.sortedByDescending { it.first.at }.take(15)
            if (events.isNotEmpty()) item {
                SectionCard(title = "History") {
                    events.forEach { (ev, e) ->
                        val what = when (e.kind) { SplitEntry.EXPENSE -> e.title; SplitEntry.PAYMENT -> "payment ${v.name(e.from)} → ${v.name(e.to)}"; SplitEntry.COMMENT -> "comment on ${v.entries.firstOrNull { it.uid == e.ref }?.title ?: "an expense"}"; else -> "request to ${v.name(e.from)}" }
                        Text("${ev.by} ${ev.what}: $what", style = MaterialTheme.typography.bodyMedium)
                        Text(Fmt.dateTime(ev.at), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        if (e.deleted && e.kind == SplitEntry.EXPENSE && ev == SplitEvent.parse(e.log).last()) TextButton(onClick = { run { c.splits.restore(e.id) } }) { Text("Bring back") }
                    }
                }
            }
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
        if (recording) RecordPaymentDialog(v) { recording = false }
        pay.Dialogs()
    }
}

internal fun splitIcon(category: String) = when (category) {
    "Food" -> Icons.Outlined.Restaurant; "Travel" -> Icons.Outlined.LocalTaxi; "Stay" -> Icons.Outlined.Hotel
    "Shopping" -> Icons.Outlined.ShoppingBag; "Fun" -> Icons.Outlined.Celebration; else -> Icons.AutoMirrored.Outlined.ReceiptLong
}

private val MONTH = java.time.format.DateTimeFormatter.ofPattern("MMMM yyyy", java.util.Locale.ENGLISH)

@Composable
private fun ExpenseRow(v: SplitView, e: SplitEntry, onClick: () -> Unit) {
    val self = v.self?.uid.orEmpty()
    val mine = (e.paid[self] ?: 0) - (e.owed[self] ?: 0)
    SectionCard(onClick = onClick) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconBadge(splitIcon(e.category)); Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(e.title, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold)
                Text("${Fmt.shortDate(e.date)} · ${if (e.paid.size == 1) v.name(e.paid.keys.first()) else "${e.paid.size} people"} paid ${rupees(e.paise)}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                val n = v.comments(e).size
                val extras = listOfNotNull(if (n > 0) "$n comment${if (n == 1) "" else "s"}" else null, if (e.photo.isNotBlank()) "photo" else null)
                if (extras.isNotEmpty()) Text(extras.joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
            }
            Spacer(Modifier.width(10.dp))
            if (self !in e.paid && self !in e.owed) Text("not yours", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            else if (mine == 0L) Text("even", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            else Column(horizontalAlignment = Alignment.End) {
                Text(if (mine > 0) "you lent" else "you owe", style = MaterialTheme.typography.bodySmall, color = if (mine > 0) getsColor() else owesColor())
                Text(rupees(mine), fontWeight = FontWeight.Bold, color = if (mine > 0) getsColor() else owesColor())
            }
        }
    }
}

@Composable
private fun PaymentRow(v: SplitView, p: SplitEntry, onClick: () -> Unit) = SectionCard(onClick = onClick) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        IconBadge(Icons.Outlined.Payments); Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text("${v.name(p.from)} paid ${if (p.to == v.self?.uid) "you" else v.name(p.to)}", style = MaterialTheme.typography.bodyLarge)
            Text("${Fmt.shortDate(p.date)} · ${statusLabel(p)}", style = MaterialTheme.typography.bodySmall, color = if (p.status == SplitEntry.REJECTED) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Spacer(Modifier.width(10.dp))
        Text(rupees(p.paise), fontWeight = FontWeight.Bold)
    }
}

/** Writes down a payment between any two people. It never moves money. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RecordPaymentDialog(v: SplitView, onDone: () -> Unit) {
    val locked by com.tareimbursement.app.service.AppLock.locked.collectAsState()
    if (locked) return
    val c = LocalContext.current.container
    val run = rememberDoer()
    val self = v.self?.uid.orEmpty()
    val first = remember { v.debts.firstOrNull { it.from == self } ?: v.debts.firstOrNull { it.to == self } ?: v.debts.firstOrNull() }
    var from by rememberSaveable { mutableStateOf(first?.from ?: self) }
    var to by rememberSaveable { mutableStateOf(first?.to ?: v.people.firstOrNull { it.uid != self }?.uid.orEmpty()) }
    var typed by rememberSaveable { mutableStateOf<String?>(null) }
    var day by rememberSaveable { mutableLongStateOf(LocalDate.now().toEpochDay()) }
    var how by rememberSaveable { mutableStateOf("Cash") }
    var ref by rememberSaveable { mutableStateOf("") }
    val due = v.left(from, to)
    val text = typed ?: if (due > 0) Splits.text(due) else ""
    val amount = Splits.parsePaise(text) ?: 0L
    val asks = v.group.shared && v.member(to)?.let { !it.isSelf && it.userUid.isNotBlank() } == true
    AlertDialog(
        onDismissRequest = onDone, title = { Text("Record a payment") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("For money that has already been paid. This only writes it down; it doesn't send any money.", style = MaterialTheme.typography.bodySmall)
                Text("Who paid?", style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { v.people.forEach { p -> FilterChip(from == p.uid, { if (to == p.uid) to = from; from = p.uid }, { Text(v.name(p.uid)) }, modifier = Modifier.semantics { contentDescription = "Paid by ${v.name(p.uid)}" }) } }
                Text("Who got the money?", style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { v.people.forEach { p -> FilterChip(to == p.uid, { if (from == p.uid) from = to; to = p.uid }, { Text(v.name(p.uid)) }, modifier = Modifier.semantics { contentDescription = "Received by ${v.name(p.uid)}" }) } }
                MoneyField("Amount", text, { typed = it }, isError = text.isNotBlank() && amount == 0L, supporting = if (amount > due) (if (due > 0) "More than the ${rupees(due)} due. The rest will be owed back." else "Nothing is due between them, so this will be owed back.") else null)
                DateField("Date", LocalDate.ofEpochDay(day), { day = it.toEpochDay() })
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { listOf("Cash", "UPI", "Bank transfer", "Other").forEach { h -> FilterChip(how == h, { how = h }, { Text(h) }) } }
                if (how != "Cash") OutlinedTextField(ref, { ref = it.take(40) }, label = { Text("Reference (optional)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                if (asks) Text("${v.name(to)} will be asked to confirm it before the balance changes.", style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = {
            Button(enabled = amount > 0 && from != to && to.isNotBlank(), onClick = {
                val r = listOf(if (how == "Other") "" else how, if (how == "Cash") "" else ref.trim()).filter { it.isNotBlank() }.joinToString(" ")
                onDone(); run { c.splits.recordPayment(v.group.id, from, to, amount, r, day) }
            }) { Text("Record") }
        },
        dismissButton = { TextButton(onClick = onDone) { Text("Cancel") } },
    )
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

// ===================================================================== group settings

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SplitPeopleScreen(groupId: Long, nav: NavHostController) {
    val ctx = LocalContext.current
    val c = ctx.container
    val v = rememberViews()?.firstOrNull { it.group.id == groupId }
    val run = rememberDoer()
    var editing by rememberSaveable { mutableStateOf<Long?>(null) }
    var adding by rememberSaveable { mutableStateOf("") }
    var deleting by rememberSaveable { mutableStateOf(false) }
    val setup by c.splitSync.setupNeeded.collectAsState()
    // Inviting needs an account and a team server that knows Personal splits.
    val signedIn = c.supabase.signedIn && !setup
    Scaffold(topBar = { TopAppBar(title = { Text("Group settings") }, navigationIcon = { IconButton(onClick = { nav.back() }) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "Back") } }) }) { pad ->
        if (v == null) return@Scaffold
        val owner = !v.group.shared || v.group.ownerUid == c.supabase.session?.userId
        LazyColumn(Modifier.fillMaxSize().padding(pad).imePadding(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (v.self?.status != "REMOVED") item { SplitStatus(v, nav, invite = false) }
            item {
                var name by rememberSaveable { mutableStateOf(v.group.name) }
                SectionCard(title = "Group", icon = Icons.Outlined.Settings) {
                    OutlinedTextField(name, { name = it.take(60) }, label = { Text("Group name") }, enabled = owner, singleLine = true, modifier = Modifier.fillMaxWidth())
                    if (owner && name.isNotBlank() && name.trim() != v.group.name) Button(onClick = { run { c.splits.saveGroup(v.group.copy(name = name)) } }) { Text("Save name") }
                    Row(Modifier.padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("Fewer payments"); Text("Combine debts so fewer people have to pay. Nobody's total changes.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Switch(v.group.combine, { on -> run { c.splits.saveGroup(v.group.copy(combine = on)) } }, enabled = owner, modifier = Modifier.semantics { contentDescription = "Fewer payments" })
                    }
                }
            }
            item { SectionHeader("People") }
            items(v.people, key = { it.id }) { m ->
                SectionCard {
                    Text(if (m.isSelf) "${m.name} (you)" else m.name, style = MaterialTheme.typography.titleSmall)
                    Text(listOf(when { m.isSelf -> ""; m.status == "JOINED" -> "Joined"; m.status == "INVITED" -> "Invited: ${m.contact}"; else -> "Not invited" }, m.upiId.ifBlank { "No UPI ID" }).filter { it.isNotBlank() }.joinToString(" · "),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (m.isSelf) { if (m.upiId.isBlank()) Text("Add your UPI ID in Settings so others can pay you.", style = MaterialTheme.typography.bodySmall) }
                    else if (owner && m.userUid.isBlank()) TextButton(onClick = { editing = m.id }) { Text(if (m.status == "INVITED") "Edit or invite again" else (if (signedIn) "Invite or " else "").let { it + (if (m.upiId.isBlank()) "add UPI ID" else "change UPI ID") }.replaceFirstChar(Char::uppercase)) }
                    if (owner && !m.isSelf) TextButton(onClick = { run { c.splits.removeMember(m) } }) { Text("Remove", color = MaterialTheme.colorScheme.error) }
                }
            }
            if (owner) item {
                SectionCard(title = "Add a person") {
                    OutlinedTextField(adding, { adding = it.take(60) }, label = { Text("Name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    Button(enabled = adding.isNotBlank(), onClick = { val n = adding; run { c.splits.addMember(groupId, n); adding = "" } }) { Text("Add") }
                }
            } else item { Text("The person who made this group can change its name and add or remove people.", style = MaterialTheme.typography.bodySmall) }
            if (owner) item { TextButton(onClick = { deleting = true }) { Text("Delete group", color = MaterialTheme.colorScheme.error) } }
        }
        if (deleting) AlertDialog(
            onDismissRequest = { deleting = false }, title = { Text("Delete ${v.group.name}?") },
            text = { Text(if (v.debts.isEmpty()) "It disappears for everyone in the group." else "Some balances are not settled yet. The group disappears for everyone in it, and this can't be undone.") },
            confirmButton = { TextButton(onClick = { deleting = false; run { c.splits.saveGroup(v.group.copy(deleted = true)); kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) { nav.popBackStack(Routes.split(groupId), true).let { if (!it) nav.back() } } } }) { Text("Delete group", color = MaterialTheme.colorScheme.error) } },
            dismissButton = { TextButton(onClick = { deleting = false }) { Text("Cancel") } },
        )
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
