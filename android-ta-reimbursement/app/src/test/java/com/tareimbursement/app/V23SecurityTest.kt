package com.tareimbursement.app

import android.app.KeyguardManager
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.tareimbursement.app.data.AppDatabase
import com.tareimbursement.app.data.Repository
import com.tareimbursement.app.data.TripEntity
import com.tareimbursement.app.service.AppLock
import com.tareimbursement.app.service.BackupCrypto
import com.tareimbursement.app.service.BackupManager
import com.tareimbursement.app.service.Integrity
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.random.Random

/** v2.3 security features (OWASP MASVS): encrypted backups, app lock, official-copy check. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = TaApp::class)
class V23SecurityTest {
    private lateinit var ctx: Context
    private val fast = 10_000 // PBKDF2 iterations for tests; the app uses 600,000

    @Before fun setUp() { ctx = ApplicationProvider.getApplicationContext() }

    private fun seal(data: ByteArray, pw: String) = ByteArrayOutputStream().also { o -> BackupCrypto.encrypting(o, pw.toCharArray(), fast).use { it.write(data) } }.toByteArray()
    private fun open(sealed: ByteArray, pw: String) = BackupCrypto.decrypting(sealed.inputStream(), pw.toCharArray()).readBytes()

    @Test fun encryptedStreamRoundTripsAcrossChunks() {
        for (size in listOf(0, 1, (1 shl 20) - 1, 1 shl 20, (1 shl 20) * 2 + 123)) {
            val data = Random(size).nextBytes(size)
            val sealed = seal(data, "correct horse")
            assertTrue(BackupCrypto.isEncrypted(sealed))
            assertFalse("no plain text inside", size > 64 && sealed.toList().windowed(32).contains(data.take(32)))
            assertArrayEquals("size $size", data, open(sealed, "correct horse"))
        }
    }

    @Test fun wrongPasswordTamperingAndCutOffAreRejected() {
        val data = Random(7).nextBytes(3 * (1 shl 20))
        val sealed = seal(data, "correct horse")
        try { open(sealed, "wrong horse"); fail("wrong password accepted") } catch (e: BackupCrypto.WrongPassword) { }
        val flipped = sealed.copyOf().also { it[it.size / 2] = (it[it.size / 2].toInt() xor 1).toByte() }
        try { open(flipped, "correct horse"); fail("changed file accepted") } catch (e: IllegalArgumentException) { }
        // Drop the last chunk: the reader must notice the backup was cut off, not return part of it.
        val cut = sealed.copyOf(sealed.size - 200)
        try { open(cut, "correct horse"); fail("cut-off file accepted") } catch (e: IllegalArgumentException) { assertTrue(e.message!!.contains("cut off") || e is BackupCrypto.WrongPassword) }
        // Two chunks swapped would fail authentication too (nonce is the chunk number).
        val header = 7 + 4 + 16 + 8
        val chunk = 1 + 4 + (1 shl 20) + 16
        val swapped = sealed.copyOf().also { b ->
            val a = b.copyOfRange(header, header + chunk); val c = b.copyOfRange(header + chunk, header + 2 * chunk)
            System.arraycopy(c, 0, b, header, chunk); System.arraycopy(a, 0, b, header + chunk, chunk)
        }
        try { open(swapped, "correct horse"); fail("re-ordered file accepted") } catch (e: IllegalArgumentException) { }
    }

    @Test fun passwordProtectedBackupRestoresOnlyWithThePassword() = runBlocking {
        val diskDb = AppDatabase.build(ctx)
        val repo = Repository(diskDb, ctx.filesDir)
        val id = repo.createTrip(TripEntity(title = "Locked trip", clientName = "C", projectCode = "P", location = "", purpose = "", startEpochDay = 20000, endEpochDay = 20001))
        File(repo.attachmentDir(id), "bill.jpg").writeBytes(ByteArray(5000) { 7 })
        val bm = BackupManager(ctx, { diskDb }, password = { "S3cret-pass" }, iterations = fast)
        assertTrue(bm.protected)
        val bytes = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { ByteArrayOutputStream().also { bm.backup(it) }.toByteArray() }
        assertTrue("file is encrypted", BackupCrypto.isEncrypted(bytes))
        assertFalse("trip title not readable in the file", String(bytes, Charsets.ISO_8859_1).contains("Locked trip"))
        repo.deleteTrip(id)
        try { bm.restore(bytes.inputStream()) { }; fail("restored without a password") } catch (e: BackupManager.PasswordNeeded) { }
        try { bm.restore(bytes.inputStream(), "nope-nope") { }; fail("restored with a wrong password") } catch (e: BackupCrypto.WrongPassword) { }
        assertEquals("data untouched after failed attempts", null, repo.trips.get(id))
        bm.restore(bytes.inputStream(), "S3cret-pass") { diskDb.close() }
        val reopened = AppDatabase.build(ctx)
        assertNotNull(reopened.trips().get(id))
        assertTrue(File(ctx.filesDir, "trips/$id/att/bill.jpg").exists())
        reopened.close()
    }

    @Test fun appLockLocksOnStartAndAfterAMinuteAway() {
        val km = ctx.getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager
        shadowOf(km).setIsDeviceSecure(true)
        AppLock.reset()
        AppLock.onShown(ctx, enabled = true, now = 1_000)
        assertTrue("locked on a fresh start", AppLock.locked.value)
        AppLock.unlock()
        AppLock.onHidden(now = 2_000)
        AppLock.onShown(ctx, enabled = true, now = 2_000 + 30_000)
        assertFalse("not locked after 30 seconds away", AppLock.locked.value)
        AppLock.onHidden(now = 40_000)
        AppLock.onShown(ctx, enabled = true, now = 40_000 + AppLock.TIMEOUT_MS)
        assertTrue("locked after a minute away", AppLock.locked.value)
        // Turned off, or no screen lock on the phone: never locks.
        AppLock.onShown(ctx, enabled = false, now = 999_999)
        assertFalse(AppLock.locked.value)
        shadowOf(km).setIsDeviceSecure(false)
        AppLock.onHidden(now = 0); AppLock.onShown(ctx, enabled = true, now = 10_000_000)
        assertFalse(AppLock.locked.value)
    }

    @Test fun officialCopyCheck() {
        assertEquals(Integrity.Status.DEVELOPMENT, Integrity.status(ctx, debugBuild = true))
        // The test build is not signed with the publisher's key, so as a "release" it is unofficial.
        assertEquals(Integrity.Status.UNOFFICIAL, Integrity.status(ctx, debugBuild = false))
        assertEquals(64, Integrity.OFFICIAL_SIGNER.length)
    }
}
