package com.tareimbursement.app.ui

import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.ui.semantics.semantics
import androidx.compose.material.icons.outlined.Check
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.LockOpen
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import com.tareimbursement.app.container
import com.tareimbursement.app.core.ClaimStatus
import com.tareimbursement.app.data.Repository
import com.tareimbursement.app.service.ClaimOutputs
import com.tareimbursement.app.service.JobState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate

/** Archived / submitted claim: outputs, approval & payment tracking, full history. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ClaimScreen(tripId: Long, nav: NavHostController) {
    val c = LocalContext.current.container
    val scope = rememberCoroutineScope()
    val trip by remember(tripId) { c.repo.trips.observe(tripId) }.collectAsState(initial = null)
    val expenses by remember(tripId) { c.repo.expenses.observeForTrip(tripId) }.collectAsState(initial = emptyList())
    val atts by remember(tripId) { c.repo.attachments.observeForTrip(tripId) }.collectAsState(initial = emptyList())
    val events by remember(tripId) { c.repo.events.observeForTrip(tripId) }.collectAsState(initial = emptyList())
    val people by remember(tripId) { c.repo.travellers.observeForTrip(tripId) }.collectAsState(initial = emptyList())
    val budget by produceState<com.tareimbursement.app.core.BudgetTracker.Status?>(null, expenses, people) { value = c.repo.budgetStatus(tripId) }
    val jobs by c.jobs.states.collectAsState()
    var menu by remember { mutableStateOf(false) }
    var paidDialog by rememberSaveable { mutableStateOf(false) }
    var approveDialog by rememberSaveable { mutableStateOf(false) }
    var rejectDialog by rememberSaveable { mutableStateOf(false) }
    var reopenDialog by rememberSaveable { mutableStateOf(false) }
    var deleteDialog by rememberSaveable { mutableStateOf(false) }
    val t = trip
    val me = currentEntry()
    // Reopened (here or by the team owner): the editable claim screen takes this one's place.
    LaunchedEffect(t?.status) { if (t != null && !t.isArchived) nav.replaceIfTop(me, Routes.trip(tripId)) }
    val gen = jobs[c.jobs.generateKey(tripId)]
    val outputs by produceState<ClaimOutputs?>(null, t?.outputsGeneratedAt, gen) {
        value = t?.let { tr -> withContext(Dispatchers.IO) { c.exporter.outputsFor(tr).takeIf { it.exist() } } }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(t?.title ?: "", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = { IconButton(onClick = { nav.back() }) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "Back") } },
                actions = {
                    IconButton(onClick = { menu = true }) { Icon(Icons.Outlined.MoreVert, "More") }
                    DropdownMenu(menu, { menu = false }) {
                        DropdownMenuItem(text = { Text("Reopen for editing") }, leadingIcon = { Icon(Icons.Outlined.LockOpen, null) }, onClick = { menu = false; reopenDialog = true })
                        DropdownMenuItem(text = { Text("Delete claim") }, leadingIcon = { Icon(Icons.Outlined.Delete, null) }, onClick = { menu = false; deleteDialog = true })
                    }
                },
            )
        },
    ) { pad ->
        if (t == null) return@Scaffold
        val total = expenses.sumOf { it.amount ?: 0.0 }
        val net = total - t.advance
        LazyColumn(Modifier.fillMaxSize().padding(pad), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(GroupGap)) {
            block {
                HeroCard(if (t.paidAmount != null) "Reimbursement received" else if (net >= 0) "Net payable" else "Refundable", Fmt.inr(t.paidAmount ?: kotlin.math.abs(net)), above = "${t.clientName} · ${t.projectCode}\n${Fmt.range(t.startDate, t.endDate)}") {
                    Row(Modifier.padding(top = 16.dp)) {
                        HeroStat("Claimed", Fmt.inr(total), Modifier.weight(1f))
                        HeroStat("Advance", Fmt.inr(t.advance), Modifier.weight(1f))
                    }
                }
            }
            block {
                SectionCard(title = "Progress", trailing = { StatusChip(t.claimStatus) }) {
                    ClaimSteps(t.claimStatus)
                    if (t.notes.isNotBlank()) Text(t.notes, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(top = 10.dp))
                    // One clear next step; the less likely ones sit below it.
                    when (t.claimStatus) {
                        ClaimStatus.SUBMITTED, ClaimStatus.APPROVED -> Column(Modifier.padding(top = 16.dp)) {
                            Button(onClick = { paidDialog = true }, modifier = Modifier.fillMaxWidth().height(56.dp)) { Text("Mark reimbursed") }
                            Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                if (t.claimStatus == ClaimStatus.SUBMITTED) FilledTonalButton(onClick = { approveDialog = true }, modifier = Modifier.weight(1f).height(48.dp)) { Text("Mark approved") }
                                OutlinedButton(onClick = { rejectDialog = true }, modifier = Modifier.weight(1f).height(48.dp)) { Text("Rejected") }
                            }
                        }
                        ClaimStatus.REJECTED -> Button(onClick = { reopenDialog = true }, modifier = Modifier.padding(top = 16.dp).fillMaxWidth().height(56.dp)) { Text("Reopen, correct and resubmit") }
                        else -> {}
                    }
                }
            }
            block {
                val o = outputs
                when {
                    gen is JobState.Running -> SectionCard { Text(gen.message); BusyBar(Modifier.padding(top = 8.dp)) }
                    o != null -> OutputsPanel(c, t, o)
                    else -> SectionCard(title = "Outputs") {
                        Text("The output files are missing (e.g. after a restore). Regenerate them from the archived bills.", style = MaterialTheme.typography.bodyMedium)
                        TextButton(onClick = { c.jobs.startGenerate(tripId, c.prefs.profile.value.toEmployee()) }) { Text("Regenerate") }
                    }
                }
            }
            budget?.let { b -> block { BudgetCard(b, people.associate { it.id to it.name }) } }
            block {
                SectionCard(title = "Claim details") {
                    KeyValue("Claim no.", t.claimNumber); KeyValue("Client", t.clientName); KeyValue("Project code", t.projectCode)
                    KeyValue("Period", Fmt.range(t.startDate, t.endDate)); KeyValue("Place of visit", t.location); KeyValue("Purpose", t.purpose)
                }
            }
            block { SectionHeader("Bills (${expenses.size})") }
            itemsIndexed(expenses, key = { _, e -> e.id }) { i, e -> ExpenseRow(e, atts.count { it.expenseId == e.id }, shape = groupShape(i, expenses.size)) { nav.go(Routes.expense(e.id)) } }
            block { SectionHeader("History", Modifier.padding(top = 10.dp)) }
            items(events, key = { "ev${it.id}" }) { ev ->
                Row(Modifier.padding(horizontal = 4.dp, vertical = 6.dp), verticalAlignment = Alignment.Top) {
                    Box(Modifier.padding(top = 5.dp).size(10.dp).background(MaterialTheme.colorScheme.primary, CircleShape))
                    Spacer(Modifier.width(12.dp))
                    Column {
                        Text(ev.message, style = MaterialTheme.typography.bodyMedium)
                        Text(Fmt.dateTime(ev.timestamp), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }

    if (paidDialog && t != null) {
        val suggested = (expenses.sumOf { it.amount ?: 0.0 } - t.advance).coerceAtLeast(0.0)
        AmountDateDialog("Reimbursement received", "Amount received", Fmt.amountInput(suggested), { paidDialog = false }) { amt, d ->
            paidDialog = false; scope.launch(kotlinx.coroutines.Dispatchers.Main.immediate) { c.repo.markPaid(tripId, amt, d) }
        }
    }
    if (approveDialog) DateOnlyDialog("Claim approved on", { approveDialog = false }) { d -> approveDialog = false; scope.launch(kotlinx.coroutines.Dispatchers.Main.immediate) { c.repo.markApproved(tripId, d) } }
    if (rejectDialog) {
        var reason by rememberSaveable { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { rejectDialog = false },
            title = { Text("Claim returned / rejected") },
            text = { OutlinedTextField(reason, { reason = it }, label = { Text("Reason (optional)") }, modifier = Modifier.fillMaxWidth()) },
            confirmButton = { TextButton(onClick = { rejectDialog = false; scope.launch(kotlinx.coroutines.Dispatchers.Main.immediate) { c.repo.markRejected(tripId, reason.trim()) } }) { Text("Save") } },
            dismissButton = { TextButton(onClick = { rejectDialog = false }) { Text("Cancel") } },
        )
    }
    if (reopenDialog) AlertDialog(
        onDismissRequest = { reopenDialog = false },
        title = { Text("Reopen this claim?") },
        text = { Text("The claim moves back to your open claims so you can edit bills and regenerate the statement. Approval/payment status will be cleared.") },
        confirmButton = { TextButton(onClick = { reopenDialog = false; scope.launch(kotlinx.coroutines.Dispatchers.Main.immediate) { c.repo.reopen(tripId) } }) { Text("Reopen") } },
        dismissButton = { TextButton(onClick = { reopenDialog = false }) { Text("Cancel") } },
    )
    if (deleteDialog) AlertDialog(
        onDismissRequest = { deleteDialog = false },
        title = { Text("Delete this claim permanently?") },
        text = { Text("All bills, outputs and history for this claim will be removed from this phone. Files you downloaded or e-mailed are not affected.") },
        confirmButton = { TextButton(onClick = { deleteDialog = false; scope.launch(kotlinx.coroutines.Dispatchers.Main.immediate) { if (t?.shared == true || t?.myRole == "REMOVED") c.sync.forget(tripId); c.repo.deleteTrip(tripId); nav.back() } }) { Text("Delete", color = MaterialTheme.colorScheme.error) } },
        dismissButton = { TextButton(onClick = { deleteDialog = false }) { Text("Cancel") } },
    )
}

/** Submitted → Approved → Reimbursed, with the reached steps filled in. */
@Composable
private fun ClaimSteps(status: ClaimStatus) {
    val cs = MaterialTheme.colorScheme
    val reached = when (status) { ClaimStatus.PAID -> 3; ClaimStatus.APPROVED -> 2; ClaimStatus.SUBMITTED -> 1; else -> 0 }
    if (reached == 0) { Text("Returned to you. Correct it and send it again.", style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant); return }
    Row(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf("Sent", "Approval", "Money back").forEachIndexed { i, label ->
            val on = i < reached
            Column(Modifier.weight(1f)) {
                Box(Modifier.fillMaxWidth().height(8.dp).background(if (on) cs.success else cs.surfaceVariant, CircleShape))
                Row(Modifier.padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (on) { Icon(Icons.Outlined.Check, "Done:", tint = cs.success, modifier = Modifier.size(16.dp)); Spacer(Modifier.width(4.dp)) }
                    Text(label, style = MaterialTheme.typography.labelMedium, color = if (on) cs.onSurface else cs.onSurfaceVariant)
                }
            }
        }
    }
}

@Composable
fun AmountDateDialog(title: String, label: String, initial: String, onDismiss: () -> Unit, onSave: (Double, LocalDate) -> Unit) {
    var amount by rememberSaveable { mutableStateOf(initial) }
    var date by rememberSaveable { mutableStateOf(LocalDate.now().toEpochDay()) }
    val v = parseMoney(amount)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                MoneyField(label, amount, { amount = it }, isError = v == null)
                DateField("Date", LocalDate.ofEpochDay(date), { date = it.toEpochDay() })
            }
        },
        confirmButton = { TextButton(enabled = v != null, onClick = { onSave(v!!, LocalDate.ofEpochDay(date)) }) { Text("Save") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
fun DateOnlyDialog(title: String, onDismiss: () -> Unit, onSave: (LocalDate) -> Unit) {
    var date by rememberSaveable { mutableStateOf(LocalDate.now().toEpochDay()) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { DateField("Date", LocalDate.ofEpochDay(date), { date = it.toEpochDay() }) },
        confirmButton = { TextButton(onClick = { onSave(LocalDate.ofEpochDay(date)) }) { Text("Save") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Suppress("unused")
private fun submittedDate(millis: Long?) = millis?.let { Repository.toDate(it) }
