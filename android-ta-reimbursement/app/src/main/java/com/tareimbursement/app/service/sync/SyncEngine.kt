package com.tareimbursement.app.service.sync

import com.tareimbursement.app.core.ClaimStatus
import com.tareimbursement.app.data.AttachmentEntity
import com.tareimbursement.app.data.BillingEntity
import com.tareimbursement.app.data.EventType
import com.tareimbursement.app.data.ExpenseEntity
import com.tareimbursement.app.data.MessageEntity
import com.tareimbursement.app.data.Repository
import com.tareimbursement.app.data.TravellerEntity
import com.tareimbursement.app.data.TripEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.net.URLEncoder

/** Where each project's sync stopped, per table (server timestamps). */
interface CursorStore {
    fun get(key: String): String
    fun put(key: String, value: String)
    fun clear(prefix: String)
}

/** What arrived from team members in one sync (used for notifications). */
data class Incoming(val messages: List<MessageEntity> = emptyList(), val bills: Int = 0, val tripTitles: Set<String> = emptySet()) {
    operator fun plus(o: Incoming) = Incoming(messages + o.messages, bills + o.bills, tripTitles + o.tripTitles)
}

/** How complete a team claim is on this phone (v2.4), for the claim and statement screens. */
data class TeamFiles(
    /** Files teammates uploaded that are not on this phone yet. */
    val missing: Int = 0,
    /** Files on this phone that still have to be uploaded. */
    val waiting: Int = 0,
    /** Why something could not be uploaded, if anything was refused. */
    val problem: String? = null,
    val checkedAt: Long = 0,
)

/**
 * Keeps shared projects the same on every team member's phone. Changes are pushed row by row
 * (so one refused row never blocks the rest); the server's clock orders everything; a bill
 * edited on this phone and not yet uploaded is never overwritten by an older server copy.
 */
class SyncEngine(
    private val repo: Repository,
    private val client: SupabaseClient,
    private val cursors: CursorStore,
    /** v2.4: keep every claim on the server, not only the ones shared with a team. */
    private val saveAllClaims: () -> Boolean = { false },
    private val now: () -> Long = System::currentTimeMillis,
    private val myName: () -> String,
) {
    private val mutex = Mutex()
    private val _status = MutableStateFlow<String?>(null)
    val lastError: StateFlow<String?> = _status
    private val _syncing = MutableStateFlow(false)
    val syncing: StateFlow<Boolean> = _syncing

    private val _teamFiles = MutableStateFlow<Map<Long, TeamFiles>>(emptyMap())
    /** Per claim: files still on their way in or out. */
    val teamFiles: StateFlow<Map<Long, TeamFiles>> = _teamFiles

    /** Rows the server refused, with the time of the next try, so a refusal never becomes an upload loop. */
    private val retryAt = java.util.concurrent.ConcurrentHashMap<String, Long>()
    private val problems = java.util.concurrent.ConcurrentHashMap<Long, String>()
    private fun billKey(e: ExpenseEntity) = "${e.uid}@${e.updatedAt}"
    private fun resting(key: String) = (retryAt[key] ?: 0L) > now()
    private fun rest(key: String, tripId: Long, why: String) { retryAt[key] = now() + RETRY_MS; problems[tripId] = why }

    private fun me() = client.session ?: throw ApiException(401, "Please sign in to Team sharing first (Settings).")
    private fun q(v: String) = URLEncoder.encode(v, "UTF-8")
    private fun cursorKey(t: TripEntity, table: String) = "${t.uid}:$table"

    // ------------------------------------------------------------ sharing & invites

    /** Turns a local claim into a team project owned by the signed-in person. */
    suspend fun shareTrip(tripId: Long) = withContext(Dispatchers.IO) {
        mutex.withLock {
            val s = me()
            val t0 = repo.trips.get(tripId) ?: return@withLock
            if (t0.shared) return@withLock
            val people = repo.travellers.forTrip(tripId)
            val self = people.firstOrNull { it.isSelf } ?: TravellerEntity(tripId = tripId, name = myName().ifBlank { s.contact }, isSelf = true).let { it.copy(id = repo.travellers.insert(it)) }
            repo.travellers.update(self.copy(userUid = s.userId, contact = s.contact, inviteStatus = "JOINED"))
            // The server first: if the connection drops here, the claim simply stays unshared and can be shared again.
            val t = t0.copy(shared = true, ownerUid = s.userId, myRole = "OWNER", updatedAt = System.currentTimeMillis())
            client.upsert("projects", JSONObject().put("id", t.uid).put("owner", s.userId).put("data", tripData(t)).put("deleted", false))
            client.upsert("project_members", JSONObject().put("project_id", t.uid).put("contact", s.contact).put("user_id", s.userId)
                .put("role", "OWNER").put("status", "JOINED").put("display_name", self.name).put("traveller_uid", self.uid), onConflict = "project_id,contact")
            // Re-read: the claim may have been edited meanwhile. Marked for upload so such an edit goes up too.
            repo.trips.update((repo.trips.get(tripId) ?: return@withLock).copy(shared = true, ownerUid = s.userId, myRole = "OWNER", dirty = true))
            repo.expenses.forTrip(tripId).forEach { repo.expenses.update(it.copy(dirty = true)) }
            repo.attachments.forTrip(tripId).forEach { repo.attachments.update(it.copy(dirty = true)) }
            repo.logEvent(tripId, EventType.SHARED, "Saved on the team server")
        }
        syncTrip(tripId)
    }

    /**
     * Invites a traveller by e-mail or mobile. Returns the invitation text to send them
     * (WhatsApp / SMS / e-mail) — they join by signing in with that same e-mail or mobile.
     */
    suspend fun invite(tripId: Long, travellerId: Long, contact: String): String = withContext(Dispatchers.IO) {
        val c = SupabaseClient.normalizeContact(contact)
        require(SupabaseClient.isValidContact(c)) { "Enter a valid e-mail or mobile number" }
        mutex.withLock {
            me()
            val t = repo.trips.get(tripId) ?: error("Claim not found")
            require(t.shared && t.myRole == "OWNER") { "Only the project owner can invite people" }
            val p = repo.travellers.forTrip(tripId).firstOrNull { it.id == travellerId } ?: error("Person not found")
            // Sending the invitation again must not lock out someone who has already joined.
            val row = client.select("project_members", "project_id=eq.${t.uid}&contact=eq.${q(c)}&select=status,user_id")
            val joined = row.length() > 0 && row.getJSONObject(0).optString("status") == "JOINED"
            repo.travellers.update(p.copy(contact = c, inviteStatus = if (joined) "JOINED" else "INVITED"))
            client.upsert("project_members", JSONObject().put("project_id", t.uid).put("contact", c).put("display_name", p.name)
                .put("traveller_uid", p.uid).put("role", "MEMBER").put("status", if (joined) "JOINED" else "INVITED"), onConflict = "project_id,contact")
            pushTrip(repo.trips.get(tripId)!!.copy(dirty = true))
            "You're invited to the TA project \"${t.title}\" (${t.clientName}) in the TA Reimburse app.\n" +
                "1. Install TA Reimburse.\n2. Settings > Team sharing > sign in with $c.\n3. The project appears on your Claims screen - add your bills there."
        }
    }

    suspend fun removeMember(tripId: Long, travellerId: Long) = withContext(Dispatchers.IO) {
        mutex.withLock {
            val t = repo.trips.get(tripId) ?: return@withLock
            val p = repo.travellers.forTrip(tripId).firstOrNull { it.id == travellerId } ?: return@withLock
            if (t.shared && p.contact.isNotBlank()) client.upsert("project_members", JSONObject().put("project_id", t.uid).put("contact", p.contact).put("status", "REMOVED").put("user_id", JSONObject.NULL), onConflict = "project_id,contact")
            repo.travellers.update(p.copy(inviteStatus = "", userUid = ""))
        }
    }

    /**
     * Removes a team project from this phone. The owner also closes it on the server (members keep
     * their copy, marked as removed); a member just stops receiving it here.
     */
    suspend fun forget(tripId: Long) = withContext(Dispatchers.IO) {
        mutex.withLock {
            val t = repo.trips.get(tripId) ?: return@withLock
            cursors.put("hidden:${t.uid}", "1")
            cursors.clear("${t.uid}:")
            if (t.shared && t.myRole == "OWNER" && client.signedIn) {
                try { client.upsert("projects", JSONObject().put("id", t.uid).put("owner", t.ownerUid).put("deleted", true)) } catch (e: Exception) { com.tareimbursement.app.service.AppLog.w("sync", "server copy of a deleted claim not marked", e) }
            }
        }
    }

    suspend fun sendMessage(tripId: Long, body: String, expenseUid: String = ""): MessageEntity {
        val s = me()
        val m = MessageEntity(tripId = tripId, body = body.trim().take(4000), expenseUid = expenseUid, authorUid = s.userId, authorName = myName().ifBlank { s.contact })
        val id = repo.messages.insert(m)
        try { syncTrip(tripId) } catch (e: Exception) { com.tareimbursement.app.service.AppLog.w("chat", "message stays unsent; retried by the next sync", e) }
        return m.copy(id = id)
    }

    // ------------------------------------------------------------ sync

    /** Joins invitations, discovers new projects and syncs every shared claim. */
    suspend fun syncAll(): Incoming = withContext(Dispatchers.IO) {
        if (!client.signedIn) return@withContext Incoming()
        _syncing.value = true
        try {
            mutex.withLock {
                client.rpc("accept_invites", JSONObject().put("my_name", myName()))
                val visible = client.select("projects", "select=id,owner,data,deleted")
                for (i in 0 until visible.length()) {
                    val r = visible.getJSONObject(i)
                    if (r.optBoolean("deleted") || cursors.get("hidden:" + r.getString("id")).isNotBlank()) continue
                    val local = repo.trips.byUid(r.getString("id"))
                    if (local == null) createMemberCopy(r)
                    // Invited again after a removal (or restored from an older backup): connect the claim again.
                    else if (!local.shared) repo.trips.update(local.copy(shared = true, ownerUid = r.optString("owner"), myRole = roleFor(r)))
                }
            }
            var inc = Incoming()
            var failure: Exception? = null
            // One claim with a problem never stops the others.
            suspend fun each(block: suspend () -> Unit) { try { block() } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { failure = failure ?: e } }
            if (saveAllClaims()) unsavedClaims().forEach { t -> each { shareTrip(t.id) } }
            repo.trips.sharedTrips().forEach { t -> each { inc += syncTrip(t.id) } }
            failure?.let { throw it }
            _status.value = problems.values.firstOrNull()
            inc
        } catch (e: Exception) {
            _status.value = e.message ?: "Sync failed"
            throw e
        } finally { _syncing.value = false }
    }

    private fun roleFor(r: JSONObject) = if (r.optString("owner") == me().userId) "OWNER" else "MEMBER"

    /** Claims that exist only on this phone (not ones this person was removed from). */
    private suspend fun unsavedClaims() = repo.trips.all().filter { !it.shared && it.myRole != "REMOVED" }

    /** v2.4 "Save all my claims": puts this claim on the server if it isn't there yet. */
    suspend fun saveIfWanted(tripId: Long) {
        if (client.signedIn && saveAllClaims() && unsavedClaims().any { it.id == tripId }) shareTrip(tripId)
    }

    /** [check]: also compare the full lists of bills and files with the server now (before a statement). */
    suspend fun syncTrip(tripId: Long, check: Boolean = false): Incoming = withContext(Dispatchers.IO) {
        mutex.withLock {
            val s = me()
            val t0 = repo.trips.get(tripId) ?: return@withLock Incoming()
            if (!t0.shared) return@withLock Incoming()
            val owner = t0.ownerUid == s.userId
            problems.remove(tripId)
            // The owner may use several phones: take the server's claim details unless this phone has newer ones.
            if (owner && t0.dirty) pushTrip(t0) else pullTrip(t0)
            val t = repo.trips.get(tripId) ?: return@withLock Incoming()
            if (!t.shared) return@withLock Incoming()
            // A failed upload must not stop teammates' bills and files from arriving.
            var failure: Exception? = null
            try { pushExpenses(t); pushAttachments(t); pushMessages(t) }
            catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (e: ApiException) { if (e.code == 401) throw e; failure = e }
            catch (e: Exception) { failure = e }
            pullMembers(t, owner)
            var bills = pullExpenses(t, s.userId)
            val complete = pullAttachments(t)
            bills += reconcile(t, s.userId, check || !complete)
            val msgs = pullMessages(t, s.userId)
            repo.trips.get(tripId)?.let { cur ->
                if (owner && cur.dirty) pushTrip(cur)
                repo.trips.get(tripId)?.let { repo.trips.update(it.copy(syncedAt = System.currentTimeMillis())) }
            }
            failure?.let { throw it }
            Incoming(msgs, bills, if (msgs.isNotEmpty() || bills > 0) setOf(t.title) else emptySet())
        }
    }

    // ------------------------------------------------------------ completeness check (v2.4)

    private val checkedAt = java.util.concurrent.ConcurrentHashMap<Long, Long>()

    /**
     * Compares the lists of bills and files on this phone and on the server, and repairs both sides:
     * anything here that never reached the server is uploaded, anything there that never reached this
     * phone is fetched. Heals phones on which earlier versions skipped a file. Runs at the first sync
     * after the app starts, every ten minutes, while something is missing, and before a statement.
     */
    private suspend fun reconcile(t: TripEntity, myUid: String, force: Boolean): Int {
        val due = force || now() - (checkedAt[t.id] ?: 0L) > CHECK_MS || (_teamFiles.value[t.id]?.missing ?: 0) > 0
        if (!due) { publish(t, _teamFiles.value[t.id]?.missing ?: 0); return 0 }
        var fresh = 0
        val bills = allIds("expenses", t, "id,deleted")
        val liveBills = bills.filterValues { !it.optBoolean("deleted") }.keys
        val known = allIds("attachments", t, "id,expense_id,deleted")
        val files = known.filterValues { !it.optBoolean("deleted") && it.optString("expense_id") in liveBills }

        // Here but not on the server.
        var push = false
        val mine = repo.expenses.forTrip(t.id)
        mine.filter { !it.dirty && it.uid !in bills && (it.addedByUid.isBlank() || it.addedByUid == myUid) }.forEach { repo.expenses.update(it.copy(dirty = true)); push = true }
        val live = mine.map { it.id }.toSet()
        repo.attachments.forTrip(t.id).filter { !it.dirty && it.uid !in known && it.expenseId in live && repo.fileOf(it).exists() }
            .forEach { repo.attachments.update(it.copy(dirty = true, remotePath = "")); push = true }
        if (push) { pushExpenses(t); pushAttachments(t) }

        // On the server but not here.
        if (liveBills.any { repo.expenses.byUid(it) == null }) { cursors.put(cursorKey(t, "expenses"), ""); fresh = pullExpenses(t, myUid) }
        if (files.keys.any { isMissing(it) }) { cursors.put(cursorKey(t, "attachments"), ""); pullAttachments(t) }
        checkedAt[t.id] = now()
        publish(t, files.keys.count { isMissing(it) })
        return fresh
    }

    private suspend fun isMissing(uid: String): Boolean {
        val a = repo.attachments.byUid(uid) ?: return true
        if (a.deleted) return !a.dirty // deleted here and not uploaded yet: not missing
        return !repo.fileOf(a).exists()
    }

    private suspend fun publish(t: TripEntity, missing: Int) {
        val waiting = repo.attachments.dirtyForTrip(t.id).count { !it.deleted && it.remotePath.isBlank() }
        _teamFiles.value = _teamFiles.value + (t.id to TeamFiles(missing, waiting, problems[t.id], now()))
    }

    private fun allIds(table: String, t: TripEntity, columns: String): Map<String, JSONObject> {
        val out = LinkedHashMap<String, JSONObject>()
        var last = ""
        while (true) {
            val rows = client.select(table, "project_id=eq.${t.uid}&select=$columns&order=id.asc&limit=500" + if (last.isBlank()) "" else "&id=gt.$last")
            for (i in 0 until rows.length()) rows.getJSONObject(i).let { out[it.getString("id")] = it; last = it.getString("id") }
            if (rows.length() < 500) return out
        }
    }

    // ------------------------------------------------------------ push

    private suspend fun tripData(t: TripEntity): JSONObject = SyncMapper.tripJson(t, repo.travellers.forTrip(t.id), repo.entities.forTrip(t.id))

    private suspend fun pushTrip(t: TripEntity) {
        client.upsert("projects", JSONObject().put("id", t.uid).put("owner", t.ownerUid).put("data", tripData(t)).put("deleted", false))
        repo.trips.get(t.id)?.let { repo.trips.update(it.copy(dirty = false)) }
    }

    private suspend fun pushExpenses(t: TripEntity) {
        val people = repo.travellers.forTrip(t.id).associate { it.id to it.uid }
        val ents = repo.entities.forTrip(t.id).associate { it.id to "${it.name}|${it.code}" }
        for (e in repo.expenses.dirtyForTrip(t.id)) {
            if (resting(billKey(e))) { problems.putIfAbsent(t.id, REFUSED_BILL); continue }
            val data = SyncMapper.expenseJson(e, { people[it] }, { ents[it] })
            try {
                if (e.serverStamp.isBlank() || !conflictCheckAvailable) {
                    // New bill (or a server without the v2.2 conflict check): plain upsert.
                    val rows = client.upsertReturning("expenses", JSONObject().put("id", e.uid).put("project_id", t.uid).put("data", data).put("deleted", e.deleted))
                    stampFrom(rows)?.let { repo.expenses.setServerStamp(e.id, it) }
                    repo.expenses.clearDirty(e.id, e.updatedAt)
                    continue
                }
                // Saved only if nobody changed the bill since this phone last saw it.
                val newStamp = try {
                    parseRpcStamp(client.rpc("ta_update_expense", JSONObject().put("p_id", e.uid).put("p_expected", e.serverStamp).put("p_data", data).put("p_deleted", e.deleted)))
                } catch (x: ApiException) {
                    if (x.code != 404) throw x
                    // Server set up before v2.2: fall back to the old behaviour for this session.
                    conflictCheckAvailable = false
                    com.tareimbursement.app.service.AppLog.w("sync", "server has no edit-conflict check; re-run server/supabase-setup.sql")
                    val rows = client.upsertReturning("expenses", JSONObject().put("id", e.uid).put("project_id", t.uid).put("data", data).put("deleted", e.deleted))
                    stampFrom(rows) ?: ""
                }
                if (newStamp != null) {
                    if (newStamp.isNotBlank()) repo.expenses.setServerStamp(e.id, newStamp)
                    repo.expenses.clearDirty(e.id, e.updatedAt)
                } else resolveRejected(t, e)
            } catch (x: ApiException) {
                if (x.code == 401 || x.code == 0 || x.code >= 500) throw x
                com.tareimbursement.app.service.AppLog.w("sync", "bill change refused by the server (${x.code})", x)
                val onServer = e.serverStamp.isNotBlank() || client.select("expenses", "id=eq.${e.uid}&select=id").length() > 0
                if (!onServer && !e.deleted) {
                    // A new bill that exists only here: never forget it. Keep it for upload and say why.
                    rest(billKey(e), t.id, "$REFUSED_BILL ${x.message.orEmpty()}".trim())
                    continue
                }
                // Refused edit (e.g. someone else's bill): drop the local change and take the server copy again.
                repo.expenses.clearDirty(e.id, e.updatedAt)
                cursors.put(cursorKey(t, "expenses"), "")
            }
        }
    }

    /** Set false for the rest of the session when the server predates the v2.2 conflict check. */
    @Volatile private var conflictCheckAvailable = true

    /**
     * The conditional save changed nothing: either a teammate changed the bill meanwhile (a conflict:
     * their copy is kept and this phone's edit is described on the bill), or the server refused the
     * change (not this person's bill): the server copy is taken back.
     */
    private suspend fun resolveRejected(t: TripEntity, mine: ExpenseEntity) {
        val rows = client.select("expenses", "id=eq.${mine.uid}&select=id,data,deleted,updated_at")
        if (rows.length() == 0) { repo.expenses.clearDirty(mine.id, mine.updatedAt); cursors.put(cursorKey(t, "expenses"), ""); return }
        val r = rows.getJSONObject(0)
        val stamp = r.optString("updated_at")
        if (sameInstant(stamp, mine.serverStamp)) {
            // Unchanged on the server, so the save was refused: take the server copy again.
            com.tareimbursement.app.service.AppLog.w("sync", "bill change refused (not allowed for this person)")
            repo.expenses.clearDirty(mine.id, mine.updatedAt)
            cursors.put(cursorKey(t, "expenses"), "")
            return
        }
        val idOf = repo.travellers.forTrip(t.id).associate { it.uid to it.id }
        val entOf = repo.entities.forTrip(t.id).associate { "${it.name}|${it.code}" to it.id }
        if (r.optBoolean("deleted")) {
            repo.attachments.forExpense(mine.id).forEach { repo.fileOf(it).delete() }
            repo.expenses.update(mine.copy(deleted = true, dirty = false, serverStamp = stamp))
            return
        }
        val theirs = SyncMapper.expenseFrom(r.getJSONObject("data"), mine.uid, t.id, mine, { idOf[it] }, { entOf[it] })
        val note = SyncMapper.conflictNote(mine, theirs)
        repo.expenses.update(theirs.copy(id = mine.id, dirty = false, serverStamp = stamp, syncNote = note))
        repo.logEvent(t.id, EventType.UPDATED, "Edit conflict on a bill: a teammate's version was kept")
    }

    private suspend fun pushAttachments(t: TripEntity) {
        for (a in repo.attachments.dirtyForTrip(t.id)) {
            val e = repo.expenses.get(a.expenseId) ?: continue
            if (resting(a.uid)) { problems.putIfAbsent(t.id, REFUSED_FILE); continue }
            if (e.dirty && resting(billKey(e))) continue // goes up together with its bill
            if (a.remotePath.isBlank() && (a.deleted || e.deleted)) { repo.attachments.update(a.copy(dirty = false)); continue } // never uploaded, nothing to undo
            try {
                var path = a.remotePath
                if (!a.deleted && path.isBlank()) {
                    val f = repo.fileOf(a)
                    if (!f.exists()) { repo.attachments.update(a.copy(dirty = false)); continue }
                    path = "${t.uid}/${a.uid}.${a.extension}"
                    client.upload(path, f, a.mimeType)
                }
                client.upsert("attachments", JSONObject().put("id", a.uid).put("project_id", t.uid).put("expense_id", e.uid)
                    .put("storage_path", path.ifBlank { "${t.uid}/${a.uid}.${a.extension}" }).put("sha256", a.sha256).put("deleted", a.deleted)
                    .put("data", JSONObject().put("name", SyncMapper.clean(a.originalName, 300)).put("mime", a.mimeType).put("kind", a.kind).put("primary", a.isPrimary)
                        .put("size", a.sizeBytes).put("dHash", a.dHash ?: JSONObject.NULL).put("addedAt", a.addedAt)))
                repo.attachments.get(a.id)?.let { repo.attachments.update(it.copy(dirty = false, remotePath = path)) }
            } catch (x: ApiException) {
                if (x.code == 401 || x.code == 0 || x.code >= 500) throw x
                com.tareimbursement.app.service.AppLog.w("sync", "bill file refused by the server (${x.code})", x)
                if (a.remotePath.isBlank()) {
                    // The only copy is on this phone: keep it for upload and say why (before v2.4 it was silently given up).
                    rest(a.uid, t.id, if (x.code == 413) "A bill file is too large for the team server." else "$REFUSED_FILE ${x.message.orEmpty()}".trim())
                } else {
                    // A change to a teammate's file that isn't allowed: take the server copy again.
                    repo.attachments.get(a.id)?.let { repo.attachments.update(it.copy(dirty = false)) }
                    cursors.put(cursorKey(t, "attachments"), "")
                }
            }
        }
    }

    private suspend fun pushMessages(t: TripEntity) {
        for (m in repo.messages.unsent(t.id)) {
            client.insert("messages", JSONObject().put("id", m.uid).put("project_id", t.uid).put("expense_id", m.expenseUid.ifBlank { JSONObject.NULL })
                .put("author_name", m.authorName).put("body", m.body))
            repo.messages.update(m.copy(sent = true))
        }
    }

    // ------------------------------------------------------------ pull

    private suspend fun createMemberCopy(r: JSONObject) {
        val d = r.optJSONObject("data") ?: JSONObject()
        val base = TripEntity(title = "", clientName = "", projectCode = "", location = "", purpose = "", startEpochDay = 0, endEpochDay = 0,
            uid = r.getString("id"), ownerUid = r.optString("owner"), shared = true, myRole = roleFor(r))
        val t = SyncMapper.applyTrip(base, d)
        val id = repo.trips.insert(t)
        applyTravellers(repo.trips.get(id)!!, d)
        applyEntities(id, d)
        repo.logEvent(id, EventType.SHARED, "Joined the team project")
    }

    private suspend fun pullTrip(t: TripEntity) {
        var rows = client.select("projects", "id=eq.${t.uid}&select=id,owner,data,deleted")
        if (rows.length() == 0) {
            // Perhaps invited again and not joined yet: join, then look once more.
            client.rpc("accept_invites", JSONObject().put("my_name", myName()))
            rows = client.select("projects", "id=eq.${t.uid}&select=id,owner,data,deleted")
        }
        // Changed on this phone while the server was asked: keep the local edit, it is uploaded next.
        val cur = repo.trips.get(t.id) ?: return
        if (cur.myRole == "OWNER" && cur.dirty) return
        if (rows.length() == 0 || rows.getJSONObject(0).optBoolean("deleted")) {
            // No longer visible: removed from the team. Keep the local copy, read-only.
            repo.trips.update(cur.copy(shared = false, myRole = "REMOVED"))
            return
        }
        val d = rows.getJSONObject(0).optJSONObject("data") ?: return
        val updated = SyncMapper.applyTrip(cur, d)
        if (updated != cur) repo.trips.update(updated)
        applyTravellers(updated, d)
        applyEntities(t.id, d)
    }

    private suspend fun applyTravellers(t: TripEntity, d: JSONObject) {
        val remote = SyncMapper.travellers(d)
        if (remote.isEmpty()) return
        val me = client.session
        val local = repo.travellers.forTrip(t.id)
        remote.forEach { r ->
            val isMe = me != null && (r.userUid == me.userId || (r.userUid.isBlank() && r.contact.isNotBlank() && r.contact == me.contact))
            val cur = local.firstOrNull { it.uid == r.uid } ?: repo.travellers.byUid(r.uid)
            val row = (cur ?: TravellerEntity(tripId = t.id, name = r.name, uid = r.uid)).copy(
                tripId = t.id, name = r.name, employeeCode = r.code, userUid = r.userUid, contact = r.contact, inviteStatus = r.status,
                sortOrder = r.order, isSelf = isMe,
            )
            if (cur == null) repo.travellers.insert(row) else if (row != cur) repo.travellers.update(row)
        }
        val keep = remote.map { it.uid }.toSet()
        local.filter { it.uid !in keep }.forEach { repo.travellers.delete(it) }
    }

    private suspend fun applyEntities(tripId: Long, d: JSONObject) {
        val remote = SyncMapper.entities(d)
        val local = repo.entities.forTrip(tripId)
        if (remote.map { Triple(it.first, it.second, it.third) } == local.map { Triple(it.name, it.code, it.sharePercent) }) return
        remote.forEachIndexed { i, (name, code, share) ->
            val cur = local.firstOrNull { it.name == name && it.code == code }
            if (cur == null) repo.entities.insert(BillingEntity(tripId = tripId, name = name, code = code, sharePercent = share, sortOrder = i))
            else repo.entities.update(cur.copy(sharePercent = share, sortOrder = i))
        }
        local.filter { l -> remote.none { it.first == l.name && it.second == l.code } }.forEach { repo.entities.unassign(it.id); repo.entities.delete(it) }
    }

    /** Owner: learns who joined. Member: nothing to do (travellers come with the project). */
    private suspend fun pullMembers(t: TripEntity, owner: Boolean) {
        if (!owner) return
        val rows = client.select("project_members", "project_id=eq.${t.uid}&select=contact,user_id,status,traveller_uid,display_name")
        var changed = false
        val people = repo.travellers.forTrip(t.id)
        for (i in 0 until rows.length()) {
            val r = rows.getJSONObject(i)
            val p = people.firstOrNull { it.uid == r.optString("traveller_uid") } ?: people.firstOrNull { it.contact == r.optString("contact") } ?: continue
            val status = r.optString("status").let { if (it == "REMOVED") "" else it }
            val user = if (r.isNull("user_id")) "" else r.optString("user_id")
            if (p.inviteStatus != status || p.userUid != user) { repo.travellers.update(p.copy(inviteStatus = status, userUid = user)); changed = true }
        }
        if (changed) repo.trips.get(t.id)?.let { repo.trips.update(it.copy(dirty = true)) }
    }

    private suspend fun pullExpenses(t: TripEntity, myUid: String): Int {
        val key = cursorKey(t, "expenses")
        var cursor = cursors.get(key)
        var fromOthers = 0
        while (true) {
            val rows = client.select("expenses", "project_id=eq.${t.uid}&select=id,data,deleted,created_by,updated_at&order=updated_at.asc,id.asc&limit=500" + pageFilter(cursor))
            if (rows.length() == 0) break
            val idOf = repo.travellers.forTrip(t.id).associate { it.uid to it.id }
            val entOf = repo.entities.forTrip(t.id).associate { "${it.name}|${it.code}" to it.id }
            for (i in 0 until rows.length()) {
                val r = rows.getJSONObject(i)
                val uid = r.getString("id")
                cursor = cursorOf(r)
                val stamp = r.getString("updated_at")
                val local = repo.expenses.byUid(uid)
                // Edited here and not uploaded yet: kept; the upload then detects whether this is a conflict.
                if (local != null && local.dirty) continue
                if (r.optBoolean("deleted")) {
                    if (local != null && !local.deleted) {
                        repo.attachments.forExpense(local.id).forEach { repo.fileOf(it).delete() }
                        repo.expenses.update(local.copy(deleted = true, dirty = false, serverStamp = stamp))
                    }
                    continue
                }
                val e = SyncMapper.expenseFrom(r.getJSONObject("data"), uid, t.id, local?.takeIf { !it.deleted } ?: local?.copy(deleted = false), { idOf[it] }, { entOf[it] })
                    .copy(serverStamp = stamp)
                if (local == null) { repo.expenses.insert(e.copy(id = 0)); if (r.optString("created_by") != myUid) fromOthers++ }
                else if (e != local) repo.expenses.update(e.copy(id = local.id))
            }
            cursors.put(key, cursor)
            if (rows.length() < 500) break
        }
        return fromOthers
    }

    /**
     * Fetches teammates' files. A file that can't be placed or downloaded right now is retried from the
     * same position next time, but never holds up the files after it (before v2.4 a file of a bill
     * deleted before this phone saw it stopped every later file). Returns false if any has to be retried.
     */
    private suspend fun pullAttachments(t: TripEntity): Boolean {
        val key = cursorKey(t, "attachments")
        var cursor = cursors.get(key)
        var retryFrom: String? = null
        while (true) {
            val rows = client.select("attachments", "project_id=eq.${t.uid}&select=id,expense_id,storage_path,sha256,data,deleted,updated_at&order=updated_at.asc,id.asc&limit=200" + pageFilter(cursor))
            if (rows.length() == 0) break
            val gone = deletedBills(rows)
            for (i in 0 until rows.length()) {
                val r = rows.getJSONObject(i)
                val before = cursor
                cursor = cursorOf(r)
                val uid = r.getString("id")
                val local = repo.attachments.byUid(uid)
                if (local != null && local.dirty) continue
                if (r.optBoolean("deleted")) {
                    if (local != null) { repo.fileOf(local).delete(); repo.attachments.update(local.copy(deleted = true)) }
                    continue
                }
                val exp = repo.expenses.byUid(r.getString("expense_id"))
                if (exp == null) {
                    // Its bill was deleted before this phone saw it: skip for good. Otherwise the bill is still on its way.
                    if (r.getString("expense_id") !in gone) retryFrom = retryFrom ?: before
                    continue
                }
                if (exp.deleted) continue
                val d = r.optJSONObject("data") ?: JSONObject()
                val ext = r.getString("storage_path").substringAfterLast('.', "bin").filter { it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' }.take(5).ifEmpty { "bin" }
                val f = local?.let { repo.fileOf(it) } ?: File(repo.attachmentDir(t.id), "$uid.$ext")
                if (!f.exists()) try {
                    f.parentFile?.mkdirs()
                    client.download(r.getString("storage_path"), f)
                } catch (x: ApiException) {
                    if (x.code == 401 || x.code == 0) throw x
                    com.tareimbursement.app.service.AppLog.w("sync", "a teammate's file could not be fetched (${x.code}); will retry", x)
                    retryFrom = retryFrom ?: before
                    continue
                }
                if (local == null) {
                    repo.attachments.insert(AttachmentEntity(
                        expenseId = exp.id, tripId = t.id, storedPath = f.relativeTo(repo.filesDir).path, originalName = d.optString("name", f.name),
                        mimeType = d.optString("mime", "application/octet-stream"), kind = d.optString("kind", "OTHER"), isPrimary = d.optBoolean("primary", true),
                        sizeBytes = f.length(), addedAt = d.optLong("addedAt", System.currentTimeMillis()), uid = uid, sha256 = r.optString("sha256"),
                        dHash = if (d.isNull("dHash")) null else d.optLong("dHash"), remotePath = r.getString("storage_path"),
                    ))
                } else {
                    val upd = local.copy(expenseId = exp.id, isPrimary = d.optBoolean("primary", local.isPrimary), deleted = false, remotePath = r.getString("storage_path"))
                    if (upd != local) repo.attachments.update(upd)
                }
            }
            cursors.put(key, retryFrom ?: cursor)
            if (rows.length() < 200) break
        }
        return retryFrom == null
    }

    /** Of the bills these files belong to and this phone doesn't have: the ones deleted on the server. */
    private suspend fun deletedBills(rows: org.json.JSONArray): Set<String> {
        val unknown = (0 until rows.length()).map { rows.getJSONObject(it).getString("expense_id") }.distinct().filter { repo.expenses.byUid(it) == null }
        val gone = mutableSetOf<String>()
        unknown.chunked(50).forEach { part ->
            val found = client.select("expenses", "id=in.(${part.joinToString(",")})&select=id,deleted")
            for (i in 0 until found.length()) found.getJSONObject(i).let { if (it.optBoolean("deleted")) gone += it.getString("id") }
        }
        return gone
    }

    private suspend fun pullMessages(t: TripEntity, myUid: String): List<MessageEntity> {
        val key = cursorKey(t, "messages")
        var cursor = cursors.get(key)
        val incoming = mutableListOf<MessageEntity>()
        while (true) {
            val rows = client.select("messages", "project_id=eq.${t.uid}&select=id,expense_id,author,author_name,body,created_at,updated_at&order=updated_at.asc,id.asc&limit=500" + pageFilter(cursor))
            if (rows.length() == 0) break
            for (i in 0 until rows.length()) {
                val r = rows.getJSONObject(i)
                cursor = cursorOf(r)
                val uid = r.getString("id")
                val existing = repo.messages.byUid(uid)
                if (existing != null) { if (!existing.sent) repo.messages.update(existing.copy(sent = true)); continue }
                val m = MessageEntity(tripId = t.id, uid = uid, expenseUid = if (r.isNull("expense_id")) "" else r.optString("expense_id"),
                    authorUid = r.optString("author"), authorName = r.optString("author_name"), body = r.optString("body"),
                    createdAt = parseTime(r.optString("created_at")) ?: System.currentTimeMillis(), sent = true)
                repo.messages.insert(m)
                if (m.authorUid != myUid) incoming += m
            }
            cursors.put(key, cursor)
            if (rows.length() < 500) break
        }
        return incoming
    }

    companion object {
        /** How long a refused bill or file rests before it is tried again. */
        const val RETRY_MS = 15L * 60 * 1000
        /** How often the full lists are compared with the server. */
        const val CHECK_MS = 10L * 60 * 1000
        private const val REFUSED_BILL = "A bill could not be uploaded."
        private const val REFUSED_FILE = "A bill file could not be uploaded."

        /** updated_at of the first returned row, if any. */
        fun stampFrom(rows: org.json.JSONArray): String? = if (rows.length() > 0) rows.getJSONObject(0).optString("updated_at").ifBlank { null } else null
        /** RPC result: a JSON string with the new time, or null when nothing was saved. */
        fun parseRpcStamp(text: String): String? {
            val v = text.trim()
            if (v.isEmpty() || v == "null") return null
            return v.removeSurrounding("\"")
        }
        fun sameInstant(a: String, b: String): Boolean = a == b || (parseTime(a) != null && parseTime(a) == parseTime(b) && micros(a) == micros(b))
        private fun micros(s: String) = Regex("\\.(\\d+)").find(s)?.groupValues?.get(1)?.padEnd(6, '0') ?: "000000"

        /**
         * Keyset paging (v2.2): the cursor is "updated_at|id", and the next page starts after that exact
         * row, so rows sharing one timestamp at a page boundary are never skipped. An old cursor (time
         * only) still works.
         */
        fun pageFilter(cursor: String): String {
            if (cursor.isBlank()) return ""
            val ts = cursor.substringBefore('|'); val id = cursor.substringAfter('|', "")
            fun enc(v: String) = URLEncoder.encode(v, "UTF-8")
            return if (id.isBlank()) "&updated_at=gt.${enc(ts)}"
            else "&or=" + enc("(updated_at.gt.\"$ts\",and(updated_at.eq.\"$ts\",id.gt.$id))")
        }
        fun cursorOf(r: JSONObject) = r.getString("updated_at") + "|" + r.getString("id")

        fun parseTime(s: String): Long? = try { java.time.OffsetDateTime.parse(s).toInstant().toEpochMilli() } catch (e: Exception) { null }
        /** Members can add and edit their own bills; only the owner edits claim details and generates / submits. */
        fun canManage(t: TripEntity) = !t.shared || t.myRole == "OWNER"
        fun statusLabel(t: TripEntity) = if (t.myRole == "REMOVED") "Removed from team" else ClaimStatus.of(t.status).label
    }
}

