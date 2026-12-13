package com.tareimbursement.app.service

import android.content.Context
import android.os.Build
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.time.LocalDateTime

/**
 * Keeps a local record of the last unexpected error (stack trace + app/OS version only — no
 * claim data). It never leaves the phone unless the user shares it from Settings.
 */
object CrashLog {
    fun file(context: Context) = File(context.filesDir, "crash/last-error.txt")

    fun install(context: Context, versionName: String) {
        val appContext = context.applicationContext
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            try { record(appContext, versionName, thread.name, error) } catch (_: Throwable) { }
            previous?.uncaughtException(thread, error)
        }
    }

    fun record(context: Context, versionName: String, threadName: String, error: Throwable) {
        val sw = StringWriter()
        error.printStackTrace(PrintWriter(sw))
        val text = buildString {
            appendLine("TA Reimburse $versionName — ${LocalDateTime.now()}")
            appendLine("Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}), ${Build.MANUFACTURER} ${Build.MODEL}")
            appendLine("Thread: $threadName")
            appendLine()
            append(sw.toString().take(30_000))
        }
        file(context).apply { parentFile?.mkdirs() }.writeText(text)
    }

    fun exists(context: Context) = file(context).let { it.exists() && it.length() > 0 }
    fun clear(context: Context) { file(context).delete() }
}

/**
 * Small diagnostic log of handled problems (v2.2): background sync, backups, start-up tasks.
 * Records only the place, a short note and the error type/message — never bill or claim content.
 * Capped at about 64 KB; shared together with the error report from Settings.
 */
object AppLog {
    @Volatile private var dir: File? = null
    private const val MAX_BYTES = 64 * 1024

    fun init(context: Context) { dir = File(context.filesDir, "crash") }
    fun file(context: Context) = File(context.filesDir, "crash/app-log.txt")
    fun exists(context: Context) = file(context).let { it.exists() && it.length() > 0 }

    fun w(where: String, note: String, error: Throwable? = null) {
        // Release builds write nothing to the shared system log (logcat), which other tools can read
        // over USB (MASVS-STORAGE-2); the private log file above is enough for error reports.
        if (com.tareimbursement.app.BuildConfig.DEBUG) try { android.util.Log.w("TaReimburse", "$where: $note", error) } catch (_: Throwable) { /* not available in plain unit tests */ }
        val d = dir ?: return
        try {
            val f = File(d, "app-log.txt"); d.mkdirs()
            val line = "${LocalDateTime.now().withNano(0)} [$where] $note" + (error?.let { " — ${it.javaClass.simpleName}: ${it.message.orEmpty().take(300)}" } ?: "") + "\n"
            synchronized(this) {
                if (f.length() > MAX_BYTES) f.writeText(f.readText().takeLast(MAX_BYTES / 2))
                f.appendText(line)
            }
        } catch (_: Throwable) { /* logging must never crash the app */ }
    }

    fun clear(context: Context) { file(context).delete() }
}
