package com.mindpill.app.domain

import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

/**
 * Optional Settings & Lock secret: a 4-16 digit PIN or a 4-16 character password (letters and
 * digits), stored only as a salted PBKDF2-HMAC-SHA256 hash.
 *
 * Encoded form: `pbkdf2-sha256$<iterations>$<salt b64>$<hash b64>$<kind>`, where kind is `pin` or
 * `password` (so the right keypad or keyboard is offered). Older 4-part hashes (no kind) are
 * 4-digit PINs and still verify. Derivation is deliberately slow (run it off the main thread);
 * comparison is constant-time.
 */
object PinHasher {
    const val MIN_LENGTH = 4
    const val MAX_LENGTH = 16
    const val DEFAULT_ITERATIONS = 120_000
    private const val SCHEME = "pbkdf2-sha256"
    private const val SEPARATOR = '$'
    private const val SALT_BYTES = 16
    private const val KEY_BITS = 256
    private val encoder = Base64.getEncoder().withoutPadding()
    private val decoder = Base64.getDecoder()

    /** What kind of secret a stored hash protects. */
    enum class Kind(val tag: String) { PIN("pin"), PASSWORD("password") }

    private fun isAsciiDigit(c: Char) = c in '0'..'9'
    private fun isAsciiLetter(c: Char) = c in 'a'..'z' || c in 'A'..'Z'

    /** 4-16 ASCII digits. */
    fun isValidNumericPin(pin: String): Boolean = pin.length in MIN_LENGTH..MAX_LENGTH && pin.all(::isAsciiDigit)

    /** 4-16 ASCII letters and/or digits (a numeric PIN is a valid secret too). */
    fun isValidPin(pin: String): Boolean = pin.length in MIN_LENGTH..MAX_LENGTH && pin.all { isAsciiDigit(it) || isAsciiLetter(it) }

    fun kindOf(secret: String): Kind = if (secret.all(::isAsciiDigit)) Kind.PIN else Kind.PASSWORD

    /** The kind a stored hash was made for (older hashes without a kind are PINs). */
    fun kindOfHash(encoded: String?): Kind {
        val tag = encoded?.split(SEPARATOR)?.getOrNull(4) ?: return Kind.PIN
        return Kind.entries.firstOrNull { it.tag == tag } ?: Kind.PIN
    }

    /** Whether a stored hash is an old fixed 4-digit PIN (entry can then finish by itself at 4 digits). */
    fun isLegacyFourDigit(encoded: String?): Boolean = encoded?.split(SEPARATOR)?.size == 4

    fun hash(pin: String, iterations: Int = DEFAULT_ITERATIONS, random: SecureRandom = SecureRandom()): String {
        require(isValidPin(pin)) { "Use $MIN_LENGTH-$MAX_LENGTH letters or digits" }
        val salt = ByteArray(SALT_BYTES).also(random::nextBytes)
        val key = derive(pin, salt, iterations)
        return listOf(SCHEME, iterations.toString(), encoder.encodeToString(salt), encoder.encodeToString(key), kindOf(pin).tag)
            .joinToString(SEPARATOR.toString())
    }

    fun verify(pin: String, encoded: String?): Boolean {
        if (encoded == null || !isValidPin(pin)) return false
        val parts = encoded.split(SEPARATOR)
        if (parts.size !in 4..5 || parts[0] != SCHEME) return false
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
