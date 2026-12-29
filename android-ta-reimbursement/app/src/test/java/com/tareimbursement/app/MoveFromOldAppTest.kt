package com.tareimbursement.app

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.test.core.app.ApplicationProvider
import com.tareimbursement.app.data.AppDatabase
import com.tareimbursement.app.data.Prefs
import com.tareimbursement.app.service.BackupManager
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** 2.6.1 is a separate app: claims from the older app (2.4.0, database version 5) arrive as a backup file. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class MoveFromOldAppTest {
    private val ctx: Context = ApplicationProvider.getApplicationContext()

    /** A backup file laid out exactly as 2.4.0 writes it. */
    private fun oldBackup(): ByteArray {
        val f = File(ctx.cacheDir, "old.db").apply { delete() }
        val s = listOf(File("schemas"), File("app/schemas")).first { it.exists() }.resolve("com.tareimbursement.app.data.AppDatabase/5.json").let { JSONObject(it.readText()).getJSONObject("database") }
        SQLiteDatabase.openOrCreateDatabase(f, null).use { db ->
            val ents = s.getJSONArray("entities")
            fun insert(table: String, vararg set: Pair<String, Any>) {
                val v = ContentValues()
                val e = (0 until ents.length()).map { ents.getJSONObject(it) }.first { it.getString("tableName") == table }.getJSONArray("fields")
                for (i in 0 until e.length()) e.getJSONObject(i).let { c ->
                    if (c.optBoolean("notNull")) if (c.getString("affinity") == "TEXT") v.put(c.getString("columnName"), "") else v.put(c.getString("columnName"), 0)
                }
                set.forEach { (k, x) -> if (x is String) v.put(k, x) else if (x is Double) v.put(k, x) else v.put(k, (x as Number).toLong()) }
                db.insertOrThrow(table, null, v)
            }
            for (i in 0 until ents.length()) {
                val e = ents.getJSONObject(i); val t = e.getString("tableName")
                db.execSQL(e.getString("createSql").replace("\${TABLE_NAME}", t))
                e.optJSONArray("indices")?.let { ix -> for (j in 0 until ix.length()) db.execSQL(ix.getJSONObject(j).getString("createSql").replace("\${TABLE_NAME}", t)) }
            }
            s.getJSONArray("setupQueries").let { q -> for (i in 0 until q.length()) db.execSQL(q.getString(i)) }
            insert("trips", "id" to 7, "title" to "Old claim", "status" to "DRAFT")
            insert("expenses", "id" to 70, "tripId" to 7, "amount" to 642.5, "vendor" to "City Cabs")
            db.version = 5
        }
        val prefs = """<?xml version='1.0' encoding='utf-8' standalone='yes' ?><map><string name="name">Asha Rao</string>""" +
            """<string name="ui_backup_folder">content://docs/tree/primary%3ABackups</string><long name="ui_last_backup" value="1700000000000" /></map>"""
        return ByteArrayOutputStream().also { o ->
            ZipOutputStream(o).use { z ->
                fun add(n: String, b: ByteArray) { z.putNextEntry(ZipEntry(n)); z.write(b); z.closeEntry() }
                add("ta-backup.txt", "TA Reimbursement backup v1\n".toByteArray())
                add("db/${AppDatabase.NAME}", f.readBytes()); add("files/trips/7/att/bill.jpg", byteArrayOf(1, 2, 3)); add("prefs/ta_prefs.xml", prefs.toByteArray())
            }
        }.toByteArray()
    }

    @Test fun claimsBillsAndFilesArrive() = runBlocking {
        val db = AppDatabase.build(ctx); db.openHelper.writableDatabase
        BackupManager(ctx, { db }).restore(oldBackup().inputStream()) { db.close() }
        val now = AppDatabase.build(ctx)
        try {
            assertEquals("Old claim", now.trips().get(7)!!.title)
            assertEquals(642.5, now.expenses().forTrip(7).single().amount!!, 0.0)
        } finally { now.close() }
        assertArrayEquals(byteArrayOf(1, 2, 3), File(ctx.filesDir, "trips/7/att/bill.jpg").readBytes())
    }

    /** The folder belongs to the old app; keeping it would show weekly backup as on while every run fails. */
    @Test fun weeklyBackupFolderHasToBeChosenAgain() {
        val db = AppDatabase.build(ctx); db.openHelper.writableDatabase
        BackupManager(ctx, { db }).restore(oldBackup().inputStream()) { db.close() }
        val xml = File(ctx.filesDir.parentFile, "shared_prefs/ta_prefs.xml").readText()
        assertTrue(xml.contains("Asha Rao")); assertFalse(xml.contains("ui_backup_folder")); assertFalse(xml.contains("ui_last_backup"))
        assertEquals("", Prefs(ctx).ui.value.backupFolder)
    }
}
