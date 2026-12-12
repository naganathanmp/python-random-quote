package com.tareimbursement.app

import android.database.sqlite.SQLiteDatabase
import androidx.test.core.app.ApplicationProvider
import com.tareimbursement.app.data.AppDatabase
import com.tareimbursement.app.data.TripEntity
import com.tareimbursement.app.service.FileImporter
import com.tareimbursement.app.service.Jobs
import com.tareimbursement.app.ui.BackupAdvice
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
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

/** v2.2 changes from the technical assessment: database upgrade, resumable imports, backup reminder. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = TaApp::class)
class V22Test {
    private lateinit var app: TaApp

    @Before fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        app.getSharedPreferences("ta_prefs", 0).edit().clear().commit()
    }

    private fun schema(v: Int): JSONObject {
        val f = listOf("schemas", "app/schemas").map { File(it, "com.tareimbursement.app.data.AppDatabase/$v.json") }.first { it.exists() }
        return JSONObject(f.readText()).getJSONObject("database")
    }

    /** Inserts a row, filling every required column the old schema has no default for with 0 / "". */
    private fun insert(db: SQLiteDatabase, s: JSONObject, table: String, values: Map<String, Any>) {
        val ents = s.getJSONArray("entities")
        val e = (0 until ents.length()).map { ents.getJSONObject(it) }.first { it.getString("tableName") == table }
        val cv = android.content.ContentValues()
        val fields = e.getJSONArray("fields")
        for (i in 0 until fields.length()) {
            val f = fields.getJSONObject(i)
            val col = f.getString("columnName")
            if (col in values || !f.optBoolean("notNull") || f.has("defaultValue")) continue
            if (f.getString("affinity") == "TEXT") cv.put(col, "") else cv.put(col, 0)
        }
        values.forEach { (k, v) -> when (v) { is Int -> cv.put(k, v); is Double -> cv.put(k, v); else -> cv.put(k, v.toString()) } }
        db.insertOrThrow(table, null, cv)
    }

    /** A phone on v2.1 (database version 4) upgrades without losing bills, and gets the new indexes and columns. */
    @Test fun upgradeFromVersion4KeepsDataAndAddsIndexes() {
        val name = "upgrade-test.db"
        app.deleteDatabase(name)
        val path = app.getDatabasePath(name).apply { parentFile?.mkdirs() }
        SQLiteDatabase.openOrCreateDatabase(path, null).use { db ->
            val s = schema(4)
            val ents = s.getJSONArray("entities")
            for (i in 0 until ents.length()) {
                val e = ents.getJSONObject(i)
                val table = e.getString("tableName")
                db.execSQL(e.getString("createSql").replace("\${TABLE_NAME}", table))
                e.optJSONArray("indices")?.let { ix -> for (j in 0 until ix.length()) db.execSQL(ix.getJSONObject(j).getString("createSql").replace("\${TABLE_NAME}", table)) }
            }
            val setup = s.getJSONArray("setupQueries")
            for (i in 0 until setup.length()) db.execSQL(setup.getString(i))
            insert(db, s, "trips", mapOf("id" to 1, "title" to "Old Audit", "status" to "DRAFT", "startEpochDay" to 20000, "endEpochDay" to 20003))
            insert(db, s, "expenses", mapOf("id" to 7, "tripId" to 1, "amount" to 450.0, "vendor" to "Old Cafe"))
            db.version = 4
        }
        val room = androidx.room.Room.databaseBuilder(app, AppDatabase::class.java, name).addMigrations(*com.tareimbursement.app.data.Migrations.ALL).allowMainThreadQueries().build()
        try {
            val e = runBlocking { room.expenses().get(7) }!!
            assertEquals("Old Cafe", e.vendor)
            assertEquals(450.0, e.amount!!, 0.001)
            assertEquals("", e.serverStamp)
            assertEquals("", e.syncNote)
            val idx = room.openHelper.readableDatabase.query("SELECT name FROM sqlite_master WHERE type='index'").use { c -> buildList { while (c.moveToNext()) add(c.getString(0)) } }
            for (n in listOf("index_expenses_amount", "index_expenses_dateEpochDay", "index_expenses_aiState", "index_attachments_sha256")) assertTrue("$n missing: $idx", n in idx)
        } finally { room.close(); app.deleteDatabase(name) }
    }

    @Test fun backupReminderRules() {
        val now = 100L * 86_400_000
        assertEquals(BackupAdvice.NONE, BackupAdvice.of(hasClaims = false, synced = false, folder = "", lastBackup = 0, now = now))
        assertEquals(BackupAdvice.NO_FOLDER, BackupAdvice.of(true, false, "", 0, now))
        assertEquals("team sync already keeps a copy", BackupAdvice.NONE, BackupAdvice.of(true, true, "", 0, now))
        assertEquals(BackupAdvice.NONE, BackupAdvice.of(true, false, "content://x", now - 3L * 86_400_000, now))
        assertEquals(BackupAdvice.OVERDUE, BackupAdvice.of(true, false, "content://x", now - 9L * 86_400_000, now))
        assertEquals("folder chosen, first backup not run yet", BackupAdvice.NONE, BackupAdvice.of(true, false, "content://x", 0, now))
    }

    /** The queue folder is rebuilt into the same file list after a restart, ZIPs already expanded included. */
    @Test fun queuedFilesAreRebuiltInOrder() {
        val dir = File(app.cacheDir, "q-${System.nanoTime()}").apply { mkdirs() }
        File(dir, "src_001_taxi.jpg").writeText("a")
        File(dir, "src_000_hotel.pdf").writeText("b")
        val expanded = File(dir, "zip_deadbeef").apply { mkdirs() }   // a ZIP whose own file was already removed
        File(expanded, "003_meal.jpg").writeText("c")
        val names = Jobs.queuedSources(dir).map { it.name }
        assertEquals(listOf("hotel.pdf", "taxi.jpg", "meal.jpg"), names)
        dir.deleteRecursively()
    }

    /** An import cut short (app closed) carries on at the next start and the queue folder is cleared. */
    @Test fun interruptedImportResumesOnNextStart() {
        app.container = AppContainer(app, AppDatabase.inMemory(app), FakeExtractor(), FakeRenderer(ByteArray(0)))
        val c = app.container
        val tripId = runBlocking {
            c.repo.createTrip(TripEntity(title = "Resume Audit", clientName = "Acme", projectCode = "R1", location = "Pune", purpose = "Audit",
                startEpochDay = LocalDate.of(2026, 3, 24).toEpochDay(), endEpochDay = LocalDate.of(2026, 3, 28).toEpochDay()))
        }
        val jpeg = javaClass.classLoader!!.getResourceAsStream("receipt_portrait.jpg")!!.readBytes()
        val queued = File(app.filesDir, "queue/imports/$tripId-0-test").apply { mkdirs() }
        File(queued, "src_000_cab.jpg").writeBytes(jpeg)
        val started = runBlocking { c.jobs.resumePending() }
        assertEquals(1, started)
        val deadline = System.currentTimeMillis() + 20_000
        while (System.currentTimeMillis() < deadline && (queued.exists() || runBlocking { c.repo.expenses.forTrip(tripId) }.isEmpty())) {
            org.robolectric.shadows.ShadowLooper.idleMainLooper(); Thread.sleep(50)
        }
        assertEquals(1, runBlocking { c.repo.expenses.forTrip(tripId) }.size)
        assertFalse("queue folder cleared", queued.exists())
    }
}
