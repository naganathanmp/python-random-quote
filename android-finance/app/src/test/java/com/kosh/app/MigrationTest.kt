package com.kosh.app

import androidx.room.testing.MigrationTestHelper
import androidx.test.platform.app.InstrumentationRegistry
import com.kosh.app.data.KoshDb
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** A phone on v1 keeps every payment when updated to v2 (refund links, tags, net-worth entries). */
@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class) // the real app schedules WorkManager on start
class MigrationTest {
    @get:Rule val helper = MigrationTestHelper(InstrumentationRegistry.getInstrumentation(), KoshDb::class.java)

    @Test fun v1ToV2KeepsData() {
        helper.createDatabase("m.db", 1).apply {
            execSQL(
                "INSERT INTO txn (id, date, amountPaise, direction, channel, merchant, category, source, sourceId, raw, note, autopay, `foreign`) " +
                    "VALUES (1, 20000, 120000, 'DEBIT', 'UPI', 'Swiggy', 'FOOD', 'SMS', 'SMS:1', 'x', '', 0, 0)",
            )
            execSQL("INSERT INTO institution (id, name, type, senders, last4, hasPassword, enabled) VALUES (1, 'HDFC Bank', 'BANK', 'HDFCBK', '1234', 0, 1)")
            close()
        }
        val db = helper.runMigrationsAndValidate("m.db", 2, true, KoshDb.MIGRATION_1_2)
        db.query("SELECT merchant, tags, excluded, refundOf FROM txn").use { c ->
            assertTrue(c.moveToFirst())
            assertEquals("Swiggy", c.getString(0)); assertEquals("", c.getString(1)); assertEquals(0, c.getInt(2)); assertTrue(c.isNull(3))
        }
        db.query("SELECT COUNT(*) FROM asset").use { c -> c.moveToFirst(); assertEquals(0, c.getInt(0)) }
    }
}
