package com.tareimbursement.app.sync

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.test.core.app.ApplicationProvider
import com.tareimbursement.app.TaApp
import com.tareimbursement.app.data.AppDatabase
import com.tareimbursement.app.data.Migrations
import com.tareimbursement.app.data.SplitEntry
import com.tareimbursement.app.data.SplitRepo
import com.tareimbursement.app.data.SplitView
import com.tareimbursement.app.service.sync.CursorStore
import com.tareimbursement.app.service.sync.ServerConfig
import com.tareimbursement.app.service.sync.Session
import com.tareimbursement.app.service.sync.SessionStore
import com.tareimbursement.app.service.sync.SplitSync
import com.tareimbursement.app.service.sync.SupabaseClient
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/** v2.6: a personal-splits group on several phones. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = TaApp::class)
class SplitSyncTest {
    private lateinit var server: MockWebServer
    private val fake = FakeSupabase()
    private lateinit var ctx: Context

    inner class Phone(val person: String, val contact: String, var upi: String) {
        val db = AppDatabase.inMemory(ctx)
        val repo = SplitRepo(db, { person }, { upi })
        var stored: Session? = null
        val client = SupabaseClient({ ServerConfig(server.url("/").toString().trimEnd('/'), "anon-key-for-tests-0123456789") }, object : SessionStore {
            override fun load() = stored
            override fun save(s: Session?) { stored = s }
            override fun loadPending(): String? = null
            override fun savePending(v: String?) {}
        }).also { it.sendCode(contact); it.verifyCode(contact, "123456") }
        var on = true
        val sync = SplitSync(repo, client, object : CursorStore {
            val m = mutableMapOf<String, String>()
            override fun get(key: String) = m[key].orEmpty()
            override fun put(key: String, value: String) { m[key] = value }
            override fun clear(prefix: String) { m.keys.removeAll { it.startsWith(prefix) } }
        }, { on }, { person }, { upi })
        fun news() = runBlocking { sync.syncAll().lines }
        fun view() = runBlocking { repo.dao.groups().first().let { SplitView(it, repo.dao.members(it.id), repo.dao.entries(it.id)) } }
        fun uid(name: String) = view().members.first { it.name == name }.uid
        fun spend(title: String, paise: Long, by: String, vararg among: String) = runBlocking {
            val shares = com.tareimbursement.app.core.Splits.split(paise, com.tareimbursement.app.core.Splits.Mode.EQUAL, among.associate { uid(it) to 1L }).shares
            repo.saveExpense(SplitEntry(groupId = view().group.id, title = title, paise = paise, payers = SplitEntry.json(mapOf(uid(by) to paise)), shares = SplitEntry.json(shares)))
        }
    }

    @Before fun setUp() { ctx = ApplicationProvider.getApplicationContext(); server = MockWebServer().apply { dispatcher = fake; start() } }
    @After fun tearDown() { server.shutdown() }

    /** Asha's group with Ravi (joined, sees the same balances) and Mina (no account). */
    private fun pair(): Pair<Phone, Phone> = runBlocking {
        val a = Phone("Asha", "asha@x.com", "asha@ybl"); val b = Phone("Ravi", "ravi@x.com", "ravi@ybl")
        a.repo.createGroup("Goa", listOf("Ravi" to "", "Mina" to ""))
        a.spend("Hotel", 900_00, "Asha", "Asha", "Ravi", "Mina")
        assertTrue("nothing leaves the phone before inviting", fake.splitGroups.isEmpty())
        a.sync.invite(a.view().members.first { it.name == "Ravi" }.id, " Ravi@X.com ")
        assertEquals("no news on the first look", emptyList<String>(), b.news())
        a.news()
        a to b
    }

    @Test fun invitedPersonSeesTheSameBalancesAndUpiIds() {
        val (a, b) = pair()
        assertEquals("Goa", b.view().group.name)
        assertEquals("Ravi", b.view().self!!.name)
        assertEquals(-300_00L, b.view().mine); assertEquals(600_00L, a.view().mine)
        assertEquals("asha@ybl", b.view().members.first { it.name == "Asha" }.upiId)
        assertEquals("ravi@ybl", a.view().members.first { it.name == "Ravi" }.upiId)
        assertEquals("JOINED", a.view().members.first { it.name == "Ravi" }.status)
        b.spend("Dinner", 300_00, "Ravi", "Asha", "Ravi", "Mina"); b.news()
        assertEquals(listOf("New shared expense in Goa"), a.news())
        assertEquals(a.view().net, b.view().net)
        assertNull(a.sync.problem.value); assertNull(b.sync.problem.value)
    }

    @Test fun requestPayConfirm() = runBlocking {
        val (a, b) = pair()
        a.repo.request(a.view().group.id, a.uid("Ravi"), a.uid("Asha"), 300_00); a.news()
        assertEquals(listOf("Asha asked you for a payment in Goa"), b.news())
        val asked = b.view().requests.single()
        // Ravi pays by UPI: until Asha confirms, the balance stays and can't be paid a second time.
        assertEquals(SplitEntry.SENT, b.repo.recordPayment(b.view().group.id, asked.from, asked.to, 300_00, "UPI 4123").status); b.news()
        assertEquals(-300_00L, b.view().mine); assertEquals(0L, b.view().left(asked.from, asked.to)); assertTrue(b.view().requests.isEmpty())
        assertEquals(listOf("Ravi says they paid you in Goa. Check your bank, then confirm"), a.news())
        a.repo.confirm(a.view().sent.single().id); a.news()
        assertEquals(listOf("Asha confirmed your payment in Goa"), b.news())
        assertEquals(0L, b.view().mine); assertEquals(300_00L, a.view().mine)
        assertEquals(emptyList<String>(), a.news()); assertEquals(emptyList<String>(), b.news())
    }

    @Test fun confirmedPaymentCantBeTakenBackByThePayer() = runBlocking {
        val (a, b) = pair()
        val p = b.repo.recordPayment(b.view().group.id, b.uid("Ravi"), b.uid("Asha"), 300_00, "UPI"); b.news(); a.news()
        a.repo.confirm(a.view().sent.single().id); a.news()
        b.repo.delete(p.id)                                    // Ravi's phone hasn't heard of the confirmation yet
        b.news()
        assertEquals(SplitEntry.CONFIRMED, b.repo.dao.entry(p.id)!!.status); assertFalse(b.repo.dao.entry(p.id)!!.deleted)
        assertTrue(b.sync.problem.value!!.contains("wasn't accepted"))
        assertEquals(0L, b.view().mine)
    }

    @Test fun someoneWithoutAnAccountSettlesAtOnce() = runBlocking {
        val (a, b) = pair()
        assertEquals(SplitEntry.CONFIRMED, b.repo.recordPayment(b.view().group.id, b.uid("Asha"), b.uid("Mina"), 50_00, "Cash").status)
        b.news(); assertNull(b.sync.problem.value); a.news()
        assertEquals(a.view().net, b.view().net)
    }

    @Test fun offlineChangesAreSentLaterAndNothingIsLost() = runBlocking {
        val (a, b) = pair()
        fake.down = true
        a.spend("Taxi", 90_00, "Asha", "Asha", "Ravi", "Mina"); b.spend("Tea", 30_00, "Ravi", "Asha", "Ravi", "Mina")
        for (p in listOf(a, b)) try { p.sync.syncAll(); org.junit.Assert.fail() } catch (e: java.io.IOException) { } catch (e: com.tareimbursement.app.service.sync.ApiException) { }
        fake.down = false
        a.news(); b.news(); a.news()
        assertEquals(setOf("Hotel", "Taxi", "Tea"), a.view().expenses.map { it.title }.toSet())
        assertEquals(a.view().net, b.view().net)
        assertTrue(a.view().entries.none { it.dirty })
    }

    @Test fun changedUpiIdReachesTheOthersAndMembersCanBeRemoved() = runBlocking {
        val (a, b) = pair()
        b.upi = "ravi@okaxis"; b.repo.applyMyUpi("ravi@okaxis"); b.news(); a.news()
        assertEquals("ravi@okaxis", a.view().members.first { it.name == "Ravi" }.upiId)
        // Ravi is part of an expense, so must stay; without it the group can go on without Ravi.
        val ravi = a.view().members.first { it.name == "Ravi" }
        try { a.repo.removeMember(ravi); org.junit.Assert.fail() } catch (e: IllegalArgumentException) { }
        a.repo.delete(a.view().expenses.single().id); a.repo.removeMember(ravi); a.news(); b.news()
        assertEquals("REMOVED", b.view().self!!.status); assertFalse(b.view().group.shared)
        a.repo.saveGroup(a.view().group.copy(deleted = true)); a.news()
        assertTrue(fake.splitGroups.values.single().getBoolean("deleted"))
    }

    @Test fun serverWithoutTheNewScriptExplainsItselfAndLosesNothing() = runBlocking {
        fake.splitsSetUp = false
        val a = Phone("Asha", "asha@x.com", "")
        a.repo.createGroup("Goa", listOf("Ravi" to ""))
        a.news(); assertEquals(SplitSync.SETUP, a.sync.problem.value)
        try { a.sync.invite(a.view().members.first { it.name == "Ravi" }.id, "ravi@x.com"); org.junit.Assert.fail() } catch (e: com.tareimbursement.app.service.sync.ApiException) { assertEquals(404, e.code) }
        assertFalse(a.view().group.shared)
        a.on = false; val n = fake.requests; a.news(); assertEquals("switched off: no traffic", n, fake.requests)
    }

    /** A phone on v2.5 (database version 5) keeps its claims and gets the new tables. */
    @Test fun upgradeFromVersion5() {
        val name = "upgrade5.db"; ctx.deleteDatabase(name)
        val path = ctx.getDatabasePath(name).apply { parentFile?.mkdirs() }
        val s = listOf(File("schemas"), File("app/schemas")).first { it.exists() }.resolve("com.tareimbursement.app.data.AppDatabase/5.json").let { JSONObject(it.readText()).getJSONObject("database") }
        SQLiteDatabase.openOrCreateDatabase(path, null).use { db ->
            val ents = s.getJSONArray("entities")
            for (i in 0 until ents.length()) {
                val e = ents.getJSONObject(i); val t = e.getString("tableName")
                db.execSQL(e.getString("createSql").replace("\${TABLE_NAME}", t))
                e.optJSONArray("indices")?.let { ix -> for (j in 0 until ix.length()) db.execSQL(ix.getJSONObject(j).getString("createSql").replace("\${TABLE_NAME}", t)) }
            }
            s.getJSONArray("setupQueries").let { q -> for (i in 0 until q.length()) db.execSQL(q.getString(i)) }
            db.version = 5
        }
        val room = androidx.room.Room.databaseBuilder(ctx, AppDatabase::class.java, name).addMigrations(*Migrations.ALL).allowMainThreadQueries().build()
        try { runBlocking { SplitRepo(room, { "Asha" }, { "" }).createGroup("Goa", listOf("Ravi" to "")); assertEquals(2, room.splits().members(1).size) } } finally { room.close(); ctx.deleteDatabase(name) }
    }
}
