package com.mindpill.app.domain

import com.mindpill.app.domain.IdleTickerGate.Transition
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PinAndTickerTest {
    // Fewer iterations keep tests fast; the production default is exercised once below.
    private val fast = 1_000
    private val sep = '$'

    @Test fun `hash verifies the right PIN and rejects others`() {
        val encoded = PinHasher.hash("4821", iterations = fast)
        assertTrue(PinHasher.verify("4821", encoded))
        assertFalse(PinHasher.verify("4820", encoded))
        assertFalse(PinHasher.verify("1284", encoded))
        assertFalse(PinHasher.verify("", encoded))
    }

    @Test fun `stored form is salted and never contains the PIN`() {
        val a = PinHasher.hash("1234", iterations = fast)
        val b = PinHasher.hash("1234", iterations = fast)
        assertNotEquals("same PIN must hash differently (random salt)", a, b)
        assertTrue(PinHasher.verify("1234", a) && PinHasher.verify("1234", b))
        assertFalse(a.contains("1234"))
        assertTrue(a.startsWith("pbkdf2-sha256$sep$fast$sep"))
        assertEquals(5, a.split(sep).size) // scheme, iterations, salt, hash, kind
        assertEquals("pin", a.split(sep).last())
    }

    @Test fun `default iteration count round-trips`() {
        val encoded = PinHasher.hash("0007")
        assertTrue(encoded.startsWith("pbkdf2-sha256$sep${PinHasher.DEFAULT_ITERATIONS}$sep"))
        assertTrue(PinHasher.verify("0007", encoded))
    }

    @Test fun `only four digit PINs are accepted`() {
        listOf("0000", "9999", "0420", "12345", "1234567890123456", "12a4", "Study2026", "abcd").forEach { assertTrue(it, PinHasher.isValidPin(it)) }
        listOf("", "123", "12345678901234567", " 123", "１２３４", "pass word", "päss", "ab-c").forEach { assertFalse(it, PinHasher.isValidPin(it)) }
        assertTrue(PinHasher.isValidNumericPin("123456"))
        assertFalse(PinHasher.isValidNumericPin("12a4"))
    }

    @Test(expected = IllegalArgumentException::class)
    fun `hashing an invalid PIN is refused`() {
        PinHasher.hash("12")
    }

    @Test fun `malformed or tampered hashes never verify`() {
        val good = PinHasher.hash("2468", iterations = fast)
        val p = good.split(sep)
        fun join(vararg parts: String) = parts.joinToString(sep.toString())
        listOf(
            null, "", "garbage",
            join("md5", "1000", "abc", "def"),
            join("pbkdf2-sha256", "0", p[2], p[3]),
            join("pbkdf2-sha256", "x", p[2], p[3]),
            join("pbkdf2-sha256", "$fast", "!!notbase64", p[3]),
            join("pbkdf2-sha256", "$fast", p[2], p[3].reversed()),
        ).forEach { assertFalse("verified: $it", PinHasher.verify("2468", it)) }
    }

    @Test fun `five wrong PINs lock entry for thirty seconds`() {
        val a = PinAttempts(maxFailures = 5, lockoutMs = 30_000)
        repeat(4) { a.registerFailure(now = 1_000) }
        assertFalse(a.isLocked(1_000))
        a.registerFailure(now = 1_000)
        assertTrue(a.isLocked(1_000))
        assertEquals(20_000, a.remainingLockMs(11_000))
        assertFalse(a.isLocked(31_000))
        a.registerSuccess()
        assertEquals(0, a.failures)
    }

    @Test fun `ticker runs only with the screen on and a tracked surface visible`() {
        assertTrue(IdleTickerGate.shouldRun(screenOn = true, shortFormActive = true, longFormActive = false))
        assertTrue(IdleTickerGate.shouldRun(screenOn = true, shortFormActive = false, longFormActive = true))
        assertFalse(IdleTickerGate.shouldRun(screenOn = true, shortFormActive = false, longFormActive = false))
        assertFalse(IdleTickerGate.shouldRun(screenOn = false, shortFormActive = true, longFormActive = true))
    }

    @Test fun `ticker starts and stops only on transitions`() {
        val g = IdleTickerGate()
        assertEquals(Transition.NONE, g.update(true, false, false))   // idle: never started
        assertEquals(Transition.START, g.update(true, true, false))   // Reels opened
        assertEquals(Transition.NONE, g.update(true, true, false))    // still on Reels
        assertEquals(Transition.NONE, g.update(true, false, true))    // Shorts -> long video, keep running
        assertEquals(Transition.STOP, g.update(false, false, true))   // screen off
        assertFalse(g.running)
        assertEquals(Transition.NONE, g.update(false, true, false))   // events while asleep never start it
        assertEquals(Transition.START, g.update(true, true, false))   // screen on, back on Reels
        assertEquals(Transition.STOP, g.update(true, false, false))   // left the feed
    }

    @Test fun `long PINs and alphanumeric passwords hash, verify and remember their kind`() {
        val pin = PinHasher.hash("12345678", iterations = 1_000)
        assertTrue(PinHasher.verify("12345678", pin))
        assertFalse(PinHasher.verify("1234567", pin))
        assertEquals(PinHasher.Kind.PIN, PinHasher.kindOfHash(pin))
        val password = PinHasher.hash("Focus2026", iterations = 1_000)
        assertTrue(PinHasher.verify("Focus2026", password))
        assertFalse(PinHasher.verify("focus2026", password)) // case matters
        assertEquals(PinHasher.Kind.PASSWORD, PinHasher.kindOfHash(password))
        assertFalse(PinHasher.isLegacyFourDigit(password))
    }

    @Test fun `old 4-digit PIN hashes still verify and read as PINs`() {
        val legacy = PinHasher.hash("0420", iterations = 1_000).split('$').take(4).joinToString("$")
        assertTrue(PinHasher.verify("0420", legacy))
        assertEquals(PinHasher.Kind.PIN, PinHasher.kindOfHash(legacy))
        assertTrue(PinHasher.isLegacyFourDigit(legacy))
    }
}
