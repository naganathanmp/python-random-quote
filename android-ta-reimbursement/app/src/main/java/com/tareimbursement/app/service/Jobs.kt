package com.tareimbursement.app.service

import android.net.Uri
import com.tareimbursement.app.core.EmployeeInfo
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File
import java.util.UUID

sealed class JobState {
    data class Running(val message: String, val done: Int = 0, val total: Int = 0) : JobState()
    data class ImportDone(val result: ImportResult) : JobState()
    data class GenerateDone(val outputs: ClaimOutputs) : JobState()
    data class Failed(val message: String) : JobState()
}

/**
 * Long-running work (reading bills, generating outputs) runs in an app-wide scope so it
 * survives screen rotation and navigation; screens observe progress by key.
 *
 * v2.2: with a [queueRoot], work also survives the app being closed or killed. Picked files are
 * first copied into a private queue folder and each one is removed only once it has been saved, so
 * [resumePending] (called at start-up) carries on with exactly the files that were not finished.
 * An interrupted statement is regenerated the same way, from a small marker file.
 */
class Jobs(
    private val importer: FileImporter,
    private val exporter: ExportManager,
    private val queueRoot: File? = null,
    /** Who the statement is for, when an interrupted one is regenerated at start-up. */
    private val employee: () -> EmployeeInfo? = { null },
    /** Whether a claim still exists (a queue for a deleted claim is dropped). */
    private val tripExists: suspend (Long) -> Boolean = { true },
    /** Runs before a statement is made (team claims: fetches everyone's bills and files). */
    private val beforeGenerate: suspend (Long) -> Unit = {},
    private val afterImport: (Long) -> Unit = {},
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val _states = MutableStateFlow<Map<String, JobState>>(emptyMap())
    val states: StateFlow<Map<String, JobState>> = _states

    fun importKey(tripId: Long) = "import-$tripId"
    fun generateKey(tripId: Long) = "generate-$tripId"

    private fun set(key: String, s: JobState?) = _states.update { if (s == null) it - key else it + (key to s) }
    fun clear(key: String) = set(key, null)
    fun isRunning(key: String) = _states.value[key] is JobState.Running

    private val importsDir get() = queueRoot?.let { File(it, "imports") }
    private val generateDir get() = queueRoot?.let { File(it, "generate") }

    fun startImport(tripId: Long, uris: List<Uri>, attachTo: Long? = null) {
        val key = importKey(tripId)
        if (isRunning(key) || uris.isEmpty()) return
        set(key, JobState.Running("Preparing ${uris.size} file(s)…", 0, uris.size))
        val root = importsDir
        scope.launch {
            try {
                if (root == null) {
                    val r = importer.importUris(tripId, uris, attachTo) { p -> set(key, JobState.Running(p.current, p.done, p.total)) }
                    set(key, JobState.ImportDone(r))
                    afterImport(tripId)
                    return@launch
                }
                val dir = File(root, "$tripId-${attachTo ?: 0}-${UUID.randomUUID()}")
                val skipped = mutableListOf<String>()
                val sources = importer.stageUris(uris, dir, skipped) { p -> set(key, JobState.Running(p.current, p.done, p.total)) }
                runQueued(key, tripId, attachTo, dir, sources, skipped)
            } catch (e: Throwable) {
                set(key, JobState.Failed(e.message ?: "Import failed"))
            }
        }
    }

    private suspend fun runQueued(key: String, tripId: Long, attachTo: Long?, dir: File, sources: List<FileImporter.Source>, skipped: MutableList<String>) {
        val r = importer.importFiles(tripId, sources, attachTo, dir, skipped, { p -> set(key, JobState.Running(p.current, p.done, p.total)) }) { it.delete() }
        dir.deleteRecursively()
        set(key, JobState.ImportDone(r))
        afterImport(tripId)
    }

    fun startGenerate(tripId: Long, employee: EmployeeInfo) {
        val key = generateKey(tripId)
        if (isRunning(key)) return
        set(key, JobState.Running("Starting…"))
        val marker = generateDir?.let { File(it, tripId.toString()) }
        try { marker?.apply { parentFile?.mkdirs() }?.writeText(System.currentTimeMillis().toString()) } catch (e: Exception) { AppLog.w("export", "could not note the export in progress", e) }
        scope.launch {
            try {
                set(key, JobState.Running("Getting the latest bills…"))
                beforeGenerate(tripId)
                val out = exporter.generate(tripId, employee) { step -> set(key, JobState.Running(step)) }
                set(key, JobState.GenerateDone(out))
            } catch (e: OutOfMemoryError) {
                set(key, JobState.Failed("Not enough memory to render all documents. Try removing very large files."))
            } catch (e: Throwable) {
                set(key, JobState.Failed(e.message ?: "Could not generate the statement"))
            } finally {
                marker?.delete()
            }
        }
    }

    /**
     * Carries on with imports and statements that were cut short when the app was closed.
     * Returns how many jobs were resumed.
     */
    suspend fun resumePending(): Int {
        var n = 0
        importsDir?.listFiles()?.filter { it.isDirectory }?.sortedBy { it.lastModified() }?.forEach { dir ->
            val parts = dir.name.split('-')
            val tripId = parts.getOrNull(0)?.toLongOrNull()
            val attachTo = parts.getOrNull(1)?.toLongOrNull()?.takeIf { it > 0 }
            val sources = queuedSources(dir)
            if (tripId == null || sources.isEmpty() || !tripExists(tripId)) { dir.deleteRecursively(); return@forEach }
            val key = importKey(tripId)
            if (isRunning(key)) return@forEach
            n++
            set(key, JobState.Running("Resuming import of ${sources.size} file(s)…", 0, sources.size))
            scope.launch {
                try { runQueued(key, tripId, attachTo, dir, sources, mutableListOf()) }
                catch (e: Throwable) { set(key, JobState.Failed(e.message ?: "Import failed")) }
            }
        }
        val who = employee()
        generateDir?.listFiles()?.forEach { marker ->
            val tripId = marker.name.toLongOrNull()
            if (tripId == null || who == null || !tripExists(tripId)) { marker.delete(); return@forEach }
            n++
            startGenerate(tripId, who)
        }
        return n
    }

    companion object {
        /**
         * Files still waiting in a queue folder, with their original names. Staged files are named
         * `src_<n>_<name>`; files unzipped from a ZIP sit in `zip_*` folders as `<n>_<name>`. A ZIP
         * that is still present is unzipped again, so its half-finished folder is left out.
         */
        fun queuedSources(dir: File): List<FileImporter.Source> {
            val top = dir.listFiles()?.filter { it.isFile }?.sortedBy { it.name }.orEmpty()
            val pendingZips = top.map { FileImporter.zipDirName(it) }.toSet()
            val fromTop = top.map { FileImporter.Source(it, it.name.removePrefix("src_").substringAfter('_')) }
            val fromZips = dir.listFiles()?.filter { it.isDirectory && it.name !in pendingZips }?.sortedBy { it.name }.orEmpty()
                .flatMap { d -> d.walkTopDown().filter { it.isFile }.sortedBy { it.path }.map { FileImporter.Source(it, it.name.substringAfter('_')) }.toList() }
            return fromTop + fromZips
        }
    }
}
