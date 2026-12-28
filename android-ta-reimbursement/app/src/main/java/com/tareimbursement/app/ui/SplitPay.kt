package com.tareimbursement.app.ui

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.activity.compose.ManagedActivityResultLauncher
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.ActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.tareimbursement.app.container
import com.tareimbursement.app.core.Splits
import com.tareimbursement.app.core.UpiLink
import com.tareimbursement.app.data.SplitView
import com.tareimbursement.app.service.Upi

/**
 * Paying and asking for one group. The steps survive the app being closed while the UPI app is in front:
 * [step] and [flight] are saved, so the answer is still asked for when the person comes back.
 */
class SplitPayer internal constructor(
    private val ctx: Context, private val view: SplitView?, private val apps: List<Upi.App>, private val upiOn: Boolean, private val lastApp: String,
    /** "" · PAY · RECEIVED · ASK · RESULT_ASK · RESULT_PENDING · RESULT_FAILED */
    private val step: MutableState<String>,
    /** "other person|paise|UPI ID|app package" of the payment being made. */
    private val flight: MutableState<String>,
    private val launcher: ManagedActivityResultLauncher<android.content.Intent, ActivityResult>,
    private val act: (suspend () -> Unit) -> Unit,
) {
    private val other get() = flight.value.substringBefore('|')
    private val paise get() = flight.value.split('|').getOrNull(1)?.toLongOrNull() ?: 0L
    private val flownUpi get() = flight.value.split('|').getOrNull(2).orEmpty()
    private val flownApp get() = flight.value.split('|').getOrNull(3).orEmpty()
    private fun appOf(pkg: String) = apps.firstOrNull { it.pkg == pkg }
    private fun upiOf(uid: String) = view?.member(uid)?.upiId.orEmpty()

    /** The app for one-tap paying: the one used last, or the only one installed. */
    private val favourite get() = appOf(lastApp) ?: apps.singleOrNull()
    private fun oneTap(uid: String) = if (upiOn && UpiLink.isValidId(upiOf(uid))) favourite else null

    fun label(to: String, amount: Long) = "Pay ${rupees(amount)}" + (oneTap(to)?.let { " with ${it.label}" } ?: "")

    /** One tap: straight into the UPI app when it is known, otherwise the choices. */
    fun start(to: String, amount: Long) { oneTap(to)?.let { launch(to, amount, upiOf(to), it.pkg) } ?: options(to, amount) }
    fun options(to: String, amount: Long) { flight.value = "$to|$amount||"; step.value = "PAY" }
    fun received(from: String, amount: Long) { flight.value = "$from|$amount||"; step.value = "RECEIVED" }
    fun ask(from: String, amount: Long) { flight.value = "$from|$amount||"; step.value = "ASK" }

    private fun link(to: String, amount: Long, upi: String) = UpiLink.build(upi, view?.member(to)?.name.orEmpty(), amount, view?.group?.name.orEmpty())

    private fun launch(to: String, amount: Long, upi: String, pkg: String) {
        if (step.value == "FLYING") return                       // a double tap must not open two payments
        flight.value = "$to|$amount|$upi|$pkg"; step.value = "FLYING"
        ctx.container.prefs.updateUi { it.copy(upiApp = pkg) }
        try { launcher.launch(Upi.payIntent(link(to, amount, upi), pkg)) }
        catch (e: ActivityNotFoundException) { step.value = "RESULT_FAILED" }
        catch (e: SecurityException) { step.value = "RESULT_FAILED" }
    }

    /** The UPI app closed. Its answer is only a hint: some apps send nothing, and the receiver still confirms. */
    internal fun onReply(r: ActivityResult) {
        if (step.value != "FLYING") return
        val reply = UpiLink.parseReply(r.data?.getStringExtra("response"))
        when (reply.outcome) {
            UpiLink.Outcome.SUCCESS -> record(if (reply.ref.isBlank()) "UPI" else "UPI ${reply.ref}")
            UpiLink.Outcome.PENDING -> step.value = "RESULT_PENDING"
            UpiLink.Outcome.FAILED -> step.value = "RESULT_FAILED"
            UpiLink.Outcome.UNKNOWN -> step.value = "RESULT_ASK"
        }
    }

    private fun record(ref: String, amount: Long = paise, incoming: Boolean = false) {
        val g = view?.group?.id; val me = view?.self?.uid; val them = other
        if (g == null || me == null || them.isBlank()) return
        close()
        act {
            val p = if (incoming) ctx.container.splits.recordPayment(g, them, me, amount, ref) else ctx.container.splits.recordPayment(g, me, them, amount, ref)
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                Toast.makeText(ctx, if (p.status == com.tareimbursement.app.data.SplitEntry.SENT) "Recorded. ${view.member(them)?.name} will be asked to confirm." else "Recorded.", Toast.LENGTH_LONG).show()
            }
        }
    }
    private fun close() { step.value = ""; flight.value = "" }

    @Composable
    fun Dialogs() {
        val v = view ?: return
        // A dialog is its own window: it must not sit on top of the lock screen.
        val locked by com.tareimbursement.app.service.AppLock.locked.collectAsState()
        if (locked) return
        if (step.value.isBlank() || step.value == "FLYING" || v.member(other) == null) return
        val name = v.member(other)!!.name
        when (step.value) {
            "PAY" -> PayDialog(name)
            "RECEIVED" -> {
                var text by rememberSaveable(flight.value) { mutableStateOf(Splits.text(paise)) }
                val a = Splits.parsePaise(text) ?: 0L
                AlertDialog(onDismissRequest = ::close, title = { Text("Received from $name") },
                    text = { MoneyField("Amount", text, { text = it }, isError = a > paise, supporting = if (a > paise) "That is more than the ${rupees(paise)} due." else null) },
                    confirmButton = { Button(enabled = a in 1..paise, onClick = { record("", a, incoming = true) }) { Text("Save") } }, dismissButton = { TextButton(onClick = ::close) { Text("Cancel") } })
            }
            "ASK" -> AskDialog(name)
            "RESULT_FAILED" -> AlertDialog(
                onDismissRequest = ::close, title = { Text("The payment didn't go through") },
                text = { Text("${appOf(flownApp)?.label ?: "Your UPI app"} did not complete it. Some UPI apps don't allow a payment to a personal UPI ID when another app starts it.\n\nYou can copy $name's UPI ID and pay from inside your UPI app.") },
                confirmButton = { Button(onClick = { copy(flownUpi); if (Upi.open(ctx, flownApp)) step.value = "RESULT_ASK" else step.value = "PAY" }) { Text("Copy UPI ID and open app") } },
                dismissButton = { TextButton(onClick = { step.value = "PAY" }) { Text("Other ways") } },
            )
            else -> AlertDialog(
                onDismissRequest = { }, title = { Text(if (step.value == "RESULT_PENDING") "Your bank is still working on it" else "Did the payment go through?") },
                text = { Text("${rupees(paise)} to $name. " + if (step.value == "RESULT_PENDING") "Check your UPI app before you answer, so you don't pay twice." else "Check your UPI app if you're not sure.") },
                confirmButton = { Button(onClick = { record("UPI") }) { Text("Yes, paid") } }, dismissButton = { TextButton(onClick = ::close) { Text("No") } },
            )
        }
    }

    @Composable
    private fun PayDialog(name: String) {
        val m = view!!.member(other)!!
        var text by rememberSaveable(other) { mutableStateOf(Splits.text(paise)) }
        var upi by rememberSaveable(other) { mutableStateOf(m.upiId) }
        val amount = Splits.parsePaise(text) ?: 0L
        val okAmount = amount in 1..paise; val okUpi = UpiLink.isValidId(upi)
        // Someone who joined sets their own UPI ID; it can't be typed over here.
        val fixed = m.userUid.isNotBlank() && m.upiId.isNotBlank()
        fun keepUpi() { if (!fixed && m.userUid.isBlank() && upi != m.upiId) { val id = m.id; val u = upi; act { ctx.container.splits.dao.member(id)?.let { ctx.container.splits.saveMember(it.copy(upiId = u)) } } } }
        AlertDialog(
            onDismissRequest = ::close, title = { Text("Pay $name") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    MoneyField("Amount", text, { text = it }, isError = amount > paise, supporting = if (amount > paise) "That is more than the ${rupees(paise)} due." else null)
                    if (upiOn) {
                        if (fixed) Text("To: ${m.upiId}")
                        else OutlinedTextField(upi, { upi = it.trim().take(100) }, label = { Text("$name's UPI ID") }, singleLine = true, isError = upi.isNotBlank() && !okUpi, supportingText = { if (upi.isNotBlank() && !okUpi) Text("A UPI ID looks like name@bank") }, modifier = Modifier.fillMaxWidth())
                        apps.forEach { a -> Button(enabled = okAmount && okUpi, onClick = { keepUpi(); launch(other, amount, upi, a.pkg) }, modifier = Modifier.fillMaxWidth()) { Text("Pay with ${a.label}") } }
                        if (apps.isEmpty()) Text("No UPI app was found on this phone.", style = MaterialTheme.typography.bodySmall)
                        else Text("Check the name your UPI app shows before you enter your PIN.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        if (okUpi) TextButton(onClick = { copy(upi) }) { Text("Copy UPI ID") }
                    }
                    OutlinedButton(enabled = okAmount, onClick = { keepUpi(); record("Cash", amount) }, modifier = Modifier.fillMaxWidth()) { Text("I paid in cash") }
                    OutlinedButton(enabled = okAmount, onClick = { keepUpi(); record("", amount) }, modifier = Modifier.fillMaxWidth()) { Text("I already paid another way") }
                }
            },
            confirmButton = { TextButton(onClick = ::close) { Text("Close") } },
        )
    }

    @Composable
    private fun AskDialog(name: String) {
        val c = ctx.container
        val ui by c.prefs.ui.collectAsState()
        val v = view!!; val me = v.self!!
        var mine by rememberSaveable { mutableStateOf(ui.upiId) }
        val ok = UpiLink.isValidId(mine)
        val linked = v.group.shared && v.member(other)!!.userUid.isNotBlank()
        val amount = paise; val them = other
        fun keep() { if (ok && mine != ui.upiId) { val id = mine; c.prefs.updateUi { it.copy(upiId = id) }; act { c.splits.applyMyUpi(id) } } }
        val useUpi = upiOn && ok
        val message = "Hi $name, your share for \"${v.group.name}\" is ${rupees(amount)}." + (if (useUpi) " Scan the QR code or pay my UPI ID: $mine." else "") + " Thank you!"
        val link = if (useUpi) UpiLink.build(mine, me.name, amount, v.group.name) else null
        AlertDialog(
            onDismissRequest = ::close, title = { Text("Ask $name for ${rupees(amount)}") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    if (upiOn && !UpiLink.isValidId(ui.upiId)) OutlinedTextField(mine, { mine = it.trim().take(100) }, label = { Text("Your UPI ID") }, singleLine = true, isError = mine.isNotBlank() && !ok,
                        supportingText = { Text(if (mine.isBlank() || ok) "So that $name can pay you" else "A UPI ID looks like name@bank") }, modifier = Modifier.fillMaxWidth())
                    if (link != null) {
                        val bmp = remember(link) { Upi.qr(link).asImageBitmap() }
                        Image(bmp, "QR code to pay you ${rupees(amount)}", Modifier.size(190.dp).background(Color.White).padding(4.dp))
                        Text("$name can scan this with any UPI app.", style = MaterialTheme.typography.bodySmall)
                    }
                    if (linked) Button(modifier = Modifier.fillMaxWidth(), onClick = {
                        keep(); close()
                        act {
                            c.splits.request(v.group.id, them, me.uid, amount)
                            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) { Toast.makeText(ctx, "Request sent. $name will see it in the app with a Pay button.", Toast.LENGTH_LONG).show() }
                        }
                    }) { Text("Send in the app") }
                    OutlinedButton(modifier = Modifier.fillMaxWidth(), onClick = { keep(); if (link != null) { if (!Upi.shareRequest(ctx, message, link)) shareSplitText(ctx, message) } else shareSplitText(ctx, message) }) { Text("Share by WhatsApp or SMS") }
                }
            },
            confirmButton = { TextButton(onClick = { keep(); close() }) { Text("Close") } },
        )
    }

    private fun copy(s: String) {
        ctx.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("UPI ID", s))
        Toast.makeText(ctx, "UPI ID copied", Toast.LENGTH_SHORT).show()
    }
}

@Composable
fun rememberSplitPayer(view: SplitView?): SplitPayer {
    val ctx = LocalContext.current
    val ui by ctx.container.prefs.ui.collectAsState()
    val apps = remember { Upi.apps(ctx) }
    val step = rememberSaveable { mutableStateOf("") }
    val flight = rememberSaveable { mutableStateOf("") }
    val run = rememberDoer()
    // The reply can arrive before the group has been read again after a restart: keep it until then.
    var reply by remember { mutableStateOf<ActivityResult?>(null) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { reply = it }
    val payer = SplitPayer(ctx, view, apps, ui.splitsUpi, ui.upiApp, step, flight, launcher, run)
    val current by rememberUpdatedState(payer)
    androidx.compose.runtime.LaunchedEffect(reply, view != null) { val r = reply; if (r != null && view != null) { reply = null; current.onReply(r) } }
    return payer
}
