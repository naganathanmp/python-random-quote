package com.tareimbursement.app.sync

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.tareimbursement.app.TaApp
import com.tareimbursement.app.core.ExpenseCategory
import com.tareimbursement.app.data.AppDatabase
import com.tareimbursement.app.data.Repository
import com.tareimbursement.app.data.TravellerEntity
import com.tareimbursement.app.data.TripEntity
import com.tareimbursement.app.service.sync.CursorStore
import com.tareimbursement.app.service.sync.ServerConfig
import com.tareimbursement.app.service.sync.Session
import com.tareimbursement.app.service.sync.SessionStore
import com.tareimbursement.app.service.sync.SupabaseClient
import com.tareimbursement.app.service.sync.SyncEngine
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.time.LocalDate

/** v2.2: team edits never overwrite each other silently, and paging never skips rows. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = TaApp::class)
class SyncConflictTest {
    private lateinit var server: MockWebServer
    private val fake = FakeSupabase()
    private lateinit var ctx: Context

    inner class Phone(name: String, val person: String) {
        val db = AppDatabase.inMemory(ctx)
        val dir = File(ctx.filesDir, "cphone-$name").apply { deleteRecursively(); mkdirs() }
        val repo = Repository(db, dir)
        var stored: Session? = null
        val client = SupabaseClient({ ServerConfig(server.url("/").toString().trimEnd('/'), "anon-key-for-tests-0123456789") }, object : SessionStore {
            override fun load() = stored
            override fun save(s: Session?) { stored = s }
        })
        val cursors = object : CursorStore {
            val m = mutableMapOf<String, String>()
            override fun get(key: String) = m[key].orEmpty()
            override fun put(key: String, value: String) { m[key] = value }
            override fun clear(prefix: String) { m.keys.removeAll { it.startsWith(prefix) } }
        }
        val sync = SyncEngine(repo, client, cursors) { person }
        fun signIn(contact: String) { client.sendCode(contact); client.verifyCode(contact, "123456") }
    }

    @Before fun setUp() {
        ctx = ApplicationProvider.getApplicationContext()
        server = MockWebServer().apply { dispatcher = fake; start() }
    }

    @After fun tearDown() { server.shutdown() }

    /** Owner A and member B share one claim; returns (A, B, A's trip id, B's trip id). */
    private suspend fun team(): Triple<Phone, Phone, Pair<Long, Long>> {
        val a = Phone("a", "Asha"); val b = Phone("b", "Mira")
        a.signIn("owner@x.com")
        val tripId = a.repo.createTrip(TripEntity(title = "Pune audit", clientName = "Acme", projectCode = "P-1", location = "Pune", purpose = "Audit",
            startEpochDay = LocalDate.of(2026, 8, 3).toEpochDay(), endEpochDay = LocalDate.of(2026, 8, 5).toEpochDay()), "Asha", "E1")
        a.repo.saveTravellers(tripId, "Asha", "E1", listOf(TravellerEntity(tripId = tripId, name = "Mira", employeeCode = "E2")))
        a.sync.shareTrip(tripId)
        a.sync.invite(tripId, a.repo.travellers.forTrip(tripId).first { it.name == "Mira" }.id, "mira@x.com")
        b.signIn("mira@x.com")
        b.sync.syncAll()
        a.sync.syncAll()
        val bTrip = b.repo.trips.byUid(a.repo.trips.get(tripId)!!.uid)!!
        return Triple(a, b, tripId to bTrip.id)
    }

    @Test fun simultaneousEditsKeepTheFirstAndDescribeTheSecond() = runBlocking {
        val (a, b, ids) = team()
        val (aTrip, bTrip) = ids
        // Mira adds a bill; both phones have it.
        val m1 = b.repo.addManualExpense(bTrip, LocalDate.of(2026, 8, 4))
        b.repo.saveExpense(b.repo.expenses.get(m1)!!.copy(amount = 450.0, description = "Auto to client office", category = ExpenseCategory.LOCAL_CONVEYANCE.name, confirmed = true, modeOfTravel = "Auto"))
        b.sync.syncTrip(bTrip)
        a.sync.syncTrip(aTrip)
        val uid = b.repo.expenses.get(m1)!!.uid
        assertTrue("stamp stored after upload", b.repo.expenses.get(m1)!!.serverStamp.isNotBlank())
        assertTrue("stamp stored after download", a.repo.expenses.byUid(uid)!!.serverStamp.isNotBlank())

        // The owner corrects the amount and uploads first.
        a.repo.saveExpense(a.repo.expenses.byUid(uid)!!.copy(amount = 500.0))
        a.sync.syncTrip(aTrip)
        // Meanwhile Mira (not yet synced) changes the remarks.
        b.repo.saveExpense(b.repo.expenses.get(m1)!!.copy(description = "Auto, hotel to Acme plant"))
        b.sync.syncTrip(bTrip)

        val mine = b.repo.expenses.get(m1)!!
        assertEquals("the first upload is kept", 500.0, mine.amount!!, 0.0)
        assertEquals("Auto to client office", mine.description)
        assertFalse(mine.dirty)
        assertTrue(mine.syncNote, mine.syncNote.contains("teammate") && mine.syncNote.contains("Auto, hotel to Acme plant"))
        assertEquals(500.0, fake.tables.getValue("expenses")[uid]!!.getJSONObject("data").getDouble("amount"), 0.0)
        // The note shows up in the pre-submit check until dismissed.
        assertTrue(b.repo.validate(bTrip, emptyMap()).any { it.expenseId == m1 && it.message.contains("teammate") })
        b.repo.expenses.clearSyncNote(m1)
        assertTrue(b.repo.validate(bTrip, emptyMap()).none { it.message.contains("teammate") })

        // After the conflict Mira can edit again normally (her stamp is current).
        b.repo.saveExpense(b.repo.expenses.get(m1)!!.copy(description = "Auto, hotel to Acme plant"))
        b.sync.syncTrip(bTrip)
        a.sync.syncTrip(aTrip)
        assertEquals("Auto, hotel to Acme plant", a.repo.expenses.byUid(uid)!!.description)
        assertEquals("", b.repo.expenses.get(m1)!!.syncNote)
    }

    @Test fun rowsSharingOneTimestampAreNotSkippedAtAPageBoundary() = runBlocking {
        val (a, b, ids) = team()
        val (aTrip, bTrip) = ids
        fake.freezeClock = true
        repeat(520) { i ->
            val id = a.repo.addManualExpense(aTrip, LocalDate.of(2026, 8, 4))
            a.repo.saveExpense(a.repo.expenses.get(id)!!.copy(amount = 100.0 + i, description = "Taxi $i", category = ExpenseCategory.LOCAL_CONVEYANCE.name, modeOfTravel = "Taxi"))
        }
        a.sync.syncTrip(aTrip)
        assertEquals(520, fake.tables.getValue("expenses").size)
        assertEquals(1, fake.tables.getValue("expenses").values.map { it.getString("updated_at") }.distinct().size)
        b.sync.syncTrip(bTrip)
        assertEquals("all 520 rows arrive across two pages", 520, b.repo.expenses.forTrip(bTrip).size)
    }

    @Test fun olderServerWithoutTheConflictCheckStillSyncs() = runBlocking {
        val (a, b, ids) = team()
        val (aTrip, bTrip) = ids
        fake.conditionalSave = false
        val e = a.repo.addManualExpense(aTrip, LocalDate.of(2026, 8, 4))
        a.repo.saveExpense(a.repo.expenses.get(e)!!.copy(amount = 800.0, description = "Hotel", category = ExpenseCategory.BOARDING.name, modeOfTravel = "NA"))
        a.sync.syncTrip(aTrip)
        a.repo.saveExpense(a.repo.expenses.get(e)!!.copy(amount = 850.0))
        a.sync.syncTrip(aTrip)
        b.sync.syncTrip(bTrip)
        assertEquals(850.0, b.repo.expenses.byUid(a.repo.expenses.get(e)!!.uid)!!.amount!!, 0.0)
    }

    @Test fun keysetFilterIsEncodedAndOldCursorsStillWork() {
        assertEquals("", SyncEngine.pageFilter(""))
        assertTrue(SyncEngine.pageFilter("2026-11-25T10:00:00.1+00:00").startsWith("&updated_at=gt.2026-11-25T10%3A00%3A00.1%2B00%3A00"))
        val f = java.net.URLDecoder.decode(SyncEngine.pageFilter("2026-11-25T10:00:00.1+00:00|abc").removePrefix("&or="), "UTF-8")
        assertEquals("(updated_at.gt.\"2026-11-25T10:00:00.1+00:00\",and(updated_at.eq.\"2026-11-25T10:00:00.1+00:00\",id.gt.abc))", f)
        assertEquals(null, SyncEngine.parseRpcStamp("null"))
        assertEquals("2026-11-25T10:00:00.5+00:00", SyncEngine.parseRpcStamp("\"2026-11-25T10:00:00.5+00:00\""))
        assertTrue(SyncEngine.sameInstant("2026-11-25T10:00:00.5+00:00", "2026-11-25T10:00:00.500000+00:00"))
        assertFalse(SyncEngine.sameInstant("2026-11-25T10:00:00.5+00:00", "2026-11-25T10:00:00.6+00:00"))
    }
}
