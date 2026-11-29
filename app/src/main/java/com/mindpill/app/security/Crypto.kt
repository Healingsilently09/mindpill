package com.mindpill.app.security

import java.nio.ByteBuffer
import java.security.SecureRandom
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.SecretKey
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * Authenticated encryption used everywhere in MindPill: AES-256-GCM with a fresh random 96-bit
 * nonce per message and a 128-bit tag, so any tampering is detected, not just hidden.
 *
 * Sealed format: [magic 'M','P'][version 1][nonce length][nonce][ciphertext + tag].
 * Works with Android Keystore keys (the Keystore picks the nonce itself) and with software keys
 * (the end-to-end backup key derived from your passphrase).
 */
object Crypto {
    private const val TRANSFORM = "AES/GCM/NoPadding"
    private const val TAG_BITS = 128
    private val MAGIC = byteArrayOf('M'.code.toByte(), 'P'.code.toByte())
    private const val VERSION: Byte = 1
    private val random = SecureRandom()

    /** True when [data] was produced by [seal] (used to migrate older plaintext files). */
    fun isSealed(data: ByteArray): Boolean = data.size > 4 && data[0] == MAGIC[0] && data[1] == MAGIC[1] && data[2] == VERSION

    fun seal(key: SecretKey, plain: ByteArray, associated: ByteArray? = null): ByteArray {
        val cipher = Cipher.getInstance(TRANSFORM)
        cipher.init(Cipher.ENCRYPT_MODE, key) // the provider generates a random nonce
        associated?.let(cipher::updateAAD)
        val nonce = cipher.iv
        val body = cipher.doFinal(plain)
        return ByteBuffer.allocate(4 + nonce.size + body.size)
            .put(MAGIC).put(VERSION).put(nonce.size.toByte()).put(nonce).put(body)
            .array()
    }

    /** Throws [TamperedException] when the data was changed, truncated or sealed with another key. */
    fun open(key: SecretKey, sealed: ByteArray, associated: ByteArray? = null): ByteArray {
        if (!isSealed(sealed)) throw TamperedException("Not MindPill-encrypted data")
        val nonceLength = sealed[3].toInt()
        if (nonceLength !in 12..16 || sealed.size < 4 + nonceLength + TAG_BITS / 8) throw TamperedException("Truncated")
        val nonce = sealed.copyOfRange(4, 4 + nonceLength)
        val cipher = Cipher.getInstance(TRANSFORM)
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_BITS, nonce))
        associated?.let(cipher::updateAAD)
        return try {
            cipher.doFinal(sealed, 4 + nonceLength, sealed.size - 4 - nonceLength)
        } catch (e: AEADBadTagException) {
            throw TamperedException("Wrong key or modified data")
        }
    }

    /** PBKDF2-HMAC-SHA256 to a 256-bit AES key (for the end-to-end backup passphrase). */
    fun deriveKey(passphrase: CharArray, salt: ByteArray, iterations: Int): SecretKey {
        val spec = PBEKeySpec(passphrase, salt, iterations, 256)
        try {
            val bytes = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
            return SecretKeySpec(bytes, "AES")
        } finally {
            spec.clearPassword()
        }
    }

    fun randomBytes(n: Int): ByteArray = ByteArray(n).also(random::nextBytes)

    fun softwareKey(bytes: ByteArray): SecretKey = SecretKeySpec(bytes, "AES")
}

class TamperedException(message: String) : Exception(message)
