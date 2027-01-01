package com.tareimbursement.app

import android.app.Activity
import android.content.ComponentName
import android.content.Intent
import android.content.IntentFilter
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResult
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.core.app.ActivityOptionsCompat
import androidx.navigation.NavHostController
import androidx.navigation.compose.rememberNavController
import androidx.test.core.app.ApplicationProvider
import com.tareimbursement.app.data.AppDatabase
import com.tareimbursement.app.data.Profile
import com.tareimbursement.app.data.SplitEntry
import com.tareimbursement.app.ui.AppNav
import com.tareimbursement.app.ui.Routes
import com.tareimbursement.app.ui.TaTheme
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** v2.6: switching Personal splits on, adding an expense, and paying with one tap through a stand-in UPI app. */
@RunWith(RobolectricTestRunner::class)
// A plain dialog with a text box never settles in Robolectric at 411 dp wide, so this uses a narrow, tall phone.
@Config(sdk = [34], application = TaApp::class, qualifiers = "w320dp-h891dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SplitScreensTest {
    @get:Rule val rule = createComposeRule()
    private lateinit var app: TaApp
    private lateinit var nav: NavHostController

    /** Stands in for PhonePe: remembers what it was asked to pay and answers with [reply]. */
    private class FakeUpi(var reply: String?) : ActivityResultRegistryOwner {
        val asked = mutableListOf<Intent>()
        override val activityResultRegistry = object : ActivityResultRegistry() {
            override fun <I, O> onLaunch(requestCode: Int, contract: ActivityResultContract<I, O>, input: I, options: ActivityOptionsCompat?) {
                asked += input as Intent
                dispatchResult(requestCode, ActivityResult(if (reply == null) Activity.RESULT_CANCELED else Activity.RESULT_OK, reply?.let { Intent().putExtra("response", it) }))
            }
        }
    }

    @Before fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        app.getSharedPreferences("ta_prefs", 0).edit().clear().commit()
        app.container = AppContainer(app, AppDatabase.inMemory(app), FakeExtractor(), FakeRenderer(ByteArray(0)))
        app.container.prefs.saveProfile(Profile(name = "Asha", employeeCode = "E1"))
    }

    private fun installPhonePe() {
        val pm = shadowOf(app.packageManager); val c = ComponentName("com.phonepe.app", "com.phonepe.app.Pay")
        pm.addActivityIfNotPresent(c)
        pm.addIntentFilterForActivity(c, IntentFilter(Intent.ACTION_VIEW).apply { addDataScheme("upi"); addDataAuthority("pay", null); addCategory(Intent.CATEGORY_DEFAULT) })
        pm.getInternalMutablePackageInfo("com.phonepe.app").applicationInfo!!.nonLocalizedLabel = "PhonePe"
    }

    /** Asha owes Ravi ₹450.50. */
    private fun debt(upi: String = "ravi@ybl"): Long = runBlocking {
        app.container.prefs.updateUi { it.copy(splits = true, splitsTourSeen = true, splitsNoticeSeen = true) }
        val r = app.container.splits
        val g = r.createGroup("Goa", listOf("Ravi" to ""))
        val ravi = r.dao.members(g).first { !it.isSelf }.also { r.dao.update(it.copy(upiId = upi)) }; val me = r.dao.members(g).first { it.isSelf }
        r.saveExpense(SplitEntry(groupId = g, title = "Dinner", paise = 901_00, payers = SplitEntry.json(mapOf(ravi.uid to 901_00L)), shares = SplitEntry.json(mapOf(ravi.uid to 450_50L, me.uid to 450_50L))))
        g
    }

    private fun has(t: String) = rule.onAllNodesWithText(t, substring = true).fetchSemanticsNodes().isNotEmpty()
    private fun waitText(t: String) { rule.waitUntil(15_000) { has(t) }; rule.waitForIdle() }
    private fun waitFor(f: () -> Boolean) { rule.waitUntil(15_000) { rule.waitForIdle(); f() } }
    private fun payments(g: Long) = runBlocking { app.container.splits.dao.entries(g).filter { it.kind == SplitEntry.PAYMENT } }

    private fun open(route: String?, upi: FakeUpi = FakeUpi(null)) {
        rule.setContent { CompositionLocalProvider(LocalActivityResultRegistryOwner provides upi) { TaTheme { nav = rememberNavController(); AppNav(nav) } } }
        rule.waitForIdle()
        if (route != null) rule.runOnUiThread { nav.navigate(route) }
    }

    @Test fun switchAddsTheTabTheTourAndTheNotice() {
        open(null); waitText("Settings")
        assertTrue(!has("Splits"))
        rule.onNodeWithText("Settings").performClick(); waitText("Appearance")
        rule.onNode(hasScrollToIndexAction()).performScrollToNode(hasContentDescription("Personal splits"))
        rule.onNodeWithContentDescription("Personal splits").performClick()
        waitText("1 of 4")
        repeat(3) { rule.onNodeWithText("Next").performClick() }
        rule.onNodeWithText("Done").performClick()
        waitText("Personal splits is on.")
        rule.onNodeWithText("Splits").performClick(); waitText("No groups yet")
        rule.onNodeWithText("Got it").performClick(); rule.waitForIdle()
        assertTrue(!has("Personal splits is on."))
        rule.runOnUiThread { app.container.prefs.updateUi { it.copy(splits = false) } }
        waitFor { !has("Splits") && !has("No groups yet") }
    }

    @Test fun groupAndExpenseCanBeAdded() {
        app.container.prefs.updateUi { it.copy(splits = true, splitsTourSeen = true, splitsNoticeSeen = true) }
        open(null); waitText("Settings")
        rule.onNodeWithText("Splits").performClick(); waitText("No groups yet")
        rule.onNodeWithText("New group").performClick(); waitText("Group name")
        rule.onNodeWithText("Group name").performTextInput("Goa")
        rule.onNodeWithText("Add a person").performTextInput("Ravi")
        rule.onNodeWithContentDescription("Add person").performClick(); rule.waitForIdle()
        rule.onNodeWithText("Add a person").performTextInput("Mina")          // typed but not added still counts
        rule.onNodeWithText("Create group").performClick()
        waitText("Add your first expense.")
        rule.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("Add expense"))
        rule.onNodeWithText("Add expense").performClick(); waitText("What was it for?")
        rule.onNodeWithText("What was it for?").performTextInput("Taxi")
        rule.onNodeWithText("Amount").performTextInput("100")
        rule.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("Save"))
        rule.onNodeWithText("Save").performClick()
        waitFor { runBlocking { app.container.splits.dao.entries(1).size } == 1 }
        val e = runBlocking { app.container.splits.dao.entries(1).single() }
        assertEquals(listOf(3334L, 3333L, 3333L), e.owed.values.sortedDescending())
        waitText("owes you")
    }

    @Test fun oneTapPaysWithTheAppUsedLastTime() {
        installPhonePe(); val g = debt(); val upi = FakeUpi("txnId=T1&responseCode=00&Status=SUCCESS&ApprovalRefNo=412345")
        open(Routes.split(g), upi); waitText("You owe Ravi")
        rule.onNodeWithText("Pay ₹450.50 with PhonePe").performClick()
        waitFor { payments(g).isNotEmpty() }
        val i = upi.asked.single()
        assertEquals("com.phonepe.app", i.`package`)
        assertEquals("upi://pay?pa=ravi@ybl&pn=Ravi&am=450.50&cu=INR&tn=Goa", i.dataString)
        val p = payments(g).single()
        assertEquals("UPI 412345", p.ref); assertEquals(SplitEntry.CONFIRMED, p.status); assertEquals(450_50L, p.paise)
        waitText("Nobody owes anything.")
    }

    @Test fun failedPaymentRecordsNothingAndOffersAnotherWay() {
        installPhonePe(); val g = debt()
        open(Routes.split(g), FakeUpi("Status=FAILURE&responseCode=ZM")); waitText("You owe Ravi")
        rule.onNodeWithText("Pay ₹450.50 with PhonePe").performClick()
        waitText("The payment didn't go through"); assertTrue(payments(g).isEmpty())
        rule.onNodeWithText("Copy UPI ID and open app").assertExists()
        rule.onAllNodesWithText("Other ways").let { n -> n[n.fetchSemanticsNodes().lastIndex].performClick() }
        waitText("I paid in cash")
        rule.onNodeWithText("I paid in cash").performScrollTo().performClick()
        waitFor { payments(g).singleOrNull()?.ref == "Cash" }
    }

    @Test fun silentUpiAppMeansThePersonIsAsked() {
        installPhonePe(); val g = debt()
        open(Routes.split(g), FakeUpi(null)); waitText("You owe Ravi")
        rule.onNodeWithText("Pay ₹450.50 with PhonePe").performClick()
        waitText("Did the payment go through?"); assertTrue(payments(g).isEmpty())
        rule.onNodeWithText("No").performClick(); rule.waitForIdle(); assertTrue(payments(g).isEmpty())
        rule.onNodeWithText("Pay ₹450.50 with PhonePe").performClick()
        waitText("Did the payment go through?")
        rule.onNodeWithText("Yes, paid").performClick()
        waitFor { payments(g).size == 1 }
    }

    @Test fun noUpiAppOrIdAsksForWhatIsMissing() {
        val g = debt(upi = "")
        open(Routes.split(g)); waitText("You owe Ravi")
        rule.onNodeWithText("Pay ₹450.50").performClick()
        waitText("Ravi's UPI ID"); assertTrue(has("No UPI app was found")); assertTrue(has("I already paid another way"))
    }

    private fun scrollTo(t: String) { rule.onNode(hasScrollToIndexAction()).performScrollToNode(hasText(t)); rule.waitForIdle() }

    @Test fun expenseOpensWithDetailsAndComments() {
        val g = debt(); open(Routes.split(g)); waitText("You owe Ravi"); assertTrue(has("Only on this phone")); assertTrue("who owes whom and Pay are on the first screen", has("Pay ₹450.50"))
        scrollTo("Dinner"); rule.onNodeWithText("Dinner").performClick(); waitText("Split equally")
        scrollTo("Write a comment"); rule.onNodeWithText("Write a comment").performTextInput("With tip?")
        scrollTo("Add comment"); rule.onNodeWithText("Add comment").performClick()
        waitFor { runBlocking { app.container.splits.dao.entries(g).any { it.kind == SplitEntry.COMMENT && it.note == "With tip?" } } }
        rule.onNodeWithContentDescription("Delete expense").performClick(); waitText("Delete this expense?")
        rule.onNodeWithText("Delete").performClick()
        waitText("Add your first expense.")
    }

    @Test fun anyPaymentCanBeWrittenDown() {
        val g = debt(); open(Routes.split(g)); waitText("You owe Ravi")
        scrollTo("Record payment"); rule.onNodeWithText("Record payment").performClick(); waitText("it doesn't send any money")
        rule.onNodeWithContentDescription("Paid by Ravi").performScrollTo().performClick(); rule.waitForIdle()   // turns the direction round
        rule.onNodeWithContentDescription("Paid by You").performScrollTo().performClick(); rule.waitForIdle()
        rule.onNodeWithText("Bank transfer").performScrollTo().performClick()
        rule.onNodeWithText("Record").performClick()
        waitFor { payments(g).singleOrNull()?.let { it.ref == "Bank transfer" && it.paise == 450_50L } == true }
        val me = runBlocking { app.container.splits.dao.members(g).first { it.isSelf }.uid }
        assertEquals(me, payments(g).single().from); waitText("All settled")
    }

    @Test fun adjustedForeignExpenseIsSavedAndReopensAsTyped() {
        val g = debt(); open(Routes.splitExpense(g, 0)); waitText("What was it for?")
        rule.onNodeWithText("What was it for?").performTextInput("Boat")
        rule.onNodeWithText("Amount").performTextInput("10")
        rule.onNodeWithText("INR – Indian Rupee").performScrollTo().performClick(); waitText("USD – US Dollar")
        rule.onNodeWithText("USD – US Dollar").performClick(); waitText("Rupees for 1 USD")
        rule.onNodeWithText("Rupees for 1 USD").performTextInput("80"); waitText("= ₹800")
        scrollTo("How is it split?"); rule.onNodeWithText("Adjust").performScrollTo().performClick(); waitText("Type only what someone owes on top")
        rule.onNodeWithContentDescription("Adjust: Ravi").performScrollTo().performTextInput("100"); waitText("You get back ₹450")
        scrollTo("Save"); rule.onNodeWithText("Save").performClick()
        fun boat() = runBlocking { app.container.splits.dao.entries(g).firstOrNull { it.title == "Boat" } }
        waitFor { boat() != null }
        val e = boat()!!; assertEquals(800_00L, e.paise); assertEquals("USD", e.currency); assertEquals(setOf(450_00L, 350_00L), e.owed.values.toSet())
        rule.runOnUiThread { nav.navigate(Routes.splitExpense(g, e.id)) }; waitText("Edit expense")
        scrollTo("Save"); rule.onNodeWithText("Save").performClick(); rule.waitForIdle()
        waitFor { boat()!!.log.contains("edited this") }
        assertEquals(e.owed, boat()!!.owed); assertEquals(e.weights, boat()!!.weights); assertEquals("10", boat()!!.foreignAmount)
    }

    @Test fun overviewShowsEachPersonAcrossGroups() {
        val g = debt(); runBlocking {
            val r = app.container.splits; val h = r.createGroup("Flat", listOf("ravi " to "")); val m = r.dao.members(h); val me = m.first { it.isSelf }.uid; val ravi = m.first { !it.isSelf }.uid
            r.saveExpense(SplitEntry(groupId = h, title = "Rent", paise = 1000_00, payers = SplitEntry.json(mapOf(me to 1000_00L)), shares = SplitEntry.json(mapOf(ravi to 1000_00L))))
        }
        open(null); waitText("Splits"); rule.onNodeWithText("Splits").performClick(); waitText("Between you and others")
        assertTrue(has("₹549.50")); assertTrue(has("Nobody else can see your groups yet"))
        rule.onNodeWithText("Flat, Goa").performClick(); waitText("Goa: you owe ₹450.50")
        rule.onNodeWithText("Goa: you owe ₹450.50").performClick(); waitText("You owe Ravi"); assertTrue(g > 0)
    }

    @Test fun controlsAreNamedAndLargeEnough() {
        installPhonePe(); val g = debt(); val problems = mutableListOf<String>()
        fun audit(screen: String) {
            val root = rule.onRoot().fetchSemanticsNode(); val min = 47.5f * root.layoutInfo.density.density
            fun all(n: SemanticsNode): List<SemanticsNode> = listOf(n) + n.children.flatMap { all(it) }
            for (n in all(root)) {
                if (n.config.getOrNull(SemanticsActions.OnClick) == null || n.config.getOrNull(SemanticsProperties.Disabled) != null) continue
                val label = all(n).flatMap { k -> k.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() + k.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } }.joinToString(" ")
                if (label.isBlank()) problems += "$screen: unnamed control at ${n.boundsInRoot}"
                val v = n.boundsInRoot; val t = n.touchBoundsInRoot
                if (v.width < n.size.width - 1 || v.height < n.size.height - 1) continue
                if (n.size.width + maxOf(0f, t.width - v.width) < min || n.size.height + maxOf(0f, t.height - v.height) < min) problems += "$screen: '$label' too small"
            }
        }
        open(Routes.split(g)); waitText("You owe Ravi"); audit("Group")
        rule.runOnUiThread { nav.navigate(Routes.splitPeople(g)) }; waitText("Not invited"); audit("Group settings")
        rule.runOnUiThread { nav.navigate(Routes.splitExpense(g, 0)) }; waitText("What was it for?"); audit("Expense")
        rule.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("Save")); rule.waitForIdle(); audit("Expense, end")
        rule.runOnUiThread { nav.navigate(Routes.splitEntry(g, 1)) }; waitText("Write a comment"); audit("Details")
        rule.runOnUiThread { nav.navigate(Routes.splitTrends(g)) }; waitText("By category"); audit("Trends")
        assertTrue(problems.joinToString("\n"), problems.isEmpty())
    }
}
