package com.tareimbursement.app

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.tareimbursement.app.core.EmployeeInfo
import com.tareimbursement.app.core.ExpenseCategory
import com.tareimbursement.app.core.InsightPeriod
import com.tareimbursement.app.core.InsightsEngine
import com.tareimbursement.app.core.xlsx.TaStatementWorkbook
import com.tareimbursement.app.data.AppDatabase
import com.tareimbursement.app.data.BillAdders
import com.tareimbursement.app.data.BillingEntity
import com.tareimbursement.app.data.ExpenseEntity
import com.tareimbursement.app.data.Repository
import com.tareimbursement.app.data.SplitMode
import com.tareimbursement.app.data.TravellerEntity
import com.tareimbursement.app.data.TripEntity
import com.tareimbursement.app.service.ExportManager
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.w3c.dom.Element
import java.io.ByteArrayOutputStream
import java.time.LocalDate
import java.util.zip.ZipInputStream
import javax.xml.parsers.DocumentBuilderFactory

/** v2.7.1: who added each bill, in the Excel statement, the team member filter and Insights. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = TaApp::class)
class BillAdderTest {
    private lateinit var db: AppDatabase
    private lateinit var repo: Repository
    private val employee = EmployeeInfo("Ravi Kumar", "E1", "", "", "", "Test & Co", "")
    private val day = LocalDate.of(2026, 3, 25)

    @Before fun setUp() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        db = AppDatabase.inMemory(ctx); repo = Repository(db, ctx.filesDir)
        repo.whoAmI = { "Ravi Kumar" to "u-ravi" }
    }
    @After fun tearDown() = db.close()

    private fun trip(shared: Boolean = true, code: String = "A1") = runBlocking {
        val id = repo.createTrip(TripEntity(title = "Audit $code", clientName = "Acme", projectCode = code, location = "Delhi", purpose = "Audit",
            startEpochDay = day.toEpochDay(), endEpochDay = day.plusDays(3).toEpochDay(), shared = shared, ownerUid = if (shared) "u-ravi" else "", myRole = "OWNER"), "Ravi Kumar", "E1")
        if (shared) {
            repo.travellers.update(repo.travellers.forTrip(id).first().copy(userUid = "u-ravi"))
            repo.travellers.insert(TravellerEntity(tripId = id, name = "Anita Rao", userUid = "u-anita", inviteStatus = "JOINED", sortOrder = 1))
        }
        id
    }

    private fun bill(trip: Long, amount: Double, by: String, uid: String, entity: Long? = null) = runBlocking {
        repo.expenses.insert(ExpenseEntity(tripId = trip, dateEpochDay = day.toEpochDay(), amount = amount, vendor = "Uber", description = "Uber", category = ExpenseCategory.LOCAL_CONVEYANCE.name,
            confirmed = true, addedBy = by, addedByUid = uid, entityId = entity, entityLocked = entity != null, createdAt = amount.toLong()))
    }

    /** Cell text of the Annexure sheet, by reference ("J6"). */
    private fun annexure(trip: Long): Map<String, String> = runBlocking {
        val bos = ByteArrayOutputStream()
        TaStatementWorkbook.write(ExportManager(repo, FakeRenderer(ByteArray(0))).prepare(trip, employee).data, bos)
        val files = HashMap<String, ByteArray>()
        ZipInputStream(bos.toByteArray().inputStream()).use { z -> while (true) { val e = z.nextEntry ?: break; files[e.name] = z.readBytes() } }
        fun doc(n: String) = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(files.getValue(n).inputStream())
        val shared = files["xl/sharedStrings.xml"]?.let { doc("xl/sharedStrings.xml").getElementsByTagName("si").let { l -> (0 until l.length).map { i -> l.item(i).textContent } } }.orEmpty()
        val cells = doc("xl/worksheets/sheet2.xml").getElementsByTagName("c")
        (0 until cells.length).map { cells.item(it) as Element }.associate { c ->
            c.getAttribute("r") to if (c.getAttribute("t") == "s") shared[c.textContent.trim().toInt()] else c.textContent
        }
    }

    @Test fun excelNamesTheUploaderInTheLastColumn() {
        val t = trip()
        bill(t, 100.0, "Ravi Kumar", "u-ravi"); bill(t, 200.0, "Anita Rao", "u-anita")
        val x = annexure(t)
        assertEquals("File Name", x["H5"]); assertEquals("Bill uploaded by", x["I5"])
        assertEquals(listOf("Ravi Kumar", "Anita Rao"), listOf(x["I6"], x["I7"]))
        assertTrue(x.keys.none { it.startsWith("J") })
    }

    @Test fun uploaderStaysLastWhenTheClaimIsSplitByClient() {
        val t = trip()
        val (a, b) = runBlocking {
            repo.saveEntities(t, SplitMode.MANUAL, listOf(BillingEntity(tripId = t, name = "Acme India"), BillingEntity(tripId = t, name = "Acme Gulf")))
            repo.entities.forTrip(t).map { it.id }
        }
        bill(t, 100.0, "Ravi Kumar", "u-ravi", a); bill(t, 200.0, "Anita Rao", "u-anita", b)
        val x = annexure(t)
        assertEquals("Billed to (Client Entity)", x["I5"]); assertEquals("Bill uploaded by", x["J5"])
        assertEquals("Acme Gulf", x["I7"]); assertEquals("Anita Rao", x["J7"])
    }

    @Test fun entriesWithoutABillRecordWhoAddedThem() = runBlocking {
        val t = trip()
        listOf(repo.addManualExpense(t, day), repo.addMileageExpense(t, day, 10.0)).forEach {
            val e = repo.expenses.get(it)!!
            assertEquals("Ravi Kumar" to "u-ravi", e.addedBy to e.addedByUid)
        }
    }

    @Test fun olderBillsWithoutANameGoToTheRightPerson() = runBlocking {
        val people = repo.travellers.forTrip(trip())
        val onAnitasPhone = people.map { it.copy(isSelf = it.userUid == "u-anita") }
        val team = BillAdders(onAnitasPhone, "u-ravi", shared = true)
        assertEquals("Ravi Kumar", team.of("", "").name)                       // the owner, not the phone's user
        assertEquals("Anita Rao", team.of("Old Spelling", "u-anita").name)     // current name on the claim
        assertEquals("Ravi Kumar", team.of("ravi kumar ", "").name)            // added before signing in
        assertEquals("Sam Joseph", team.of("Sam Joseph", "u-gone").name)       // left the team
        assertEquals("Ravi Kumar", BillAdders(emptyList(), fallbackName = "Ravi Kumar").of("", "").name)
    }

    @Test fun insightsAddUpSpendAndBillsPerMemberAcrossClaims() = runBlocking {
        val t1 = trip(); val solo = trip(shared = false, code = "B1")
        bill(t1, 100.0, "Ravi Kumar", "u-ravi"); bill(t1, 200.0, "Anita Rao", "u-anita"); bill(t1, 300.0, "Anita R", "u-anita")
        bill(solo, 50.0, "", "")
        val (ts, es) = repo.insightData()
        val m = InsightsEngine.compute(ts, es, InsightPeriod.ALL, LocalDate.of(2026, 11, 22)).members
        assertEquals(listOf(Triple("Anita Rao", 500.0, 2), Triple("Ravi Kumar", 150.0, 2)), m.map { Triple(it.name, it.total, it.count) })
        assertEquals(1.0, m.sumOf { it.share }, 1e-9)
    }
}
