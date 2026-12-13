package com.tareimbursement.app.service

import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.FilterOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.security.SecureRandom
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * Password protection for backup files (v2.3, OWASP MASVS-STORAGE / MASVS-CRYPTO).
 *
 * Format: "TAENC1\n" | PBKDF2 iterations (int) | salt (16) | nonce prefix (8) | chunks.
 * The key is PBKDF2-HMAC-SHA256 of the password (600,000 iterations, OWASP 2023 guidance).
 * Each chunk of up to 1 MiB is sealed with AES-256-GCM under nonce = prefix + chunk number, and the
 * header plus a "last chunk" flag are authenticated, so any change, re-ordering or cut-off is
 * detected. Chunking keeps memory flat for backups of any size.
 */
object BackupCrypto {
    private val MAGIC = "TAENC1\n".toByteArray(Charsets.US_ASCII)
    const val DEFAULT_ITERATIONS = 600_000
    private const val CHUNK = 1 shl 20
    const val MIN_PASSWORD = 8

    /** True if [head] (the first bytes of a file) starts an encrypted backup. */
    fun isEncrypted(head: ByteArray): Boolean = head.size >= MAGIC.size && MAGIC.indices.all { head[it] == MAGIC[it] }
    val magicLength get() = MAGIC.size

    private fun key(password: CharArray, salt: ByteArray, iterations: Int): SecretKeySpec {
        val spec = PBEKeySpec(password, salt, iterations, 256)
        try {
            return SecretKeySpec(SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded, "AES")
        } finally { spec.clearPassword() }
    }

    private fun nonce(prefix: ByteArray, n: Int) = prefix + byteArrayOf((n ushr 24).toByte(), (n ushr 16).toByte(), (n ushr 8).toByte(), n.toByte())

    private fun aad(header: ByteArray, last: Boolean) = header + byteArrayOf(if (last) 1 else 0)

    /** Wraps [out]; everything written is encrypted. Closing the stream writes the final chunk. */
    fun encrypting(out: OutputStream, password: CharArray, iterations: Int = DEFAULT_ITERATIONS): OutputStream {
        val rnd = SecureRandom()
        val salt = ByteArray(16).also(rnd::nextBytes)
        val prefix = ByteArray(8).also(rnd::nextBytes)
        val header = java.io.ByteArrayOutputStream().also { b -> DataOutputStream(b).apply { write(MAGIC); writeInt(iterations); write(salt); write(prefix) } }.toByteArray()
        val k = key(password, salt, iterations)
        val d = DataOutputStream(out)
        d.write(header)
        return object : FilterOutputStream(d) {
            private val buf = ByteArray(CHUNK); private var len = 0; private var n = 0; private var closed = false
            private fun seal(last: Boolean) {
                val c = Cipher.getInstance("AES/GCM/NoPadding")
                c.init(Cipher.ENCRYPT_MODE, k, GCMParameterSpec(128, nonce(prefix, n++)))
                c.updateAAD(aad(header, last))
                val sealed = c.doFinal(buf, 0, len)
                d.writeByte(if (last) 1 else 0); d.writeInt(sealed.size); d.write(sealed)
                len = 0
            }
            override fun write(b: Int) { write(byteArrayOf(b.toByte()), 0, 1) }
            override fun write(b: ByteArray, off: Int, l: Int) {
                var o = off; var left = l
                while (left > 0) {
                    if (len == CHUNK) seal(false)
                    val take = minOf(left, CHUNK - len)
                    System.arraycopy(b, o, buf, len, take); len += take; o += take; left -= take
                }
            }
            override fun flush() { d.flush() }
            override fun close() {
                if (closed) return
                closed = true
                seal(true); d.flush(); d.close()
            }
        }
    }

    class WrongPassword : IllegalArgumentException("Wrong backup password, or the backup file was changed or damaged.")

    /** Wraps [input] (positioned at the start of the file); reading gives the original backup. */
    fun decrypting(input: InputStream, password: CharArray): InputStream {
        val d = DataInputStream(input)
        val magic = ByteArray(MAGIC.size).also { d.readFully(it) }
        if (!isEncrypted(magic)) throw IllegalArgumentException("This file is not a protected TA Reimburse backup.")
        val iterations = d.readInt()
        if (iterations !in 10_000..10_000_000) throw IllegalArgumentException("This backup file is damaged.")
        val salt = ByteArray(16).also { d.readFully(it) }
        val prefix = ByteArray(8).also { d.readFully(it) }
        val header = java.io.ByteArrayOutputStream().also { b -> DataOutputStream(b).apply { write(MAGIC); writeInt(iterations); write(salt); write(prefix) } }.toByteArray()
        val k = key(password, salt, iterations)
        return object : InputStream() {
            private var cur = ByteArray(0); private var pos = 0; private var n = 0; private var done = false
            private fun next(): Boolean {
                if (done) return false
                val last = try { d.readByte().toInt() } catch (e: EOFException) { throw IllegalArgumentException("This backup file is incomplete (cut off).") }
                val size = d.readInt()
                if (size !in 16..(CHUNK + 16)) throw IllegalArgumentException("This backup file is damaged.")
                val sealed = ByteArray(size).also { try { d.readFully(it) } catch (e: EOFException) { throw IllegalArgumentException("This backup file is incomplete (cut off).") } }
                val c = Cipher.getInstance("AES/GCM/NoPadding")
                c.init(Cipher.DECRYPT_MODE, k, GCMParameterSpec(128, nonce(prefix, n++)))
                c.updateAAD(aad(header, last == 1))
                cur = try { c.doFinal(sealed) } catch (e: AEADBadTagException) { throw WrongPassword() }
                pos = 0
                if (last == 1) done = true
                return true
            }
            override fun read(): Int { val one = ByteArray(1); return if (read(one, 0, 1) < 0) -1 else one[0].toInt() and 0xff }
            override fun read(b: ByteArray, off: Int, len: Int): Int {
                while (pos >= cur.size) { if (!next()) return -1 }
                val take = minOf(len, cur.size - pos)
                System.arraycopy(cur, pos, b, off, take); pos += take
                return take
            }
            override fun close() { d.close() }
        }
    }
}
