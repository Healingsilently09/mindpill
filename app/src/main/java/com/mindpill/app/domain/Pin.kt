package com.mindpill.app.domain

import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

/**
 * Optional 4-digit Settings & Lock PIN, stored only as a salted PBKDF2-HMAC-SHA256 hash.
 *
 * Encoded form: `pbkdf2-sha256$<iterations>$<salt b64>$<hash b64>`, versioned so the scheme can
 * change later. Derivation is deliberately slow (run it off the main thread); comparison is
 * constant-time.
 */
object PinHasher {
    const val PIN_LENGTH = 4
    const val DEFAULT_ITERATIONS = 120_000
    private const val SCHEME = "pbkdf2-sha256"
    private const val SEPARATOR = '$'
    private const val SALT_BYTES = 16
    private const val KEY_BITS = 256
    private val encoder = Base64.getEncoder().withoutPadding()
    private val decoder = Base64.getDecoder()

    fun isValidPin(pin: String): Boolean = pin.length == PIN_LENGTH && pin.all { it in '0'..'9' }

    fun hash(pin: String, iterations: Int = DEFAULT_ITERATIONS, random: SecureRandom = SecureRandom()): String {
        require(isValidPin(pin)) { "PIN must be $PIN_LENGTH digits" }
        val salt = ByteArray(SALT_BYTES).also(random::nextBytes)
        val key = derive(pin, salt, iterations)
        return listOf(SCHEME, iterations.toString(), encoder.encodeToString(salt), encoder.encodeToString(key))
            .joinToString(SEPARATOR.toString())
    }

    fun verify(pin: String, encoded: String?): Boolean {
        if (encoded == null || !isValidPin(pin)) return false
        val parts = encoded.split(SEPARATOR)
        if (parts.size != 4 || parts[0] != SCHEME) return false
        val iterations = parts[1].toIntOrNull()?.takeIf { it in 1..5_000_000 } ?: return false
        val salt = runCatching { decoder.decode(parts[2]) }.getOrNull() ?: return false
        val expected = runCatching { decoder.decode(parts[3]) }.getOrNull() ?: return false
        if (salt.isEmpty() || expected.isEmpty()) return false
        return MessageDigest.isEqual(expected, derive(pin, salt, iterations))
    }

    private fun derive(pin: String, salt: ByteArray, iterations: Int): ByteArray {
        val spec = PBEKeySpec(pin.toCharArray(), salt, iterations, KEY_BITS)
        return try {
            SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
    }
}

/** Slows down guessing: after [maxFailures] wrong PINs in a row, entry is locked for [lockoutMs]. */
class PinAttempts(private val maxFailures: Int = 5, private val lockoutMs: Long = 30_000) {
    var failures: Int = 0
        private set
    var lockedUntil: Long = 0
        private set

    fun isLocked(now: Long): Boolean = now < lockedUntil

    fun remainingLockMs(now: Long): Long = (lockedUntil - now).coerceAtLeast(0)

    fun registerFailure(now: Long) {
        failures++
        if (failures >= maxFailures) {
            lockedUntil = now + lockoutMs
            failures = 0
        }
    }

    fun registerSuccess() {
        failures = 0
        lockedUntil = 0
    }
}
