package com.tareimbursement.app.ui

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.ToggleButton
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.filled.Close
import android.content.Intent
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.tareimbursement.app.container
import com.tareimbursement.app.core.AmountWords
import com.tareimbursement.app.service.AutoBackup
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun SettingLine(title: String, sub: String? = null, trailing: @Composable () -> Unit = {}) {
    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            sub?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
        Spacer(Modifier.width(12.dp)); trailing()
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun Segments(options: List<Pair<String, String>>, selected: String, onPick: (String) -> Unit) {
    // Material 3 connected button group: the picked one turns round and filled.
    Row(Modifier.fillMaxWidth().padding(top = 6.dp).selectableGroup(), horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween)) {
        options.forEachIndexed { i, (v, label) ->
            ToggleButton(checked = v == selected, onCheckedChange = { onPick(v) }, modifier = Modifier.weight(1f).heightIn(min = 48.dp).semantics { role = androidx.compose.ui.semantics.Role.RadioButton },
                shapes = when (i) { 0 -> ButtonGroupDefaults.connectedLeadingButtonShapes(); options.lastIndex -> ButtonGroupDefaults.connectedTrailingButtonShapes(); else -> ButtonGroupDefaults.connectedMiddleButtonShapes() }) { Text(label, maxLines = 1) }
        }
    }
}

/** Settings → Appearance: theme, accent colour, text size, motion. */
@Composable
fun AppearanceCard() {
    val c = LocalContext.current.container
    val ui by c.prefs.ui.collectAsState()
    SectionCard(title = "Appearance", icon = Icons.Outlined.Palette) {
        Text("Theme", style = MaterialTheme.typography.bodyLarge)
        Segments(listOf("LIGHT" to "Light", "DARK" to "Dark", "SYSTEM" to "System"), ui.theme) { v -> c.prefs.updateUi { it.copy(theme = v) } }
        Text(if (ui.theme == "SYSTEM") "Follows your phone's dark mode setting." else "Always ${ui.theme.lowercase()}.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp, bottom = 10.dp))

        SettingLine("Accent colour", Accent.of(ui.accent).label)
        Row(horizontalArrangement = Arrangement.spacedBy(2.dp), modifier = Modifier.padding(bottom = 6.dp)) {
            Accent.entries.filter { it != Accent.WALLPAPER || Build.VERSION.SDK_INT >= 31 }.forEach { a ->
                val on = ui.accent == a.name
                // 48 dp touch area around a 34 dp swatch (accessibility minimum, v2.3).
                Box(
                    Modifier.size(48.dp).clickable { c.prefs.updateUi { it.copy(accent = a.name) } }
                        .semantics { contentDescription = a.label; selected = on; role = androidx.compose.ui.semantics.Role.RadioButton },
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        Modifier.size(34.dp).background(a.fill, CircleShape)
                            .border(if (on) 3.dp else 1.dp, if (on) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.outlineVariant, CircleShape),
                        contentAlignment = Alignment.Center,
                    ) { if (a == Accent.WALLPAPER) Text("W", color = a.onFill, style = MaterialTheme.typography.labelMedium) }
                }
            }
        }

        val size = when { ui.textScale < 0.95f -> "Small"; ui.textScale < 1.05f -> "Default"; ui.textScale < 1.15f -> "Large"; else -> "Extra large" }
        SettingLine("Text size", "$size - inside this app only")
        Slider(value = ui.textScale, onValueChange = { v -> c.prefs.updateUi { it.copy(textScale = (Math.round(v * 10) / 10f)) } }, valueRange = 0.9f..1.3f, steps = 3,
            modifier = Modifier.semantics { contentDescription = "Text size" })

        SettingLine("Reduce motion", if (ui.reduceMotion) "Screens change instantly" else "Short slides and fades") {
            Switch(ui.reduceMotion, { v -> c.prefs.updateUi { it.copy(reduceMotion = v) } }, modifier = Modifier.semantics { contentDescription = "Reduce motion" })
        }
    }
}

/** Settings → Numbers & defaults: number format, default currency, home city, batch scanning, reminders. */
@Composable
fun DefaultsCard() {
    val c = LocalContext.current.container
    val ui by c.prefs.ui.collectAsState()
    var city by remember { mutableStateOf(ui.homeCity) }
    SectionCard(title = "Numbers & defaults", icon = Icons.Outlined.Tune) {
        Text("Number format", style = MaterialTheme.typography.bodyLarge)
        Segments(listOf("IN" to "1,23,456", "INTL" to "123,456"), if (ui.indianGrouping) "IN" else "INTL") { v -> c.prefs.updateUi { it.copy(indianGrouping = v == "IN") } }
        SettingLine("Show paise", "Example: " + AmountWords.inr(123456.5, indian = ui.indianGrouping, paiseShown = ui.showPaise) + " · also in the PDF and Excel") {
            Switch(ui.showPaise, { v -> c.prefs.updateUi { it.copy(showPaise = v) } }, modifier = Modifier.semantics { contentDescription = "Show paise" })
        }
        CurrencyDropdown(ui.defaultCurrency, { v -> c.prefs.updateUi { it.copy(defaultCurrency = v) } }, Modifier.fillMaxWidth().padding(top = 6.dp), label = "Default currency for new claims")
        OutlinedTextField(city, { city = it.take(40); c.prefs.updateUi { u -> u.copy(homeCity = city) } }, label = { Text("Home city (e.g. Bengaluru)") },
            supportingText = { Text("Pre-fills new claims; a claim in your home city gets a reminder to check your travel policy.") },
            singleLine = true, modifier = Modifier.fillMaxWidth().padding(top = 8.dp))
        SettingLine("Batch scanning", "Off: the camera closes after each photo. On: it opens again for the next bill until you press Back") {
            Switch(ui.batchScan, { v -> c.prefs.updateUi { it.copy(batchScan = v) } }, modifier = Modifier.semantics { contentDescription = "Batch scanning" })
        }
        SettingLine("Reminders", "Claim not submitted 7 days after the trip · bills still to review") {
            Switch(ui.reminders, { v -> c.prefs.updateUi { it.copy(reminders = v) } }, modifier = Modifier.semantics { contentDescription = "Reminders" })
        }
    }
}

/** Settings → Automatic backup: weekly ZIP into a folder the person picks. */
@Composable
fun AutoBackupCard() {
    val ctx = LocalContext.current
    val c = ctx.container
    val ui by c.prefs.ui.collectAsState()
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            try { ctx.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION) } catch (e: Exception) { com.tareimbursement.app.service.AppLog.w("backup", "folder permission not kept", e) }
            c.prefs.updateUi { it.copy(backupFolder = uri.toString()) }
            Toast.makeText(ctx, "Weekly backup turned on", Toast.LENGTH_SHORT).show()
        }
    }
    SectionCard(title = "Automatic backup", icon = Icons.Outlined.Schedule) {
        val on = ui.backupFolder.isNotBlank()
        Text(
            if (!on) "Off. Choose a folder (phone storage or Google Drive) and the app saves a backup ZIP there every week, keeping the last 4."
            else "On · every week · " + (if (ui.lastAutoBackup > 0) "last backup ${Fmt.dateTime(ui.lastAutoBackup)}" else "first backup within a day"),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Row {
            TextButton(onClick = { safeLaunch(ctx) { pick.launch(null) } }) { Text(if (on) "Change folder" else "Choose folder") }
            if (on) TextButton(enabled = !busy, onClick = {
                busy = true
                scope.launch { val r = withContext(Dispatchers.IO) { runCatching { AutoBackup.run(ctx) } }; busy = false
                    Toast.makeText(ctx, r.fold({ "Saved $it" }, { "Backup failed: ${it.message}" }), Toast.LENGTH_LONG).show() }
            }) { Text(if (busy) "Backing up…" else "Back up now") }
            if (on) TextButton(onClick = { c.prefs.updateUi { it.copy(backupFolder = "") } }) { Text("Turn off", color = MaterialTheme.colorScheme.error) }
        }
        Text("Backups contain client data - choose a private folder.", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/**
 * Claims list banner (v2.2): claims that are not synced live only on this phone, so ask for a backup
 * folder, and nudge when the last automatic backup is more than 8 days old.
 */
@Composable
fun BackupNudge(hasClaims: Boolean) {
    val ctx = LocalContext.current
    val c = ctx.container
    val ui by c.prefs.ui.collectAsState()
    val scope = rememberCoroutineScope()
    var hidden by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            try { ctx.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION) } catch (e: Exception) { com.tareimbursement.app.service.AppLog.w("backup", "folder permission not kept", e) }
            c.prefs.updateUi { it.copy(backupFolder = uri.toString()) }
            Toast.makeText(ctx, "Weekly backup turned on", Toast.LENGTH_SHORT).show()
        }
    }
    val need = BackupAdvice.of(hasClaims, c.supabase.signedIn, ui.backupFolder, ui.lastAutoBackup, System.currentTimeMillis())
    if (hidden || need == BackupAdvice.NONE || System.currentTimeMillis() < ui.backupNudgeSnoozedUntil) return
    // One slim strip, so it never pushes the claims off a small screen.
    androidx.compose.material3.Surface(
        color = MaterialTheme.colorScheme.tertiaryContainer,
        shape = MaterialTheme.shapes.medium,
        modifier = Modifier.fillMaxWidth().semantics { contentDescription = "Backup reminder" },
    ) {
        Row(Modifier.padding(start = 12.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            Text(
                if (need == BackupAdvice.NO_FOLDER) "Claims are only on this phone"
                else "Last backup ${(System.currentTimeMillis() - ui.lastAutoBackup) / 86_400_000} days ago",
                style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f), maxLines = 2,
            )
            if (need == BackupAdvice.NO_FOLDER) TextButton(onClick = { safeLaunch(ctx) { pick.launch(null) } }) { Text("Back up") }
            else TextButton(enabled = !busy, onClick = {
                busy = true
                scope.launch { val r = withContext(Dispatchers.IO) { runCatching { AutoBackup.run(ctx) } }; busy = false
                    r.exceptionOrNull()?.let { com.tareimbursement.app.service.AppLog.w("backup", "manual backup failed", it) }
                    Toast.makeText(ctx, r.fold({ "Saved $it" }, { "Backup failed: ${it.message}" }), Toast.LENGTH_LONG).show() }
            }) { Text(if (busy) "Saving…" else "Back up now") }
            // Hidden for three days, then it asks again.
            androidx.compose.material3.IconButton(onClick = { hidden = true; c.prefs.updateUi { it.copy(backupNudgeSnoozedUntil = System.currentTimeMillis() + 3L * 86_400_000) } }) {
                androidx.compose.material3.Icon(androidx.compose.material.icons.Icons.Filled.Close, contentDescription = "Not now")
            }
        }
    }
}

enum class BackupAdvice {
    NONE, NO_FOLDER, OVERDUE;
    companion object {
        const val OVERDUE_MS = 8L * 24 * 3600 * 1000
        fun of(hasClaims: Boolean, synced: Boolean, folder: String, lastBackup: Long, now: Long): BackupAdvice = when {
            !hasClaims -> NONE
            folder.isBlank() -> if (synced) NONE else NO_FOLDER
            lastBackup > 0 && now - lastBackup > OVERDUE_MS -> OVERDUE
            else -> NONE
        }
    }
}
