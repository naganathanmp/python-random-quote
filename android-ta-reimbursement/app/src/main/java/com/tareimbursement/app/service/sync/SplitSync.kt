package com.tareimbursement.app.service.sync

import com.tareimbursement.app.core.UpiLink
import com.tareimbursement.app.data.SplitEntry
import com.tareimbursement.app.data.SplitEvent
import com.tareimbursement.app.data.SplitGroup
import com.tareimbursement.app.data.SplitMember
import com.tareimbursement.app.data.SplitRepo
import com.tareimbursement.app.service.AppLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject

/** News from other people in my groups, for one short notification each. */
data class SplitNews(val lines: List<String> = emptyList())

/**
 * Keeps personal-split groups the same on every member's phone (v2.6). Separate from claims: its own
 * tables, its own errors, and it never runs while Personal splits is switched off.
 */
class SplitSync(
    private val repo: SplitRepo,
    private val client: SupabaseClient,
    private val cursors: CursorStore,
    private val enabled: () -> Boolean,
    private val myName: () -> String,
    private val myUpi: () -> String,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val dao get() = repo.dao
    private val mutex = Mutex()
    private val _problem = MutableStateFlow<String?>(null)
    /** What the person should know about the last sync; null when all is well. */
    val problem: StateFlow<String?> = _problem
    private val _setupNeeded = MutableStateFlow(false)
    /** The team server answers, but has no Personal splits tables yet: groups can't be shared. */
    val setupNeeded: StateFlow<Boolean> = _setupNeeded
    private val _syncedAt = MutableStateFlow(0L)
    /** When this phone last had everything from the server; 0 before that. */
    val syncedAt: StateFlow<Long> = _syncedAt
    private val retryAt = java.util.concurrent.ConcurrentHashMap<String, Long>()
    private val fullAt = java.util.concurrent.ConcurrentHashMap<String, Long>()

    private fun me() = client.session ?: throw ApiException(401, "Please sign in to Team sharing first (Settings).")

    /** Puts a group on the server, so the people in it can see it on their phones. */
    suspend fun share(groupId: Long) = withContext(Dispatchers.IO) {
        mutex.withLock {
            val s = me()
            val g = dao.group(groupId) ?: return@withLock
            if (g.shared) return@withLock
            val self = dao.members(groupId).first { it.isSelf }.let { it.copy(userUid = s.userId, contact = s.contact, status = "JOINED", name = myName().ifBlank { it.name }.take(60), upiId = myUpi()) }
            // Server first: if this fails, the group simply stays on this phone.
            pushGroup(g.copy(ownerUid = s.userId)); pushMember(g, self)
            dao.update(self.copy(dirty = false))
            dao.members(groupId).filter { !it.isSelf }.forEach { dao.update(it.copy(dirty = true)) }
            dao.entries(groupId).forEach { dao.update(it.copy(dirty = true)) }
            dao.update(g.copy(shared = true, ownerUid = s.userId, dirty = false))
        }
        syncAll()
    }

    /** Invites a person by e-mail or mobile and returns the text to send them. */
    suspend fun invite(memberId: Long, contact: String): String {
        val c = SupabaseClient.normalizeContact(contact)
        require(SupabaseClient.isValidContact(c)) { "Enter a valid e-mail or mobile number" }
        val m = dao.member(memberId) ?: error("Person not found")
        require(dao.members(m.groupId).none { it.id != m.id && it.contact == c && it.status != "REMOVED" }) { "Someone else in this group already uses $c" }
        try { share(m.groupId) } catch (e: ApiException) { if (e.code == 404) { _setupNeeded.value = true; _problem.value = SETUP; error(SETUP) } else throw e }
        val fresh = dao.member(memberId) ?: error("Person not found")
        if (fresh.status != "JOINED") dao.update(fresh.copy(contact = c, status = "INVITED", dirty = true))
        syncAll()
        val g = dao.group(m.groupId)!!
        return "Join \"${g.name}\" in the TA Reimburse app to split our shared expenses.\n1. Install TA Reimburse.\n2. Settings > Team sharing > sign in with $c.\n3. Settings > Personal splits > turn it on."
    }

    suspend fun syncAll(): SplitNews = withContext(Dispatchers.IO) {
        if (!enabled() || !client.signedIn) return@withContext SplitNews()
        mutex.withLock {
            try {
                val s = me()
                client.rpc("accept_split_invites", JSONObject().put("my_name", myName().take(60)).put("my_upi", myUpi().takeIf { UpiLink.isValidId(it) }.orEmpty()))
                _problem.value = null; _setupNeeded.value = false
                // My own changes to groups and people go first, so an invitation and its expenses arrive together.
                for (g in dao.groups().filter { it.shared && it.ownerUid == s.userId && it.dirty }) { pushGroup(g); dao.group(g.id)?.let { cur -> if (cur == g) dao.update(cur.copy(dirty = false)) } }
                val news = mutableListOf<String>()
                val rows = client.select("split_groups", "select=id,owner,name,combine,deleted")
                val seen = mutableSetOf<String>()
                var failure: Exception? = null
                for (i in 0 until rows.length()) {
                    val r = rows.getJSONObject(i); seen += r.getString("id")
                    try { syncGroup(r, s, news) }
                    catch (e: kotlinx.coroutines.CancellationException) { throw e }
                    catch (e: Exception) { failure = failure ?: e }          // one group never stops the others
                }
                // Removed from a group: keep my copy, but stop treating it as live.
                dao.groups().filter { it.shared && it.uid !in seen }.forEach { g ->
                    val self = dao.members(g.id).firstOrNull { it.isSelf }
                    if (self?.userUid == s.userId && g.ownerUid != s.userId) { dao.update(g.copy(shared = false)); dao.update(self.copy(status = "REMOVED")) }
                }
                failure?.let { throw it }
                _syncedAt.value = now()
                SplitNews(news.distinct())
            } catch (e: ApiException) {
                // 404: this server has not been given the Personal splits tables yet.
                if (e.code == 404) { _problem.value = SETUP; _setupNeeded.value = true; AppLog.w("splits", "server not set up for splits", e); return@withLock SplitNews() }
                _problem.value = e.message; throw e
            } catch (e: java.io.IOException) { _problem.value = "No connection. Changes will be sent when you're back online."; throw e }
        }
    }

    private fun pushGroup(g: SplitGroup) = client.upsert("split_groups", JSONObject().put("id", g.uid).put("owner", g.ownerUid).put("name", g.name).put("combine", g.combine).put("deleted", g.deleted))

    private fun pushMember(g: SplitGroup, m: SplitMember) {
        val row = JSONObject().put("id", m.uid).put("group_id", g.uid).put("name", m.name).put("contact", m.contact)
            .put("upi_id", m.upiId.takeIf { UpiLink.isValidId(it) }.orEmpty()).put("status", m.status)
        if (m.userUid.isNotBlank()) row.put("user_id", m.userUid)
        client.upsert("split_members", row)
    }

    private suspend fun syncGroup(r: JSONObject, s: Session, news: MutableList<String>) {
        val uid = r.getString("id"); val owner = r.getString("owner") == s.userId
        val old = dao.groupByUid(uid)
        if (old == null && r.optBoolean("deleted")) return
        val first = old == null
        val gid = old?.id ?: dao.insert(SplitGroup(uid = uid, name = r.getString("name"), combine = r.optBoolean("combine", true), shared = true, ownerUid = r.getString("owner")))
        val cur = dao.group(gid)!!
        if (!first && !cur.dirty) cur.copy(name = r.getString("name"), combine = r.optBoolean("combine", true), deleted = r.optBoolean("deleted"), shared = true, ownerUid = r.getString("owner")).let { if (it != cur) dao.update(it) }
        val g = dao.group(gid)!!

        // People: the owner's changes to others, and everyone's own row.
        dao.members(gid).filter { it.dirty && (owner || it.isSelf) }.forEach { m ->
            try { pushMember(g, m); dao.member(m.id)?.let { c -> if (c == m) dao.update(c.copy(dirty = false)) } }
            catch (e: ApiException) { if (!refused(e)) throw e; dao.update(m.copy(dirty = false)); AppLog.w("splits", "a person's change was refused", e) }
        }
        pullMembers(g, s)
        if (g.deleted) return
        pullEntries(g, s, news, quiet = first)
        syncPhotos(g, send = true)          // first, so the others find the photo when the expense arrives
        pushEntries(g)
        syncPhotos(g, send = false)
    }

    /** Bill photos: sends mine, fetches the others'. A photo that fails never holds up an expense. */
    private suspend fun syncPhotos(g: SplitGroup, send: Boolean) {
        for (e in dao.entries(g.id)) {
            val f = repo.photoFile(e.photo) ?: continue
            if (e.deleted || f.exists() != send) continue
            val key = "splitphoto:${e.photo}"; val path = "${g.uid}/${e.photo}"
            if (send && cursors.get(key).isNotBlank() || (retryAt[key] ?: 0L) > now()) continue
            try {
                if (send) try { client.upload(path, f, "image/jpeg", PHOTOS, replace = false) } catch (x: ApiException) { if (x.code != 409 && x.message?.contains("already exists", true) != true) throw x }
                else { f.parentFile?.mkdirs(); client.download(path, f, PHOTOS) }
                cursors.put(key, "1")
            } catch (x: ApiException) {
                if (x.code == 401 || x.code == 429 || x.code >= 500) throw x
                retryAt[key] = now() + SyncEngine.CHECK_MS
                AppLog.w("splits", "a bill photo could not be exchanged", x)
                // Not there yet: the other phone is still sending it.
                if (send) _problem.value = _problem.value ?: "One bill photo could not be sent. It will be tried again."
            }
        }
    }

    private suspend fun pullMembers(g: SplitGroup, s: Session) {
        val rows = client.select("split_members", "group_id=eq.${g.uid}&select=*")
        for (i in 0 until rows.length()) {
            val r = rows.getJSONObject(i)
            val old = dao.memberByUid(r.getString("id"))
            if (old != null && (old.dirty || old.groupId != g.id)) continue
            val user = if (r.isNull("user_id")) "" else r.optString("user_id")
            val upi = r.optString("upi_id").takeIf { UpiLink.isValidId(it) }.orEmpty()
            val n = (old ?: SplitMember(groupId = g.id, uid = r.getString("id"), name = "")).copy(
                name = r.optString("name"), contact = r.optString("contact"), userUid = user, status = r.optString("status"), isSelf = user == s.userId,
                // A UPI ID I typed for someone without an account stays on this phone.
                upiId = if (upi.isBlank() && user.isBlank()) old?.upiId.orEmpty() else upi,
            )
            if (old == null) dao.insert(n) else if (n != old) dao.update(n)
        }
    }

    private suspend fun pullEntries(g: SplitGroup, s: Session, news: MutableList<String>, quiet: Boolean) {
        val key = "split:${s.userId}:${g.uid}"
        // Every ten minutes (and after a start) the whole list is compared, so nothing is ever missed for long.
        val full = now() - (fullAt[g.uid] ?: 0L) > SyncEngine.CHECK_MS
        var cursor = if (full) "" else cursors.get(key)
        val members = dao.members(g.id); val self = members.firstOrNull { it.isSelf }?.uid
        fun name(uid: String) = members.firstOrNull { it.uid == uid }?.name ?: "Someone"
        while (true) {
            val rows = client.select("split_entries", "group_id=eq.${g.uid}&select=*&order=updated_at.asc,id.asc&limit=$PAGE" + SyncEngine.pageFilter(cursor))
            for (i in 0 until rows.length()) {
                val r = rows.getJSONObject(i); cursor = SyncEngine.cursorOf(r)
                val old = dao.entryByUid(r.getString("id"))
                if (old != null && old.stamp == r.getString("updated_at")) continue
                if (old != null && old.dirty) {
                    // Edited here and there: my edit is sent next; keep the other person's history lines.
                    val log = SplitEvent.json(SplitEvent.parse(old.log) + SplitEvent.parse(r.getJSONObject("data").optString("log")))
                    if (log != old.log) dao.update(old.copy(log = log)); continue
                }
                val n = fromServer(r, g.id, old); if (old == null) dao.insert(n) else { dao.update(n); if (old.photo != n.photo) repo.discardPhoto(old.photo) }
                if (quiet || r.optString("updated_by") == s.userId || n.deleted) continue
                val statusNew = old?.status != n.status
                when {
                    n.kind == SplitEntry.REQUEST && n.status == SplitEntry.OPEN && n.from == self -> news += "${name(n.to)} asked you for a payment in ${g.name}"
                    n.kind == SplitEntry.PAYMENT && n.status == SplitEntry.SENT && n.to == self && statusNew -> news += "${name(n.from)} says they paid you in ${g.name}. Check your bank, then confirm"
                    n.kind == SplitEntry.PAYMENT && n.status == SplitEntry.CONFIRMED && n.from == self && statusNew -> news += "${name(n.to)} confirmed your payment in ${g.name}"
                    n.kind == SplitEntry.PAYMENT && n.status == SplitEntry.REJECTED && n.from == self && statusNew -> news += "${name(n.to)} hasn't received your payment in ${g.name}"
                    n.kind == SplitEntry.COMMENT && old == null -> news += "New comment in ${g.name}"
                    n.kind == SplitEntry.EXPENSE && old == null && self in n.owed -> news += "New shared expense in ${g.name}"
                }
            }
            cursors.put(key, cursor)
            if (rows.length() < PAGE) break
        }
        fullAt[g.uid] = if (full) now() else fullAt[g.uid] ?: now()
    }

    private suspend fun pushEntries(g: SplitGroup) {
        for (e in dao.dirtyEntries(g.id)) {
            val key = "${e.uid}@${e.updatedAt}"
            if ((retryAt[key] ?: 0L) > now()) { _problem.value = _problem.value ?: REFUSED; continue }
            try {
                client.upsert("split_entries", JSONObject().put("id", e.uid).put("group_id", g.uid).put("kind", e.kind).put("status", e.status).put("deleted", e.deleted).put("data", toServer(e)))
                dao.uploaded(e.id, e.updatedAt)
            } catch (x: ApiException) {
                if (!refused(x)) throw x
                AppLog.w("splits", "an entry was refused", x)
                // Someone else got there first (e.g. the payment is already confirmed): show what the server has.
                val rows = client.select("split_entries", "id=eq.${e.uid}&select=*")
                if (rows.length() > 0) { dao.entry(e.id)?.let { c -> if (c.updatedAt == e.updatedAt) dao.update(fromServer(rows.getJSONObject(0), g.id, c)) }; _problem.value = "One change wasn't accepted: ${x.message}" }
                else { retryAt[key] = now() + SyncEngine.CHECK_MS; _problem.value = "$REFUSED ${x.message.orEmpty()}".trim() }
            }
        }
    }

    /** The server understood and said no (as opposed to: signed out, busy, unreachable, or not set up). */
    private fun refused(e: ApiException) = e.code in 400..499 && e.code !in setOf(401, 404, 408, 429)

    private fun toServer(e: SplitEntry) = JSONObject().put("title", e.title).put("amount", e.paise).put("date", e.epochDay).put("category", e.category).put("note", e.note).put("mode", e.mode)
        .put("payers", JSONObject(e.payers)).put("shares", JSONObject(e.shares)).put("weights", JSONObject(e.weights)).put("ref", e.ref).put("log", e.log)
        .put("currency", e.currency).put("foreignAmount", e.foreignAmount).put("fxRate", e.rate).put("photo", e.photo)

    private fun fromServer(r: JSONObject, groupId: Long, old: SplitEntry?): SplitEntry {
        val d = r.getJSONObject("data")
        val cur = d.optString("currency", "INR").takeIf { Regex("^[A-Z]{3}$").matches(it) } ?: "INR"
        return SplitEntry(
            id = old?.id ?: 0, groupId = groupId, uid = r.getString("id"), kind = r.getString("kind"), title = d.optString("title"), paise = d.getLong("amount"),
            epochDay = d.optLong("date"), category = d.optString("category", "Other"), note = d.optString("note"), mode = d.optString("mode", "EQUAL"),
            payers = d.getJSONObject("payers").toString(), shares = d.getJSONObject("shares").toString(), weights = d.optJSONObject("weights")?.toString() ?: "{}",
            status = r.optString("status"), ref = d.optString("ref"), log = d.optString("log", "[]"), createdByUid = r.optString("created_by"),
            updatedAt = SyncEngine.parseTime(r.getString("updated_at")) ?: now(), dirty = false, deleted = r.optBoolean("deleted"), stamp = r.getString("updated_at"),
            currency = cur, foreignAmount = d.optString("foreignAmount").take(20), rate = d.optString("fxRate").take(20), photo = d.optString("photo").takeIf { repo.photoFile(it) != null }.orEmpty(),
        )
    }

    companion object {
        private const val PHOTOS = "split-photos"
        private const val PAGE = 200
        private const val REFUSED = "One entry could not be sent."
        const val SETUP = "Your team server isn't set up for Personal splits yet. The person who set it up needs to run splits-setup.sql once. Until then, groups stay on this phone."
    }
}
