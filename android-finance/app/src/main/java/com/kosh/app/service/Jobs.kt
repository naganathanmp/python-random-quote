package com.kosh.app.service

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.app.NotificationCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.kosh.app.MainActivity
import com.kosh.app.container
import com.kosh.app.core.ManualKind
import com.kosh.app.core.Money
import com.kosh.app.core.RecurringDetector
import com.kosh.app.data.KoshDb
import kotlinx.coroutines.flow.first
import java.io.File
import java.time.LocalDate
import java.util.concurrent.TimeUnit
import javax.mail.AuthenticationFailedException

/** Hourly: new e-mails, prices once a day, reminders for card bills and auto-debits. */
class SyncWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        val c = applicationContext.container
        val ui = c.prefs.ui.value
        val notes = mutableListOf<String>()
        if (ui.mailOn) notes += try { MailSync(applicationContext).run() } catch (e: AuthenticationFailedException) {
            "E-mail sign-in refused: check the app password in Settings"
        } catch (e: IllegalStateException) { e.message ?: "E-mail not set up"
        } catch (e: Exception) { AppLog.w("mail", "sync failed", e); "E-mail not reached (${e.javaClass.simpleName}); will retry" }
        val today = LocalDate.now().toEpochDay()
        if (ui.livePrices && (c.prefs.lastPricesDay != today || inputData.getBoolean("force", false))) {
            notes += try { Prices.refresh(applicationContext).also { c.prefs.lastPricesDay = today } } catch (e: Exception) { AppLog.w("prices", "refresh failed", e); "Prices not updated" }
        }
        if (ui.billReminders) try { Reminders.check(applicationContext) } catch (e: Exception) { AppLog.w("remind", "check failed", e) }
        c.prefs.lastSync = System.currentTimeMillis()
        c.prefs.lastSyncNote = notes.joinToString(" · ")
        return Result.success()
    }

    companion object {
        fun schedule(ctx: Context) = WorkManager.getInstance(ctx).enqueueUniquePeriodicWork(
            "sync", ExistingPeriodicWorkPolicy.KEEP,
            PeriodicWorkRequestBuilder<SyncWorker>(1, TimeUnit.HOURS).setConstraints(Constraints(requiredNetworkType = NetworkType.CONNECTED)).build(),
        )

        fun now(ctx: Context) = WorkManager.getInstance(ctx).enqueueUniqueWork(
            "sync-now", ExistingWorkPolicy.KEEP,
            OneTimeWorkRequestBuilder<SyncWorker>().setInputData(androidx.work.workDataOf("force" to true)).build(),
        )
    }
}

/** Private notifications: the lock screen shows only "Kosh: payment reminder", never amounts. */
object Reminders {
    private const val CHANNEL = "reminders"

    suspend fun check(ctx: Context) {
        val c = ctx.container
        val today = LocalDate.now()
        for (b in c.repo.db.misc().openBills()) {
            if (!b.reminded && !b.dueDate.isBefore(today) && !b.dueDate.isAfter(today.plusDays(3))) {
                notify(ctx, b.id.toInt(), "${b.name} bill due ${b.dueDate}", "Total ${Money.fmt(b.totalDuePaise)}" + (b.minDuePaise?.let { ", minimum ${Money.fmt(it)}" } ?: "") + ". Pay in full to avoid interest.")
                c.repo.db.misc().upsertBill(b.copy(reminded = true))
            }
        }
        for (a in c.repo.db.misc().assetsNow()) {
            val due = a.due ?: continue
            if (a.remindedFor != due && !due.isBefore(today) && !due.isAfter(today.plusDays(7))) {
                val what = if (a.kind == ManualKind.INSURANCE) "renewal" else if (a.kind.liability) "ends" else "matures"
                notify(ctx, 50_000 + a.id.toInt(), "${a.name} $what on $due", if (a.kind == ManualKind.INSURANCE && a.monthlyPaise > 0) "Premium ${Money.fmt(a.monthlyPaise)}. Compare quotes before it auto-renews." else "Decide what to do with it before the date.")
                c.repo.db.misc().upsertAsset(a.copy(remindedFor = due))
            }
        }
        val txns = c.repo.txns.first()
        for (inst in c.repo.db.misc().institutionsNow()) {
            val limit = inst.lowBalancePaise ?: continue
            val last = txns.filter { it.account == inst.last4 && it.balancePaise != null }.maxByOrNull { it.date } ?: continue
            if (last.balancePaise!! < limit && c.prefs.firstTime("lowbal_${inst.id}", last.id))
                notify(ctx, 60_000 + inst.id.toInt(), "Low balance: ${inst.name}", "Balance ${Money.fmt(last.balancePaise)} on ${last.date}, below your ${Money.fmt(limit)} alert. Top up before the next auto-debit.")
        }
        RecurringDetector.detect(txns.map { it.lite() }, today)
            .filter { it.active && it.autopay && it.nextDue == today.plusDays(2) }
            .forEach { notify(ctx, it.merchant.hashCode(), "Auto-debit in 2 days: ${it.merchant}", "${Money.fmt(it.lastAmountPaise)} expected on ${it.nextDue}. Keep enough balance to avoid a bounce charge.") }
    }

    private fun notify(ctx: Context, id: Int, title: String, text: String) {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Payment reminders", NotificationManager.IMPORTANCE_DEFAULT))
        val open = PendingIntent.getActivity(ctx, 0, Intent(ctx, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val public = NotificationCompat.Builder(ctx, CHANNEL).setSmallIcon(android.R.drawable.ic_popup_reminder).setContentTitle("Kosh: payment reminder").build()
        try {
            nm.notify(id, NotificationCompat.Builder(ctx, CHANNEL).setSmallIcon(android.R.drawable.ic_popup_reminder).setContentTitle(title).setContentText(text)
                .setStyle(NotificationCompat.BigTextStyle().bigText(text)).setContentIntent(open).setAutoCancel(true)
                .setVisibility(NotificationCompat.VISIBILITY_PRIVATE).setPublicVersion(public).build())
        } catch (e: SecurityException) { AppLog.w("remind", "notification permission off") }
    }
}

/**
 * Backups are a copy of the database re-encrypted with the person's own password by SQLCipher
 * (AES-256, PBKDF2-HMAC-SHA512 key from the password); the phone's own key never leaves the Keystore.
 */
object Backup {
    const val MIN_PASSWORD = 10

    suspend fun export(ctx: Context, out: Uri, password: String) {
        require(password.length >= MIN_PASSWORD) { "Use at least $MIN_PASSWORD characters" }
        val c = ctx.container
        val tmp = File(ctx.cacheDir, "export.kosh").apply { delete() }
        try {
            val db = c.db.openHelper.writableDatabase
            db.query("PRAGMA wal_checkpoint(FULL)").close()
            db.execSQL("ATTACH DATABASE ? AS bk KEY ?", arrayOf(tmp.path, password))
            try {
                db.query("SELECT sqlcipher_export('bk')").use { it.moveToFirst() }
                db.execSQL("PRAGMA bk.user_version = ${db.version}")
            } finally { db.execSQL("DETACH DATABASE bk") }
            ctx.contentResolver.openOutputStream(out, "wt")!!.use { o -> tmp.inputStream().use { it.copyTo(o) } }
        } finally { tmp.delete() }
    }

    /** Replaces everything on this phone with the backup, then restarts the app. Throws on a wrong password. */
    suspend fun restore(ctx: Context, uri: Uri, password: String) {
        val c = ctx.container
        val src = File(ctx.cacheDir, "restore.kosh"); val fresh = File(ctx.cacheDir, "restored.db")
        src.delete(); fresh.delete()
        try {
            ctx.contentResolver.openInputStream(uri)!!.use { i -> src.outputStream().use { i.copyTo(it) } }
            val bk = try {
                net.zetetic.database.sqlcipher.SQLiteDatabase.openDatabase(src.path, password, null, net.zetetic.database.sqlcipher.SQLiteDatabase.OPEN_READWRITE, null, null)
                    .also { it.rawQuery("SELECT count(*) FROM sqlite_master", null).use { cur -> cur.moveToFirst() } }
            } catch (e: Exception) { throw IllegalArgumentException("Wrong password, or not a Kosh backup") }
            bk.use { b ->
                val version = b.version
                require(version in 1..KOSH_DB_VERSION) { "This backup is from a newer version of Kosh" }
                b.execSQL("ATTACH DATABASE ? AS fresh KEY ?", arrayOf<Any>(fresh.path, c.secrets.dbPassphrase()))
                b.rawQuery("SELECT sqlcipher_export('fresh')", null).use { it.moveToFirst() }
                b.execSQL("PRAGMA fresh.user_version = $version")
                b.execSQL("DETACH DATABASE fresh")
            }
            c.db.close()
            val target = ctx.getDatabasePath(KoshDb.NAME)
            listOf("", "-wal", "-shm", "-journal").forEach { File(target.path + it).delete() }
            check(fresh.renameTo(target)) { "Could not replace the database" }
        } finally { src.delete(); fresh.delete() }
        restart(ctx)
    }

    /** Transactions as a CSV file, to a place the person picks (their explicit choice; not encrypted). */
    suspend fun exportCsv(ctx: Context, out: Uri) {
        val rows = ctx.container.repo.txns.first()
        ctx.contentResolver.openOutputStream(out, "wt")!!.bufferedWriter().use { w ->
            w.appendLine("date,direction,amount,merchant,category,channel,account,source,note,charge")
            fun q(s: String?) = "\"" + s.orEmpty().replace("\"", "\"\"").let { if (it.firstOrNull() in setOf('=', '+', '-', '@')) "'$it" else it } + "\""
            for (t in rows) w.appendLine(listOf(t.date.toString(), t.direction.name, "%.2f".format(t.amountPaise / 100.0), q(t.merchant), t.category.label, t.channel.label, q(t.account), t.source.label, q(t.note), q(t.chargeReason)).joinToString(","))
        }
    }

    /** Deletes every transaction, password, key and setting on this phone (MASVS-PRIVACY-4), then restarts. */
    fun wipe(ctx: Context) {
        val c = ctx.container
        WorkManager.getInstance(ctx).cancelAllWork()
        try { c.db.close() } catch (_: Exception) { }
        ctx.deleteDatabase(KoshDb.NAME)
        c.secrets.clear(); KeystoreCipher.deleteKey(); c.prefs.clear()
        ctx.filesDir.deleteRecursively(); ctx.cacheDir.deleteRecursively()
        restart(ctx)
    }

    private fun restart(ctx: Context) {
        ctx.packageManager.getLaunchIntentForPackage(ctx.packageName)?.let { ctx.startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)) }
        android.os.Process.killProcess(android.os.Process.myPid())
    }

    const val KOSH_DB_VERSION = 2
}
