package com.kosh.app.ui

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuAnchorType
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.selection.toggleable
import androidx.core.app.NotificationManagerCompat
import com.kosh.app.BuildConfig
import com.kosh.app.container
import com.kosh.app.core.Money
import com.kosh.app.data.InstitutionEntity
import com.kosh.app.data.InstitutionType
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.ApiException
import com.kosh.app.service.AppLock
import com.kosh.app.service.AppLog
import com.kosh.app.service.Backup
import com.kosh.app.service.Gmail
import com.kosh.app.service.Integrity
import com.kosh.app.service.MailSync
import com.kosh.app.service.SecretStore
import com.kosh.app.service.SmsSource
import com.kosh.app.service.SyncWorker
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import java.time.LocalDate

/** Ready-made sender lists. Statement password formats differ by bank and change over time, so only safe hints are given. */
private data class Preset(val name: String, val type: InstitutionType, val senders: String, val hint: String)

private val PRESETS = listOf(
    Preset("HDFC Bank", InstitutionType.BANK, "hdfcbank.net, hdfcbank.com, HDFCBK", "The format is in the statement e-mail."),
    Preset("ICICI Bank", InstitutionType.BANK, "icicibank.com, ICICIB, ICICIT", "The format is in the statement e-mail."),
    Preset("State Bank of India", InstitutionType.BANK, "sbi.co.in, SBIINB, SBIUPI, ATMSBI, CBSSBI", "The format is in the statement e-mail."),
    Preset("Axis Bank", InstitutionType.BANK, "axisbank.com, AXISBK", "The format is in the statement e-mail."),
    Preset("Kotak Mahindra Bank", InstitutionType.BANK, "kotak.com, KOTAKB", "The format is in the statement e-mail."),
    Preset("HDFC Bank credit card", InstitutionType.CARD, "hdfcbank.net, HDFCBK", "Usually letters of your name plus part of your birth date; see the statement e-mail."),
    Preset("ICICI Bank credit card", InstitutionType.CARD, "icicibank.com, ICICIB", "See the statement e-mail for the format."),
    Preset("SBI Card", InstitutionType.CARD, "sbicard.com, SBICRD", "See the statement e-mail for the format."),
    Preset("Axis Bank credit card", InstitutionType.CARD, "axisbank.com, AXISBK", "See the statement e-mail for the format."),
    Preset("American Express", InstitutionType.CARD, "americanexpress, AMEXIN", "See the statement e-mail for the format."),
    Preset("Zerodha", InstitutionType.BROKER, "zerodha.com, zerodha.net", "Contract notes: usually your PAN in capitals."),
    Preset("Groww", InstitutionType.BROKER, "groww.in", "Usually your PAN in capitals."),
    Preset("Upstox", InstitutionType.BROKER, "upstox.com", "Usually your PAN in capitals."),
    Preset("CAMS (mutual fund CAS)", InstitutionType.FUND, "camsonline.com", "The password you chose when requesting the CAS."),
    Preset("KFintech (mutual fund CAS)", InstitutionType.FUND, "kfintech.com", "The password you chose when requesting the CAS."),
    Preset("NSDL CAS", InstitutionType.FUND, "nsdl.co.in, nsdl.com", "Usually your PAN in capitals."),
    Preset("CDSL CAS", InstitutionType.FUND, "cdslindia.com, cdslindia.co.in, cdslstatement.com", "Usually your PAN in capitals."),
)

private val HOSTS = listOf("Gmail" to "imap.gmail.com", "Outlook / Hotmail" to "outlook.office365.com", "Yahoo" to "imap.mail.yahoo.com", "Zoho" to "imap.zoho.in", "iCloud" to "imap.mail.me.com")

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(onBack: () -> Unit) {
    val ctx = LocalContext.current
    val c = ctx.container
    val ui by c.prefs.ui.collectAsState()
    val insts by c.repo.institutions.collectAsState(emptyList())
    var editing by remember { mutableStateOf<InstitutionEntity?>(null) }
    var mailDialog by remember { mutableStateOf(false) }
    var extraDialog by remember { mutableStateOf(false) }
    var backupPw by remember { mutableStateOf<String?>(null) }
    var askBackupPw by remember { mutableStateOf(false) }
    var restoreUri by remember { mutableStateOf<Uri?>(null) }
    var wipe by remember { mutableStateOf(false) }
    fun toast(s: String) = Toast.makeText(ctx, s, Toast.LENGTH_LONG).show()

    val smsPerm = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { r ->
        if (r.values.all { it }) {
            c.prefs.update { it.copy(smsOn = true) }
            c.appScope.launch {
                val n = try { SmsSource.scanInbox(ctx) } catch (e: Exception) { AppLog.w("sms", "scan failed", e); -1 }
                withContext(Dispatchers.Main) { toast(if (n >= 0) "SMS: $n transactions found in the last 6 months" else "SMS could not be read") }
            }
        } else toast("SMS permission not given")
    }
    val notifPerm = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    val backupOut = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        val pw = backupPw; backupPw = null
        if (uri != null && pw != null) c.appScope.launch {
            val msg = try { Backup.export(ctx, uri, pw); "Backup saved. Keep the password safe: without it the backup can't be opened." } catch (e: Exception) { AppLog.w("backup", "export failed", e); "Backup failed: ${e.message}" }
            withContext(Dispatchers.Main) { toast(msg) }
        }
    }
    val restoreIn = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { restoreUri = it }
    val csvOut = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        if (uri != null) c.appScope.launch {
            val msg = try { Backup.exportCsv(ctx, uri); "Transactions exported. This file is not encrypted." } catch (e: Exception) { "Export failed" }
            withContext(Dispatchers.Main) { toast(msg) }
        }
    }
    val listenerOn = NotificationManagerCompat.getEnabledListenerPackages(ctx).contains(ctx.packageName)

    Scaffold(topBar = { TopAppBar(title = { Text("Settings") }, navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") } }) }) { pad ->
        LazyColumn(Modifier.padding(pad).padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item {
                SectionCard("Where your data comes from") {
                    val user = c.secrets.get(SecretStore.MAIL_USER)
                    SwitchRow("E-mail alerts & statements", if (user != null) "$user · " + (if (c.prefs.mailMode == Gmail.MODE) "Gmail (Google sign-in)" else c.prefs.mailHost) else "Not set up. Reads bank alerts and opens statement PDFs automatically.", ui.mailOn) { on ->
                        if (on && user == null) mailDialog = true else c.prefs.update { it.copy(mailOn = on) }
                    }
                    TextButton(onClick = { mailDialog = true }) { Text(if (user == null) "Set up e-mail" else "Change e-mail account") }
                    HorizontalDivider()
                    if (!BuildConfig.SMS_CAPTURE) Text(
                        "SMS and UPI-app capture aren't in this build: Android blocks apps that read SMS or notifications when they're installed from a browser. " +
                            "E-mail alerts and statements cover most payments. To add them, install the Full build from a computer (see the README).",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(vertical = 8.dp),
                    ) else {
                    SwitchRow("Bank & card SMS", "Reads only messages from bank sender IDs (like VM-HDFCBK). Personal messages are skipped.", ui.smsOn) { on ->
                        if (on) smsPerm.launch(arrayOf(Manifest.permission.READ_SMS, Manifest.permission.RECEIVE_SMS)) else c.prefs.update { it.copy(smsOn = false) }
                    }
                    HorizontalDivider()
                    SwitchRow("UPI app notifications", if (listenerOn) "Reading payment notifications from GPay, PhonePe, Paytm, BHIM, CRED." else "Needs notification access in Android settings. Only UPI apps' notifications are read.", ui.notificationsOn && listenerOn) { on ->
                        c.prefs.update { it.copy(notificationsOn = on) }
                        if (on && !listenerOn) ctx.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
                    }
                    }
                }
            }
            item {
                SectionCard("Banks, cards & brokers", action = { TextButton(onClick = { editing = InstitutionEntity(name = "", type = InstitutionType.BANK, senders = "") }) { Text("Add") } }) {
                    Text("Save each statement password once; Kosh opens new statements as they arrive. Passwords are encrypted with this phone's secure key store.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (insts.isEmpty()) Empty("None yet. Add your banks, cards, brokers and CAS providers.")
                    insts.forEach { i ->
                        MoneyRow(i.name, i.type.label + (if (i.last4.isNotBlank()) " ··${i.last4}" else "") + if (i.hasPassword) " · password saved" else " · no password", "", onClick = { editing = i })
                    }
                    TextButton(onClick = { extraDialog = true }) { Text("Other passwords to try (e.g. PAN)") }
                }
            }
            item {
                SectionCard("Security & privacy") {
                    val secure = AppLock.deviceSecure(ctx)
                    SwitchRow("App lock", if (secure) "Fingerprint, face or screen lock after 1 minute away." else "Set a screen lock in Android settings to use this.", ui.appLock && secure) { on -> if (secure) c.prefs.update { it.copy(appLock = on) } }
                    SwitchRow("Block screenshots", "Also hides Kosh in the recent apps view.", ui.blockScreenshots) { on -> c.prefs.update { it.copy(blockScreenshots = on) } }
                    SwitchRow("Hide amounts", "Shows ₹ •••• until you tap the eye icon. Handy in public.", ui.hideAmounts) { on -> c.prefs.update { it.copy(hideAmounts = on) } }
                    SwitchRow("Live market prices", "Sends only NSE symbols to Yahoo Finance and downloads AMFI's public NAV file. No amounts or holdings leave the phone.", ui.livePrices) { on -> c.prefs.update { it.copy(livePrices = on) } }
                    SwitchRow("Bill and auto-debit reminders", "Lock screen shows only \"Kosh: payment reminder\".", ui.billReminders) { on ->
                        c.prefs.update { it.copy(billReminders = on) }
                        if (on && Build.VERSION.SDK_INT >= 33) notifPerm.launch(Manifest.permission.POST_NOTIFICATIONS)
                    }
                    Spacer(Modifier.height(8.dp))
                    Text(
                        when (Integrity.status(ctx)) {
                            Integrity.Status.OFFICIAL -> "✓ Official copy of Kosh"
                            Integrity.Status.DEVELOPMENT -> "Development build"
                            Integrity.Status.UNOFFICIAL -> "⚠ This copy is not signed by the publisher. Install Kosh only from the official link."
                        }, style = MaterialTheme.typography.bodySmall,
                    )
                    Text(
                        "Where your data goes: all transactions, statements and passwords stay on this phone in an encrypted database (AES-256, key in the Android Keystore). " +
                            "Kosh has no server and no analytics. It connects only to your own mailbox and, if on, to public price sources. Android cloud backup is turned off.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 6.dp),
                    )
                }
            }
            item {
                SectionCard("Appearance") {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf("SYSTEM" to "System", "LIGHT" to "Light", "DARK" to "Dark").forEach { (k, l) -> FilterChip(ui.theme == k, { c.prefs.update { it.copy(theme = k) } }, { Text(l) }) }
                    }
                    SwitchRow("Reduce motion", "Turns off chart animations.", ui.reduceMotion) { on -> c.prefs.update { it.copy(reduceMotion = on) } }
                }
            }
            item {
                SectionCard("Your data") {
                    OutlinedButton(onClick = { askBackupPw = true }, Modifier.fillMaxWidth()) { Text("Back up (encrypted with a password)") }
                    OutlinedButton(onClick = { restoreIn.launch(arrayOf("*/*")) }, Modifier.fillMaxWidth()) { Text("Restore a backup") }
                    OutlinedButton(onClick = { csvOut.launch("kosh-transactions-${LocalDate.now()}.csv") }, Modifier.fillMaxWidth()) { Text("Export transactions (CSV)") }
                    OutlinedButton(onClick = { SyncWorker.now(ctx); toast("Syncing in the background") }, Modifier.fillMaxWidth()) { Text("Sync now") }
                    TextButton(onClick = { wipe = true }) { Text("Delete all data on this phone", color = MaterialTheme.colorScheme.error) }
                }
            }
            item { Spacer(Modifier.height(24.dp)) }
        }
    }

    if (mailDialog) MailDialog { mailDialog = false }
    if (extraDialog) ExtraPasswordsDialog { extraDialog = false }
    editing?.let { InstitutionDialog(it) { editing = null } }
    if (askBackupPw) PasswordDialog("Backup password", "At least ${Backup.MIN_PASSWORD} characters. It is needed to restore; Kosh can't recover it.", confirm = true, onDone = { pw ->
        askBackupPw = false
        if (pw != null) { backupPw = pw; backupOut.launch("kosh-backup-${LocalDate.now()}.kosh") }
    })
    restoreUri?.let { uri ->
        PasswordDialog("Restore backup", "Everything on this phone will be replaced by the backup. Enter the backup's password.", confirm = false, onDone = { pw ->
            restoreUri = null
            if (pw != null) c.appScope.launch {
                try { Backup.restore(ctx, uri, pw) } catch (e: Exception) { withContext(Dispatchers.Main) { toast(e.message ?: "Restore failed") } }
            }
        })
    }
    if (wipe) WipeDialog(onCancel = { wipe = false }) { Backup.wipe(ctx) }
}

@Composable
private fun SwitchRow(title: String, sub: String, on: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).toggleable(value = on, role = Role.Switch, onValueChange = onChange).padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(sub, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = on, onCheckedChange = null)
    }
}

@Composable
private fun SecretField(value: String, onChange: (String) -> Unit, label: String) {
    OutlinedTextField(
        value, onChange, label = { Text(label) }, singleLine = true, modifier = Modifier.fillMaxWidth(),
        visualTransformation = PasswordVisualTransformation(),
        // No autocorrect or keyboard learning for secrets (MASVS-PLATFORM-3).
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false),
    )
}

@Composable
private fun MailDialog(onClose: () -> Unit) {
    val ctx = LocalContext.current
    val c = ctx.container
    var host by remember { mutableStateOf(c.prefs.mailHost.takeIf { it != "imap.gmail.com" } ?: HOSTS[1].second) }
    var user by remember { mutableStateOf(c.secrets.get(SecretStore.MAIL_USER).orEmpty()) }
    var pass by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<String?>(null) }
    fun done(msg: String) { busy = false; result = msg }

    // Google sign-in: store only the address; the token stays with Play services. The first sync runs in the background.
    fun gmailGranted(token: String) = c.appScope.launch {
        val msg = try {
            val email = Gmail.email(token)
            if (c.prefs.mailMode != Gmail.MODE || c.secrets.get(SecretStore.MAIL_USER) != email) c.prefs.gmailAfterSec = 0
            c.secrets.put(SecretStore.MAIL_USER, email); c.secrets.put(SecretStore.MAIL_PASS, null)
            c.prefs.mailMode = Gmail.MODE
            c.prefs.update { it.copy(mailOn = true) }
            SyncWorker.now(ctx)
            "Connected $email. Kosh is reading the last 6 months in the background; see Home for progress."
        } catch (e: Exception) { AppLog.w("mail", "gmail profile failed", e); "Couldn't reach Gmail (${e.message ?: e.javaClass.simpleName})." }
        withContext(Dispatchers.Main) { done(msg) }
    }
    val consent = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { res ->
        val token = runCatching { Identity.getAuthorizationClient(ctx).getAuthorizationResultFromIntent(res.data).accessToken }.getOrNull()
        if (token != null) gmailGranted(token) else done("Google sign-in was cancelled.")
    }

    AlertDialog(
        onDismissRequest = { if (!busy) onClose() },
        title = { Text("E-mail account") },
        text = {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                item {
                    Text("Gmail", style = MaterialTheme.typography.titleSmall)
                    Button(enabled = !busy, modifier = Modifier.fillMaxWidth(), onClick = {
                        busy = true; result = "Opening Google sign-in…"
                        c.appScope.launch {
                            try {
                                val r = Identity.getAuthorizationClient(ctx).authorize(Gmail.request).await()
                                withContext(Dispatchers.Main) {
                                    val pi = r.pendingIntent
                                    if (r.hasResolution() && pi != null) consent.launch(IntentSenderRequest.Builder(pi.intentSender).build())
                                    else r.accessToken?.let(::gmailGranted) ?: done("Google gave no access.")
                                }
                            } catch (e: Exception) {
                                AppLog.w("mail", "google sign-in failed", e)
                                // Status 10 = this app's package or signing key doesn't match the OAuth client in Google Cloud.
                                val msg = if ((e as? ApiException)?.statusCode == 10) "Google doesn't recognise this copy of Kosh. Check the Android OAuth client's package name and SHA-1 (README)."
                                else "Google sign-in failed (${e.message ?: e.javaClass.simpleName})."
                                withContext(Dispatchers.Main) { done(msg) }
                            }
                        }
                    }) { Text("Sign in with Google") }
                    Text(
                        "Kosh asks Google for read-only Gmail access: it can't send, move or delete mail. Remove it any time at myaccount.google.com → Security → Third-party connections.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    result?.let { Text(it, color = if (it.startsWith("Connected") || it.endsWith("…")) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.error) }
                    HorizontalDivider(Modifier.padding(vertical = 8.dp))
                    Text("Other providers (app password)", style = MaterialTheme.typography.titleSmall)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) { HOSTS.drop(1).take(2).forEach { (l, h) -> FilterChip(host == h, { host = h }, { Text(l) }) } }
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) { HOSTS.drop(3).forEach { (l, h) -> FilterChip(host == h, { host = h }, { Text(l) }) } }
                    OutlinedTextField(host, { host = it.trim().lowercase().take(80) }, label = { Text("IMAP server") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(user, { user = it.trim().take(120) }, label = { Text("E-mail address") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email, autoCorrectEnabled = false))
                    // App passwords are shown in groups of four with spaces; the server wants them without.
                    SecretField(pass, { pass = it.filterNot(Char::isWhitespace).take(100) }, "App password")
                    Text(
                        "Use the provider's app password, not your normal password. Kosh opens the inbox read-only over TLS.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(enabled = !busy && user.contains('@') && pass.isNotBlank() && Regex("^[a-z0-9.-]+\\.[a-z]{2,}$").matches(host), onClick = {
                busy = true; result = "Signing in…"
                c.appScope.launch {
                    // Only check the sign-in here; the slow first sync runs in the background worker.
                    val msg = try {
                        MailSync(ctx).testLogin(host, user, pass)
                        if (c.prefs.mailMode == Gmail.MODE || c.secrets.get(SecretStore.MAIL_USER) != user || c.prefs.mailHost != host) { c.prefs.mailLastUid = 0; c.prefs.mailUidValidity = 0 }
                        c.secrets.put(SecretStore.MAIL_USER, user); c.secrets.put(SecretStore.MAIL_PASS, pass)
                        c.prefs.mailHost = host; c.prefs.mailMode = "imap"
                        c.prefs.update { it.copy(mailOn = true) }
                        SyncWorker.now(ctx)
                        "Connected. Kosh is reading the last 6 months in the background."
                    } catch (e: javax.mail.AuthenticationFailedException) { "Sign-in refused. Check the address and app password."
                    } catch (e: Exception) { AppLog.w("mail", "set-up failed", e); "Couldn't connect (${e.javaClass.simpleName})." }
                    withContext(Dispatchers.Main) { done(msg) }
                }
            }) { Text(if (busy) "Working…" else "Connect") }
        },
        dismissButton = { TextButton(enabled = !busy, onClick = onClose) { Text("Close") } },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun InstitutionDialog(start: InstitutionEntity, onClose: () -> Unit) {
    val c = LocalContext.current.container
    var name by remember { mutableStateOf(start.name) }
    var type by remember { mutableStateOf(start.type) }
    var senders by remember { mutableStateOf(start.senders) }
    var last4 by remember { mutableStateOf(start.last4) }
    var limit by remember { mutableStateOf(start.creditLimitPaise?.let { (it / 100).toString() }.orEmpty()) }
    var lowBal by remember { mutableStateOf(start.lowBalancePaise?.let { (it / 100).toString() }.orEmpty()) }
    var pw by remember { mutableStateOf("") }
    var hint by remember { mutableStateOf("") }
    var presetOpen by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(if (start.id == 0L) "Add bank, card or broker" else start.name) },
        text = {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                item {
                    if (start.id == 0L) ExposedDropdownMenuBox(presetOpen, { presetOpen = it }) {
                        OutlinedTextField("Pick from list…", {}, readOnly = true, trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(presetOpen) }, modifier = Modifier.fillMaxWidth().menuAnchor(MenuAnchorType.PrimaryNotEditable))
                        ExposedDropdownMenu(presetOpen, { presetOpen = false }) {
                            PRESETS.forEach { p -> DropdownMenuItem(text = { Text(p.name) }, onClick = { name = p.name; type = p.type; senders = p.senders; hint = p.hint; presetOpen = false }) }
                        }
                    }
                    OutlinedTextField(name, { name = it.take(60) }, label = { Text("Name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) { InstitutionType.entries.take(3).forEach { t -> FilterChip(type == t, { type = t }, { Text(t.label) }) } }
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) { InstitutionType.entries.drop(3).forEach { t -> FilterChip(type == t, { type = t }, { Text(t.label) }) } }
                    OutlinedTextField(senders, { senders = it.take(300) }, label = { Text("Senders (e-mail domains, SMS IDs)") }, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(last4, { last4 = it.filter(Char::isDigit).take(4) }, label = { Text("Last 4 digits of account/card (optional)") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                    if (type == InstitutionType.CARD) OutlinedTextField(limit, { limit = it.filter(Char::isDigit).take(9) }, label = { Text("Credit limit (₹, optional)") }, singleLine = true,
                        modifier = Modifier.fillMaxWidth(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                    if (type == InstitutionType.BANK) OutlinedTextField(lowBal, { lowBal = it.filter(Char::isDigit).take(9) }, label = { Text("Alert when balance falls below (₹, optional)") }, singleLine = true,
                        modifier = Modifier.fillMaxWidth(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                    SecretField(pw, { pw = it.take(64) }, if (start.hasPassword) "New statement password (leave empty to keep)" else "Statement PDF password")
                    if (hint.isNotBlank()) Text(hint, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (start.id != 0L) TextButton(onClick = { confirmDelete = true }) { Text("Remove", color = MaterialTheme.colorScheme.error) }
                }
            }
        },
        confirmButton = {
            TextButton(enabled = name.isNotBlank(), onClick = {
                c.appScope.launch {
                    val saved = start.copy(name = name.trim(), type = type, senders = senders.trim(), last4 = last4, hasPassword = start.hasPassword || pw.isNotEmpty(),
                        creditLimitPaise = Money.paise(limit)?.takeIf { type == InstitutionType.CARD && it > 0 }, lowBalancePaise = Money.paise(lowBal)?.takeIf { type == InstitutionType.BANK && it > 0 })
                    val id = c.repo.db.misc().upsertInstitution(saved)
                    val realId = if (start.id == 0L) id else start.id
                    if (pw.isNotEmpty() && !c.secrets.put(SecretStore.pdf(realId), pw)) {
                        c.repo.db.misc().upsertInstitution(saved.copy(id = realId, hasPassword = start.hasPassword))
                    }
                }
                onClose()
            }) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onClose) { Text("Cancel") } },
    )
    if (confirmDelete) AlertDialog(
        onDismissRequest = { confirmDelete = false }, title = { Text("Remove ${start.name}?") },
        text = { Text("Its saved password is deleted too. Transactions already captured stay.") },
        confirmButton = { TextButton(onClick = { c.appScope.launch { c.secrets.put(SecretStore.pdf(start.id), null); c.repo.db.misc().deleteInstitution(start.id) }; onClose() }) { Text("Remove") } },
        dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel") } },
    )
}

@Composable
private fun ExtraPasswordsDialog(onClose: () -> Unit) {
    val c = LocalContext.current.container
    val count = c.secrets.get(SecretStore.PDF_EXTRA).orEmpty().lines().count { it.isNotBlank() }
    var pw by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Other passwords to try") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Tried on any statement whose sender isn't set up, and on files you import yourself. Typical: your PAN in capitals (CAS, contract notes). $count saved.", style = MaterialTheme.typography.bodySmall)
                SecretField(pw, { pw = it.take(64) }, "Add a password")
            }
        },
        confirmButton = {
            TextButton(enabled = pw.isNotBlank(), onClick = {
                val list = (c.secrets.get(SecretStore.PDF_EXTRA).orEmpty().lines().filter { it.isNotBlank() } + pw.trim()).distinct().takeLast(10)
                c.secrets.put(SecretStore.PDF_EXTRA, list.joinToString("\n")); onClose()
            }) { Text("Add") }
        },
        dismissButton = {
            Row {
                if (count > 0) TextButton(onClick = { c.secrets.put(SecretStore.PDF_EXTRA, null); onClose() }) { Text("Clear all") }
                TextButton(onClick = onClose) { Text("Close") }
            }
        },
    )
}

@Composable
private fun PasswordDialog(title: String, text: String, confirm: Boolean, onDone: (String?) -> Unit) {
    var a by remember { mutableStateOf("") }
    var b by remember { mutableStateOf("") }
    val ok = if (confirm) a.length >= Backup.MIN_PASSWORD && a == b else a.isNotEmpty()
    AlertDialog(
        onDismissRequest = { onDone(null) },
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(text, style = MaterialTheme.typography.bodySmall)
                SecretField(a, { a = it.take(128) }, "Password")
                if (confirm) SecretField(b, { b = it.take(128) }, "Repeat password")
            }
        },
        confirmButton = { TextButton(enabled = ok, onClick = { onDone(a) }) { Text("Continue") } },
        dismissButton = { TextButton(onClick = { onDone(null) }) { Text("Cancel") } },
    )
}

@Composable
private fun WipeDialog(onCancel: () -> Unit, onConfirm: () -> Unit) {
    var typed by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text("Delete everything?") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("All transactions, investments, saved passwords, the e-mail login and settings are erased from this phone, and the encryption key is destroyed. This can't be undone. Type DELETE to confirm.")
                OutlinedTextField(typed, { typed = it.take(10) }, singleLine = true)
            }
        },
        confirmButton = { Button(enabled = typed == "DELETE", onClick = onConfirm) { Text("Delete", fontWeight = FontWeight.Bold) } },
        dismissButton = { TextButton(onClick = onCancel) { Text("Cancel") } },
    )
}
