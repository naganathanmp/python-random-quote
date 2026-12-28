package com.tareimbursement.app.service

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import java.io.File

/** Opens the person's own UPI app for a payment. The PIN and the bank stay in that app; this app never sees them. */
object Upi {
    data class App(val pkg: String, val label: String)

    /** Installed apps that can take a UPI payment, the best known first. */
    fun apps(context: Context): List<App> {
        val pm = context.packageManager
        val order = listOf("com.phonepe.app", "com.google.android.apps.nbu.paisa.user", "net.one97.paytm", "in.org.npci.upiapp")
        return pm.queryIntentActivities(Intent(Intent.ACTION_VIEW, Uri.parse("upi://pay")), 0)
            .map { App(it.activityInfo.packageName, it.loadLabel(pm).toString()) }.distinctBy { it.pkg }
            .sortedWith(compareBy({ order.indexOf(it.pkg).let { i -> if (i < 0) order.size else i } }, { it.label.lowercase() }))
    }

    /** The payment screen of one UPI app, with receiver, amount and note filled in. */
    fun payIntent(link: String, pkg: String): Intent = Intent(Intent.ACTION_VIEW, Uri.parse(link)).setPackage(pkg)

    /** The UPI app's own start screen, for paying to a copied UPI ID. */
    fun open(context: Context, pkg: String): Boolean = try {
        context.startActivity(context.packageManager.getLaunchIntentForPackage(pkg)!!.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); true
    } catch (e: RuntimeException) { false }

    fun qr(text: String, size: Int = 600): Bitmap {
        val m = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, size, size, mapOf(EncodeHintType.MARGIN to 3, EncodeHintType.CHARACTER_SET to "UTF-8"))
        val px = IntArray(m.width * m.height) { if (m.get(it % m.width, it / m.width)) Color.BLACK else Color.WHITE }
        return Bitmap.createBitmap(px, m.width, m.height, Bitmap.Config.ARGB_8888)
    }

    /** Shares the request text together with the QR code picture. */
    fun shareRequest(context: Context, text: String, link: String): Boolean = try {
        val f = File(context.cacheDir, "qr").apply { mkdirs() }.resolve("payment-request.png")
        f.outputStream().use { qr(link).compress(Bitmap.CompressFormat.PNG, 100, it) }
        context.startActivity(Intent.createChooser(Sharing.sendIntent(context, listOf(f), "Payment request", text), "Send request").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); true
    } catch (e: Exception) { AppLog.w("splits", "request not shared", e); false }
}
