package com.tareimbursement.app

import android.app.Application
import android.content.Context
import com.tareimbursement.app.data.AppDatabase
import com.tareimbursement.app.data.Prefs
import com.tareimbursement.app.data.Repository
import com.tareimbursement.app.service.BackupManager
import com.tareimbursement.app.service.ExportManager
import com.tareimbursement.app.service.FileImporter
import com.tareimbursement.app.service.OnDeviceTextExtractor
import com.tareimbursement.app.service.TextExtractor
import kotlinx.coroutines.launch

/** Sync positions per project/table, in private preferences. */
class PrefsCursorStore(context: Context) : com.tareimbursement.app.service.sync.CursorStore {
    private val sp = context.getSharedPreferences("ta_sync", Context.MODE_PRIVATE)
    override fun get(key: String): String = sp.getString(key, "")!!
    override fun put(key: String, value: String) { sp.edit().putString(key, value).apply() }
    override fun clear(prefix: String) { sp.edit().apply { sp.all.keys.filter { it.startsWith(prefix) }.forEach { remove(it) } }.apply() }
}

/** Simple manual dependency container. */
class AppContainer(
    val context: Context,
    val db: AppDatabase,
    extractor: TextExtractor = OnDeviceTextExtractor(),
    renderer: com.tareimbursement.app.service.PageRenderer = com.tareimbursement.app.service.AndroidPageRenderer(),
    cipher: com.tareimbursement.app.service.SecretCipher = com.tareimbursement.app.service.KeystoreCipher(),
) {
    companion object { const val HF_TOKEN = "hf_token"; const val SESSION = "server_session"; const val PENDING_SIGN_IN = "pending_sign_in"; const val BACKUP_PASSWORD = "backup_password" }

    val prefs = Prefs(context)
    val repo = Repository(db, context.filesDir).also { it.whoAmI = { me() } }
    private fun me(): Pair<String, String> = prefs.profile.value.name to (supabase.session?.userId ?: "")
    /** App-wide background scope (AI reading, sync). */
    val appScope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Default)
    val secrets = com.tareimbursement.app.service.SecretStore(context, cipher)
    val models = com.tareimbursement.app.service.ai.ModelManager(context) { secrets.get(HF_TOKEN) }
    val ai = com.tareimbursement.app.service.ai.AiRunner(context, repo, models, { prefs.aiEnabled }, appScope)
    val importer = FileImporter(
        context.contentResolver, repo, extractor, context.cacheDir,
        uriAllowed = { com.tareimbursement.app.service.UriPolicy.isAllowedForImport(context, it) },
        aiEnabled = { prefs.aiEnabled && models.installed() != null },
        whoAmI = { me() },
    )
    val signing = com.tareimbursement.app.service.SigningIdentity(context)
    val exporter = ExportManager(repo, renderer, identity = { e -> signing.get(e.name, e.employeeCode, e.organisation) }, appVersion = BuildConfig.VERSION_NAME)
    val backup = BackupManager(context, { db }, password = { secrets.get(BACKUP_PASSWORD) })
    /** Imports and statements; queued in private storage so they resume after the app is closed (v2.2). */
    val jobs = com.tareimbursement.app.service.Jobs(
        importer, exporter, java.io.File(context.filesDir, "queue"),
        employee = { prefs.profile.value.toEmployee() },
        tripExists = { repo.trips.get(it) != null },
        // v2.4: a team statement is always made from everyone's latest bills and files.
        beforeGenerate = { id ->
            if (supabase.signedIn && repo.trips.get(id)?.shared == true) {
                try { sync.syncTrip(id, check = true) } catch (e: Exception) { com.tareimbursement.app.service.AppLog.w("sync", "sync before the statement failed", e) }
            }
        },
    ) { ai.kick() }

    // ---- Team sharing (Supabase). Off until the person enters a server and signs in.
    val supabase = com.tareimbursement.app.service.sync.SupabaseClient(
        { com.tareimbursement.app.service.sync.ServerConfig(prefs.serverUrl, prefs.serverKey) },
        object : com.tareimbursement.app.service.sync.SessionStore {
            override fun load() = com.tareimbursement.app.service.sync.Session.fromJson(secrets.get(SESSION))
            override fun save(s: com.tareimbursement.app.service.sync.Session?) { secrets.put(SESSION, s?.toJson()) }
            override fun loadPending() = secrets.get(PENDING_SIGN_IN)
            override fun savePending(v: String?) { secrets.put(PENDING_SIGN_IN, v) }
        },
    )
    val sync = com.tareimbursement.app.service.sync.SyncEngine(repo, supabase, PrefsCursorStore(context), saveAllClaims = { prefs.ui.value.saveAllClaims }) { prefs.profile.value.name }
    private val syncWaits = java.util.concurrent.ConcurrentHashMap<Long, kotlinx.coroutines.Job>()

    /**
     * Uploads local changes a few seconds after the last edit of a claim. New edits restart only the
     * wait, never an upload in progress. A background job does the same if the app is closed meanwhile.
     */
    fun scheduleSync(tripId: Long) {
        if (!supabase.signedIn) return
        com.tareimbursement.app.service.sync.SyncWorker.soon(context)
        syncWaits.put(tripId, appScope.launch {
            kotlinx.coroutines.delay(3000)
            appScope.launch {
                try { sync.saveIfWanted(tripId); sync.syncTrip(tripId) } catch (e: Exception) { com.tareimbursement.app.service.AppLog.w("sync", "claim upload failed; will retry", e) }
            }
        })?.cancel()
    }

    init {
        repo.onLocalChange = { scheduleSync(it) }
    }
    // ------------------------------------------------------------ v2.6 personal splits
    val splits = com.tareimbursement.app.data.SplitRepo(db, { prefs.profile.value.name }, { prefs.ui.value.upiId }, java.io.File(context.filesDir, "splits"))
    val splitSync by lazy {
        com.tareimbursement.app.service.sync.SplitSync(splits, supabase, PrefsCursorStore(context), { prefs.ui.value.splits }, { prefs.profile.value.name }, { prefs.ui.value.upiId })
    }
    private val splitWait = java.util.concurrent.atomic.AtomicReference<kotlinx.coroutines.Job?>()

    /** Sends and fetches personal splits now; quietly does nothing when they are off or nobody is signed in. */
    fun syncSplits(delayMs: Long = 0) {
        if (!prefs.ui.value.splits || !supabase.signedIn) return
        splitWait.getAndSet(appScope.launch {
            kotlinx.coroutines.delay(delayMs)
            appScope.launch { try { splitSync.syncAll() } catch (e: Exception) { com.tareimbursement.app.service.AppLog.w("splits", "sync failed; will retry", e) } }
        })?.cancel()
    }

    init { splits.onChange = { com.tareimbursement.app.service.sync.SyncWorker.soon(context); syncSplits(800) } }

    /** Files shared into the app from other apps, waiting for the user to pick a claim. */
    val openSplits = kotlinx.coroutines.flow.MutableStateFlow(false)
    val pendingShared = kotlinx.coroutines.flow.MutableStateFlow<List<android.net.Uri>>(emptyList())
}

class TaApp : Application() {
    lateinit var container: AppContainer

    override fun onCreate() {
        super.onCreate()
        com.tareimbursement.app.service.CrashLog.install(this, BuildConfig.VERSION_NAME)
        com.tareimbursement.app.service.AppLog.init(this)
        if (!::container.isInitialized) container = AppContainer(this, AppDatabase.build(this))
        // Finish any AI reading that was interrupted, and retry bills where the AI couldn't start.
        container.appScope.launch {
            try { if (container.models.installed() != null) container.repo.expenses.requeueAiLoadFailures() } catch (e: Exception) { com.tareimbursement.app.service.AppLog.w("start", "AI requeue failed", e) }
            container.ai.runQueue()
        }
        // Carry on with imports or statements that were cut short when the app was last closed.
        container.appScope.launch {
            try { container.jobs.resumePending() } catch (e: Exception) { com.tareimbursement.app.service.AppLog.w("start", "could not resume queued work", e) }
        }
        // Daily reminders and the weekly automatic backup.
        try { com.tareimbursement.app.service.HousekeepingWorker.schedule(this) } catch (e: Exception) { com.tareimbursement.app.service.AppLog.w("start", "reminder schedule failed", e) }
        if (container.supabase.signedIn) {
            com.tareimbursement.app.service.sync.SyncWorker.schedule(this)
            container.appScope.launch { try { container.sync.syncAll() } catch (e: Exception) { com.tareimbursement.app.service.AppLog.w("sync", "start-up sync failed", e) } }
            container.syncSplits()
        }
        // Clean stale import staging / restore leftovers and old camera captures (> 2 days).
        try {
            cacheDir.resolve("import").deleteRecursively()
            cacheDir.resolve("restore").deleteRecursively()
            val cutoff = System.currentTimeMillis() - 2L * 24 * 3600 * 1000
            cacheDir.resolve("camera").listFiles()?.filter { it.lastModified() < cutoff }?.forEach { it.delete() }
        } catch (e: Exception) { com.tareimbursement.app.service.AppLog.w("start", "cache clean-up failed", e) }
    }
}

val Context.container: AppContainer get() = (applicationContext as TaApp).container
