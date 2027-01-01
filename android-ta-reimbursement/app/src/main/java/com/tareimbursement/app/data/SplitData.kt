package com.tareimbursement.app.data

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Update
import androidx.room.withTransaction
import com.tareimbursement.app.core.Splits
import kotlinx.coroutines.flow.Flow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.time.LocalDate
import java.util.UUID

/** A group of people who share personal spending. Never linked to a claim. */
@Entity(tableName = "split_groups", indices = [Index(value = ["uid"], unique = true)])
data class SplitGroup(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val uid: String = UUID.randomUUID().toString(),
    val name: String,
    val combine: Boolean = true,
    /** On the team server, visible to its members only. */
    val shared: Boolean = false,
    val ownerUid: String = "",
    val createdAt: Long = System.currentTimeMillis(),
    val dirty: Boolean = false,
    val deleted: Boolean = false,
)

@Entity(
    tableName = "split_members", indices = [Index("groupId"), Index(value = ["uid"], unique = true)],
    foreignKeys = [ForeignKey(entity = SplitGroup::class, parentColumns = ["id"], childColumns = ["groupId"], onDelete = ForeignKey.CASCADE)],
)
data class SplitMember(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val groupId: Long,
    val uid: String = UUID.randomUUID().toString(),
    val name: String,
    /** E-mail or mobile used for the invitation. */
    val contact: String = "",
    val userUid: String = "",
    val upiId: String = "",
    /** "", INVITED, JOINED or REMOVED. */
    val status: String = "",
    val isSelf: Boolean = false,
    val dirty: Boolean = false,
)

/** An expense, a payment between two people, a request for a payment, or a comment on an expense. */
@Entity(
    tableName = "split_entries", indices = [Index("groupId"), Index(value = ["uid"], unique = true)],
    foreignKeys = [ForeignKey(entity = SplitGroup::class, parentColumns = ["id"], childColumns = ["groupId"], onDelete = ForeignKey.CASCADE)],
)
data class SplitEntry(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val groupId: Long,
    val uid: String = UUID.randomUUID().toString(),
    val kind: String = EXPENSE,
    val title: String = "",
    val paise: Long,
    val epochDay: Long = LocalDate.now().toEpochDay(),
    val category: String = "Other",
    val note: String = "",
    val mode: String = Splits.Mode.EQUAL.name,
    /** JSON member uid → paise. For a payment: the payer, and in [shares] the receiver. */
    val payers: String,
    val shares: String,
    /** JSON member uid → what was typed for the split, to reopen it as entered. */
    val weights: String = "{}",
    /** Payment: SENT, CONFIRMED, REJECTED. Request: OPEN, DECLINED. */
    val status: String = "",
    /** Payment: UPI reference number, or "Cash". Comment: the uid of the expense it is about. */
    val ref: String = "",
    /** JSON list of {by, at, what}: the entry's history. */
    val log: String = "[]",
    val createdByUid: String = "",
    val updatedAt: Long = System.currentTimeMillis(),
    val dirty: Boolean = false,
    val deleted: Boolean = false,
    /** The server's updated_at of the copy on this phone. */
    val stamp: String = "",
    /** v2.8: what the bill was in. [paise] always holds the rupee value, which is what is split. */
    val currency: String = "INR",
    /** For a foreign bill, the amount and the rupees per unit as typed. */
    val foreignAmount: String = "",
    val rate: String = "",
    /** File name of the bill photo in [SplitRepo.photoDir]. */
    val photo: String = "",
) {
    val paid: Map<String, Long> get() = mapOf(payers)
    val owed: Map<String, Long> get() = mapOf(shares)
    val from: String get() = paid.keys.firstOrNull().orEmpty()
    val to: String get() = owed.keys.firstOrNull().orEmpty()
    val date: LocalDate get() = LocalDate.ofEpochDay(epochDay)
    /** Counts towards balances: expenses, and payments the receiver has confirmed. */
    val counts: Boolean get() = !deleted && (kind == EXPENSE || kind == PAYMENT && status == CONFIRMED)

    companion object {
        const val EXPENSE = "EXPENSE"; const val PAYMENT = "PAYMENT"; const val REQUEST = "REQUEST"; const val COMMENT = "COMMENT"
        const val SENT = "SENT"; const val CONFIRMED = "CONFIRMED"; const val REJECTED = "REJECTED"
        const val OPEN = "OPEN"; const val DECLINED = "DECLINED"
        fun json(m: Map<String, Long>): String = JSONObject().apply { m.forEach { (k, v) -> put(k, v) } }.toString()
        fun mapOf(s: String): Map<String, Long> = try { JSONObject(s).let { o -> o.keys().asSequence().associateWith { o.getLong(it) } } } catch (e: Exception) { emptyMap() }
    }
}

data class SplitEvent(val by: String, val at: Long, val what: String) {
    companion object {
        fun parse(s: String): List<SplitEvent> = try {
            JSONArray(s).let { a -> (0 until a.length()).map { a.getJSONObject(it).let { o -> SplitEvent(o.optString("by"), o.optLong("at"), o.optString("what")) } } }
        } catch (e: Exception) { emptyList() }
        /** The newest 30 events, oldest first. */
        fun json(l: List<SplitEvent>): String = JSONArray().apply {
            l.distinct().sortedBy { it.at }.takeLast(30).forEach { put(JSONObject().put("by", it.by).put("at", it.at).put("what", it.what)) }
        }.toString()
    }
}

@Dao
interface SplitDao {
    @Insert suspend fun insert(g: SplitGroup): Long
    @Insert suspend fun insert(m: SplitMember): Long
    @Insert suspend fun insert(e: SplitEntry): Long
    @Update suspend fun update(g: SplitGroup)
    @Update suspend fun update(m: SplitMember)
    @Update suspend fun update(e: SplitEntry)

    @Query("SELECT * FROM split_groups WHERE deleted = 0 ORDER BY createdAt DESC") fun observeGroups(): Flow<List<SplitGroup>>
    @Query("SELECT * FROM split_members ORDER BY isSelf DESC, id") fun observeMembers(): Flow<List<SplitMember>>
    @Query("SELECT * FROM split_entries ORDER BY epochDay DESC, id DESC") fun observeEntries(): Flow<List<SplitEntry>>

    @Query("SELECT * FROM split_groups") suspend fun groups(): List<SplitGroup>
    @Query("SELECT * FROM split_groups WHERE id = :id") suspend fun group(id: Long): SplitGroup?
    @Query("SELECT * FROM split_groups WHERE uid = :uid") suspend fun groupByUid(uid: String): SplitGroup?
    @Query("SELECT * FROM split_members WHERE groupId = :g ORDER BY isSelf DESC, id") suspend fun members(g: Long): List<SplitMember>
    @Query("SELECT * FROM split_members WHERE id = :id") suspend fun member(id: Long): SplitMember?
    @Query("SELECT * FROM split_members WHERE uid = :uid") suspend fun memberByUid(uid: String): SplitMember?
    @Query("DELETE FROM split_members WHERE id = :id") suspend fun deleteMember(id: Long)
    @Query("SELECT * FROM split_entries WHERE groupId = :g ORDER BY epochDay DESC, id DESC") suspend fun entries(g: Long): List<SplitEntry>
    @Query("SELECT * FROM split_entries WHERE id = :id") suspend fun entry(id: Long): SplitEntry?
    @Query("SELECT * FROM split_entries WHERE uid = :uid") suspend fun entryByUid(uid: String): SplitEntry?
    @Query("SELECT * FROM split_entries WHERE groupId = :g AND dirty = 1 ORDER BY id") suspend fun dirtyEntries(g: Long): List<SplitEntry>
    @Query("SELECT COUNT(*) FROM split_entries WHERE photo = :name") suspend fun withPhoto(name: String): Int
    /** Marks as uploaded only if it was not edited again during the upload. */
    @Query("UPDATE split_entries SET dirty = 0 WHERE id = :id AND updatedAt = :at") suspend fun uploaded(id: Long, at: Long)
}

/** All changes to personal splits on this phone. */
class SplitRepo(private val db: AppDatabase, private val myName: () -> String, private val myUpi: () -> String, val photoDir: File = File(System.getProperty("java.io.tmpdir"), "splits")) {
    val dao: SplitDao get() = db.splits()
    /** Called after a change to a group that is on the server. */
    var onChange: () -> Unit = {}

    private suspend fun changed(groupId: Long) { if (dao.group(groupId)?.shared == true) onChange() }
    private fun me() = myName().trim().ifBlank { "Me" }
    private fun event(old: String, what: String) = SplitEvent.json(SplitEvent.parse(old) + SplitEvent(me(), System.currentTimeMillis(), what))

    suspend fun createGroup(name: String, people: List<Pair<String, String>>): Long = db.withTransaction {
        val g = dao.insert(SplitGroup(name = name.trim().take(60)))
        dao.insert(SplitMember(groupId = g, name = me(), upiId = myUpi(), isSelf = true))
        people.map { it.first.trim().take(60) to it.second }.filter { it.first.isNotBlank() }.distinctBy { it.first.lowercase() }
            .filter { !it.first.equals(me(), true) }.forEach { (n, contact) -> dao.insert(SplitMember(groupId = g, name = n, contact = contact)) }
        g
    }

    suspend fun saveGroup(g: SplitGroup) {
        dao.update(g.copy(name = g.name.trim().take(60).ifBlank { dao.group(g.id)?.name ?: "Group" }, dirty = true))
        if (g.deleted) dao.entries(g.id).forEach { dropPhoto(it.photo) }
        changed(g.id)
    }

    // ------------------------------------------------------------ bill photos
    /** The file for a photo, or null when the name is not one this app makes (it can come from another phone). */
    fun photoFile(name: String): File? = if (PHOTO.matches(name)) File(photoDir, name) else null
    private fun dropPhoto(name: String) { photoFile(name)?.delete() }
    /** Keeps a smaller copy of the picture, without its hidden details such as the place it was taken. */
    fun addPhoto(jpeg: ByteArray): String {
        val name = "${UUID.randomUUID()}.jpg"
        photoDir.mkdirs(); File(photoDir, name).writeBytes(jpeg); return name
    }
    /** A photo that was picked but never saved with an expense. */
    suspend fun discardPhoto(name: String) { if (dao.withPhoto(name) == 0) dropPhoto(name) }

    /** Removes photos that were picked but never saved, a day later. */
    suspend fun cleanPhotos(now: Long = System.currentTimeMillis()) {
        photoDir.listFiles().orEmpty().filter { now - it.lastModified() > 24L * 3600 * 1000 && dao.withPhoto(it.name) == 0 }.forEach { it.delete() }
    }

    // ------------------------------------------------------------ comments
    suspend fun comment(expense: SplitEntry, text: String) {
        val t = text.trim().take(500)
        require(t.isNotBlank()) { "Write a comment first" }
        dao.insert(SplitEntry(groupId = expense.groupId, kind = SplitEntry.COMMENT, paise = 0, note = t, payers = "{}", shares = "{}", ref = expense.uid, log = event("[]", "added this"), dirty = true))
        changed(expense.groupId)
    }

    suspend fun addMember(groupId: Long, name: String): Long {
        val n = name.trim().take(60)
        require(n.isNotBlank()) { "Enter a name" }
        require(dao.members(groupId).none { it.status != "REMOVED" && it.name.equals(n, true) }) { "$n is already in this group" }
        return dao.insert(SplitMember(groupId = groupId, name = n, dirty = true)).also { changed(groupId) }
    }

    suspend fun saveMember(m: SplitMember) { dao.update(m.copy(dirty = true)); changed(m.groupId) }

    /** Only someone with no expenses or payments can go, otherwise balances would stop adding up. */
    suspend fun removeMember(m: SplitMember) {
        require(!m.isSelf) { "You can't remove yourself" }
        require(dao.entries(m.groupId).none { !it.deleted && (m.uid in it.paid || m.uid in it.owed) }) { "${m.name} is part of an expense or payment here. Delete those first." }
        if (dao.group(m.groupId)?.shared == true) { dao.update(m.copy(status = "REMOVED", dirty = true)); changed(m.groupId) } else dao.deleteMember(m.id)
    }

    /** My UPI ID changed: use it in every group. */
    suspend fun applyMyUpi(upi: String) {
        dao.groups().forEach { g -> dao.members(g.id).filter { it.isSelf && it.upiId != upi }.forEach { dao.update(it.copy(upiId = upi, dirty = true)); changed(g.id) } }
    }

    /** Saves a new or edited expense; the totals must match. */
    suspend fun saveExpense(e: SplitEntry): Long {
        require(e.title.isNotBlank()) { "Say what it was for" }
        require(e.paise in 1..Splits.MAX_PAISE) { "Enter the amount" }
        require(e.paid.values.sum() == e.paise) { "What people paid must add up to the amount" }
        require(e.owed.values.sum() == e.paise) { "The split must add up to the amount" }
        require(e.currency == "INR" || Splits.convert(e.foreignAmount, e.rate) == e.paise) { "Enter the amount and the exchange rate" }
        val old = if (e.id == 0L) null else dao.entry(e.id)
        val what = when {
            old == null -> "added this"
            old.paise != e.paise -> "changed the amount from ₹${Splits.text(old.paise)} to ₹${Splits.text(e.paise)}"
            old.paid != e.paid -> "changed who paid"
            old.owed != e.owed -> "changed the split"
            old.photo != e.photo -> if (e.photo.isBlank()) "removed the photo" else if (old.photo.isBlank()) "added a photo" else "changed the photo"
            else -> "edited this"
        }
        val n = e.copy(kind = SplitEntry.EXPENSE, title = e.title.trim().take(100), note = e.note.trim().take(500), log = event(old?.log ?: "[]", what),
            stamp = old?.stamp.orEmpty(), updatedAt = System.currentTimeMillis(), dirty = true)
        val id = if (old == null) dao.insert(n) else { dao.update(n); n.id }
        if (old != null && old.photo != e.photo) dropPhoto(old.photo)
        changed(e.groupId); return id
    }

    private suspend fun change(id: Long, what: String, f: (SplitEntry) -> SplitEntry) {
        val e = dao.entry(id) ?: return
        dao.update(f(e).copy(log = event(e.log, what), updatedAt = System.currentTimeMillis(), dirty = true)); changed(e.groupId)
    }
    suspend fun delete(id: Long) = change(id, "deleted this") { it.copy(deleted = true) }
    suspend fun restore(id: Long) = change(id, "brought this back") { it.copy(deleted = false) }

    /** True when the receiver can confirm on their own phone, so the payer's word alone does not settle it. */
    suspend fun needsConfirmation(groupId: Long, to: String): Boolean {
        val m = dao.memberByUid(to) ?: return false
        return dao.group(groupId)?.shared == true && !m.isSelf && m.userUid.isNotBlank() && m.status != "REMOVED"
    }

    /** Writes down a payment that was made somewhere else; it never moves money. */
    suspend fun recordPayment(groupId: Long, from: String, to: String, paise: Long, ref: String, day: Long = LocalDate.now().toEpochDay()): SplitEntry {
        require(paise in 1..Splits.MAX_PAISE) { "Enter the amount" }
        require(from != to) { "Choose two different people" }
        val status = if (needsConfirmation(groupId, to)) SplitEntry.SENT else SplitEntry.CONFIRMED
        val e = SplitEntry(groupId = groupId, kind = SplitEntry.PAYMENT, title = "Payment", paise = paise, payers = SplitEntry.json(mapOf(from to paise)), shares = SplitEntry.json(mapOf(to to paise)),
            status = status, ref = ref.take(60), epochDay = day, log = event("[]", if (status == SplitEntry.SENT) "marked this as sent" else "recorded this payment"), dirty = true)
        val id = dao.insert(e); changed(groupId)
        return e.copy(id = id)
    }
    suspend fun confirm(id: Long) = change(id, "confirmed the money arrived") { it.copy(status = SplitEntry.CONFIRMED) }
    suspend fun reject(id: Long) = change(id, "said the money did not arrive") { it.copy(status = SplitEntry.REJECTED) }

    /** Asks [from] to pay me; one open request per person. */
    suspend fun request(groupId: Long, from: String, to: String, paise: Long) {
        require(paise in 1..Splits.MAX_PAISE) { "Enter the amount" }
        val open = dao.entries(groupId).firstOrNull { it.kind == SplitEntry.REQUEST && !it.deleted && it.status == SplitEntry.OPEN && it.from == from && it.to == to }
        val payers = SplitEntry.json(mapOf(from to paise)); val shares = SplitEntry.json(mapOf(to to paise))
        if (open != null) change(open.id, "asked again") { it.copy(paise = paise, payers = payers, shares = shares, epochDay = LocalDate.now().toEpochDay()) }
        else { dao.insert(SplitEntry(groupId = groupId, kind = SplitEntry.REQUEST, title = "Request", paise = paise, payers = payers, shares = shares, status = SplitEntry.OPEN, log = event("[]", "asked for this payment"), dirty = true)); changed(groupId) }
    }
    suspend fun decline(id: Long) = change(id, "declined this request") { it.copy(status = SplitEntry.DECLINED) }

    companion object { private val PHOTO = Regex("^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}\\.jpg$") }
}

/** One person and me, across groups. */
data class PersonBalance(val name: String, val groups: List<Pair<SplitView, Long>>) { val paise: Long = groups.sumOf { it.second } }

/** Everything one group screen needs, worked out from the stored entries. */
data class SplitView(val group: SplitGroup, val members: List<SplitMember>, val entries: List<SplitEntry>) {
    val self = members.firstOrNull { it.isSelf }
    val people = members.filter { it.status != "REMOVED" }
    val expenses = entries.filter { it.kind == SplitEntry.EXPENSE && !it.deleted }
    val payments = entries.filter { it.kind == SplitEntry.PAYMENT && !it.deleted }
    private val flows = entries.filter { it.counts }.map { Splits.Flow(it.paid, it.owed) }
    val net = Splits.net(flows)
    val debts = Splits.debts(flows, group.combine)
    /** What I get back (positive) or owe (negative). */
    val mine: Long = net[self?.uid] ?: 0L
    val sent = payments.filter { it.status == SplitEntry.SENT }
    /** Requests that still have a matching debt. */
    val requests = entries.filter { r -> r.kind == SplitEntry.REQUEST && !r.deleted && r.status == SplitEntry.OPEN && left(r.from, r.to) > 0 }

    /** Still to pay from one person to another, without what is already sent and waiting. */
    fun left(from: String, to: String): Long = maxOf(0L, (debts.firstOrNull { it.from == from && it.to == to }?.paise ?: 0L) - sent.filter { it.from == from && it.to == to }.sumOf { it.paise })
    fun name(uid: String): String = members.firstOrNull { it.uid == uid }?.let { if (it.isSelf) "You" else it.name } ?: "Someone"
    fun member(uid: String) = members.firstOrNull { it.uid == uid }

    private val talk = entries.filter { it.kind == SplitEntry.COMMENT && !it.deleted }.sortedBy { it.id }.groupBy { it.ref }
    /** What people wrote about one expense, oldest first. */
    fun comments(e: SplitEntry): List<SplitEntry> = talk[e.uid].orEmpty()
    fun mine(c: SplitEntry) = c.createdByUid.isBlank() || c.createdByUid == self?.userUid
    /** The account that sent it decides the name; the name inside the comment is only a fallback. */
    fun author(c: SplitEntry): String = if (mine(c)) "You" else members.firstOrNull { it.userUid == c.createdByUid }?.name ?: SplitEvent.parse(c.log).firstOrNull()?.by ?: "Someone"

    /** Expenses and payments together, newest first. */
    val feed = (expenses + payments).sortedWith(compareByDescending<SplitEntry> { it.epochDay }.thenByDescending { it.id })
    val spent: Long = expenses.sumOf { it.paise }
    fun shareOf(uid: String): Long = expenses.sumOf { it.owed[uid] ?: 0L }
    fun paidBy(uid: String): Long = expenses.sumOf { it.paid[uid] ?: 0L }
    /** Changes on this phone that the server does not have yet. */
    val unsent = if (group.shared) entries.count { it.dirty } + members.count { it.dirty } + (if (group.dirty) 1 else 0) else 0

    companion object {
        fun all(groups: List<SplitGroup>, members: List<SplitMember>, entries: List<SplitEntry>): List<SplitView> {
            val m = members.groupBy { it.groupId }; val e = entries.groupBy { it.groupId }
            return groups.map { SplitView(it, m[it.id].orEmpty(), e[it.id].orEmpty()) }
        }

        /** What I owe (negative) or get (positive) per person, over all groups. People are the same when their account or invitation matches, otherwise by name. */
        fun people(views: List<SplitView>): List<PersonBalance> = views.flatMap { v ->
            val me = v.self?.uid
            v.debts.filter { it.from == me || it.to == me }.mapNotNull { d ->
                val m = v.member(if (d.from == me) d.to else d.from) ?: return@mapNotNull null
                Triple(m.userUid.ifBlank { m.contact.ifBlank { m.name.trim().lowercase() } }, m.name, v to (if (d.to == me) d.paise else -d.paise))
            }
        }.groupBy { it.first }.map { (_, l) -> PersonBalance(l.first().second, l.map { it.third }) }.sortedByDescending { kotlin.math.abs(it.paise) }
    }
}
