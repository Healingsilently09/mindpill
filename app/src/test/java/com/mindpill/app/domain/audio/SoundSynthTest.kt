package com.mindpill.app.domain.audio

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class SoundSynthTest {

    private fun channel(pcm: Pcm, ch: Int) = ShortArray(pcm.frames) { pcm.samples[it * pcm.channels + ch] }

    private fun zeroCrossings(s: ShortArray): Int = (1 until s.size).count { (s[it - 1] < 0) != (s[it] < 0) }

    /** The jump from the last sample back to the first, versus the typical step inside the loop. */
    private fun seamRatio(s: ShortArray): Double {
        val meanStep = (1 until s.size).sumOf { abs(s[it] - s[it - 1]).toDouble() } / (s.size - 1)
        return abs(s[0] - s[s.size - 1]) / meanStep.coerceAtLeast(1.0)
    }

    /** For pure tones: the wrap-around step is no bigger than the largest step inside the loop. */
    private fun seamWithinMaxStep(s: ShortArray): Boolean {
        val maxStep = (1 until s.size).maxOf { abs(s[it] - s[it - 1]) }
        return abs(s[0] - s[s.size - 1]) <= maxStep + 1
    }

    @Test fun `tones are one-second loops of exact whole cycles`() {
        listOf(174, 285, 432, 528).forEach { hz ->
            val pcm = SoundSynth.tone(hz)
            assertEquals(1, pcm.channels)
            assertEquals(SoundSynth.TONE_RATE, pcm.frames)
            // A sine crosses zero twice per cycle.
            val crossings = zeroCrossings(pcm.samples)
            assertTrue("$hz Hz: $crossings crossings", abs(crossings - 2 * hz) <= 2)
            assertTrue("$hz Hz seam", seamWithinMaxStep(pcm.samples))
        }
    }

    @Test fun `binaural beats put the beat between the ears`() {
        val focus = SoundSynth.binaural(carrier = 200, beat = 40)
        assertEquals(2, focus.channels)
        val left = zeroCrossings(channel(focus, 0))
        val right = zeroCrossings(channel(focus, 1))
        assertTrue("left ~400, was $left", left in 398..402)
        assertTrue("right ~480, was $right", right in 478..482)
        assertTrue(seamWithinMaxStep(channel(focus, 0)) && seamWithinMaxStep(channel(focus, 1)))
    }

    @Test fun `nature loops are twelve seconds, seamless, and never clip`() {
        Soundscape.nature.forEach { s ->
            val pcm = SoundSynth.render(s)
            assertEquals(s.name, SoundSynth.NATURE_RATE * SoundSynth.NATURE_SECONDS, pcm.frames)
            val peak = pcm.samples.maxOf { abs(it.toInt()) }
            assertTrue("${s.name} peak $peak", peak in 1_000..(Short.MAX_VALUE * 0.65).toInt())
            assertTrue("${s.name} seam ${seamRatio(pcm.samples)}", seamRatio(pcm.samples) <= 4.0)
        }
    }

    @Test fun `every sound renders the same way each time`() {
        Soundscape.entries.forEach { s -> assertArrayEquals(s.name, SoundSynth.render(s).samples, SoundSynth.render(s).samples) }
    }

    @Test fun `loopify cross-fades the tail into the head`() {
        val ramp = FloatArray(1_100) { it.toFloat() }
        val loop = SoundSynth.loopify(ramp, fade = 100)
        assertEquals(1_000, loop.size)
        assertEquals(1_000f, loop[0], 0.01f)          // starts on the tail's value...
        assertEquals(loop[999], 999f, 0.01f)          // ...which continues from the end
        assertTrue(loop[50] in 50f..1_050f)
    }

    @Test fun `catalog has seven tones and five nature sounds with wellness-only labels`() {
        assertEquals(7, Soundscape.tones.size)
        assertEquals(listOf("Rain", "Waterfall", "Wind", "Birds", "Brown Noise"), Soundscape.nature.map { it.label })
        val banned = listOf("cure", "heal", "treat", "therapy", "medical", "remedy", "disease")
        Soundscape.entries.forEach { s ->
            val text = "${s.label} ${s.detail}".lowercase()
            banned.forEach { word -> assertFalse("${s.name} says '$word'", text.contains(word)) }
        }
        assertTrue(Soundscape.DISCLAIMER.contains("Not a medical treatment"))
        assertTrue(Soundscape.entries.filter { it.headphones }.all { it.layer == SoundLayer.TONE })
    }

    @Test fun `sleep timer math`() {
        assertEquals(1_000 + 30 * 60_000L, SleepTimer.endsAt(1_000, 30))
        assertNull(SleepTimer.endsAt(1_000, null))
        assertNull(SleepTimer.endsAt(1_000, 0))
        assertEquals(60_000L, SleepTimer.remainingMs(1_000, 61_000))
        assertEquals(0L, SleepTimer.remainingMs(90_000, 61_000))
        assertEquals(100_000 - SleepTimer.FADE_MS, SleepTimer.fadeStartsAt(0, 100_000))
        assertEquals(99_000L, SleepTimer.fadeStartsAt(99_000, 100_000))
    }
}
