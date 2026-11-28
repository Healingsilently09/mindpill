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
    // Solfeggio-style pure tones, each a mood label for relaxation only.
    COMFORT("Comfort", "174 Hz tone", "🌙", SoundLayer.TONE),
    RESTORE("Restore", "285 Hz tone", "🌿", SoundLayer.TONE),
    RELEASE("Release", "396 Hz tone", "🍂", SoundLayer.TONE),
    RENEW("Renew", "417 Hz tone", "🌱", SoundLayer.TONE),
    HEADACHE_CALM("Headache Calm", "432 Hz soothing tone", "💆", SoundLayer.TONE),
    WARM_GLOW("Warm Glow", "528 Hz tone", "☀️", SoundLayer.TONE),
    HARMONY("Harmony", "639 Hz tone", "🤝", SoundLayer.TONE),
    CLARITY("Clarity", "741 Hz tone", "💎", SoundLayer.TONE),
    INTUITION("Intuition", "852 Hz tone", "🔮", SoundLayer.TONE),
    STILLNESS("Stillness", "963 Hz tone", "✨", SoundLayer.TONE),
    // Binaural beats (one frequency per ear): headphones needed.
    DEEP_FOCUS("Deep Focus", "40 Hz gamma beat", "🎯", SoundLayer.TONE, headphones = true),
    REST("Rest", "10 Hz alpha beat", "🍃", SoundLayer.TONE, headphones = true),
    DREAM("Dream", "6 Hz theta beat", "🌌", SoundLayer.TONE, headphones = true),
    DEEP_SLEEP("Deep Sleep", "2 Hz delta beat", "💤", SoundLayer.TONE, headphones = true),
    // Real field recordings (CC0), bundled as seamless loops.
    HEAVY_RAIN("Heavy Rain", "Downpour on leaves", "🌧️", SoundLayer.NATURE),
    WATERFALL("Waterfall", "Rushing water", "💧", SoundLayer.NATURE),
    MOUNTAIN_WIND("Mountain Wind", "Gusts on a summit", "🌬️", SoundLayer.NATURE),
    MORNING_BIRDS("Morning Birds", "Dawn chorus", "🐦", SoundLayer.NATURE),
    OCEAN_WAVES("Ocean Waves", "Waves on a beach", "🌊", SoundLayer.NATURE),
    NIGHT_CRICKETS("Night Crickets", "Warm summer night", "🦗", SoundLayer.NATURE),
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
    private const val TONE_AMP = 0.18f

    fun render(sound: Soundscape): Pcm = when (sound) {
        Soundscape.COMFORT -> tone(174)
        Soundscape.RESTORE -> tone(285)
        Soundscape.RELEASE -> tone(396)
        Soundscape.RENEW -> tone(417)
        Soundscape.HEADACHE_CALM -> tone(432)
        Soundscape.WARM_GLOW -> tone(528)
        Soundscape.HARMONY -> tone(639)
        Soundscape.CLARITY -> tone(741)
        Soundscape.INTUITION -> tone(852)
        Soundscape.STILLNESS -> tone(963)
        Soundscape.DEEP_FOCUS -> binaural(carrier = 200, beat = 40)
        Soundscape.REST -> binaural(carrier = 200, beat = 10)
        Soundscape.DREAM -> binaural(carrier = 180, beat = 6)
        Soundscape.DEEP_SLEEP -> binaural(carrier = 150, beat = 2)
        else -> throw IllegalArgumentException("${sound.name} is a bundled nature loop, not a tone")
    }

    /**
     * Mastering gain for a pure tone so every tone sounds about equally loud: ears (and phone
     * speakers) are much less sensitive low down, so lower tones get up to +5 dB and higher ones
     * are trimmed, a partial equal-loudness correction around 500 Hz. Peaks stay at or below
     * -10 dBFS, leaving headroom for the nature layer.
     */
    fun loudnessGain(freqHz: Int): Float {
        val octavesFrom500 = kotlin.math.ln(freqHz / 500.0) / kotlin.math.ln(2.0)
        val db = (-3.2 * octavesFrom500).coerceIn(-2.5, 5.0)
        return Math.pow(10.0, db / 20).toFloat()
    }

    /** One second of an integer-Hz sine: a whole number of cycles, so the loop seam is perfect. */
    fun tone(freqHz: Int, rate: Int = TONE_RATE, amp: Float = TONE_AMP * loudnessGain(freqHz)): Pcm {
        val out = ShortArray(rate) { i -> toShort(amp * sin(2 * PI * freqHz * i / rate).toFloat()) }
        return Pcm(out, rate, 1)
    }

    /** Stereo binaural beat: [carrier] Hz left, [carrier] + [beat] Hz right, one-second seamless loop. */
    fun binaural(carrier: Int, beat: Int, rate: Int = TONE_RATE, amp: Float = TONE_AMP * loudnessGain(carrier)): Pcm {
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
