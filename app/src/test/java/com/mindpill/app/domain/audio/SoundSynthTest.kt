package com.mindpill.app.domain.audio

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class SoundSynthTest {

    private fun channel(pcm: Pcm, ch: Int) = ShortArray(pcm.frames) { pcm.samples[it * pcm.channels + ch] }

    private fun zeroCrossings(s: ShortArray): Int = (1 until s.size).count { (s[it - 1] < 0) != (s[it] < 0) }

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

    @Test fun `every tone renders the same way each time`() {
        Soundscape.tones.forEach { s -> assertArrayEquals(s.name, SoundSynth.render(s).samples, SoundSynth.render(s).samples) }
    }

    @Test fun `nature sounds are never synthesised on the device`() {
        Soundscape.nature.forEach { s ->
            assertThrows(IllegalArgumentException::class.java) { SoundSynth.render(s) }
            assertEquals("nature_${s.name.lowercase()}", s.loopName)
        }
        assertTrue(Soundscape.tones.all { it.loopName == null })
    }

    @Test fun `catalog has fourteen tones and seven nature sounds with wellness-only labels`() {
        assertEquals(14, Soundscape.tones.size)
        assertEquals(
            listOf("Heavy Rain", "Waterfall", "Mountain Wind", "Morning Birds", "Ocean Waves", "Night Crickets", "Brown Noise"),
            Soundscape.nature.map { it.label },
        )
        val banned = listOf("cure", "heal", "treat", "therapy", "medical", "remedy", "disease")
        Soundscape.entries.forEach { s ->
            val text = "${s.label} ${s.detail}".lowercase()
            banned.forEach { word -> assertFalse("${s.name} says '$word'", text.contains(word)) }
        }
        assertTrue(Soundscape.DISCLAIMER.contains("Not a medical treatment"))
        assertTrue(Soundscape.entries.filter { it.headphones }.all { it.layer == SoundLayer.TONE })
    }

    @Test fun `solfeggio tones render at their exact frequency and stay quiet enough to mix`() {
        val hz = mapOf(
            Soundscape.COMFORT to 174, Soundscape.RESTORE to 285, Soundscape.RELEASE to 396, Soundscape.RENEW to 417,
            Soundscape.HEADACHE_CALM to 432, Soundscape.WARM_GLOW to 528, Soundscape.HARMONY to 639,
            Soundscape.CLARITY to 741, Soundscape.INTUITION to 852, Soundscape.STILLNESS to 963,
        )
        hz.forEach { (sound, f) ->
            val pcm = SoundSynth.render(sound)
            val crossings = zeroCrossings(pcm.samples)
            assertTrue("${sound.name}: $crossings crossings for $f Hz", abs(crossings - 2 * f) <= 2)
            val peak = pcm.samples.maxOf { abs(it.toInt()) }
            assertTrue("${sound.name} peak $peak", peak <= (Short.MAX_VALUE * 0.33).toInt())
        }
        // Lower tones are lifted so they sound as loud as the higher ones.
        assertTrue(SoundSynth.loudnessGain(174) > SoundSynth.loudnessGain(528))
        assertTrue(SoundSynth.loudnessGain(963) < 1f)
    }

    @Test fun `brainwave beats cover gamma alpha theta and delta`() {
        val beats = mapOf(Soundscape.DEEP_FOCUS to 40, Soundscape.REST to 10, Soundscape.DREAM to 6, Soundscape.DEEP_SLEEP to 2)
        beats.forEach { (sound, beat) ->
            val pcm = SoundSynth.render(sound)
            assertEquals(2, pcm.channels)
            val diff = zeroCrossings(channel(pcm, 1)) - zeroCrossings(channel(pcm, 0))
            assertTrue("${sound.name}: ear difference $diff, want ${2 * beat}", abs(diff - 2 * beat) <= 2)
            assertTrue(sound.headphones)
        }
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
