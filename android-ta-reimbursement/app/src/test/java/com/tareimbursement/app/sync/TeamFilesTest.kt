package com.tareimbursement.app.sync

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.tareimbursement.app.TaApp
import com.tareimbursement.app.core.ExpenseCategory
import com.tareimbursement.app.data.AppDatabase
import com.tareimbursement.app.data.AttachmentEntity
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
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.time.LocalDate

/** Every supporting file must reach every phone of the team, whatever happened to other bills (v2.4). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = TaApp::class)
class TeamFilesTest {
    private lateinit var server: MockWebServer
    private val fake = FakeSupabase()
    private lateinit var ctx: Context

    inner class Phone(name: String, val person: String, var saveAll: Boolean = false) {
        var clock = 1_000_000_000L
        val dir = File(ctx.filesDir, "tf-$name").apply { deleteRecursively(); mkdirs() }
        val repo = Repository(AppDatabase.inMemory(ctx), dir)
        private var stored: Session? = null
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
        val sync = SyncEngine(repo, client, cursors, { saveAll }, { clock }) { person }
        fun signIn(contact: String) { client.sendCode(contact); client.verifyCode(contact, "123456") }

        /** Adds a bill with one file; returns the bill's global id. */
        suspend fun addBill(trip: Long, amount: Double, seed: Int): String {
            val id = repo.addManualExpense(trip, LocalDate.of(2026, 12, 2))
            repo.saveExpense(repo.expenses.get(id)!!.copy(amount = amount, description = "Bill $seed", category = ExpenseCategory.BOARDING.name, modeOfTravel = "NA", noBill = false, confirmed = true))
            val f = File(repo.attachmentDir(trip), "b$seed.jpg").apply { writeBytes(content(seed)) }
            repo.attachments.insert(repo.touchA(AttachmentEntity(expenseId = id, tripId = trip, storedPath = f.relativeTo(dir).path, originalName = "b$seed.jpg",
                mimeType = "image/jpeg", kind = "IMAGE", isPrimary = true, sizeBytes = f.length())))
            return repo.expenses.get(id)!!.uid
        }

        suspend fun fileFor(billUid: String): File? {
            val e = repo.expenses.byUid(billUid) ?: return null
            return repo.attachments.forExpense(e.id).singleOrNull()?.let { repo.fileOf(it) }
        }
    }

    private fun content(seed: Int) = ByteArray(2000) { ((it * 7 + seed) % 251).toByte() }

    private suspend fun team(): Triple<Phone, Phone, Long> {
        val a = Phone("a", "Asha"); val b = Phone("b", "Mira")
        a.signIn("owner@x.com")
        val trip = a.repo.createTrip(TripEntity(title = "Audit", clientName = "Client", projectCode = "P-1", location = "Hosur", purpose = "Audit",
            startEpochDay = LocalDate.of(2026, 12, 1).toEpochDay(), endEpochDay = LocalDate.of(2026, 12, 5).toEpochDay()), "Asha", "E1")
        a.repo.saveTravellers(trip, "Asha", "E1", listOf(TravellerEntity(tripId = trip, name = "Mira", employeeCode = "E2")))
        a.sync.shareTrip(trip)
        a.sync.invite(trip, a.repo.travellers.forTrip(trip).first { it.name == "Mira" }.id, "mira@x.com")
        b.signIn("mira@x.com"); b.sync.syncAll()
        return Triple(a, b, trip)
    }

    @Before fun setUp() { ctx = ApplicationProvider.getApplicationContext(); server = MockWebServer().apply { dispatcher = fake; start() } }
    @After fun tearDown() { server.shutdown() }

    /** The reported bug: a teammate's deleted bill stopped every later file from arriving. */
    @Test fun aDeletedBillNeverBlocksLaterFiles() = runBlocking {
        val (a, b, trip) = team()
        val bt = b.repo.trips.sharedTrips().single().id
        val gone = b.addBill(bt, 100.0, 1); b.sync.syncTrip(bt)
        b.repo.deleteExpense(b.repo.expenses.byUid(gone)!!.id)
        val kept = b.addBill(bt, 200.0, 2); b.sync.syncTrip(bt)
        a.sync.syncTrip(trip)
        assertEquals(listOf(200.0), a.repo.expenses.forTrip(trip).map { it.amount })
        assertTrue("the teammate's file did not arrive", a.fileFor(kept)?.exists() == true)
        assertArrayEquals(content(2), a.fileFor(kept)!!.readBytes())
    }

    /** Someone who joins after bills were deleted still gets every file. */
    @Test fun aLateJoinerGetsEveryFile() = runBlocking {
        val (a, _, trip) = team()
        a.repo.saveTravellers(trip, "Asha", "E1", a.repo.travellers.forTrip(trip).filter { !it.isSelf } + TravellerEntity(tripId = trip, name = "Sam", employeeCode = "E3"))
        a.sync.syncTrip(trip)
        a.sync.invite(trip, a.repo.travellers.forTrip(trip).first { it.name == "Sam" }.id, "sam@x.com")
        val gone = (1..3).map { a.addBill(trip, it * 10.0, it) }; a.sync.syncTrip(trip)
        gone.forEach { a.repo.deleteExpense(a.repo.expenses.byUid(it)!!.id) }
        val kept = (4..6).map { a.addBill(trip, it * 10.0, it) }; a.sync.syncTrip(trip)
        val c = Phone("c", "Sam"); c.signIn("sam@x.com"); c.sync.syncAll()
        kept.forEachIndexed { i, uid -> assertArrayEquals(content(4 + i), c.fileFor(uid)!!.readBytes()) }
        assertEquals(0, c.sync.teamFiles.value.values.single().missing)
    }

    /** A refused upload is kept, explained and retried; before v2.4 the file was given up silently. */
    @Test fun aRefusedFileIsKeptAndRetried() = runBlocking {
        val (a, b, trip) = team()
        val bt = b.repo.trips.sharedTrips().single().id
        fake.refuseUploads = true
        val bill = b.addBill(bt, 300.0, 9); b.sync.syncTrip(bt)
        val st = b.sync.teamFiles.value.getValue(bt)
        assertEquals(1, st.waiting); assertTrue(st.problem!!.contains("could not be uploaded"))
        fake.refuseUploads = false
        val before = fake.files.size
        b.sync.syncTrip(bt); assertEquals("retried too soon", before, fake.files.size)
        b.clock += SyncEngine.RETRY_MS + 1
        b.sync.syncTrip(bt); a.sync.syncTrip(trip)
        assertEquals(0, b.sync.teamFiles.value.getValue(bt).waiting)
        assertArrayEquals(content(9), a.fileFor(bill)!!.readBytes())
    }

    /** Phones damaged by the old bug repair themselves: files given up on one side, skipped on the other. */
    @Test fun olderPhonesHealThemselves() = runBlocking {
        val (a, b, trip) = team()
        val bt = b.repo.trips.sharedTrips().single().id
        val one = b.addBill(bt, 100.0, 1); val two = b.addBill(bt, 200.0, 2); b.sync.syncTrip(bt); a.sync.syncTrip(trip)
        // Owner's phone: one file never stored although the position has moved past it.
        val row = a.repo.attachments.forExpense(a.repo.expenses.byUid(one)!!.id).single()
        a.repo.fileOf(row).delete(); a.repo.attachments.delete(row)
        // ...and one whose file has vanished from the phone.
        a.fileFor(two)!!.delete()
        // Member's phone: a file that was marked done without ever reaching the server.
        val three = b.addBill(bt, 300.0, 3)
        val lost = b.repo.attachments.forExpense(b.repo.expenses.byUid(three)!!.id).single()
        b.repo.attachments.update(lost.copy(dirty = false))
        b.sync.syncTrip(bt, check = true); a.sync.syncTrip(trip, check = true)
        listOf(one, two, three).forEachIndexed { i, uid -> assertArrayEquals(content(i + 1), a.fileFor(uid)!!.readBytes()) }
        assertEquals(0, a.sync.teamFiles.value.getValue(trip).missing)
    }

    /** One file missing on the server is reported and never stops the others. */
    @Test fun aFileMissingOnTheServerDoesNotBlock() = runBlocking {
        val (a, b, trip) = team()
        val bt = b.repo.trips.sharedTrips().single().id
        val bad = b.addBill(bt, 100.0, 1); b.sync.syncTrip(bt)
        val key = fake.files.keys.single(); val bytes = fake.files.remove(key)!!
        val good = b.addBill(bt, 200.0, 2); b.sync.syncTrip(bt)
        a.sync.syncTrip(trip)
        assertArrayEquals(content(2), a.fileFor(good)!!.readBytes())
        assertEquals(1, a.sync.teamFiles.value.getValue(trip).missing)
        fake.files[key] = bytes
        a.sync.syncTrip(trip)
        assertArrayEquals(content(1), a.fileFor(bad)!!.readBytes())
        assertEquals(0, a.sync.teamFiles.value.getValue(trip).missing)
    }

    /** Merging two bills keeps the moved file on the teammates' phones too. */
    @Test fun mergedBillsKeepTheirFilesEverywhere() = runBlocking {
        val (a, b, trip) = team()
        val bt = b.repo.trips.sharedTrips().single().id
        val x = b.addBill(bt, 100.0, 1); val y = b.addBill(bt, 100.0, 2); b.sync.syncTrip(bt); a.sync.syncTrip(trip)
        b.repo.mergeExpense(b.repo.expenses.byUid(x)!!.id, b.repo.expenses.byUid(y)!!.id); b.sync.syncTrip(bt)
        a.sync.syncTrip(trip)
        val files = a.repo.attachments.forExpense(a.repo.expenses.byUid(y)!!.id).map { a.repo.fileOf(it) }
        assertEquals(2, files.size); assertTrue(files.all { it.exists() })
    }

    /** Sending an invitation again must not lock out a member who already joined. */
    @Test fun invitingAgainKeepsTheMemberConnected() = runBlocking {
        val (a, b, trip) = team()
        val bt = b.repo.trips.sharedTrips().single().id
        a.sync.invite(trip, a.repo.travellers.forTrip(trip).first { it.name == "Mira" }.id, "mira@x.com")
        val bill = b.addBill(bt, 100.0, 1); b.sync.syncTrip(bt); a.sync.syncTrip(trip)
        assertTrue(b.repo.trips.get(bt)!!.shared)
        assertArrayEquals(content(1), a.fileFor(bill)!!.readBytes())
        // Removed, then invited again: the same claim on the phone reconnects.
        val mira = a.repo.travellers.forTrip(trip).first { it.name == "Mira" }.id
        a.sync.removeMember(trip, mira); b.sync.syncTrip(bt)
        assertEquals("REMOVED", b.repo.trips.get(bt)!!.myRole)
        a.sync.invite(trip, mira, "mira@x.com"); b.sync.syncAll()
        assertTrue(b.repo.trips.get(bt)!!.shared)
    }

    /** "Save all my claims": an unshared claim follows its owner to a second phone, and nobody else sees it. */
    @Test fun allClaimsFollowTheirOwnerAndStayPrivate() = runBlocking {
        val (a, b, _) = team()
        val own = a.repo.createTrip(TripEntity(title = "Private trip", clientName = "Client", projectCode = "P-2", location = "Pune", purpose = "Audit",
            startEpochDay = LocalDate.of(2026, 12, 1).toEpochDay(), endEpochDay = LocalDate.of(2026, 12, 5).toEpochDay()), "Asha", "E1")
        val bill = a.addBill(own, 500.0, 5)
        a.sync.syncAll()
        assertEquals("saved without being asked", 1, fake.projects.size)
        a.saveAll = true; a.sync.syncAll()
        assertEquals(2, fake.projects.size)
        // Asha's second phone.
        val a2 = Phone("a2", "Asha"); a2.signIn("owner@x.com"); a2.sync.syncAll()
        val copy = a2.repo.trips.byUid(a.repo.trips.get(own)!!.uid)!!
        assertEquals("OWNER", copy.myRole); assertArrayEquals(content(5), a2.fileFor(bill)!!.readBytes())
        // Changes made there come back to the first phone, including the approval state.
        a2.repo.updateTrip(copy.copy(title = "Private trip 2")); a2.repo.submit(copy.id); a2.sync.syncTrip(copy.id)
        a.sync.syncAll()
        val back = a.repo.trips.get(own)!!
        assertEquals("Private trip 2", back.title); assertEquals("SUBMITTED", back.status); assertTrue(back.submittedAt != null)
        // A teammate from another project and a stranger don't see it.
        b.sync.syncAll(); assertEquals(1, b.repo.trips.all().size)
        val z = Phone("z", "Zed"); z.signIn("zed@x.com"); z.sync.syncAll(); assertTrue(z.repo.trips.all().isEmpty())
    }

    /** The connection drops during the first save: the claim is not left half-shared, and the next sync completes it. */
    @Test fun anInterruptedFirstSaveIsCompletedLater() = runBlocking {
        val a = Phone("a3", "Asha", saveAll = true); a.signIn("owner@x.com")
        val own = a.repo.createTrip(TripEntity(title = "Trip", clientName = "Client", projectCode = "P-3", location = "Pune", purpose = "Audit",
            startEpochDay = LocalDate.of(2026, 12, 1).toEpochDay(), endEpochDay = LocalDate.of(2026, 12, 5).toEpochDay()), "Asha", "E1")
        val bill = a.addBill(own, 500.0, 5)
        fake.down = true
        assertTrue(runCatching { a.sync.syncAll() }.isFailure)
        assertTrue(!a.repo.trips.get(own)!!.shared)
        fake.down = false
        a.sync.syncAll()
        assertTrue(a.repo.trips.get(own)!!.shared)
        val a2 = Phone("a4", "Asha"); a2.signIn("owner@x.com"); a2.sync.syncAll()
        assertArrayEquals(content(5), a2.fileFor(bill)!!.readBytes())
    }

    @Test fun textTheServerWouldRefuseIsCleaned() {
        assertEquals("ab", com.tareimbursement.app.service.sync.SyncMapper.clean("a\u0000b"))
        assertEquals("abc", com.tareimbursement.app.service.sync.SyncMapper.clean("abcdef", 3))
    }
}
