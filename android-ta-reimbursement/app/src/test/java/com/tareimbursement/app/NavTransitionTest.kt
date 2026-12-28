package com.tareimbursement.app

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.click
import androidx.navigation.NavHostController
import androidx.navigation.compose.rememberNavController
import androidx.test.core.app.ApplicationProvider
import com.tareimbursement.app.data.AppDatabase
import com.tareimbursement.app.data.ExpenseEntity
import com.tareimbursement.app.data.Profile
import com.tareimbursement.app.data.TripEntity
import com.tareimbursement.app.ui.AppNav
import com.tareimbursement.app.ui.TaTheme
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.LocalDate

/**
 * Screen-transition regressions fixed in v2.2: double taps and double Back presses, swiping between
 * bills, Back from the other Home tabs, and a profile edit that used to rebuild the whole screen stack.
 */
@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = TaApp::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class NavTransitionTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private lateinit var app: TaApp
    private lateinit var nav: NavHostController
    private var tripId = 0L

    @Before fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        app.getSharedPreferences("ta_prefs", 0).edit().clear().commit()
        app.container = AppContainer(app, AppDatabase.inMemory(app), FakeExtractor(), FakeRenderer(ByteArray(0)))
        val c = app.container
        c.prefs.saveProfile(Profile(name = "Ravi Kumar", employeeCode = "E1023"))
        tripId = runBlocking {
            val t = c.repo.createTrip(TripEntity(title = "Nav Audit", clientName = "Acme", projectCode = "N1", location = "Pune", purpose = "Audit",
                startEpochDay = LocalDate.of(2026, 3, 24).toEpochDay(), endEpochDay = LocalDate.of(2026, 3, 28).toEpochDay()))
            c.repo.expenses.insert(ExpenseEntity(tripId = t, dateEpochDay = LocalDate.of(2026, 3, 25).toEpochDay(), amount = 100.0, vendor = "First Cafe"))
            c.repo.expenses.insert(ExpenseEntity(tripId = t, dateEpochDay = LocalDate.of(2026, 3, 26).toEpochDay(), amount = 200.0, vendor = "Second Cab"))
            t
        }
        rule.setContent { TaTheme { nav = rememberNavController(); AppNav(nav) } }
        rule.waitForIdle()
    }

    private fun waitText(text: String, timeout: Long = 15_000) {
        rule.waitUntil(timeout) { rule.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty() }
    }

    /** Routes on the back stack, top last, e.g. [home, trip/{id}, expense/{id}]. */
    private fun stack(): List<String> = nav.currentBackStack.value.mapNotNull { it.destination.route }.filter { it != "null" && !it.startsWith("android") }

    /** Waits for [prefix] on top, letting the main thread finish saves started by a tap (Robolectric keeps it paused). */
    private fun waitTop(prefix: String) = rule.waitUntil(10_000) {
        org.robolectric.shadows.ShadowLooper.idleMainLooper()
        nav.currentBackStackEntry?.destination?.route?.startsWith(prefix) == true }

    /** Scrolls the claim's list until [text] is on this small test screen. */
    private fun scrollTo(text: String) = rule.waitUntil(15_000) {
        try { rule.onNode(hasScrollToIndexAction()).performScrollToNode(hasText(text, substring = true)); true } catch (e: AssertionError) { false }
    }

    private fun openClaim() {
        waitText("Nav Audit")
        rule.onNodeWithText("Nav Audit").performClick()
        waitText("Expenses (2)")
    }

    private fun openFirstBill() {
        openClaim()
        rule.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("First Cafe"))
        rule.onNodeWithText("First Cafe").performClick()
        waitText("Bill 1 of 2")
    }

    @Test fun doubleTapOnAClaimOpensItOnce() {
        waitText("Nav Audit")
        // Two taps 60 ms apart, sent as one gesture so the second lands before the screen changes.
        rule.onNodeWithText("Nav Audit").performTouchInput { click(); advanceEventTime(60); click() }
        waitText("Expenses (2)")
        rule.waitForIdle()
        assertEquals("one claim screen on the stack: ${stack()}", 1, stack().count { it.startsWith("trip/") })
    }

    @Test fun doubleBackFromABillReturnsToTheClaimNotHome() {
        openFirstBill()
        val back = rule.onNodeWithContentDescription("Back")
        back.performClick(); back.performClick()
        rule.waitForIdle()
        waitTop("trip/")
        scrollTo("Expenses (2)")
        assertEquals(listOf("home", "trip/{id}"), stack())
    }

    @Test fun swipingBetweenBillsDoesNotPileUpScreens() {
        openFirstBill()
        rule.onNodeWithText("Bill & supporting documents").performTouchInput { swipeLeft() }
        waitText("Bill 2 of 2")
        rule.waitForIdle()
        assertEquals("only one bill screen after a swipe: ${stack()}", 1, stack().count { it.startsWith("expense/") })
        // One Back from the second bill goes straight to the claim.
        rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
        waitTop("trip/")
        assertEquals(listOf("home", "trip/{id}"), stack())
    }

    @Test fun backFromAnotherHomeTabReturnsToClaims() {
        waitText("Nav Audit")
        rule.onNodeWithText("Settings").performClick()
        waitText("Appearance")
        rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
        waitText("Nav Audit")
        assertEquals(listOf("home"), stack())
        rule.waitForIdle()
        assertEquals(false, rule.activity.isFinishing)
    }

    @Test fun editingTheProfileKeepsTheOpenScreens() {
        openClaim()
        // A profile change used to swap the start screen and rebuild the stack, dropping the claim.
        app.container.prefs.saveProfile(Profile(name = "Ravi K", employeeCode = "E1023"))
        rule.waitForIdle()
        waitText("Expenses (2)")
        assertEquals(listOf("home", "trip/{id}"), stack())
    }
}
