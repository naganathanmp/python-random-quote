package com.tareimbursement.app.ui

import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.material.icons.outlined.Search
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.CameraAlt
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.TaskAlt
import androidx.compose.material.icons.outlined.WorkOutline
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import com.tareimbursement.app.container
import com.tareimbursement.app.core.ClaimStatus
import com.tareimbursement.app.data.TripWithStats
import com.tareimbursement.app.service.JobState

@Composable
fun ClaimsScreen(nav: NavHostController, modifier: Modifier) {
    val c = LocalContext.current.container
    val appCtx = LocalContext.current
    val unofficial = remember { com.tareimbursement.app.service.Integrity.status(appCtx) == com.tareimbursement.app.service.Integrity.Status.UNOFFICIAL }
    // Read once per composition, so the list below is always built from one and the same set of claims.
    val all = remember(Unit) { c.repo.trips.observeWithStats() }.collectAsState(initial = null).value
    val jobs by c.jobs.states.collectAsState()
    val profile by c.prefs.profile.collectAsState()
    val ui by c.prefs.ui.collectAsState()
    var query by androidx.compose.runtime.saveable.rememberSaveable { androidx.compose.runtime.mutableStateOf("") }
    var filter by androidx.compose.runtime.saveable.rememberSaveable { androidx.compose.runtime.mutableStateOf("ALL") }
    val home = ui.homeCity.ifBlank { profile.baseLocation }
    // Search by title, client, project code or place; filter chips narrow by status.
    fun match(t: TripWithStats): Boolean {
        val q = query.trim().lowercase()
        val text = q.isBlank() || listOf(t.title, t.clientName, t.projectCode, t.location, t.claimNumber).any { it.lowercase().contains(q) }
        val f = when (filter) {
            "DRAFT" -> t.claimStatus == ClaimStatus.DRAFT
            "AWAIT" -> t.claimStatus == ClaimStatus.SUBMITTED || t.claimStatus == ClaimStatus.APPROVED
            "REVIEW" -> t.pendingCount > 0 && t.claimStatus == ClaimStatus.DRAFT
            "TEAM" -> t.shared && t.teammates > 0
            else -> true
        }
        return text && f
    }
    val drafts = all?.filter { it.claimStatus == ClaimStatus.DRAFT && match(it) }.orEmpty()
    val awaiting = all?.filter { (it.claimStatus == ClaimStatus.SUBMITTED || it.claimStatus == ClaimStatus.APPROVED) && match(it) }.orEmpty()
    val anyClaims = all?.any { it.claimStatus == ClaimStatus.DRAFT || it.claimStatus == ClaimStatus.SUBMITTED || it.claimStatus == ClaimStatus.APPROVED } == true

    val open = all?.filter { it.claimStatus == ClaimStatus.DRAFT }.orEmpty()
    val list = rememberLazyListState()
    val atTop by remember { derivedStateOf { list.firstVisibleItemIndex == 0 } }
    Box(modifier.fillMaxSize()) {
        LazyColumn(state = list, contentPadding = PaddingValues(16.dp, 16.dp, 16.dp, 96.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item { PageTitle("Hi ${profile.name.substringBefore(' ').ifBlank { "there" }}", if (anyClaims) null else "Let's get your travel money back.") }
            if (unofficial) item { UnofficialCopyBanner() }
            // With one open claim its own card already says all this.
            if (open.size > 1) item {
                val review = open.sumOf { it.pendingCount }
                HeroCard("Not yet submitted", Fmt.inr(open.sumOf { it.total })) {
                    Text("${open.size} open claim${if (open.size == 1) "" else "s"} · " + if (review == 0) "every bill checked" else "$review bill${if (review == 1) " needs" else "s need"} your check",
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onHeroMuted, modifier = Modifier.padding(top = 6.dp))
                }
            }
            if (anyClaims) item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    androidx.compose.material3.OutlinedTextField(query, { query = it }, placeholder = { Text("Search client, place or claim no.") }, singleLine = true,
                        leadingIcon = { Icon(androidx.compose.material.icons.Icons.Outlined.Search, null) }, modifier = Modifier.fillMaxWidth())
                    Row(Modifier.horizontalScroll(androidx.compose.foundation.rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf("ALL" to "All", "DRAFT" to "Open", "REVIEW" to "To review", "AWAIT" to "Awaiting payment", "TEAM" to "Team").forEach { (k, l) ->
                            androidx.compose.material3.FilterChip(selected = filter == k, onClick = { filter = k }, label = { Text(l) })
                        }
                    }
                }
            }
            if (all != null && !anyClaims) {
                item { HowItWorks() }
            } else if (all != null && drafts.isEmpty() && awaiting.isEmpty()) {
                item { Text("No claims match.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
            items(drafts, key = { it.id }) { t ->
                TripCard(t, jobs[c.jobs.importKey(t.id)] is JobState.Running, home) { nav.go(Routes.trip(t.id)) }
            }
            if (awaiting.isNotEmpty()) {
                item { SectionHeader("Awaiting reimbursement") }
                items(awaiting, key = { "a${it.id}" }) { t -> TripCard(t, false, home) { nav.go(Routes.claim(t.id)) } }
            }
            // Below the claims, so it never hides them; a slim strip that can be snoozed.
            if (all?.isNotEmpty() == true) item { BackupNudge(hasClaims = true) }
        }
        ExtendedFloatingActionButton(
            onClick = { nav.go(Routes.NEW_TRIP) },
            icon = { Icon(Icons.Outlined.Add, null) }, text = { Text("New TA claim") }, expanded = atTop,
            containerColor = MaterialTheme.colorScheme.primary, contentColor = MaterialTheme.colorScheme.onPrimary,
            modifier = Modifier.align(Alignment.BottomEnd).padding(16.dp).semantics { contentDescription = "New TA claim" },
        )
    }
}

@Composable
private fun HowItWorks() {
    SectionCard(title = "How it works") {
        Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Step(Icons.Outlined.WorkOutline, "1. Create a claim", "One TA statement per project assignment / trip.")
            Step(Icons.Outlined.CameraAlt, "2. Add bills", "Snap invoices or upload photos, PDFs, screenshots, documents or a ZIP — many at once.")
            Step(Icons.Outlined.TaskAlt, "3. Review", "Check the date, amount and suggested accounting head for each bill.")
            Step(Icons.Outlined.Description, "4. Generate & submit", "Get the PKF-format Excel statement, one combined PDF and renamed receipts. Download or e-mail; the claim is archived.")
        }
    }
}

@Composable
private fun Step(icon: ImageVector, title: String, body: String) {
    Row(verticalAlignment = Alignment.Top) {
        IconBadge(icon)
        Spacer(Modifier.width(14.dp))
        Column {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Text(body, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
fun TripCard(t: TripWithStats, processing: Boolean, home: String = "", onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    SectionCard(onClick = onClick) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            // Departure-board route code, e.g. BLR→HOS.
            val code = com.tareimbursement.app.core.CityCodes.route(home, t.location)
            if (code.isNotBlank()) {
                Text(code, style = MaterialTheme.typography.labelLarge, color = cs.onPrimaryContainer,
                    modifier = Modifier.background(cs.primaryContainer, MaterialTheme.shapes.small).padding(horizontal = 10.dp, vertical = 5.dp))
                Spacer(Modifier.width(10.dp))
            }
            Text(Fmt.range(t.startDate, t.endDate), style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            StatusChip(t.claimStatus)
        }
        Spacer(Modifier.height(10.dp))
        Row(verticalAlignment = Alignment.Bottom) {
            Column(Modifier.weight(1f)) {
                Text(t.title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text("${t.clientName} · ${t.projectCode}", style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Spacer(Modifier.width(12.dp))
            Text(Fmt.inr(t.total), style = MaterialTheme.typography.titleLarge)
        }
        Row(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("${t.expenseCount} bill${if (t.expenseCount == 1) "" else "s"}", style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant)
            if (t.pendingCount > 0 && t.claimStatus == ClaimStatus.DRAFT)
                Text("· ${t.pendingCount} to review", style = MaterialTheme.typography.labelMedium, color = cs.tertiary)
            if (t.shared && t.teammates > 0) Text("· Team", style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant)
            if (t.unread > 0) Text("· ${t.unread} new message${if (t.unread == 1) "" else "s"}", style = MaterialTheme.typography.labelMedium, color = cs.primary)
            t.submittedAt?.let { if (t.claimStatus != ClaimStatus.DRAFT) Text("· submitted ${Fmt.date(com.tareimbursement.app.data.Repository.toDate(it))}", style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant) }
        }
        t.budget?.takeIf { it > 0 }?.let { b ->
            val level = com.tareimbursement.app.core.BudgetTracker.level(t.total, b)
            val color = budgetColor(level)
            Spacer(Modifier.height(10.dp))
            LinearProgressIndicator(progress = { (t.total / b).toFloat().coerceIn(0f, 1f) }, color = color, trackColor = cs.surfaceVariant, modifier = Modifier.fillMaxWidth())
            Text("Budget ${Fmt.inr(b)} · ${(t.total / b * 100).toInt()}% used" + if (level == com.tareimbursement.app.core.BudgetTracker.Level.OVER) " · over budget" else "",
                style = MaterialTheme.typography.labelSmall, color = color, modifier = Modifier.padding(top = 4.dp))
        }
        if (processing) {
            Spacer(Modifier.height(10.dp))
            BusyBar()
            Text("Reading bills…", style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(top = 4.dp))
        }
    }
}
