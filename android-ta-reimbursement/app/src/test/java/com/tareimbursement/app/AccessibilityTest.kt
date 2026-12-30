package com.tareimbursement.app

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.dp
import androidx.navigation.compose.rememberNavController
import androidx.test.core.app.ApplicationProvider
import com.tareimbursement.app.data.AppDatabase
import com.tareimbursement.app.data.ExpenseEntity
import com.tareimbursement.app.data.Profile
import com.tareimbursement.app.data.TripEntity
import com.tareimbursement.app.ui.AppNav
import com.tareimbursement.app.ui.LockScreen
import com.tareimbursement.app.ui.TaTheme
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.LocalDate

/**
 * Accessibility checks on the main screens (WCAG 2.2 / Android accessibility guidelines):
 * every control a person can tap has a name a screen reader can say, and a touch area of at
 * least 48 × 48 dp.
 */
@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = TaApp::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AccessibilityTest {
    @get:Rule val rule = createComposeRule()
    private lateinit var app: TaApp

    @Before fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        app.getSharedPreferences("ta_prefs", 0).edit().clear().commit()
        app.container = AppContainer(app, AppDatabase.inMemory(app), FakeExtractor(), FakeRenderer(ByteArray(0)))
        val c = app.container
        c.prefs.saveProfile(Profile(name = "Ravi Kumar", employeeCode = "E1023"))
        runBlocking {
            val t = c.repo.createTrip(TripEntity(title = "A11y Audit", clientName = "Acme", projectCode = "A1", location = "Pune", purpose = "Audit",
                startEpochDay = LocalDate.of(2026, 3, 24).toEpochDay(), endEpochDay = LocalDate.of(2026, 3, 28).toEpochDay()))
            c.repo.expenses.insert(ExpenseEntity(tripId = t, dateEpochDay = LocalDate.of(2026, 3, 25).toEpochDay(), amount = 100.0, vendor = "First Cafe"))
        }
    }

    private fun waitText(text: String) = rule.waitUntil(30_000) { rule.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty() }

    private fun SemanticsNode.all(): List<SemanticsNode> = listOf(this) + children.flatMap { it.all() }

    /** Problems on the current screen, as "label: issue". */
    private fun audit(screen: String): List<String> {
        val problems = mutableListOf<String>()
        val root = rule.onRoot().fetchSemanticsNode()
        val density = root.layoutInfo.density
        val min = with(density) { 47.5.dp.toPx() }
        for (n in root.all()) {
            val c = n.config
            val clickable = c.getOrNull(SemanticsActions.OnClick) != null
            if (!clickable || c.getOrNull(SemanticsProperties.Disabled) != null) continue
            val label = (c.getOrNull(SemanticsProperties.ContentDescription).orEmpty() + c.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } +
                c.getOrNull(SemanticsProperties.EditableText)?.text.orEmpty()).joinToString(" ").trim()
                .ifBlank { n.all().flatMap { k -> k.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } + k.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() }.joinToString(" ").trim() }
            if (label.isBlank()) problems += "$screen: unnamed control at ${n.boundsInRoot} ${c.toString().take(300)} / children: ${n.children.map { it.config.toString().take(120) }}"
            // Size of the control itself (not the part left visible when it is scrolled half away),
            // grown by Compose's minimum touch-target padding when there is any.
            val t = n.touchBoundsInRoot; val v = n.boundsInRoot
            // Partly scrolled out of view (vertically or in a sideways list): can't be judged here.
            if (v.width < n.size.width - 1 || v.height < n.size.height - 1) continue
            val w = n.size.width + maxOf(0f, t.width - v.width); val h = n.size.height + maxOf(0f, t.height - v.height)
            if (w < min || h < min) problems += "$screen: '$label' touch area ${w.toInt()}×${h.toInt()} px (< 48 dp)"
        }
        return problems
    }

    @Test fun mainScreensHaveNamedControlsWithLargeEnoughTouchAreas() {
        rule.setContent { TaTheme { AppNav(rememberNavController()) } }
        val problems = mutableListOf<String>()
        waitText("A11y Audit"); rule.waitForIdle()
        problems += audit("Claims")
        rule.onNodeWithText("A11y Audit").performClick()
        waitText("Total claimed"); rule.waitForIdle()
        problems += audit("Claim")
        rule.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("First Cafe"))
        rule.onNodeWithText("First Cafe").performClick()
        waitText("Bill & supporting documents"); rule.waitForIdle()
        problems += audit("Bill")
        assertTrue(problems.joinToString("\n"), problems.isEmpty())
    }

    @Test fun settingsScreenControlsAreNamed() {
        rule.setContent { TaTheme { AppNav(rememberNavController()) } }
        waitText("A11y Audit")
        rule.onNodeWithText("Settings").performClick()
        waitText("Appearance"); rule.waitForIdle()
        val problems = audit("Settings")
        assertTrue(problems.joinToString("\n"), problems.isEmpty())
    }

    @Test fun lockScreenIsReadable() {
        rule.setContent { TaTheme { LockScreen { } } }
        waitText("TA Reimburse is locked")
        val problems = audit("Lock")
        assertTrue(problems.joinToString("\n"), problems.isEmpty())
        rule.onNodeWithText("Unlock").performClick()
    }
}
