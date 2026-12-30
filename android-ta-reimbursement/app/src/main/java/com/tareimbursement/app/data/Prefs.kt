package com.tareimbursement.app.data

import android.content.Context
import com.tareimbursement.app.core.EmployeeInfo
import com.tareimbursement.app.core.ExpenseCategory
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

data class Profile(
    val name: String = "",
    val employeeCode: String = "",
    val designation: String = "",
    val department: String = "",
    val baseLocation: String = "",
    val organisation: String = "",
    val email: String = "",
    val approverEmail: String = "",
    val ccEmail: String = "",
) {
    val isComplete: Boolean get() = name.isNotBlank() && employeeCode.isNotBlank()
    fun toEmployee() = EmployeeInfo(name.trim(), employeeCode.trim(), designation.trim(), department.trim(), baseLocation.trim(), organisation.trim(), email.trim())
}

data class UiPrefs(
    /** LIGHT, DARK or SYSTEM. */
    val theme: String = "SYSTEM",
    /** NAVY, YELLOW, SAFFRON, TEAL, BLUE, VIOLET or WALLPAPER (Android 12+). */
    val accent: String = "NAVY",
    /** 0.9 small … 1.3 extra large; only inside the app. */
    val textScale: Float = 1f,
    val reduceMotion: Boolean = false,
    val indianGrouping: Boolean = true,
    val showPaise: Boolean = true,
    val defaultCurrency: String = "INR",
    val homeCity: String = "",
    /** Opt-in: after each photo, open the camera again for the next bill. Off = one photo, then back to the claim. */
    val batchScan: Boolean = false,
    val reminders: Boolean = true,
    /** Folder (SAF tree URI) for the weekly automatic backup; empty = off. */
    val backupFolder: String = "",
    val lastAutoBackup: Long = 0L,
    val backupNudgeSnoozedUntil: Long = 0L,
    /** v2.3 privacy & security: ask for fingerprint / face / screen lock after 1 minute away. */
    val appLock: Boolean = false,
    /** Show a blank card instead of the claims in the recent-apps screen (Android 13+). */
    val hideInRecents: Boolean = true,
    /** Block screenshots and screen recording of the app. */
    val blockScreenshots: Boolean = false,
    /** v2.4: keep every claim on the team server, also unshared ones (off until the person turns it on). */
    val saveAllClaims: Boolean = false,
    /** v2.6 Personal splits: shared spending that is never claimed. Off until switched on. */
    val splits: Boolean = false,
    val splitsTourSeen: Boolean = false,
    val splitsNoticeSeen: Boolean = false,
    val splitsUpi: Boolean = true,
    val splitsReminders: Boolean = true,
    /** My own UPI ID, shown to people who owe me. */
    val upiId: String = "",
    /** Package of the UPI app used last, for one-tap paying. */
    val upiApp: String = "",
    val lastSplitReminder: Long = 0L,
)

/** Renamed in 2.5: the old "ui_batch_scan" was saved as on for everyone, whether or not they had chosen it. */
private const val KEY_BATCH_SCAN = "ui_batch_scan_optin"

/** Small key-value store for the profile and app settings (all on-device). */
class Prefs(context: Context) {
    private val sp = context.getSharedPreferences("ta_prefs", Context.MODE_PRIVATE)
    private val _profile = MutableStateFlow(readProfile())
    val profile: StateFlow<Profile> = _profile
    private val _limits = MutableStateFlow(readLimits())
    /** Optional per-bill policy limits by accounting head; bills above the limit are flagged. */
    val limits: StateFlow<Map<ExpenseCategory, Double>> = _limits

    private fun readProfile() = Profile(
        sp.getString("name", "")!!, sp.getString("code", "")!!, sp.getString("designation", "")!!,
        sp.getString("department", "")!!, sp.getString("base", "")!!, sp.getString("org", "")!!,
        sp.getString("email", "")!!, sp.getString("approver", "")!!, sp.getString("cc", "")!!,
    )

    fun saveProfile(p: Profile) {
        sp.edit().putString("name", p.name.trim()).putString("code", p.employeeCode.trim()).putString("designation", p.designation.trim())
            .putString("department", p.department.trim()).putString("base", p.baseLocation.trim()).putString("org", p.organisation.trim())
            .putString("email", p.email.trim()).putString("approver", p.approverEmail.trim()).putString("cc", p.ccEmail.trim()).apply()
        _profile.value = readProfile()
    }

    private fun readLimits(): Map<ExpenseCategory, Double> = ExpenseCategory.entries.mapNotNull { c ->
        val v = sp.getFloat("limit_${c.name}", 0f)
        if (v > 0f) c to v.toDouble() else null
    }.toMap()

    fun saveLimit(c: ExpenseCategory, value: Double?) {
        sp.edit().apply { if (value == null || value <= 0) remove("limit_${c.name}") else putFloat("limit_${c.name}", value.toFloat()) }.apply()
        _limits.value = readLimits()
    }

    /** On-device AI reads new bills after OCR (when a model is installed). */
    var aiEnabled: Boolean
        get() = sp.getBoolean("ai_enabled", true)
        set(v) { sp.edit().putBoolean("ai_enabled", v).apply() }

    /** Download the AI model only on Wi-Fi. */
    var aiWifiOnly: Boolean
        get() = sp.getBoolean("ai_wifi_only", true)
        set(v) { sp.edit().putBoolean("ai_wifi_only", v).apply() }

    /** Team sync server (Supabase project URL + public anon key). Empty = team features off. */
    var serverUrl: String
        get() = sp.getString("server_url", "")!!
        set(v) { sp.edit().putString("server_url", v.trim().trimEnd('/')).apply() }
    var serverKey: String
        get() = sp.getString("server_key", "")!!
        set(v) { sp.edit().putString("server_key", v.trim()).apply() }

    /** Default own-vehicle reimbursement rate per km (₹). */
    var mileageRate: Double
        get() = sp.getFloat("mileage_rate", 7.5f).toDouble()
        set(v) { sp.edit().putFloat("mileage_rate", v.toFloat()).apply() }

    // ------------------------------------------------------------ v2.1 customisation
    /** The 2.7 look has a new default. Yellow was the old default and is stored even if never chosen, so it is replaced once. */
    private fun accent() = sp.getString("ui_accent", "NAVY")!!.let { if (it == "YELLOW" && !sp.getBoolean("ui_look_27", false)) "NAVY" else it }
    private fun readUi() = UiPrefs(
        theme = sp.getString("ui_theme", "SYSTEM")!!, accent = accent(),
        textScale = sp.getFloat("ui_text_scale", 1f), reduceMotion = sp.getBoolean("ui_reduce_motion", false),
        indianGrouping = sp.getBoolean("ui_indian", true), showPaise = sp.getBoolean("ui_paise", true),
        defaultCurrency = sp.getString("ui_currency", "INR")!!, homeCity = sp.getString("ui_home_city", "")!!,
        batchScan = sp.getBoolean(KEY_BATCH_SCAN, false), reminders = sp.getBoolean("ui_reminders", true),
        backupFolder = sp.getString("ui_backup_folder", "")!!, lastAutoBackup = sp.getLong("ui_last_backup", 0L), backupNudgeSnoozedUntil = sp.getLong("ui_backup_snooze", 0L),
        appLock = sp.getBoolean("ui_app_lock", false), hideInRecents = sp.getBoolean("ui_hide_recents", true), blockScreenshots = sp.getBoolean("ui_block_screens", false),
        saveAllClaims = sp.getBoolean("ui_save_all", false),
        splits = sp.getBoolean("splits_on", false), splitsTourSeen = sp.getBoolean("splits_tour", false), splitsNoticeSeen = sp.getBoolean("splits_notice", false),
        splitsUpi = sp.getBoolean("splits_upi", true), splitsReminders = sp.getBoolean("splits_reminders", true),
        upiId = sp.getString("splits_upi_id", "")!!, upiApp = sp.getString("splits_upi_app", "")!!, lastSplitReminder = sp.getLong("splits_last_reminder", 0L),
    )
    private val _ui = MutableStateFlow(readUi())
    /** Look & feel and defaults chosen in Settings. */
    val ui: StateFlow<UiPrefs> = _ui

    fun updateUi(change: (UiPrefs) -> UiPrefs) {
        val n = change(_ui.value)
        sp.edit().putBoolean("ui_look_27", true).putString("ui_theme", n.theme).putString("ui_accent", n.accent).putFloat("ui_text_scale", n.textScale)
            .putBoolean("ui_reduce_motion", n.reduceMotion).putBoolean("ui_indian", n.indianGrouping).putBoolean("ui_paise", n.showPaise)
            .putString("ui_currency", n.defaultCurrency).putString("ui_home_city", n.homeCity.trim()).putBoolean(KEY_BATCH_SCAN, n.batchScan)
            .putBoolean("ui_reminders", n.reminders).putString("ui_backup_folder", n.backupFolder).putLong("ui_last_backup", n.lastAutoBackup).putLong("ui_backup_snooze", n.backupNudgeSnoozedUntil)
            .putBoolean("ui_app_lock", n.appLock).putBoolean("ui_hide_recents", n.hideInRecents).putBoolean("ui_block_screens", n.blockScreenshots).putBoolean("ui_save_all", n.saveAllClaims)
            .putBoolean("splits_on", n.splits).putBoolean("splits_tour", n.splitsTourSeen).putBoolean("splits_notice", n.splitsNoticeSeen).putBoolean("splits_upi", n.splitsUpi)
            .putBoolean("splits_reminders", n.splitsReminders).putString("splits_upi_id", n.upiId.trim()).putString("splits_upi_app", n.upiApp).putLong("splits_last_reminder", n.lastSplitReminder).apply()
        _ui.value = readUi()
        applyNumberStyle()
    }

    /** Number style is used by core formatters (screens, PDF, Excel). */
    fun applyNumberStyle() {
        com.tareimbursement.app.core.AmountWords.indianGrouping = _ui.value.indianGrouping
        com.tareimbursement.app.core.AmountWords.showPaise = _ui.value.showPaise
    }

    init { applyNumberStyle() }

    fun reload() { _profile.value = readProfile(); _limits.value = readLimits(); _ui.value = readUi(); applyNumberStyle() }
}
