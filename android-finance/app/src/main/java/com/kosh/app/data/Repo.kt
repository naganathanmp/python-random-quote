package com.kosh.app.data

import android.content.Context
import com.kosh.app.core.CardSummary
import com.kosh.app.core.CasResult
import com.kosh.app.core.Categorizer
import com.kosh.app.core.Category
import com.kosh.app.core.Channel
import com.kosh.app.core.ChargeDetector
import com.kosh.app.core.Direction
import com.kosh.app.core.ParsedTxn
import com.kosh.app.core.StatementRow
import com.kosh.app.core.Trade
import com.kosh.app.core.TxnParser
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.time.LocalDate

class Repo(val db: KoshDb) {
    val txns = db.txns().all()
    val trades = db.invest().trades()
    val holdings = db.invest().holdings()
    val prices = db.invest().prices()
    val institutions = db.misc().institutions()
    val bills = db.misc().bills()
    val budgets = db.misc().budgets()
    val assets = db.misc().assets()

    private suspend fun rules() = db.misc().rules().associate { it.merchantKey to it.category }

    /** An SMS, e-mail or notification alert. Returns true when a new transaction was stored. */
    suspend fun addAlert(text: String, received: LocalDate, source: Source, sourceId: String): Boolean {
        val p = TxnParser.parse(text, received) ?: return false
        return store(p, text, source, sourceId)
    }

    /** One row of a bank or card statement. [account] is the last 4 digits from the institution set-up, if known. */
    suspend fun addStatementRow(r: StatementRow, account: String?, docHash: String, index: Int): Boolean {
        val raw = r.description
        val p = ParsedTxn(
            amountPaise = r.amountPaise, direction = r.direction, channel = guessChannel(raw), merchant = TxnParser.clean(merchantOf(raw)),
            account = account, date = r.date, ref = null, balancePaise = r.balancePaise,
            autopay = Regex("(?i)nach|ecs|e-?mandate|\\bsi\\b|autopay").containsMatchIn(raw),
            foreign = Regex("(?i)\\b(usd|eur|gbp|aed|sgd)\\b").containsMatchIn(raw),
        )
        return store(p, raw, Source.STATEMENT, "doc:$docHash:$index")
    }

    // shortcut: a payment counts as already captured when another source has the same amount and side within a day on the same (or an unknown) account; two genuinely identical payments a day apart from different sources merge. Use the UPI/card reference when both sides carry one.
    private suspend fun store(p: ParsedTxn, raw: String, source: Source, sourceId: String): Boolean {
        val dao = db.txns()
        if (p.ref != null && dao.byRef(p.ref, p.amountPaise) > 0) return false
        if (dao.twins(p.date.minusDays(1), p.date.plusDays(1), p.amountPaise, p.direction, source, p.account) > 0) return false
        val cat = Categorizer.categorize(p.merchant, raw, p.direction, p.channel, rules())
        val t = TxnEntity(
            date = p.date, amountPaise = p.amountPaise, direction = p.direction, channel = p.channel, merchant = p.merchant,
            category = cat, account = p.account, ref = p.ref, source = source, sourceId = "${source.name}:$sourceId", raw = raw.take(500),
            chargeReason = ChargeDetector.reason(p.merchant, raw, p.direction, p.foreign),
            autopay = p.autopay, foreign = p.foreign, balancePaise = p.balancePaise,
        )
        return dao.insert(t) > 0
    }

    suspend fun addManual(date: LocalDate, amountPaise: Long, direction: Direction, merchant: String, category: Category, note: String) {
        db.txns().insert(TxnEntity(
            date = date, amountPaise = amountPaise, direction = direction, channel = Channel.CASH, merchant = merchant.trim().ifBlank { "Cash" },
            category = category, source = Source.MANUAL, sourceId = "MANUAL:${System.nanoTime()}", note = note,
        ))
    }

    suspend fun update(t: TxnEntity) = db.txns().update(t)
    suspend fun delete(id: Long) { db.txns().unlinkRefunds(id); db.txns().delete(id) }

    /** Changes a payment's category; with [everywhere], also every past and future payment to that merchant. */
    suspend fun setCategory(t: TxnEntity, cat: Category, everywhere: Boolean) {
        db.txns().update(t.copy(category = cat))
        if (everywhere) {
            db.misc().upsertRule(RuleEntity(TxnParser.merchantKey(t.merchant), cat))
            db.txns().recategorize(t.merchant, cat)
        }
    }

    suspend fun addTrades(list: List<Trade>): Int =
        db.invest().insertTrades(list.map { TradeEntity(date = it.date, key = it.key, name = it.name, kind = it.kind, side = it.side, qty = it.qty, price = it.price, source = it.source) }).count { it > 0 }

    suspend fun importCas(r: CasResult): Int {
        val n = addTrades(r.trades)
        for (s in r.snapshots) {
            val old = db.invest().holding(s.key)
            if (old == null || !old.asOf.isAfter(s.asOf)) db.invest().upsertHolding(HoldingEntity(
                key = s.key, name = s.name, kind = s.kind, units = s.units, price = s.price, valuePaise = s.valuePaise,
                costPaise = s.costPaise, asOf = s.asOf,
            ))
        }
        return n + r.snapshots.size
    }

    suspend fun addBill(name: String, s: CardSummary) {
        val due = s.dueDate ?: return
        if (db.misc().billExists(name, due) == 0) db.misc().upsertBill(BillEntity(name = name, dueDate = due, totalDuePaise = s.totalDuePaise, minDuePaise = s.minDuePaise))
    }

    private fun merchantOf(desc: String) = desc.replace(Regex("""(?i)^(upi|pos|ecom|neft|imps|ach|nach|atm)\s*[-/:]?\s*(cr|dr)?\s*[-/:]?\s*"""), "")
    private fun guessChannel(desc: String) = when {
        Regex("(?i)\\bupi\\b").containsMatchIn(desc) -> Channel.UPI
        Regex("(?i)\\batm\\b|nwd|cash wdl").containsMatchIn(desc) -> Channel.ATM
        Regex("(?i)\\b(neft|imps|rtgs)\\b").containsMatchIn(desc) -> Channel.TRANSFER
        Regex("(?i)\\bpos\\b|ecom").containsMatchIn(desc) -> Channel.CARD
        else -> Channel.OTHER
    }
}

data class UiPrefs(
    val theme: String = "SYSTEM",
    val appLock: Boolean = true,
    val blockScreenshots: Boolean = true,
    val hideAmounts: Boolean = false,
    val reduceMotion: Boolean = false,
    val smsOn: Boolean = false,
    val notificationsOn: Boolean = false,
    val mailOn: Boolean = false,
    val livePrices: Boolean = true,
    val billReminders: Boolean = true,
)

/** Settings and sync state (no financial data and no secrets: those live in the encrypted database and SecretStore). */
class Prefs(context: Context) {
    private val sp = context.getSharedPreferences("kosh_prefs", Context.MODE_PRIVATE)
    private val _ui = MutableStateFlow(read())
    val ui: StateFlow<UiPrefs> = _ui

    private fun read() = UiPrefs(
        theme = sp.getString("theme", "SYSTEM")!!, appLock = sp.getBoolean("appLock", true), blockScreenshots = sp.getBoolean("blockScreenshots", true),
        hideAmounts = sp.getBoolean("hideAmounts", false), reduceMotion = sp.getBoolean("reduceMotion", false),
        smsOn = sp.getBoolean("smsOn", false), notificationsOn = sp.getBoolean("notificationsOn", false), mailOn = sp.getBoolean("mailOn", false),
        livePrices = sp.getBoolean("livePrices", true), billReminders = sp.getBoolean("billReminders", true),
    )

    fun update(f: (UiPrefs) -> UiPrefs) {
        val n = f(_ui.value)
        sp.edit().putString("theme", n.theme).putBoolean("appLock", n.appLock).putBoolean("blockScreenshots", n.blockScreenshots)
            .putBoolean("hideAmounts", n.hideAmounts).putBoolean("reduceMotion", n.reduceMotion).putBoolean("smsOn", n.smsOn)
            .putBoolean("notificationsOn", n.notificationsOn).putBoolean("mailOn", n.mailOn).putBoolean("livePrices", n.livePrices)
            .putBoolean("billReminders", n.billReminders).apply()
        _ui.value = n
    }

    var mailHost: String get() = sp.getString("mailHost", "imap.gmail.com")!!; set(v) { sp.edit().putString("mailHost", v).apply() }
    var mailUidValidity: Long get() = sp.getLong("mailUidValidity", 0); set(v) { sp.edit().putLong("mailUidValidity", v).apply() }
    var mailLastUid: Long get() = sp.getLong("mailLastUid", 0); set(v) { sp.edit().putLong("mailLastUid", v).apply() }
    /** "gmail" = Google sign-in (REST API); anything else = IMAP with an app password. */
    var mailMode: String get() = sp.getString("mailMode", "imap")!!; set(v) { sp.edit().putString("mailMode", v).apply() }
    var gmailAfterSec: Long get() = sp.getLong("gmailAfterSec", 0); set(v) { sp.edit().putLong("gmailAfterSec", v).apply() }
    var lastSync: Long get() = sp.getLong("lastSync", 0); set(v) { sp.edit().putLong("lastSync", v).apply() }
    var lastSyncNote: String get() = sp.getString("lastSyncNote", "")!!; set(v) { sp.edit().putString("lastSyncNote", v).apply() }
    var lastPricesDay: Long get() = sp.getLong("lastPricesDay", 0); set(v) { sp.edit().putLong("lastPricesDay", v).apply() }
    var smsScanned: Boolean get() = sp.getBoolean("smsScanned", false); set(v) { sp.edit().putBoolean("smsScanned", v).apply() }

    /** True the first time [value] is seen under [key]; used so an alert fires once per event. */
    fun firstTime(key: String, value: Long): Boolean {
        if (sp.getLong("seen_$key", Long.MIN_VALUE) == value) return false
        sp.edit().putLong("seen_$key", value).apply(); return true
    }

    fun clear() { sp.edit().clear().commit(); _ui.value = UiPrefs() }
}
