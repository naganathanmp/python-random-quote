package com.tareimbursement.app.ui

import androidx.compose.material.icons.outlined.Shield
import android.app.ActivityManager
import android.content.Context
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.tareimbursement.app.AppContainer
import com.tareimbursement.app.container
import com.tareimbursement.app.service.AppLock
import com.tareimbursement.app.service.BackupCrypto
import com.tareimbursement.app.service.Integrity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** Covers the app until the person unlocks it with the phone's own fingerprint / face / PIN. */
@Composable
fun LockScreen(prompt: ((String) -> Unit) -> Unit) {
    val ctx = LocalContext.current
    var message by remember { mutableStateOf("") }
    // Back while locked leaves the app instead of moving around the hidden screens.
    BackHandler { (ctx as? android.app.Activity)?.moveTaskToBack(true) }
    LaunchedEffect(Unit) { prompt { message = it } }
    Column(
        Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface)
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { }
            .padding(32.dp),
        verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(Icons.Outlined.Lock, null, Modifier.size(56.dp), tint = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.height(16.dp))
        Text("TA Reimburse is locked", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(8.dp))
        Text("Use your fingerprint, face or screen lock to open your claims.", style = MaterialTheme.typography.bodyMedium)
        if (message.isNotBlank()) { Spacer(Modifier.height(8.dp)); Text(message, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
        Spacer(Modifier.height(24.dp))
        Button(onClick = { message = ""; prompt { message = it } }) { Text("Unlock") }
    }
}

/** Warning shown on the Claims screen when this copy wasn't signed by the publisher. */
@Composable
fun UnofficialCopyBanner() {
    val ctx = LocalContext.current
    val status = remember { Integrity.status(ctx) }
    if (status != Integrity.Status.UNOFFICIAL) return
    androidx.compose.material3.Surface(color = MaterialTheme.colorScheme.errorContainer, shape = MaterialTheme.shapes.medium,
        modifier = Modifier.fillMaxWidth().semantics { contentDescription = "Unofficial copy warning" }) {
        Text("This copy of TA Reimburse was not signed by its publisher. It may have been changed. Install the app only from the official link, and don't add client bills to this copy.",
            style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(12.dp))
    }
}

@Composable
private fun ToggleRow(title: String, subtitle: String, checked: Boolean, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Spacer(Modifier.width(8.dp))
        Switch(checked, onChange, enabled = enabled, modifier = Modifier.semantics { contentDescription = title })
    }
}

/** Settings → Privacy & security (v2.3). */
@Composable
fun PrivacySecurityCard() {
    val ctx = LocalContext.current
    val c = ctx.container
    val ui by c.prefs.ui.collectAsState()
    var pwOpen by remember { mutableStateOf(false) }
    var wipeOpen by remember { mutableStateOf(false) }
    var hasPassword by remember { mutableStateOf(c.backup.protected) }
    val secure = remember { AppLock.deviceSecure(ctx) }
    SectionCard(title = "Privacy & security", icon = Icons.Outlined.Shield) {
        ToggleRow("App lock", if (secure) "Ask for your fingerprint, face or screen lock when you open the app, and after 1 minute away."
            else "Set a screen lock (PIN, pattern or password) in Android Settings first.", ui.appLock, enabled = secure || ui.appLock) { v ->
            c.prefs.updateUi { it.copy(appLock = v) }
        }
        ToggleRow("Hide claims in recent apps", "Shows a blank card instead of your claims when you switch apps (Android 13 and newer).", ui.hideInRecents) { v ->
            c.prefs.updateUi { it.copy(hideInRecents = v) }
        }
        ToggleRow("Block screenshots", "Stops screenshots and screen recording of the app, including by other apps.", ui.blockScreenshots) { v ->
            c.prefs.updateUi { it.copy(blockScreenshots = v) }
        }
        Row(Modifier.fillMaxWidth().clickable { pwOpen = true }.padding(vertical = 8.dp)) {
            Column(Modifier.weight(1f)) {
                Text("Backup password", style = MaterialTheme.typography.bodyLarge)
                Text(if (hasPassword) "On: new backups are encrypted (AES-256). You need the password to restore them."
                    else "Off: backups are plain ZIP files. Set a password to encrypt them.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Row(Modifier.fillMaxWidth().clickable { wipeOpen = true }.padding(vertical = 8.dp)) {
            Column(Modifier.weight(1f)) {
                Text("Delete all data on this phone", style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.error)
                Text("Removes every claim, bill, setting and sign-in from this phone. Team projects stay on your team's server.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        val status = remember { Integrity.status(ctx) }
        Text(when (status) {
            Integrity.Status.OFFICIAL -> "✓ Official copy, signed by the publisher."
            Integrity.Status.DEVELOPMENT -> "Development build."
            Integrity.Status.UNOFFICIAL -> "⚠ Not signed by the publisher. Install only from the official link."
        }, style = MaterialTheme.typography.labelSmall, color = if (status == Integrity.Status.UNOFFICIAL) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
        Text("Bills are read on this phone; no AI service or cloud reads them. Claims stay in the app's private storage and are never copied to Google backup. Only projects you share go to your team server, over HTTPS.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp))
    }
    if (pwOpen) BackupPasswordDialog(c, hasPassword, onDone = { hasPassword = c.backup.protected; pwOpen = false })
    if (wipeOpen) DeleteAllDialog(c) { wipeOpen = false }
}

@Composable
private fun BackupPasswordDialog(c: AppContainer, hasPassword: Boolean, onDone: () -> Unit) {
    val ctx = LocalContext.current
    var pw by remember { mutableStateOf("") }
    var again by remember { mutableStateOf("") }
    val error = when {
        pw.isEmpty() -> null
        pw.length < BackupCrypto.MIN_PASSWORD -> "At least ${BackupCrypto.MIN_PASSWORD} characters"
        again.isNotEmpty() && again != pw -> "The two passwords don't match"
        else -> null
    }
    AlertDialog(
        onDismissRequest = onDone,
        title = { Text(if (hasPassword) "Change backup password" else "Set a backup password") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("New backups (manual and weekly) are encrypted with this password. Keep it somewhere safe: without it a backup can't be restored, and nobody can recover it for you.", style = MaterialTheme.typography.bodySmall)
                OutlinedTextField(pw, { pw = it }, label = { Text("Password") }, singleLine = true, visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false), isError = error != null && again.isEmpty())
                OutlinedTextField(again, { again = it }, label = { Text("Type it again") }, singleLine = true, visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false), isError = error != null && again.isNotEmpty(),
                    supportingText = { error?.let { Text(it) } })
            }
        },
        confirmButton = {
            TextButton(enabled = pw.length >= BackupCrypto.MIN_PASSWORD && pw == again, onClick = {
                val ok = c.secrets.put(AppContainer.BACKUP_PASSWORD, pw)
                Toast.makeText(ctx, if (ok) "Backups will be encrypted" else "Couldn't store the password securely on this phone", Toast.LENGTH_LONG).show()
                onDone()
            }) { Text("Save") }
        },
        dismissButton = {
            Row {
                if (hasPassword) TextButton(onClick = { c.secrets.put(AppContainer.BACKUP_PASSWORD, null); Toast.makeText(ctx, "Backup password removed", Toast.LENGTH_SHORT).show(); onDone() }) { Text("Remove") }
                TextButton(onClick = onDone) { Text("Cancel") }
            }
        },
    )
}

@Composable
private fun DeleteAllDialog(c: AppContainer, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var typed by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text("Delete all data?") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Every claim, bill, output, setting, the AI model and your Team sharing sign-in will be removed from this phone. This can't be undone. Make a backup first if you may need them.", style = MaterialTheme.typography.bodySmall)
                OutlinedTextField(typed, { typed = it }, label = { Text("Type DELETE to confirm") }, singleLine = true)
            }
        },
        confirmButton = {
            TextButton(enabled = typed.trim() == "DELETE" && !busy, onClick = {
                busy = true
                scope.launch {
                    // Sign out on the server first so the stored sign-in can't be used again.
                    withContext(Dispatchers.IO) { withTimeoutOrNull(5_000) { runCatching { c.supabase.signOut() } } }
                    wipe(ctx)
                }
            }) { Text(if (busy) "Deleting…" else "Delete everything", color = MaterialTheme.colorScheme.error) }
        },
        dismissButton = { TextButton(enabled = !busy, onClick = onDismiss) { Text("Cancel") } },
    )
}

/** Android removes the app's files, database, settings and Keystore keys, then closes the app. */
private fun wipe(ctx: Context) {
    val am = ctx.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
    if (!am.clearApplicationUserData()) Toast.makeText(ctx, "Android didn't allow the data to be deleted. Use Android Settings → Apps → TA Reimburse → Storage → Clear storage.", Toast.LENGTH_LONG).show()
}
