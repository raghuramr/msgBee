package com.msgbee.core.link

import java.math.BigInteger
import java.security.AlgorithmParameters
import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.interfaces.ECPublicKey
import java.security.spec.ECFieldFp
import java.security.spec.ECGenParameterSpec
import java.security.spec.ECParameterSpec
import java.security.spec.ECPoint
import java.security.spec.ECPublicKeySpec
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyAgreement
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/** Standard primitives only: P-256 ECDH, HKDF-SHA256, AES-256-GCM. The web client mirrors this file. */
object Crypto {
    private val random = SecureRandom()
    private const val ALPHABET = "0123456789ABCDEFGHJKMNPQRSTVWXYZ"

    fun bytes(n: Int) = ByteArray(n).also(random::nextBytes)
    fun b64(data: ByteArray): String = Base64.getEncoder().encodeToString(data)
    fun unb64(text: String): ByteArray = Base64.getDecoder().decode(text)
    fun hex(data: ByteArray) = data.joinToString("") { "%02x".format(it) }
    fun sha256(data: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(data)

    /** The dynamic link key: 16 characters, 80 random bits, easy to read aloud and type. */
    fun newLinkCode(): String = bytes(16).map { ALPHABET[it.toInt() and 31] }.joinToString("")

    fun normalizeCode(input: String): String? = input.uppercase()
        .replace('O', '0').replace('I', '1').replace('L', '1')
        .filter { !it.isWhitespace() && it != '-' }
        .takeIf { code -> code.length == 16 && code.all { it in ALPHABET } }

    fun formatCode(code: String) = code.chunked(4).joinToString("-")

    fun hkdf(ikm: ByteArray, salt: ByteArray, info: String, length: Int = 32): ByteArray {
        require(length <= 32)
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(salt, "HmacSHA256"))
        val prk = mac.doFinal(ikm)
        mac.init(SecretKeySpec(prk, "HmacSHA256"))
        mac.update(info.toByteArray())
        mac.update(1)
        return mac.doFinal().copyOf(length)
    }

    fun seal(key: ByteArray, iv: ByteArray, plaintext: ByteArray, aad: String): ByteArray =
        cipher(Cipher.ENCRYPT_MODE, key, iv, aad).doFinal(plaintext)

    fun open(key: ByteArray, iv: ByteArray, box: ByteArray, aad: String): ByteArray =
        cipher(Cipher.DECRYPT_MODE, key, iv, aad).doFinal(box)

    private fun cipher(mode: Int, key: ByteArray, iv: ByteArray, aad: String) =
        Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(mode, SecretKeySpec(key, "AES"), GCMParameterSpec(128, iv))
            updateAAD(aad.toByteArray())
        }

    private fun curve(): ECParameterSpec = AlgorithmParameters.getInstance("EC")
        .apply { init(ECGenParameterSpec("secp256r1")) }
        .getParameterSpec(ECParameterSpec::class.java)

    fun newKeyPair(): KeyPair = KeyPairGenerator.getInstance("EC")
        .apply { initialize(ECGenParameterSpec("secp256r1"), random) }
        .generateKeyPair()

    /** Uncompressed point (0x04 || X || Y), the "raw" format WebCrypto uses. */
    fun rawPublic(pair: KeyPair): ByteArray {
        val w = (pair.public as ECPublicKey).w
        return byteArrayOf(4) + fixed(w.affineX) + fixed(w.affineY)
    }

    private fun fixed(v: BigInteger): ByteArray {
        val b = v.toByteArray()
        return if (b.size >= 32) b.copyOfRange(b.size - 32, b.size) else ByteArray(32 - b.size) + b
    }

    fun sharedSecret(mine: KeyPair, peerRaw: ByteArray): ByteArray {
        require(peerRaw.size == 65 && peerRaw[0] == 4.toByte()) { "bad public key" }
        val point = ECPoint(BigInteger(1, peerRaw.copyOfRange(1, 33)), BigInteger(1, peerRaw.copyOfRange(33, 65)))
        val spec = curve()
        val p = (spec.curve.field as ECFieldFp).p
        val x = point.affineX
        val y = point.affineY
        require(x < p && y < p && y.pow(2).mod(p) == (x.pow(3) + spec.curve.a * x + spec.curve.b).mod(p)) { "bad public key" }
        val public = KeyFactory.getInstance("EC").generatePublic(ECPublicKeySpec(point, spec))
        return KeyAgreement.getInstance("ECDH").run {
            init(mine.private)
            doPhase(public, true)
            generateSecret()
        }
    }
}
