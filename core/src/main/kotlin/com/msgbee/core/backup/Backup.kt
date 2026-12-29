package com.msgbee.core.backup

import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKey
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * On-disk layout for an encrypted msgBee backup. Portable across msgBee installs; readable only
 * with the password that made it. The password is stretched with PBKDF2-HMAC-SHA256
 * (OWASP 2023 guideline) and the body is sealed with AES-256-GCM so any tampering is detected.
 *
 * File = MAGIC || version(1) || iterations(4, BE) || salt(16) || iv(12) || ciphertext || tag(16)
 * where ciphertext is the UTF-8 bytes of the backup JSON.
 */
object Backup {
    private val MAGIC = byteArrayOf('M'.code.toByte(), 'B'.code.toByte(), 'B'.code.toByte(), 'K'.code.toByte(), 0, 1)
    private const val VERSION: Byte = 1
    const val ITERATIONS = 600_000
    private const val SALT_LEN = 16
    private const val IV_LEN = 12
    private const val KEY_BITS = 256
    private const val TAG_BITS = 128

    fun pack(payload: String, password: CharArray, random: SecureRandom = SecureRandom()): ByteArray {
        val salt = ByteArray(SALT_LEN).also(random::nextBytes)
        val iv = ByteArray(IV_LEN).also(random::nextBytes)
        val key = deriveKey(password, salt, ITERATIONS)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(TAG_BITS, iv))
        }
        val body = cipher.doFinal(payload.toByteArray(Charsets.UTF_8))
        val iters = ByteArray(4).apply {
            this[0] = (ITERATIONS ushr 24).toByte(); this[1] = (ITERATIONS ushr 16).toByte()
            this[2] = (ITERATIONS ushr 8).toByte(); this[3] = ITERATIONS.toByte()
        }
        return MAGIC + byteArrayOf(VERSION) + iters + salt + iv + body
    }

    fun unpack(bytes: ByteArray, password: CharArray): String {
        require(bytes.size > MAGIC.size + 1 + 4 + SALT_LEN + IV_LEN) { "Backup file is too short." }
        val header = bytes.copyOfRange(0, MAGIC.size)
        require(header.contentEquals(MAGIC)) { "This is not a msgBee backup." }
        val version = bytes[MAGIC.size]
        require(version == VERSION) { "Backup version $version is not supported here." }
        var o = MAGIC.size + 1
        val iters = ((bytes[o].toInt() and 0xff) shl 24) or ((bytes[o + 1].toInt() and 0xff) shl 16) or
            ((bytes[o + 2].toInt() and 0xff) shl 8) or (bytes[o + 3].toInt() and 0xff)
        o += 4
        val salt = bytes.copyOfRange(o, o + SALT_LEN); o += SALT_LEN
        val iv = bytes.copyOfRange(o, o + IV_LEN); o += IV_LEN
        val body = bytes.copyOfRange(o, bytes.size)
        val key = deriveKey(password, salt, iters)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_BITS, iv))
        }
        return try {
            String(cipher.doFinal(body), Charsets.UTF_8)
        } catch (e: javax.crypto.AEADBadTagException) {
            throw IllegalArgumentException("Wrong password, or the file was changed since it was saved.", e)
        }
    }

    private fun deriveKey(password: CharArray, salt: ByteArray, iters: Int): SecretKey {
        val factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
        val spec = PBEKeySpec(password, salt, iters, KEY_BITS)
        return try { SecretKeySpec(factory.generateSecret(spec).encoded, "AES") } finally { spec.clearPassword() }
    }
}
