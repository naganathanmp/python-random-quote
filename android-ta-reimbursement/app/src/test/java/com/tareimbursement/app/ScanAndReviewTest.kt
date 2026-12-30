package com.tareimbursement.app

import android.net.Uri
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.dp
import androidx.core.app.ActivityOptionsCompat
import androidx.navigation.NavHostController
import androidx.navigation.compose.rememberNavController
import androidx.test.core.app.ApplicationProvider
import com.tareimbursement.app.core.ExpenseCategory
import com.tareimbursement.app.data.AppDatabase
import com.tareimbursement.app.data.ExpenseEntity
import com.tareimbursement.app.data.Profile
import com.tareimbursement.app.data.TravellerEntity
import com.tareimbursement.app.data.TripEntity
import com.tareimbursement.app.ui.AppNav
import com.tareimbursement.app.ui.Routes
import com.tareimbursement.app.ui.TaTheme
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.LocalDate

/** v2.5: the camera closes after one photo, and the claim can show only the bills still to review. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = TaApp::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ScanAndReviewTest {
    @get:Rule val rule = createComposeRule()
    private lateinit var app: TaApp
    private lateinit var nav: NavHostController
    private val jpeg get() = javaClass.classLoader!!.getResourceAsStream("receipt_portrait.jpg")!!.readBytes()

    /** Stands in for the phone's camera: takes a photo for the first [photos] launches, then Back is pressed. */
    private inner class FakeCamera(val photos: Int) : ActivityResultRegistryOwner {
        var launches = 0
        override val activityResultRegistry = object : ActivityResultRegistry() {
            override fun <I, O> onLaunch(requestCode: Int, contract: ActivityResultContract<I, O>, input: I, options: ActivityOptionsCompat?) {
                check(contract is ActivityResultContracts.TakePicture)
                launches++
                val taken = launches <= photos
                if (taken) app.contentResolver.openOutputStream(input as Uri)!!.use { it.write(jpeg) }
                dispatchResult(requestCode, taken)
            }
        }
    }

    @Before fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        // FileProvider remembers its folders in a static map; each Robolectric test has new ones.
        androidx.core.content.FileProvider::class.java.getDeclaredField("sCache").apply { isAccessible = true }.let { (it.get(null) as MutableMap<*, *>).clear() }
        app.getSharedPreferences("ta_prefs", 0).edit().clear().commit()
        app.container = AppContainer(app, AppDatabase.inMemory(app), FakeExtractor(), FakeRenderer(jpeg))
        app.container.prefs.saveProfile(Profile(name = "Test User", employeeCode = "E1"))
    }

    private fun claim() = runBlocking {
        app.container.repo.createTrip(TripEntity(title = "Scan Audit", clientName = "Acme", projectCode = "S1", location = "Pune", purpose = "Audit",
            startEpochDay = LocalDate.of(2026, 3, 24).toEpochDay(), endEpochDay = LocalDate.of(2026, 3, 28).toEpochDay()))
    }

    private fun bill(trip: Long, day: Int, vendor: String, confirmed: Boolean) = runBlocking {
        app.container.repo.expenses.insert(ExpenseEntity(tripId = trip, dateEpochDay = LocalDate.of(2026, 3, day).toEpochDay(), amount = day * 10.0, vendor = vendor,
            category = if (confirmed) ExpenseCategory.LOCAL_CONVEYANCE.name else null, confirmed = confirmed))
    }

    private fun waitText(text: String) = rule.waitUntil(15_000) { rule.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty() }
    private fun shown(text: String) = rule.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()
    private fun bills(trip: Long) = runBlocking { app.container.repo.expenses.forTrip(trip) }

    private fun open(trip: Long, camera: FakeCamera, until: String = "Scan bill") {
        rule.setContent {
            CompositionLocalProvider(LocalActivityResultRegistryOwner provides camera) { TaTheme { nav = rememberNavController(); AppNav(nav) } }
        }
        rule.waitForIdle()
        rule.runOnUiThread { nav.navigate(Routes.trip(trip)) }
        waitText(until)
    }

    @Test fun cameraClosesAfterOnePhoto() {
        // An install upgraded from 2.1 to 2.4 carries the old saved "on", which nobody chose.
        app.getSharedPreferences("ta_prefs", 0).edit().putBoolean("ui_batch_scan", true).commit()
        app.container = AppContainer(app, AppDatabase.inMemory(app), FakeExtractor(), FakeRenderer(jpeg))
        assertFalse(app.container.prefs.ui.value.batchScan)
        val trip = claim(); val camera = FakeCamera(photos = 5)
        open(trip, camera)
        rule.onNodeWithText("Scan bill").performClick()
        waitText("Bill captured")
        rule.waitForIdle()
        assertEquals(1, camera.launches)
        assertEquals(1, bills(trip).size)
    }

    @Test fun batchScanningStillWorksWhenSwitchedOn() {
        app.container.prefs.updateUi { it.copy(batchScan = true) }
        val trip = claim(); val camera = FakeCamera(photos = 2)
        open(trip, camera)
        rule.onNodeWithText("Scan bill").performClick()
        rule.waitUntil(15_000) { rule.waitForIdle(); bills(trip).size == 2 }
        assertEquals(3, camera.launches)       // two photos, then Back
    }

    @Test fun reviewFilterShowsOnlyBillsToReview() {
        val trip = claim()
        bill(trip, 24, "Checked Cab", true); val a = bill(trip, 25, "Unchecked Cafe", false); val b = bill(trip, 26, "Unchecked Hotel", false)
        open(trip, FakeCamera(0))
        waitText("2 to review")
        rule.onNodeWithText("2 to review").assertHeightIsAtLeast(32.dp).performClick()
        rule.waitForIdle()
        rule.onNodeWithText("2 to review").assertIsSelected()
        assertEquals(listOf(true, true, false), listOf("Unchecked Cafe", "Unchecked Hotel", "Checked Cab").map(::shown))

        // Opening a bill and coming back keeps the filter.
        rule.onNodeWithText("Unchecked Cafe").performClick()
        waitText("Review bill")
        rule.runOnUiThread { nav.popBackStack() }
        waitText("Show all (3)")
        rule.onNodeWithText("2 to review").assertIsSelected()

        // The count follows each confirmation; at zero the screen says so instead of going blank.
        runBlocking { app.container.repo.expenses.get(a)!!.let { app.container.repo.saveExpense(it.copy(confirmed = true)) } }
        waitText("1 to review")
        assertFalse(shown("Unchecked Cafe"))
        runBlocking { app.container.repo.expenses.get(b)!!.let { app.container.repo.saveExpense(it.copy(confirmed = true)) } }
        waitText("All bills reviewed")

        rule.onNodeWithText("Show all (3)").performClick()
        rule.waitForIdle()
        rule.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("Checked Cab"))
        assertFalse(shown("0 to review"))
    }

    /** v2.7.1: one team member's bills with their sub-total, alone and together with "to review". */
    @Test fun teamMemberFilterShowsTheirBillsAndSubTotal() {
        val repo = app.container.repo
        val trip = claim()
        runBlocking {
            repo.saveTravellers(trip, "Test User", "E1", listOf(TravellerEntity(tripId = trip, name = "Anita Rao")))
            repo.travellers.forTrip(trip).forEach { repo.travellers.update(it.copy(userUid = if (it.isSelf) "u-me" else "u-anita")) }
        }
        fun by(id: Long, name: String, uid: String) = runBlocking { repo.expenses.update(repo.expenses.get(id)!!.copy(addedBy = name, addedByUid = uid)) }
        by(bill(trip, 24, "My Cab", true), "Test User", "u-me")
        by(bill(trip, 25, "Anita Cafe", false), "Anita Rao", "u-anita")
        by(bill(trip, 26, "Anita Hotel", true), "Anita Rao", "u-anita")
        open(trip, FakeCamera(0), until = "Team member")
        rule.onNodeWithText("Team member").assertHeightIsAtLeast(32.dp).performClick()
        waitText("2 bills · ₹510.00")
        assertEquals(true, shown("3 bills · ₹750.00")) // Everyone
        rule.onNodeWithText("2 bills · ₹510.00").performClick()
        waitText("Bills added by Anita Rao")
        assertEquals(true, shown("₹510.00"))
        rule.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("Anita Hotel"))
        assertFalse(shown("My Cab"))

        rule.onNodeWithText("1 to review").performClick()
        rule.waitForIdle()
        assertEquals(listOf(true, false, false), listOf("Anita Cafe", "Anita Hotel", "My Cab").map(::shown))
        rule.onNodeWithText("Show all (3)").performClick()
        rule.waitForIdle()
        rule.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("My Cab"))
    }

    @Test fun noTeamMemberFilterWhenOnePersonAddedEverything() {
        val trip = claim(); bill(trip, 24, "My Cab", false)
        open(trip, FakeCamera(0))
        waitText("1 to review")
        assertFalse(shown("Team member"))
    }
}
