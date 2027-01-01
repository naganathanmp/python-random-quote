package com.tareimbursement.app.ui

import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.ui.unit.IntOffset
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.ShortNavigationBar
import androidx.compose.material3.ShortNavigationBarItem
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Analytics
import androidx.compose.material.icons.outlined.Group
import androidx.compose.material.icons.outlined.Inventory2
import androidx.compose.material.icons.automirrored.outlined.ReceiptLong
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.tareimbursement.app.container
import com.tareimbursement.app.core.ClaimStatus

object Routes {
    const val ONBOARDING = "onboarding"
    const val HOME = "home"
    const val NEW_TRIP = "trip/new"
    fun trip(id: Long) = "trip/$id"
    fun editTrip(id: Long) = "trip/$id/edit"
    fun expense(id: Long) = "expense/$id"
    fun generate(id: Long) = "generate/$id"
    fun claim(id: Long) = "claim/$id"
    fun viewer(id: Long) = "viewer/$id"
    /** Team chat of a shared claim; [billUid] opens it focused on one bill ("Discuss this bill"). */
    fun chat(tripId: Long, billUid: String = "") = "chat/$tripId?bill=$billUid"
    fun team(tripId: Long) = "team/$tripId"
    /** Personal splits (v2.6). */
    fun split(id: Long) = "split/$id"
    fun splitPeople(id: Long) = "split/$id/people"
    fun splitExpense(id: Long, entry: Long) = "split/$id/expense/$entry"
    fun splitEntry(id: Long, entry: Long) = "split/$id/entry/$entry"
    fun splitTrends(id: Long) = "split/$id/trends"
    const val VERIFY = "verify"
    const val ACCOUNT = "account"
}

@Composable
fun AppNav(nav: NavHostController = rememberNavController()) {
    val c = LocalContext.current.container
    val profile by c.prefs.profile.collectAsState()
    // Chosen once: if it followed the profile, editing the profile later (or finishing onboarding)
    // replaced the whole navigation graph and threw away the screens behind (v2.2 fix).
    val start = rememberSaveable { if (profile.isComplete) Routes.HOME else Routes.ONBOARDING }
    val idArg = listOf(navArgument("id") { type = NavType.LongType })
    // Quick screen changes (180 ms) with a short slide that shows the direction: forward from the right, back from the left.
    // With "Reduce motion" on, screens change instantly.
    val fast = tween<Float>(180)
    val slide = tween<IntOffset>(180, easing = FastOutSlowInEasing)
    val still = LocalReduceMotion.current
    NavHost(
        nav, start,
        enterTransition = { if (still) EnterTransition.None else fadeIn(fast) + slideInHorizontally(slide) { it / 12 } },
        exitTransition = { if (still) ExitTransition.None else fadeOut(fast) },
        popEnterTransition = { if (still) EnterTransition.None else fadeIn(fast) + slideInHorizontally(slide) { -it / 12 } },
        popExitTransition = { if (still) ExitTransition.None else fadeOut(fast) + slideOutHorizontally(slide) { it / 12 } },
    ) {
        composable(Routes.ONBOARDING) {
            ProfileScreen(onboarding = true, onBack = {}, onDone = { nav.go(Routes.HOME) { popUpTo(Routes.ONBOARDING) { inclusive = true } } })
        }
        composable(Routes.HOME) { HomeScreen(nav) }
        composable(Routes.NEW_TRIP) { TripFormScreen(null, nav) }
        composable("trip/{id}/edit", idArg) { TripFormScreen(it.arguments!!.getLong("id"), nav) }
        composable("trip/{id}", idArg) { TripDetailScreen(it.arguments!!.getLong("id"), nav) }
        composable("expense/{id}", idArg) { ExpenseScreen(it.arguments!!.getLong("id"), nav) }
        composable("generate/{id}", idArg) { GenerateScreen(it.arguments!!.getLong("id"), nav) }
        composable("claim/{id}", idArg) { ClaimScreen(it.arguments!!.getLong("id"), nav) }
        composable("viewer/{id}", idArg) { ViewerScreen(it.arguments!!.getLong("id"), nav) }
        composable("chat/{id}?bill={bill}", listOf(navArgument("id") { type = NavType.LongType }, navArgument("bill") { type = NavType.StringType; defaultValue = "" })) {
            ChatScreen(it.arguments!!.getLong("id"), it.arguments!!.getString("bill").orEmpty(), nav)
        }
        composable("team/{id}", idArg) { TeamScreen(it.arguments!!.getLong("id"), nav) }
        composable("split/{id}", idArg) { SplitGroupScreen(it.arguments!!.getLong("id"), nav) }
        composable("split/{id}/people", idArg) { SplitPeopleScreen(it.arguments!!.getLong("id"), nav) }
        composable("split/{id}/trends", idArg) { SplitTrendsScreen(it.arguments!!.getLong("id"), nav) }
        composable("split/{id}/entry/{entry}", idArg + navArgument("entry") { type = NavType.LongType }) { SplitDetailScreen(it.arguments!!.getLong("id"), it.arguments!!.getLong("entry"), nav) }
        composable("split/{id}/expense/{entry}", idArg + navArgument("entry") { type = NavType.LongType }) { SplitExpenseScreen(it.arguments!!.getLong("id"), it.arguments!!.getLong("entry"), nav) }
        composable(Routes.VERIFY) { VerifyScreen(nav) }
        composable(Routes.ACCOUNT) { AccountScreen(nav) }
        composable("profile") { ProfileScreen(onboarding = false, onBack = { nav.back() }, onDone = { nav.back() }) }
    }
    if (profile.isComplete) SharedFilesDialog(nav)
    // A tapped Personal splits notification: back to the home screen, which then shows that tab.
    val openSplits by c.openSplits.collectAsState()
    androidx.compose.runtime.LaunchedEffect(openSplits) { if (openSplits && nav.currentBackStackEntry?.destination?.route != Routes.HOME) nav.popBackStack(Routes.HOME, false) }
}

private const val SPLITS_TAB = 4

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun HomeScreen(nav: NavHostController) {
    var tab by rememberSaveable { mutableIntStateOf(0) }
    val c = LocalContext.current.container
    val ui by c.prefs.ui.collectAsState()
    val openSplits by c.openSplits.collectAsState()
    androidx.compose.runtime.LaunchedEffect(openSplits) { if (openSplits) { if (ui.splits) tab = SPLITS_TAB; c.openSplits.value = false } }
    if (tab == SPLITS_TAB && !ui.splits) tab = 0
    // Each tab keeps its scroll position, search and filters when you switch away and back (v2.2).
    val tabStates = androidx.compose.runtime.saveable.rememberSaveableStateHolder()
    // Back from Insights / Archive / Settings returns to Claims instead of closing the app.
    androidx.activity.compose.BackHandler(enabled = tab != 0) { tab = 0 }
    Scaffold(
        bottomBar = {
            ShortNavigationBar {
                listOfNotNull(
                    Triple("Claims", Icons.AutoMirrored.Outlined.ReceiptLong, 0), if (ui.splits) Triple("Splits", Icons.Outlined.Group, SPLITS_TAB) else null, Triple("Insights", Icons.Outlined.Analytics, 1),
                    Triple("Archive", Icons.Outlined.Inventory2, 2), Triple("Settings", Icons.Outlined.Settings, 3),
                ).forEach { (label, icon, i) ->
                    ShortNavigationBarItem(selected = tab == i, onClick = { tab = i }, icon = { Icon(icon, label) }, label = { Text(label) })
                }
            }
        },
    ) { pad ->
        Column(Modifier.padding(pad)) {
        SplitsNotice()
        val m = Modifier.weight(1f)
        tabStates.SaveableStateProvider(tab) {
            when (tab) {
                0 -> ClaimsScreen(nav, m)
                1 -> InsightsScreen(nav, m)
                2 -> ArchiveScreen(nav, m)
                SPLITS_TAB -> SplitsScreen(nav, m)
                else -> SettingsScreen(nav, m)
            }
        }
        }
    }
}

/** When files are shared into the app from Gallery / Files / Gmail, ask which claim they belong to. */
@Composable
fun SharedFilesDialog(nav: NavHostController) {
    val c = LocalContext.current.container
    val pending by c.pendingShared.collectAsState()
    val entry by nav.currentBackStackEntryAsState()
    if (pending.isEmpty() || entry?.destination?.route == Routes.NEW_TRIP) return
    val trips by remember(Unit) { c.repo.trips.observeWithStats() }.collectAsState(initial = emptyList())
    val drafts = trips.filter { it.claimStatus == ClaimStatus.DRAFT }
    AlertDialog(
        onDismissRequest = { c.pendingShared.value = emptyList() },
        title = { Text("Add ${pending.size} shared file(s)") },
        text = {
            Column(Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState())) {
                Text("Choose the TA claim these bills belong to:", style = MaterialTheme.typography.bodyMedium)
                drafts.forEach { t ->
                    Text(
                        "${t.title} · ${t.clientName}", style = MaterialTheme.typography.bodyLarge,
                        modifier = Modifier.fillMaxWidth().clickable {
                            c.jobs.startImport(t.id, pending); c.pendingShared.value = emptyList(); nav.go(Routes.trip(t.id))
                        }.padding(vertical = 12.dp),
                    )
                    HorizontalDivider()
                }
                if (drafts.isEmpty()) Text("No open claims yet — create one.", modifier = Modifier.padding(top = 12.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        confirmButton = { TextButton(onClick = { nav.go(Routes.NEW_TRIP) }) { Text("New claim") } },
        dismissButton = { TextButton(onClick = { c.pendingShared.value = emptyList() }) { Text("Cancel") } },
    )
}
