package com.kosh.app

import android.app.Application
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.OpenableColumns
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.lifecycle.lifecycleScope
import androidx.room.Room
import com.kosh.app.data.KoshDb
import com.kosh.app.data.Prefs
import com.kosh.app.data.Repo
import com.kosh.app.service.AppLock
import com.kosh.app.service.AppLog
import com.kosh.app.service.DocImporter
import com.kosh.app.service.SecretStore
import com.kosh.app.service.SyncWorker
import com.kosh.app.service.WindowSecurity
import com.kosh.app.ui.AppNav
import com.kosh.app.ui.KoshTheme
import com.kosh.app.ui.LockScreen
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import net.zetetic.database.sqlcipher.SupportOpenHelperFactory

class AppContainer(ctx: Context) {
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    val prefs = Prefs(ctx)
    val secrets = SecretStore(ctx)
    val db: KoshDb by lazy {
        System.loadLibrary("sqlcipher")
        Room.databaseBuilder(ctx, KoshDb::class.java, KoshDb.NAME)
            .addMigrations(KoshDb.MIGRATION_1_2)
            .openHelperFactory(SupportOpenHelperFactory(secrets.dbPassphrase().toByteArray(Charsets.UTF_8)))
            .build()
    }
    val repo by lazy { Repo(db) }
    val docs by lazy { DocImporter(ctx, repo, secrets) }
}

class KoshApp : Application() {
    lateinit var container: AppContainer
    override fun onCreate() {
        super.onCreate()
        AppLog.init(this)
        container = AppContainer(this)
        SyncWorker.schedule(this)
    }
}

val Context.container: AppContainer get() = (applicationContext as KoshApp).container

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val c = container
        WindowSecurity.apply(this, c.prefs.ui.value)
        lifecycleScope.launch { c.prefs.ui.collect { ui -> WindowSecurity.apply(this@MainActivity, ui); if (!ui.appLock) AppLock.unlock() } }
        if (savedInstanceState == null) handleShare(intent)
        setContent {
            KoshTheme {
                val locked by AppLock.locked.collectAsState()
                Box(Modifier.fillMaxSize()) {
                    // While locked the data stays underneath, hidden from the screen and from accessibility services.
                    Box(if (locked) Modifier.fillMaxSize().clearAndSetSemantics { } else Modifier.fillMaxSize()) { AppNav() }
                    if (locked) LockScreen { AppLock.prompt(this@MainActivity, it) }
                }
            }
        }
    }

    override fun onStart() { super.onStart(); AppLock.onShown(this, container.prefs.ui.value.appLock) }
    override fun onStop() { super.onStop(); AppLock.onHidden() }
    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); handleShare(intent) }

    /** Statements shared from a mail or files app. Only content:// from other apps, at most 20 files of 15 MB. */
    @Suppress("DEPRECATION")
    private fun handleShare(intent: Intent?) {
        val uris: List<Uri> = try {
            when (intent?.action) {
                Intent.ACTION_SEND -> listOfNotNull(if (Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java) else intent.getParcelableExtra(Intent.EXTRA_STREAM))
                Intent.ACTION_SEND_MULTIPLE -> (if (Build.VERSION.SDK_INT >= 33) intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java) else intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM)).orEmpty()
                else -> emptyList()
            }
        } catch (e: RuntimeException) { emptyList() }
        val ok = uris.filter { it.scheme == "content" && it.authority?.startsWith(packageName) != true }.take(20)
        if (ok.isNotEmpty()) importUris(this, ok)
    }
}

/** Reads picked or shared files and imports each one; shows a short summary. */
fun importUris(ctx: Context, uris: List<Uri>) {
    val c = ctx.container
    c.appScope.launch {
        val notes = uris.map { uri ->
            try {
                val name = ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { cur ->
                    if (cur.moveToFirst()) { require(cur.isNull(1) || cur.getLong(1) <= 15_000_000) { "File too large" }; cur.getString(0) } else null
                } ?: "document"
                val bytes = ctx.contentResolver.openInputStream(uri)!!.use { it.readBytes() }
                require(bytes.size <= 15_000_000) { "File too large" }
                "$name: " + c.docs.import(name, bytes, null).message
            } catch (e: Exception) { AppLog.w("import", "file not read", e); "A file could not be read (${e.message ?: e.javaClass.simpleName})" }
        }
        withContext(Dispatchers.Main) { Toast.makeText(ctx, notes.joinToString("\n"), Toast.LENGTH_LONG).show() }
    }
}
