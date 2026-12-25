package com.kosh.app.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.Telephony
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import com.kosh.app.container
import com.kosh.app.core.CasParser
import com.kosh.app.core.ContractNoteParser
import com.kosh.app.core.StatementParser
import com.kosh.app.core.TradebookParser
import com.kosh.app.data.DocEntity
import com.kosh.app.data.InstitutionEntity
import com.kosh.app.data.InstitutionType
import com.kosh.app.data.PriceEntity
import com.kosh.app.data.Repo
import com.kosh.app.data.Source
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.encryption.InvalidPasswordException
import com.tom_roush.pdfbox.text.PDFTextStripper
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Properties
import javax.mail.Folder
import javax.mail.Message
import javax.mail.Multipart
import javax.mail.Part
import javax.mail.Session
import javax.mail.UIDFolder
import javax.mail.internet.InternetAddress
import javax.mail.search.ComparisonTerm
import javax.mail.search.ReceivedDateTerm

fun sha256(b: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) }
fun Long.toLocalDate(): LocalDate = Instant.ofEpochMilli(this).atZone(ZoneId.systemDefault()).toLocalDate()

/** What happened to one statement or attachment. */
data class ImportResult(val kind: String, val added: Int, val needsPassword: Boolean = false, val alreadyRead: Boolean = false) {
    val message get() = when {
        alreadyRead -> "Already imported"
        needsPassword -> "Password protected: add its password under Settings → Banks, cards & brokers"
        added == 0 -> "$kind: nothing new found"
        else -> "$kind: $added new entries"
    }
}

/**
 * Reads statements and attachments on the phone: password-protected PDFs (tries the saved
 * passwords for the sender, then the extra passwords), CSV tradebooks and plain text.
 */
class DocImporter(private val ctx: Context, private val repo: Repo, private val secrets: SecretStore) {
    private val ready by lazy { PDFBoxResourceLoader.init(ctx.applicationContext); true }

    private fun passwords(inst: InstitutionEntity?, all: List<InstitutionEntity>): List<String> =
        (listOfNotNull(inst?.let { secrets.get(SecretStore.pdf(it.id)) }) +
            secrets.get(SecretStore.PDF_EXTRA).orEmpty().split('\n').map { it.trim() }.filter { it.isNotEmpty() } +
            all.mapNotNull { secrets.get(SecretStore.pdf(it.id)) }).distinct()

    /** Text of a PDF, or null when none of the passwords opens it. */
    fun pdfText(bytes: ByteArray, passwords: List<String>): String? {
        check(ready)
        for (pw in listOf("") + passwords) {
            try {
                PDDocument.load(bytes, pw).use { doc -> return PDFTextStripper().apply { sortByPosition = true }.getText(doc) }
            } catch (e: InvalidPasswordException) { continue }
        }
        return null
    }

    suspend fun import(name: String, bytes: ByteArray, inst: InstitutionEntity?): ImportResult {
        val hash = sha256(bytes)
        val misc = repo.db.misc()
        if (misc.docSeen(hash) > 0) return ImportResult("Document", 0, alreadyRead = true)
        val all = misc.institutionsNow()
        val isPdf = bytes.size > 4 && String(bytes, 0, 4, Charsets.US_ASCII) == "%PDF"
        val text = if (isPdf) pdfText(bytes, passwords(inst, all)) ?: return ImportResult("Statement", 0, needsPassword = true)
        else String(bytes, Charsets.UTF_8)
        val today = LocalDate.now()
        val (kind, added) = when {
            !isPdf && TradebookParser.parse(text).isNotEmpty() -> "Tradebook" to repo.addTrades(TradebookParser.parse(text))
            Regex("(?i)contract note").containsMatchIn(text) && ContractNoteParser.parse(text).isNotEmpty() -> "Contract note" to repo.addTrades(ContractNoteParser.parse(text))
            Regex("(?i)consolidated account statement|folio no|\\bCAS\\b").containsMatchIn(text) -> "Account statement (CAS)" to repo.importCas(CasParser.parse(text, today))
            else -> {
                val card = StatementParser.cardSummary(text)
                val isCard = card != null || inst?.type == InstitutionType.CARD
                if (card != null) repo.addBill(inst?.name ?: name.substringBeforeLast('.'), card)
                val rows = StatementParser.rows(text)
                var n = 0
                rows.forEachIndexed { i, r -> if (repo.addStatementRow(r, inst?.last4?.ifBlank { null }, hash, i)) n++ }
                (if (isCard) "Card statement" else "Bank statement") to n
            }
        }
        misc.addDoc(DocEntity(hash, name.take(80), kind, today, added))
        return ImportResult(kind, added)
    }
}

/**
 * IMAP over TLS (Gmail with an app password, Outlook, Yahoo, Zoho...). Opens the inbox read-only,
 * reads only new messages since the last run, from configured senders or with transaction words.
 */
class MailSync(private val ctx: Context) {
    private val FINANCE = Regex("""(?i)debited|credited|transaction|spent|\bupi\b|statement|e-?statement|contract note|consolidated account|\bcas\b|dividend|payment (?:received|successful)|auto-?debit|mandate|\bsip\b|alert""")

    private class Tally { var added = 0; var docs = 0; var locked = 0 }

    suspend fun run(): String {
        val t = Tally()
        if (ctx.container.prefs.mailMode == Gmail.MODE) gmail(t) else imap(t)
        return "E-mail: ${t.added} alerts, ${t.docs} statements" + if (t.locked > 0) ", ${t.locked} locked (password needed)" else ""
    }

    /** Signs in and closes again; the sync itself runs in the background worker. */
    fun testLogin(host: String, user: String, pass: String) { imapStore().apply { connect(host, 993, user, pass); close() } }

    private fun imapStore() = Session.getInstance(Properties().apply {
        put("mail.store.protocol", "imaps")
        put("mail.imaps.ssl.checkserveridentity", "true")
        put("mail.imaps.connectiontimeout", "20000"); put("mail.imaps.timeout", "30000")
    }).getStore("imaps")

    private suspend fun imap(t: Tally) {
        val c = ctx.container
        val user = c.secrets.get(SecretStore.MAIL_USER) ?: error("E-mail not set up")
        val pass = c.secrets.get(SecretStore.MAIL_PASS) ?: error("E-mail not set up")
        val store = imapStore()
        store.connect(c.prefs.mailHost, 993, user, pass)
        try {
            val folder = store.getFolder("INBOX")
            folder.open(Folder.READ_ONLY)
            val uf = folder as UIDFolder
            if (uf.uidValidity != c.prefs.mailUidValidity) { c.prefs.mailUidValidity = uf.uidValidity; c.prefs.mailLastUid = 0 }
            val last = c.prefs.mailLastUid
            val msgs: Array<Message> = if (last == 0L) {
                // First run: the last 6 months.
                folder.search(ReceivedDateTerm(ComparisonTerm.GE, java.util.Date(System.currentTimeMillis() - 183L * 86_400_000)))
            } else uf.getMessagesByUID(last + 1, UIDFolder.LASTUID)
            val insts = c.repo.db.misc().institutionsNow().filter { it.enabled }
            var maxUid = last
            for (m in msgs.takeLast(1500)) {
                val uid = uf.getUID(m)
                if (uid <= last) continue
                maxUid = maxOf(maxUid, uid)
                val from = (m.from?.firstOrNull() as? InternetAddress)?.address.orEmpty()
                val inst = insts.firstOrNull { it.matches(from) }
                if (inst == null && !FINANCE.containsMatchIn(m.subject.orEmpty())) continue
                process(m, inst, "uid:${uf.uidValidity}:$uid", t)
            }
            c.prefs.mailLastUid = maxUid
            folder.close(false)
        } finally { store.close() }
    }

    /** Gmail over its REST API with a read-only token from Google sign-in: headers first, the full message only for finance mail. */
    private suspend fun gmail(t: Tally) {
        val c = ctx.container
        val token = Gmail.token(ctx) ?: error(Gmail.RENEW)
        val after = c.prefs.gmailAfterSec.takeIf { it > 0 } ?: (System.currentTimeMillis() / 1000 - 183L * 86_400)
        val insts = c.repo.db.misc().institutionsNow().filter { it.enabled }
        var newest = after
        for (id in Gmail.list(token, "after:$after", 1500)) {
            val meta = JSONObject(Gmail.get(token, "messages/$id?format=metadata&metadataHeaders=From&metadataHeaders=Subject"))
            newest = maxOf(newest, meta.optLong("internalDate") / 1000)
            val headers = meta.optJSONObject("payload")?.optJSONArray("headers")
            fun header(n: String) = (0 until (headers?.length() ?: 0)).map { headers!!.getJSONObject(it) }.firstOrNull { it.optString("name").equals(n, true) }?.optString("value").orEmpty()
            val from = runCatching { InternetAddress(header("From")).address }.getOrNull().orEmpty()
            val inst = insts.firstOrNull { it.matches(from) }
            if (inst == null && !FINANCE.containsMatchIn(header("Subject"))) continue
            val raw = android.util.Base64.decode(JSONObject(Gmail.get(token, "messages/$id?format=raw")).getString("raw"), android.util.Base64.URL_SAFE)
            process(javax.mail.internet.MimeMessage(Session.getInstance(Properties()), raw.inputStream()), inst, "gm:$id", t)
        }
        // Same-second mail is read again next time; alerts and documents are de-duplicated.
        c.prefs.gmailAfterSec = newest
    }

    private suspend fun process(m: Message, inst: InstitutionEntity?, sourceId: String, t: Tally) {
        val c = ctx.container
        val date = (m.receivedDate ?: m.sentDate)?.time?.toLocalDate() ?: LocalDate.now()
        val parts = mutableListOf<Part>(); collect(m, parts)
        val body = parts.firstOrNull { it.isMimeType("text/plain") }?.content?.toString()
            ?: parts.firstOrNull { it.isMimeType("text/html") }?.content?.toString()?.let(::htmlToText).orEmpty()
        if (c.repo.addAlert("${m.subject.orEmpty()}. ${body.take(1500)}", date, Source.EMAIL, sourceId)) t.added++
        for (p in parts) {
            val name = p.fileName ?: continue
            if (!Regex("(?i)\\.(pdf|csv)$").containsMatchIn(name) || p.size > 15_000_000) continue
            val bytes = p.inputStream.use { it.readBytes() }
            val r = try { c.docs.import(name, bytes, inst) } catch (e: Exception) { AppLog.w("mail", "attachment not read", e); null }
            if (r?.needsPassword == true) t.locked++ else if ((r?.added ?: 0) > 0) t.docs++
        }
    }

    private fun collect(p: Part, out: MutableList<Part>) {
        if (p.isMimeType("multipart/*")) (p.content as Multipart).let { mp -> for (i in 0 until mp.count) collect(mp.getBodyPart(i), out) } else out += p
    }

    companion object {
        fun htmlToText(html: String) = html.replace(Regex("(?is)<(script|style).*?</\\1>"), " ").replace(Regex("<[^>]+>"), " ")
            .replace("&nbsp;", " ").replace("&amp;", "&").replace("&#8377;", "₹").replace("&#x20b9;", "₹").replace(Regex("\\s+"), " ").trim()
    }
}

/** Bank and card SMS: a one-time scan of the inbox (6 months), then each new message as it arrives. */
object SmsSource {
    /** Indian commercial sender IDs look like "VM-HDFCBK" or "AX-ICICIT-S"; personal numbers are skipped. */
    private val BANK_SENDER = Regex("""^[A-Z]{2}-[A-Z0-9]{3,9}(-[A-Z])?$""")

    fun isFinanceSender(address: String, insts: List<InstitutionEntity>) = BANK_SENDER.matches(address.uppercase()) || insts.any { it.matches(address) }

    private fun id(address: String, body: String) = sha256("$address|$body".toByteArray()).take(32)

    suspend fun scanInbox(ctx: Context): Int {
        val c = ctx.container
        val insts = c.repo.db.misc().institutionsNow()
        val since = System.currentTimeMillis() - 183L * 86_400_000
        var n = 0
        ctx.contentResolver.query(Telephony.Sms.Inbox.CONTENT_URI, arrayOf(Telephony.Sms.ADDRESS, Telephony.Sms.BODY, Telephony.Sms.DATE), "${Telephony.Sms.DATE} > ?", arrayOf(since.toString()), "${Telephony.Sms.DATE} ASC")?.use { cur ->
            while (cur.moveToNext()) {
                val addr = cur.getString(0).orEmpty(); val body = cur.getString(1).orEmpty()
                if (isFinanceSender(addr, insts) && c.repo.addAlert(body, cur.getLong(2).toLocalDate(), Source.SMS, id(addr, body))) n++
            }
        }
        c.prefs.smsScanned = true
        return n
    }

    class Receiver : BroadcastReceiver() {
        override fun onReceive(ctx: Context, intent: Intent) {
            if (intent.action != Telephony.Sms.Intents.SMS_RECEIVED_ACTION) return
            val c = ctx.container
            if (!c.prefs.ui.value.smsOn) return
            val msgs = Telephony.Sms.Intents.getMessagesFromIntent(intent) ?: return
            val addr = msgs.firstOrNull()?.originatingAddress.orEmpty()
            val body = msgs.joinToString("") { it.messageBody.orEmpty() }
            val pending = goAsync()
            c.appScope.launch {
                try {
                    if (isFinanceSender(addr, c.repo.db.misc().institutionsNow())) c.repo.addAlert(body, LocalDate.now(), Source.SMS, id(addr, body))
                } catch (e: Exception) { AppLog.w("sms", "not stored", e) } finally { pending.finish() }
            }
        }
    }
}

/** Payment notifications from UPI apps (GPay, PhonePe, Paytm, BHIM, CRED...). Other apps' notifications are ignored. */
class UpiListener : NotificationListenerService() {
    override fun onNotificationPosted(sbn: StatusBarNotification) {
        if (sbn.packageName !in PACKAGES) return
        val c = applicationContext.container
        if (!c.prefs.ui.value.notificationsOn) return
        val ex = sbn.notification.extras
        val text = listOfNotNull(ex.getCharSequence("android.title"), ex.getCharSequence("android.text"), ex.getCharSequence("android.bigText")).joinToString(". ")
        if (text.isBlank()) return
        c.appScope.launch {
            try { c.repo.addAlert(text, sbn.postTime.toLocalDate(), Source.NOTIFICATION, sha256("${sbn.packageName}|$text".toByteArray()).take(32)) }
            catch (e: Exception) { AppLog.w("upi", "not stored", e) }
        }
    }

    companion object {
        val PACKAGES = setOf(
            "com.google.android.apps.nbu.paisa.user", "com.phonepe.app", "net.one97.paytm", "in.org.npci.upiapp",
            "com.dreamplug.androidapp", "in.amazon.mShop.android.shopping", "com.mobikwik_new", "money.super.payments",
        )
    }
}

/**
 * Market prices. Only public symbols leave the phone (NSE symbol to Yahoo Finance, nothing to AMFI);
 * never quantities, amounts or who is asking.
 */
object Prices {
    private fun get(url: String): String = (URL(url).openConnection() as HttpURLConnection).run {
        connectTimeout = 15_000; readTimeout = 30_000; setRequestProperty("User-Agent", "Mozilla/5.0")
        try { if (responseCode != 200) error("HTTP $responseCode"); inputStream.bufferedReader().readText() } finally { disconnect() }
    }

    /** NAV of every mutual fund by ISIN, from AMFI's daily public file. */
    private fun amfi(): Map<String, Double> = get("https://www.amfiindia.com/spages/NAVAll.txt").lines().mapNotNull { l ->
        val f = l.split(';'); if (f.size < 6) return@mapNotNull null
        val nav = f[4].toDoubleOrNull() ?: return@mapNotNull null
        listOf(f[1], f[2]).filter { it.startsWith("INF") }.map { it to nav }
    }.flatten().toMap()

    fun nse(symbol: String): Double? = try {
        JSONObject(get("https://query1.finance.yahoo.com/v8/finance/chart/${java.net.URLEncoder.encode(symbol.uppercase(), "UTF-8")}.NS?range=1d&interval=1d"))
            .getJSONObject("chart").getJSONArray("result").getJSONObject(0).getJSONObject("meta").getDouble("regularMarketPrice")
    } catch (e: Exception) { AppLog.w("prices", "quote failed", e); null }

    suspend fun refresh(ctx: Context): String {
        val dao = ctx.container.repo.db.invest()
        val trades = dao.tradesNow(); val holdings = dao.holdingsNow()
        val known = dao.pricesNow().associateBy { it.key }
        val names = (trades.map { it.key to it.name } + holdings.map { it.key to it.name }).toMap()
        val navs by lazy { try { amfi() } catch (e: Exception) { AppLog.w("prices", "AMFI failed", e); emptyMap() } }
        var n = 0
        for ((key, name) in names) {
            val sym = known[key]?.symbol?.ifBlank { null } ?: name.takeIf { Regex("^[A-Z0-9&\\-]{2,20}$").matches(it) }.orEmpty()
            val price = if (key.startsWith("INF")) navs[key] else sym.takeIf { it.isNotBlank() }?.let(::nse)
            dao.upsertPrice(PriceEntity(key, sym, price ?: known[key]?.price, if (price != null) LocalDate.now() else known[key]?.asOf))
            if (price != null) n++
        }
        return "Prices: $n updated"
    }
}
