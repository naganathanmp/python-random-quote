package com.tareimbursement.app.service

import android.app.Activity
import android.app.KeyguardManager
import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.os.Build
import android.os.CancellationSignal
import android.view.WindowManager
import com.tareimbursement.app.BuildConfig
import com.tareimbursement.app.data.UiPrefs
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.security.MessageDigest

/**
 * App lock (v2.3, OWASP MASVS-AUTH-2 "local authentication"): after the app has been away for
 * [TIMEOUT_MS], or on a fresh start, the claims are covered until the person passes the phone's
 * own fingerprint / face / PIN check. The check is done by Android; the app never sees it.
 */
object AppLock {
    const val TIMEOUT_MS = 60_000L
    private val _locked = MutableStateFlow(false)
    val locked: StateFlow<Boolean> = _locked
    private var hiddenAt = 0L
    private var started = false

    fun deviceSecure(ctx: Context): Boolean = (ctx.getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager)?.isDeviceSecure == true

    /** Called when the app comes to the front. */
    fun onShown(ctx: Context, enabled: Boolean, now: Long = System.currentTimeMillis()) {
        if (!enabled || !deviceSecure(ctx)) { _locked.value = false; started = true; return }
        if (!started || (hiddenAt > 0 && now - hiddenAt >= TIMEOUT_MS)) _locked.value = true
        started = true
    }

    /** Called when the app goes to the background. */
    fun onHidden(now: Long = System.currentTimeMillis()) { hiddenAt = now }

    /** Back to a fresh start (tests). */
    internal fun reset() { _locked.value = false; hiddenAt = 0L; started = false }

    /** Turning the lock off (or a test) unlocks at once. */
    fun unlock() { _locked.value = false }

    /** Shows Android's own check; [onError] gets a short message when it is cancelled or fails. */
    fun prompt(activity: Activity, onError: (String) -> Unit) {
        val b = BiometricPrompt.Builder(activity).setTitle("Unlock TA Reimburse").setSubtitle("Your claims contain client data")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            b.setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_WEAK or BiometricManager.Authenticators.DEVICE_CREDENTIAL)
        } else {
            @Suppress("DEPRECATION") b.setDeviceCredentialAllowed(true)
        }
        try {
            b.build().authenticate(CancellationSignal(), activity.mainExecutor, object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult?) { _locked.value = false }
                override fun onAuthenticationError(errorCode: Int, errString: CharSequence?) { onError(errString?.toString() ?: "Not unlocked") }
            })
        } catch (e: Exception) {
            AppLog.w("lock", "unlock prompt failed", e)
            onError("This phone's screen lock couldn't be shown. Set a screen lock in Android Settings.")
        }
    }
}

/** Window protections that follow the Privacy & security settings (MASVS-PLATFORM-3). */
object WindowSecurity {
    fun apply(activity: Activity, ui: UiPrefs) {
        val w = activity.window
        if (ui.blockScreenshots) w.addFlags(WindowManager.LayoutParams.FLAG_SECURE) else w.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        // Android 13+: a blank card in Recents without blocking the person's own screenshots.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) activity.setRecentsScreenshotEnabled(!(ui.hideInRecents || ui.appLock))
        // Tapjacking: ignore taps that pass through another app's window drawn on top. Android 12+
        // already blocks untrusted overlays system-wide, so this is only needed on 10 and 11.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) w.decorView.filterTouchesWhenObscured = true
    }
}

/**
 * Is this the official copy of the app? (v2.3, MASVS-RESILIENCE-2.) TA Reimburse is installed from
 * an APK link rather than the Play Store, so a re-packaged copy forwarded on chat is a real risk.
 * Android refuses an update signed with a different key, so the signing certificate identifies the
 * publisher. This is a warning for the person, not a lock.
 */
object Integrity {
    /** SHA-256 of the publisher's release signing certificate. */
    const val OFFICIAL_SIGNER = "b4ae02226e4d955b022797bed20583dc2124670399d60bf465b1d9d92b6990fd"

    enum class Status { OFFICIAL, DEVELOPMENT, UNOFFICIAL }

    @Suppress("DEPRECATION")
    fun signers(ctx: Context): List<String> = try {
        val sigs = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val info = ctx.packageManager.getPackageInfo(ctx.packageName, PackageManager.GET_SIGNING_CERTIFICATES).signingInfo
            if (info == null) emptyArray() else if (info.hasMultipleSigners()) info.apkContentsSigners else info.signingCertificateHistory
        } else ctx.packageManager.getPackageInfo(ctx.packageName, PackageManager.GET_SIGNATURES).signatures
        sigs.orEmpty().map { s -> MessageDigest.getInstance("SHA-256").digest(s.toByteArray()).joinToString("") { "%02x".format(it) } }
    } catch (e: Exception) { emptyList() }

    fun status(ctx: Context, debugBuild: Boolean = BuildConfig.DEBUG): Status {
        if (debugBuild) return Status.DEVELOPMENT
        val debuggable = (ctx.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0
        return if (!debuggable && OFFICIAL_SIGNER in signers(ctx)) Status.OFFICIAL else Status.UNOFFICIAL
    }
}
