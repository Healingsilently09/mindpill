package com.mindpill.app.domain.audio

import kotlin.math.PI
import kotlin.math.sin

enum class SoundLayer { TONE, NATURE }

/**
 * Focus & Calm sounds. Labels describe a mood or use, never a medical effect: these are for
 * relaxation and focus only.
 */
enum class Soundscape(
    val label: String,
    val detail: String,
    val emoji: String,
    val layer: SoundLayer,
    val headphones: Boolean = false,
) {
    COMFORT("Comfort", "174 Hz tone", "🌙", SoundLayer.TONE),
    RESTORE("Restore", "285 Hz tone", "🌿", SoundLayer.TONE),
    HEADACHE_CALM("Headache Calm", "432 Hz soothing tone", "💆", SoundLayer.TONE),
    WARM_GLOW("Warm Glow", "528 Hz tone", "☀️", SoundLayer.TONE),
    DEEP_FOCUS("Deep Focus", "40 Hz gamma beat", "🎯", SoundLayer.TONE, headphones = true),
    REST("Rest", "10 Hz alpha beat", "🍃", SoundLayer.TONE, headphones = true),
    DEEP_SLEEP("Deep Sleep", "2 Hz delta beat", "💤", SoundLayer.TONE, headphones = true),
    RAIN("Rain", "Steady rainfall", "🌧️", SoundLayer.NATURE),
    WATERFALL("Waterfall", "Rushing water", "💧", SoundLayer.NATURE),
    WIND("Wind", "Soft gusts", "🌬️", SoundLayer.NATURE),
    BIRDS("Birds", "Morning birdsong", "🐦", SoundLayer.NATURE),
    BROWN_NOISE("Brown Noise", "Deep, soft noise", "🟤", SoundLayer.NATURE),
    ;

    /**
     * Base name of the bundled loop in res/raw for nature sounds (90 s, 44.1 kHz stereo OGG Vorbis,
     * built by tools/soundscapes/generate.py); null for tones, which are rendered on the device.
     */
    val loopName: String? get() = if (layer == SoundLayer.NATURE) "nature_${name.lowercase()}" else null

    companion object {
        val tones: List<Soundscape> = entries.filter { it.layer == SoundLayer.TONE }
        val nature: List<Soundscape> = entries.filter { it.layer == SoundLayer.NATURE }
        const val DISCLAIMER = "For relaxation and focus only. Not a medical treatment."
    }
}

/** 16-bit PCM that loops seamlessly. [samples] are interleaved when [channels] is 2. */
class Pcm(val samples: ShortArray, val sampleRate: Int, val channels: Int) {
    val frames: Int get() = samples.size / channels
}

/**
 * Renders the tones: short, mathematically exact loops (whole cycles per second), so playback just
 * repeats a static buffer and costs almost no CPU. Nature sounds are not synthesised on the device:
 * they are rich, pre-baked stereo recordings bundled with the app (see [Soundscape.loopName]).
 */
object SoundSynth {
    const val TONE_RATE = 44_100
    private const val TONE_AMP = 0.22f

    fun render(sound: Soundscape): Pcm = when (sound) {
        Soundscape.COMFORT -> tone(174)
        Soundscape.RESTORE -> tone(285)
        Soundscape.HEADACHE_CALM -> tone(432)
        Soundscape.WARM_GLOW -> tone(528)
        Soundscape.DEEP_FOCUS -> binaural(carrier = 200, beat = 40)
        Soundscape.REST -> binaural(carrier = 200, beat = 10)
        Soundscape.DEEP_SLEEP -> binaural(carrier = 150, beat = 2)
        else -> throw IllegalArgumentException("${sound.name} is a bundled nature loop, not a tone")
    }

    /** One second of an integer-Hz sine: a whole number of cycles, so the loop seam is perfect. */
    fun tone(freqHz: Int, rate: Int = TONE_RATE, amp: Float = TONE_AMP): Pcm {
        val out = ShortArray(rate) { i -> toShort(amp * sin(2 * PI * freqHz * i / rate).toFloat()) }
        return Pcm(out, rate, 1)
    }

    /** Stereo binaural beat: [carrier] Hz left, [carrier] + [beat] Hz right, one-second seamless loop. */
    fun binaural(carrier: Int, beat: Int, rate: Int = TONE_RATE, amp: Float = TONE_AMP): Pcm {
        val out = ShortArray(rate * 2)
        for (i in 0 until rate) {
            out[2 * i] = toShort(amp * sin(2 * PI * carrier * i / rate).toFloat())
            out[2 * i + 1] = toShort(amp * sin(2 * PI * (carrier + beat) * i / rate).toFloat())
        }
        return Pcm(out, rate, 2)
    }

    private fun toShort(v: Float): Short = (v.coerceIn(-1f, 1f) * Short.MAX_VALUE).toInt().toShort()
}

/** Sleep timer math: when playback should stop, and how much is left. */
object SleepTimer {
    val OPTIONS_MINUTES: List<Int> = listOf(15, 30, 45, 60, 90)
    const val FADE_MS = 8_000L

    fun endsAt(nowMs: Long, minutes: Int?): Long? = minutes?.takeIf { it > 0 }?.let { nowMs + it * 60_000L }

    fun remainingMs(nowMs: Long, endsAt: Long?): Long? = endsAt?.let { (it - nowMs).coerceAtLeast(0) }

    /** When the fade-out should begin (never before now). */
    fun fadeStartsAt(nowMs: Long, endsAt: Long): Long = maxOf(nowMs, endsAt - FADE_MS)
}
