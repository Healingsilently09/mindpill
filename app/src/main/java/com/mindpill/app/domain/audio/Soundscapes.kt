package com.mindpill.app.domain.audio

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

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
 * Builds every sound once, as a short seamless loop. Playback then just repeats the static buffer,
 * so playing costs almost no CPU.
 */
object SoundSynth {
    const val TONE_RATE = 44_100
    const val NATURE_RATE = 22_050
    const val NATURE_SECONDS = 12
    private const val TONE_AMP = 0.22f
    private const val PEAK = 0.6f

    fun render(sound: Soundscape, seed: Int = sound.ordinal + 7): Pcm = when (sound) {
        Soundscape.COMFORT -> tone(174)
        Soundscape.RESTORE -> tone(285)
        Soundscape.HEADACHE_CALM -> tone(432)
        Soundscape.WARM_GLOW -> tone(528)
        Soundscape.DEEP_FOCUS -> binaural(carrier = 200, beat = 40)
        Soundscape.REST -> binaural(carrier = 200, beat = 10)
        Soundscape.DEEP_SLEEP -> binaural(carrier = 150, beat = 2)
        Soundscape.RAIN -> nature(rain(seed))
        Soundscape.WATERFALL -> nature(waterfall(seed))
        Soundscape.WIND -> nature(wind(seed))
        Soundscape.BIRDS -> nature(birds(seed))
        Soundscape.BROWN_NOISE -> nature(brownNoise(seed))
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

    // ---- Nature ----------------------------------------------------------------------------

    private val loopFrames get() = NATURE_RATE * NATURE_SECONDS
    private val fadeFrames get() = NATURE_RATE / 2

    private fun nature(buf: FloatArray): Pcm = Pcm(toPcm16(normalize(loopify(buf, fadeFrames))), NATURE_RATE, 1)

    /** A slow modulation that completes whole cycles over the loop, so it never jumps at the seam. */
    private fun lfo(i: Int, cycles: Int): Float = sin(2 * PI * cycles * i / loopFrames).toFloat()

    fun brownNoise(seed: Int): FloatArray {
        val r = Random(seed)
        val n = loopFrames + fadeFrames
        var x = 0f
        return FloatArray(n) {
            x = (x + 0.02f * (r.nextFloat() * 2 - 1)) / 1.02f
            x
        }
    }

    /** Paul Kellet's economical pink-noise filter. */
    private fun pinkNoise(r: Random, n: Int): FloatArray {
        var b0 = 0f; var b1 = 0f; var b2 = 0f
        return FloatArray(n) {
            val w = r.nextFloat() * 2 - 1
            b0 = 0.99765f * b0 + w * 0.0990460f
            b1 = 0.96300f * b1 + w * 0.2965164f
            b2 = 0.57000f * b2 + w * 1.0526913f
            (b0 + b1 + b2 + w * 0.1848f) * 0.2f
        }
    }

    fun rain(seed: Int): FloatArray {
        val r = Random(seed)
        val n = loopFrames + fadeFrames
        val pink = pinkNoise(r, n)
        val out = FloatArray(n)
        var prevIn = 0f
        var hp = 0f
        for (i in 0 until n) {
            val w = r.nextFloat() * 2 - 1
            hp = 0.92f * (hp + w - prevIn) // one-pole high-pass: the hiss of rain
            prevIn = w
            out[i] = 0.35f * hp + 0.65f * pink[i] * (0.85f + 0.15f * lfo(i, 2))
        }
        // Droplets: short, bright, decaying ticks scattered through the loop.
        repeat(NATURE_SECONDS * 45) {
            val start = r.nextInt(n - 200)
            val len = 60 + r.nextInt(120)
            val amp = 0.15f + r.nextFloat() * 0.35f
            for (k in 0 until len) {
                out[start + k] += amp * exp(-k / (len / 4f)) * (r.nextFloat() * 2 - 1)
            }
        }
        return out
    }

    fun waterfall(seed: Int): FloatArray {
        val r = Random(seed)
        val n = loopFrames + fadeFrames
        val pink = pinkNoise(r, n)
        val brown = brownNoise(seed + 1)
        return FloatArray(n) { i -> (0.6f * pink[i] + 4f * brown[i]) * (0.88f + 0.12f * lfo(i, 3)) }
    }

    fun wind(seed: Int): FloatArray {
        val r = Random(seed)
        val n = loopFrames + fadeFrames
        val src = pinkNoise(r, n)
        val out = FloatArray(n)
        var low = 0f
        var band = 0f
        for (i in 0 until n) {
            // State-variable band-pass whose centre drifts between ~250 and ~750 Hz.
            val cutoff = 500f + 250f * lfo(i, 2)
            val f = (2 * sin(PI * cutoff / NATURE_RATE)).toFloat()
            val q = 0.35f
            low += f * band
            val high = src[i] - low - q * band
            band += f * high
            val gust = 0.55f + 0.45f * (0.5f + 0.5f * lfo(i, 3))
            out[i] = band * gust
        }
        return out
    }

    fun birds(seed: Int): FloatArray {
        val r = Random(seed)
        val n = loopFrames + fadeFrames
        val bed = pinkNoise(r, n)
        val out = FloatArray(n) { i -> 0.08f * bed[i] }
        val margin = NATURE_RATE / 3
        repeat(14) {
            var t = margin + r.nextInt(loopFrames - 3 * margin)
            val base = 2200f + r.nextFloat() * 2400f
            val sweep = (r.nextFloat() - 0.4f) * 1800f
            val notes = 1 + r.nextInt(4)
            val amp = 0.25f + r.nextFloat() * 0.3f
            repeat(notes) {
                val len = (0.05f + r.nextFloat() * 0.09f) * NATURE_RATE
                var phase = 0.0
                for (k in 0 until len.toInt()) {
                    if (t + k >= loopFrames - margin) break
                    val p = k / len
                    val freq = base + sweep * p
                    phase += 2 * PI * freq / NATURE_RATE
                    val env = sin(PI * p).toFloat()
                    out[t + k] += amp * env * (sin(phase) + 0.25 * sin(2 * phase)).toFloat()
                }
                t += (len + 0.03f * NATURE_RATE).toInt()
            }
        }
        return out
    }

    // ---- Loop helpers ------------------------------------------------------------------------

    /**
     * Turns a buffer of N + [fade] samples into a seamless N-sample loop: the extra tail is
     * cross-faded (equal power) into the head, so the end flows straight back into the start.
     */
    fun loopify(buf: FloatArray, fade: Int): FloatArray {
        val n = buf.size - fade
        require(n > fade) { "Buffer too short to loop" }
        val out = buf.copyOf(n)
        for (i in 0 until fade) {
            val t = i.toFloat() / fade
            out[i] = buf[i] * sqrt(t) + buf[n + i] * sqrt(1 - t)
        }
        return out
    }

    fun normalize(buf: FloatArray, peak: Float = PEAK): FloatArray {
        val max = buf.maxOf { abs(it) }.coerceAtLeast(1e-6f)
        val g = peak / max
        return FloatArray(buf.size) { buf[it] * g }
    }

    fun toPcm16(buf: FloatArray): ShortArray = ShortArray(buf.size) { toShort(buf[it]) }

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
