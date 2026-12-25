package com.kosh.app.service

import android.app.Activity
import android.app.KeyguardManager
import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.os.Build
import android.os.CancellationSignal
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import android.view.WindowManager
import com.kosh.app.BuildConfig
import com.kosh.app.data.UiPrefs
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.io.File
import java.security.KeyStore
import java.security.MessageDigest
import java.security.SecureRandom
import java.time.LocalDateTime
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

interface SecretCipher {
    fun encrypt(plain: ByteArray): ByteArray
    fun decrypt(blob: ByteArray): ByteArray
}

/** AES-256-GCM with a key that never leaves the Android Keystore (StrongBox where the phone has it). */
class KeystoreCipher(private val alias: String = ALIAS) : SecretCipher {
    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(alias, null) as? SecretKey)?.let { return it }
        fun spec(strongBox: Boolean) = KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).setKeySize(256)
            .setIsStrongBoxBacked(strongBox).build()
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        return try { gen.init(spec(true)); gen.generateKey() } catch (e: Exception) { gen.init(spec(false)); gen.generateKey() }
    }

    override fun encrypt(plain: ByteArray): ByteArray {
        val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key()) }
        return c.iv + c.doFinal(plain)
    }

    override fun decrypt(blob: ByteArray): ByteArray {
        val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, blob, 0, 12)) }
        return c.doFinal(blob, 12, blob.size - 12)
    }

    companion object {
        const val ALIAS = "kosh_secrets_v1"
        fun deleteKey() = try { KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.deleteEntry(ALIAS) } catch (e: Exception) { }
    }
}

/** Mail and statement passwords and the database key, each sealed by the Keystore key. Nothing in plain text. */
class SecretStore(context: Context, private val cipher: SecretCipher = KeystoreCipher()) {
    private val sp = context.getSharedPreferences("kosh_secrets", Context.MODE_PRIVATE)

    fun get(key: String): String? = try {
        sp.getString(key, null)?.let { String(cipher.decrypt(Base64.decode(it, Base64.NO_WRAP)), Charsets.UTF_8) }
    } catch (e: Exception) { null }

    fun put(key: String, value: String?): Boolean = try {
        if (value.isNullOrEmpty()) { sp.edit().remove(key).commit(); true }
        else sp.edit().putString(key, Base64.encodeToString(cipher.encrypt(value.toByteArray(Charsets.UTF_8)), Base64.NO_WRAP)).commit()
    } catch (e: Exception) { false }

    fun has(key: String) = sp.contains(key)
    fun clear() { sp.edit().clear().commit() }

    /** The database passphrase: 32 random bytes, created once, kept only sealed by the Keystore. */
    fun dbPassphrase(): String = get(DB_KEY) ?: Base64.encodeToString(ByteArray(32).also(SecureRandom()::nextBytes), Base64.NO_WRAP).also {
        check(put(DB_KEY, it)) { "The phone's secure key store is not available" }
    }

    companion object {
        const val DB_KEY = "db"
        const val MAIL_USER = "mail.user"
        const val MAIL_PASS = "mail.pass"
        fun pdf(institutionId: Long) = "pdf.$institutionId"
        const val PDF_EXTRA = "pdf.extra" // extra passwords to try on any statement (e.g. PAN for CAS / contract notes)
    }
}

/** App lock (MASVS-AUTH-2): after a minute away the screens are covered until Android's own fingerprint / face / PIN check passes. */
object AppLock {
    const val TIMEOUT_MS = 60_000L
    private val _locked = MutableStateFlow(false)
    val locked: StateFlow<Boolean> = _locked
    private var hiddenAt = 0L
    private var started = false

    fun deviceSecure(ctx: Context) = (ctx.getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager)?.isDeviceSecure == true

    fun onShown(ctx: Context, enabled: Boolean, now: Long = System.currentTimeMillis()) {
        if (!enabled || !deviceSecure(ctx)) { _locked.value = false; started = true; return }
        if (!started || (hiddenAt > 0 && now - hiddenAt >= TIMEOUT_MS)) _locked.value = true
        started = true
    }

    fun onHidden(now: Long = System.currentTimeMillis()) { hiddenAt = now }
    fun unlock() { _locked.value = false }

    fun prompt(activity: Activity, onError: (String) -> Unit) {
        val b = BiometricPrompt.Builder(activity).setTitle("Unlock Kosh").setSubtitle("Your financial data is protected")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) b.setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_STRONG or BiometricManager.Authenticators.DEVICE_CREDENTIAL)
        else @Suppress("DEPRECATION") b.setDeviceCredentialAllowed(true)
        try {
            b.build().authenticate(CancellationSignal(), activity.mainExecutor, object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult?) { _locked.value = false }
                override fun onAuthenticationError(errorCode: Int, errString: CharSequence?) { onError(errString?.toString() ?: "Not unlocked") }
            })
        } catch (e: Exception) {
            AppLog.w("lock", "prompt failed", e)
            onError("This phone's screen lock couldn't be shown. Set a screen lock in Android Settings.")
        }
    }
}

/** Screenshots, Recents thumbnail and tapjacking (MASVS-PLATFORM-3). */
object WindowSecurity {
    fun apply(activity: Activity, ui: UiPrefs) {
        val w = activity.window
        if (ui.blockScreenshots) w.addFlags(WindowManager.LayoutParams.FLAG_SECURE) else w.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) activity.setRecentsScreenshotEnabled(false)
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) w.decorView.filterTouchesWhenObscured = true
    }
}

/** Is this the official copy? (MASVS-RESILIENCE-2.) A warning for the person, not a lock. */
object Integrity {
    /** SHA-256 of the publisher's release signing certificate (the same key as TA Reimburse). */
    const val OFFICIAL_SIGNER = "b4ae02226e4d955b022797bed20583dc2124670399d60bf465b1d9d92b6990fd"

    enum class Status { OFFICIAL, DEVELOPMENT, UNOFFICIAL }

    @Suppress("DEPRECATION")
    private fun signers(ctx: Context): List<String> = try {
        val info = ctx.packageManager.getPackageInfo(ctx.packageName, PackageManager.GET_SIGNING_CERTIFICATES).signingInfo
        val sigs = if (info == null) emptyArray() else if (info.hasMultipleSigners()) info.apkContentsSigners else info.signingCertificateHistory
        sigs.orEmpty().map { s -> MessageDigest.getInstance("SHA-256").digest(s.toByteArray()).joinToString("") { "%02x".format(it) } }
    } catch (e: Exception) { emptyList() }

    fun status(ctx: Context): Status {
        if (BuildConfig.DEBUG) return Status.DEVELOPMENT
        val debuggable = (ctx.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0
        return if (!debuggable && OFFICIAL_SIGNER in signers(ctx)) Status.OFFICIAL else Status.UNOFFICIAL
    }
}

/** Private log of handled problems: place, short note, error type. Never amounts, merchants or message text. */
object AppLog {
    @Volatile private var dir: File? = null
    private const val MAX_BYTES = 64 * 1024

    fun init(context: Context) {
        dir = File(context.filesDir, "log")
        val prev = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e -> w("crash", "uncaught on ${t.name}", e); prev?.uncaughtException(t, e) }
    }
    fun file(context: Context) = File(context.filesDir, "log/app-log.txt")

    fun w(where: String, note: String, error: Throwable? = null) {
        if (BuildConfig.DEBUG) try { android.util.Log.w("Kosh", "$where: $note", error) } catch (_: Throwable) { }
        val d = dir ?: return
        try {
            d.mkdirs()
            val f = File(d, "app-log.txt")
            // Only the error type: exception messages from mail/PDF libraries can quote content.
            val line = "${LocalDateTime.now().withNano(0)} [$where] $note" + (error?.let { " — ${it.javaClass.simpleName}" } ?: "") + "\n"
            synchronized(this) {
                if (f.length() > MAX_BYTES) f.writeText(f.readText().takeLast(MAX_BYTES / 2))
                f.appendText(line)
            }
        } catch (_: Throwable) { }
    }
}
