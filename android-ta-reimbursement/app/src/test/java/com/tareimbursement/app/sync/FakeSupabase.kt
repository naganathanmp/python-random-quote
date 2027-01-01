package com.tareimbursement.app.sync

import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.RecordedRequest
import okio.Buffer
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLDecoder
import java.util.UUID

/**
 * In-memory stand-in for the Supabase endpoints the app uses, enforcing the same access rules as
 * server/supabase-setup.sql (membership, owner-only project/member changes, creator-or-owner bill edits).
 */
class FakeSupabase : Dispatcher() {
    data class User(val id: String, val contact: String)
    val users = mutableMapOf<String, User>()          // contact -> user
    val projects = linkedMapOf<String, JSONObject>()
    val members = mutableListOf<JSONObject>()
    val tables = mapOf("expenses" to linkedMapOf<String, JSONObject>(), "attachments" to linkedMapOf(), "messages" to linkedMapOf())
    val files = mutableMapOf<String, ByteArray>()
    /** One-time e-mail link tokens (token_hash -> contact). */
    val links = mutableMapOf<String, String>()
    var lastOtpPath = ""
    private var clock = 0L
    var requests = 0

    // ---------------------------------------------------------------- personal splits (server/splits-setup.sql)
    val splitGroups = linkedMapOf<String, JSONObject>()
    val splitMembers = linkedMapOf<String, JSONObject>()
    val splitEntries = linkedMapOf<String, JSONObject>()
    /** False: only the claims script was run on this server. */
    var splitsSetUp = true

    private fun splitOwner(u: User, g: String) = splitGroups[g]?.optString("owner") == u.id
    private fun splitMember(u: User, g: String) = splitOwner(u, g) || splitMembers.values.any { it.optString("group_id") == g && it.optString("user_id") == u.id && it.optString("status") == "JOINED" }
    private fun speaks(u: User, member: String) = splitMembers[member]?.let { it.isNull("user_id") || it.optString("user_id") == u.id } ?: false

    /** The main rules of the real script; server/splits-test.sql checks the script itself on PostgreSQL. */
    private fun writeSplit(u: User, table: String, row: JSONObject): MockResponse? {
        val id = row.getString("id"); val ts = now()
        val t = when (table) { "split_groups" -> splitGroups; "split_members" -> splitMembers; else -> splitEntries }
        val cur = t[id]
        when (table) {
            "split_groups" -> if ((cur ?: row).optString("owner") != u.id) return err(403, "rls")
            "split_members" -> {
                val g = row.getString("group_id")
                if (!splitOwner(u, g) && cur?.optString("user_id") != u.id) return err(403, "rls")
                if (cur != null && !cur.isNull("user_id") && cur.optString("user_id") != u.id && cur.optString("upi_id") != row.optString("upi_id")) return err(400, "Only the person can change their own UPI ID")
            }
            else -> {
                if (!splitMember(u, row.getString("group_id"))) return err(403, "rls")
                val d = row.getJSONObject("data")
                if (listOf("payers", "shares").flatMap { d.getJSONObject(it).keys().asSequence().toList() }.any { splitMembers[it]?.optString("group_id") != row.getString("group_id") }) return err(400, "Someone in the split is not in this group")
                if (row.getString("kind") == "COMMENT") {
                    if (cur != null && cur.optString("created_by") != u.id) return err(400, "Only the writer can change a comment")
                    if (splitEntries[d.optString("ref")]?.optString("group_id") != row.getString("group_id")) return err(400, "The expense is not in this group")
                }
                fun sum(k: String) = d.getJSONObject(k).let { o -> o.keys().asSequence().sumOf { m -> o.getLong(m) } }
                if (sum("payers") != d.getLong("amount") || sum("shares") != d.getLong("amount")) return err(400, "The split does not add up to the amount")
                val payee = d.getJSONObject("shares").keys().asSequence().firstOrNull().orEmpty(); val st = row.optString("status")
                if (row.getString("kind") == "PAYMENT" && !speaks(u, payee) && (if (cur == null) st != "SENT" else st != cur.optString("status") || cur.optString("status") == "CONFIRMED" && row.optBoolean("deleted"))) return err(400, "Only the receiver can confirm a payment")
            }
        }
        val n = cur ?: JSONObject().also { t[id] = it; if (table == "split_entries") it.put("created_by", u.id); if (table == "split_members") it.put("user_id", JSONObject.NULL) }
        row.keys().forEach { k -> n.put(k, row.get(k)) }
        n.put("updated_at", ts); if (table == "split_entries") n.put("updated_by", u.id)
        return null
    }

    /** When true, every write gets the same time (tests rows sharing a timestamp at a page boundary). */
    var freezeClock = false
    private fun now(): String { if (!freezeClock || clock == 0L) clock++; return "2026-11-25T10:00:00.%06d+00:00".format(clock) }
    private fun json(code: Int, body: Any = "[]") = MockResponse().setResponseCode(code).setHeader("Content-Type", "application/json").setBody(body.toString())
    private fun err(code: Int, msg: String) = json(code, JSONObject().put("message", msg))

    private fun userOf(r: RecordedRequest): User? {
        val tok = r.getHeader("Authorization")?.removePrefix("Bearer ") ?: return null
        return users.values.firstOrNull { "tok-${it.id}" == tok }
    }

    private fun isOwner(u: User, pid: String) = projects[pid]?.optString("owner") == u.id
    private fun isMember(u: User, pid: String) = isOwner(u, pid) || members.any { it.optString("project_id") == pid && it.optString("user_id") == u.id && it.optString("status") == "JOINED" }

    private fun session(u: User) = JSONObject().put("access_token", "tok-${u.id}").put("refresh_token", "ref-${u.id}").put("expires_in", 3600)
        .put("user", JSONObject().put("id", u.id).put("email", if (u.contact.contains('@')) u.contact else "").put("phone", if (u.contact.contains('@')) "" else u.contact.removePrefix("+")))

    override fun dispatch(request: RecordedRequest): MockResponse {
        requests++
        if (down) return err(503, "service unavailable")
        val full = request.path ?: return err(404, "no path")
        val path = full.substringBefore('?')
        val query = full.substringAfter('?', "").split('&').filter { it.isNotBlank() }.associate { URLDecoder.decode(it.substringBefore('='), "UTF-8") to URLDecoder.decode(it.substringAfter('=', ""), "UTF-8") }
        val bytes = request.body.readByteArray()
        val body = String(bytes, Charsets.UTF_8)
        if (request.getHeader("apikey") != "anon-key-for-tests-0123456789") return err(401, "bad apikey")

        // ---------------- auth
        when (path) {
            "/auth/v1/otp" -> { lastOtpPath = full; return json(200, "{}") }
            "/auth/v1/verify" -> {
                val b = JSONObject(body)
                if (b.has("token_hash")) {
                    val contact = links.remove(b.getString("token_hash")) ?: return err(403, "Email link is invalid or has expired")
                    return json(200, session(users.getOrPut(contact) { User(UUID.randomUUID().toString(), contact) }))
                }
                if (b.optString("token") != "123456") return err(403, "Token has expired or is invalid")
                val contact = if (b.has("email")) b.getString("email") else b.getString("phone")
                val u = users.getOrPut(contact) { User(UUID.randomUUID().toString(), contact) }
                return json(200, session(u))
            }
            "/auth/v1/token" -> {
                val rt = JSONObject(body).optString("refresh_token")
                val u = users.values.firstOrNull { "ref-${it.id}" == rt } ?: return err(400, "invalid refresh")
                return json(200, session(u))
            }
            "/auth/v1/logout" -> return MockResponse().setResponseCode(204)
            "/auth/v1/user" -> {
                val u = userOf(request) ?: return err(401, "invalid JWT")
                return json(200, session(u).getJSONObject("user"))
            }
        }
        val u = userOf(request) ?: return err(401, "JWT expired")

        // ---------------- storage
        if (path.startsWith("/storage/v1/object/") && path.contains("/split-photos/")) {
            val key = URLDecoder.decode(path.substringAfter("/split-photos/"), "UTF-8")
            if (!splitMember(u, key.substringBefore('/'))) return err(403, "new row violates row-level security policy")
            if (request.method == "POST" && refuseUploads) return err(400, "Bucket not found")
            if (request.method == "POST" && key in files) return err(400, "The resource already exists")
            return if (request.method == "POST") { files[key] = bytes; json(200, JSONObject().put("Key", key)) }
            else files[key]?.let { MockResponse().setResponseCode(200).setBody(Buffer().write(it)) } ?: err(400, "Object not found")
        }
        if (path.startsWith("/storage/v1/object/")) {
            val key = URLDecoder.decode(path.substringAfter("/bills/"), "UTF-8")
            val pid = key.substringBefore('/')
            if (!isMember(u, pid)) return err(403, "new row violates row-level security policy")
            if (request.method == "POST" && refuseUploads) return err(400, "Bucket not found")
            return if (request.method == "POST") { files[key] = bytes; json(200, JSONObject().put("Key", key)) }
            else files[key]?.let { MockResponse().setResponseCode(200).setBody(Buffer().write(it)) } ?: err(404, "not found")
        }

        // ---------------- rpc
        if (path == "/rest/v1/rpc/accept_invites") {
            val out = JSONArray()
            members.filter { it.optString("contact") == u.contact && it.optString("status") != "REMOVED" && (it.isNull("user_id") || it.optString("user_id") == u.id) }.forEach {
                it.put("user_id", u.id).put("status", "JOINED").put("updated_at", now()); out.put(it.getString("project_id"))
            }
            return json(200, out)
        }

        if (path == "/rest/v1/rpc/accept_split_invites") {
            if (!splitsSetUp) return err(404, "Could not find the function public.accept_split_invites")
            val b = JSONObject(body); val out = JSONArray()
            splitMembers.values.filter { it.optString("contact") == u.contact && it.optString("status") == "INVITED" && (it.isNull("user_id") || it.optString("user_id") == u.id) }.forEach {
                it.put("user_id", u.id).put("status", "JOINED").put("name", b.optString("my_name").ifBlank { it.optString("name") }).put("upi_id", b.optString("my_upi")).put("updated_at", now()); out.put(it.getString("group_id"))
            }
            return json(200, out)
        }

        // v2.2 conditional bill save: same rules as row-level security; null when changed meanwhile or refused.
        if (path == "/rest/v1/rpc/ta_update_expense") {
            if (!conditionalSave) return err(404, "Could not find the function public.ta_update_expense")
            val b = JSONObject(body)
            val cur = tables.getValue("expenses")[b.getString("p_id")] ?: return json(200, "null")
            val pid = cur.getString("project_id")
            if (!isMember(u, pid) || (cur.optString("created_by") != u.id && !isOwner(u, pid))) return json(200, "null")
            if (cur.optString("updated_at") != b.getString("p_expected")) return json(200, "null")
            val ts = now()
            cur.put("data", b.getJSONObject("p_data")).put("deleted", b.getBoolean("p_deleted")).put("updated_at", ts)
            return json(200, JSONObject.quote(ts))
        }

        val table = path.removePrefix("/rest/v1/")
        if (table.startsWith("split_") && !splitsSetUp) return err(404, "Could not find the table")
        return when (request.method) {
            "GET" -> json(200, select(u, table, query))
            "POST" -> {
                val rows = JSONArray(body); val ids = mutableListOf<String>()
                for (i in 0 until rows.length()) { val r = rows.getJSONObject(i); val e = write(u, table, r, request.getHeader("Prefer").orEmpty()); if (e != null) return e; r.optString("id").takeIf { it.isNotBlank() }?.let { ids += it } }
                if (request.getHeader("Prefer").orEmpty().contains("return=representation") && table in tables)
                    json(201, JSONArray(ids.mapNotNull { tables.getValue(table)[it]?.let { r -> JSONObject(r.toString()) } }))
                else json(201, "")
            }
            else -> err(405, "method")
        }
    }

    private fun select(u: User, table: String, q: Map<String, String>): JSONArray {
        val rows: List<JSONObject> = when (table) {
            "projects" -> projects.values.filter { isMember(u, it.getString("id")) }
            "project_members" -> members.filter { isMember(u, it.getString("project_id")) || it.optString("user_id") == u.id || it.optString("contact") == u.contact }
            "split_groups" -> splitGroups.values.filter { splitMember(u, it.getString("id")) }
            "split_members" -> splitMembers.values.filter { splitMember(u, it.getString("group_id")) }
            "split_entries" -> splitEntries.values.filter { splitMember(u, it.getString("group_id")) }
            else -> tables.getValue(table).values.filter { isMember(u, it.getString("project_id")) }
        }
        var out = rows.filter { r ->
            q.all { (k, v) ->
                when {
                    k in setOf("select", "order", "limit", "on_conflict") -> true
                    k == "or" -> keysetAfter(r, v)
                    v.startsWith("eq.") -> r.optString(k) == v.removePrefix("eq.")
                    v.startsWith("in.(") -> r.optString(k) in v.removePrefix("in.(").removeSuffix(")").split(',')
                    v.startsWith("gt.") -> r.optString(k) > v.removePrefix("gt.")
                    else -> true
                }
            }
        }
        if (q["order"] == "updated_at.asc") out = out.sortedBy { it.optString("updated_at") }
        if (q["order"] == "updated_at.asc,id.asc") out = out.sortedWith(compareBy({ it.optString("updated_at") }, { it.optString("id") }))
        if (q["order"] == "id.asc") out = out.sortedBy { it.optString("id") }
        q["limit"]?.toIntOrNull()?.let { out = out.take(it) }
        return JSONArray(out.map { JSONObject(it.toString()) })
    }

    /** The whole server is unreachable for a while. */
    var down = false

    /** Storage refuses new files (tests that nothing is dropped). */
    var refuseUploads = false

    /** Server set up with the v2.2 script (conditional save available). */
    var conditionalSave = true

    /** Supports exactly the keyset filter the app sends: (updated_at.gt."T",and(updated_at.eq."T",id.gt.ID)). */
    private fun keysetAfter(r: JSONObject, v: String): Boolean {
        val m = Regex("""^\(updated_at\.gt\."([^"]+)",and\(updated_at\.eq\."([^"]+)",id\.gt\.([^)]+)\)\)$""").find(v) ?: error("unsupported or= filter: $v")
        val ts = m.groupValues[1]; val id = m.groupValues[3]
        val rt = r.optString("updated_at")
        return rt > ts || (rt == ts && r.optString("id") > id)
    }

    private fun write(u: User, table: String, row: JSONObject, prefer: String): MockResponse? {
        if (table.startsWith("split_")) return writeSplit(u, table, row)
        val ts = now()
        when (table) {
            "projects" -> {
                val id = row.getString("id"); val cur = projects[id]
                if (cur == null) { if (row.optString("owner") != u.id) return err(403, "rls"); projects[id] = JSONObject(row.toString()).put("updated_at", ts) }
                else { if (cur.optString("owner") != u.id) return err(403, "rls"); row.keys().forEach { k -> cur.put(k, row.get(k)) }; cur.put("updated_at", ts) }
            }
            "project_members" -> {
                val pid = row.getString("project_id")
                if (!isOwner(u, pid)) return err(403, "rls")
                val cur = members.firstOrNull { it.getString("project_id") == pid && it.getString("contact") == row.getString("contact") }
                if (cur == null) members += JSONObject(row.toString()).apply { if (!has("user_id")) put("user_id", JSONObject.NULL) }.put("updated_at", ts)
                else { row.keys().forEach { k -> cur.put(k, row.get(k)) }; cur.put("updated_at", ts) }
            }
            "messages" -> {
                val pid = row.getString("project_id"); if (!isMember(u, pid)) return err(403, "rls")
                tables.getValue(table)[row.getString("id")] = JSONObject(row.toString()).put("author", u.id).put("created_at", ts).put("updated_at", ts)
            }
            else -> {
                val pid = row.getString("project_id"); if (!isMember(u, pid)) return err(403, "rls")
                if (table == "attachments" && row.optString("expense_id") !in tables.getValue("expenses")) return err(409, "violates foreign key constraint")
                val t = tables.getValue(table); val cur = t[row.getString("id")]
                if (cur == null) t[row.getString("id")] = JSONObject(row.toString()).put("created_by", u.id).put("updated_at", ts)
                else {
                    if (cur.optString("created_by") != u.id && !isOwner(u, pid)) return err(403, "new row violates row-level security policy (USING expression)")
                    row.keys().forEach { k -> cur.put(k, row.get(k)) }; cur.put("updated_at", ts)
                }
            }
        }
        return null
    }
}
