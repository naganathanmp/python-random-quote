package com.tareimbursement.app.service.sync

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.tareimbursement.app.MainActivity
import com.tareimbursement.app.container
import java.util.concurrent.TimeUnit

/** Background sync of team projects every ~15 minutes; notifies about new chat messages and bills. */
class SyncWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        val c = applicationContext.container
        if (!c.supabase.signedIn) return Result.success()
        // Personal splits have their own tables and errors: a problem there never holds up claims, or the other way round.
        val splitsOk = try { notifySplits(applicationContext, c.splitSync.syncAll()); true } catch (e: ApiException) { e.code == 401 } catch (e: java.io.IOException) { false }
        return try {
            notify(applicationContext, c.sync.syncAll())
            if (splitsOk) Result.success() else Result.retry()
        } catch (e: ApiException) {
            if (e.code == 401) Result.success() else Result.retry()
        } catch (e: Exception) { Result.retry() }
    }

    companion object {
        private const val WORK = "team-sync"
        private const val SOON = "team-sync-soon"
        private const val CHANNEL = "team"
        private const val SPLITS_CHANNEL = "splits"

        fun schedule(context: Context) {
            val req = PeriodicWorkRequestBuilder<SyncWorker>(15, TimeUnit.MINUTES)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()).build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(WORK, ExistingPeriodicWorkPolicy.KEEP, req)
        }

        fun cancel(context: Context) {
            WorkManager.getInstance(context).cancelUniqueWork(WORK)
            WorkManager.getInstance(context).cancelUniqueWork(SOON)
        }

        /** v2.4: uploads a change even if the app is closed right after it; waits for a connection. */
        fun soon(context: Context) {
            try {
                val req = androidx.work.OneTimeWorkRequestBuilder<SyncWorker>().setInitialDelay(15, TimeUnit.SECONDS)
                    .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()).build()
                WorkManager.getInstance(context).enqueueUniqueWork(SOON, androidx.work.ExistingWorkPolicy.KEEP, req)
            } catch (e: Exception) { com.tareimbursement.app.service.AppLog.w("sync", "background upload not scheduled", e) }
        }

        /** Requests and payments between teammates - never amounts. */
        fun notifySplits(context: Context, news: com.tareimbursement.app.service.sync.SplitNews) {
            if (news.lines.isEmpty()) return
            if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
            val nm = context.getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(NotificationChannel(SPLITS_CHANNEL, "Personal splits", NotificationManager.IMPORTANCE_DEFAULT))
            val pi = PendingIntent.getActivity(context, 2, Intent(context, MainActivity::class.java).setAction(MainActivity.OPEN_SPLITS).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE)
            val n = NotificationCompat.Builder(context, SPLITS_CHANNEL).setSmallIcon(android.R.drawable.stat_notify_chat).setContentTitle("Personal splits")
                .setContentText(news.lines.first()).setStyle(NotificationCompat.BigTextStyle().bigText(news.lines.take(5).joinToString("\n")))
                .setAutoCancel(true).setContentIntent(pi).setVisibility(NotificationCompat.VISIBILITY_PRIVATE).build()
            try { nm.notify(4203, n) } catch (_: SecurityException) { }
        }

        /** Short notification - names who wrote, never bill amounts or client data. */
        fun notify(context: Context, inc: Incoming) {
            if (inc.messages.isEmpty() && inc.bills == 0) return
            if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
            val nm = context.getSystemService(NotificationManager::class.java)
            if (Build.VERSION.SDK_INT >= 26 && nm.getNotificationChannel(CHANNEL) == null) {
                nm.createNotificationChannel(NotificationChannel(CHANNEL, "Team projects", NotificationManager.IMPORTANCE_DEFAULT))
            }
            val title = when {
                inc.messages.isNotEmpty() && inc.bills > 0 -> "${inc.messages.size} new message(s), ${inc.bills} new bill(s)"
                inc.messages.isNotEmpty() -> "${inc.messages.size} new message(s) from ${inc.messages.map { it.authorName }.distinct().joinToString()}"
                else -> "${inc.bills} new bill(s) added by your team"
            }
            val pi = PendingIntent.getActivity(context, 0, Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE)
            val n = NotificationCompat.Builder(context, CHANNEL).setSmallIcon(android.R.drawable.stat_notify_chat)
                .setContentTitle(title).setContentText(inc.tripTitles.joinToString()).setAutoCancel(true).setContentIntent(pi)
                .setVisibility(NotificationCompat.VISIBILITY_PRIVATE).build()
            try { nm.notify(4201, n) } catch (_: SecurityException) { }
        }
    }
}
