package com.mindpill.app.domain.clock

import kotlin.math.sqrt
import kotlin.random.Random

/** Math dismiss challenge: a small mental-arithmetic problem. */
data class MathPuzzle(val a: Int, val b: Int, val op: Char) {
    val answer: Int = when (op) {
        '+' -> a + b
        '-' -> a - b
        '×' -> a * b
        else -> error("Unsupported operator $op")
    }
    val prompt: String get() = "$a $op $b"

    fun check(input: String): Boolean = input.trim().toIntOrNull() == answer

    companion object {
        fun random(random: Random = Random.Default): MathPuzzle = when (random.nextInt(3)) {
            0 -> MathPuzzle(random.nextInt(12, 90), random.nextInt(11, 90), '+')
            1 -> random.nextInt(40, 99).let { a -> MathPuzzle(a, random.nextInt(11, a), '-') }
            else -> MathPuzzle(random.nextInt(3, 13), random.nextInt(6, 20), '×')
        }
    }
}

/** Scramble dismiss challenge: tap the letter tiles in the right order to rebuild the word. */
data class ScramblePuzzle(val word: String, val tiles: List<Char>) {
    /** True when the tapped tile order spells the word. */
    fun check(attempt: String): Boolean = Scramble.check(word, attempt)

    /** Builds the attempt from tapped tile indices (each tile usable once). */
    fun attemptFrom(tappedIndices: List<Int>): String =
        tappedIndices.distinct().filter { it in tiles.indices }.map { tiles[it] }.joinToString("")

    companion object {
        fun random(random: Random = Random.Default): ScramblePuzzle {
            val word = Scramble.WORDS.random(random)
            return ScramblePuzzle(word, Scramble.scramble(word, random).toList())
        }
    }
}

object Scramble {
    /** Calm, positive morning words (5-8 letters, upper case). */
    val WORDS: List<String> = listOf(
        "SUNRISE", "FOCUS", "BREATHE", "MORNING", "CLARITY", "STRETCH", "HYDRATE", "BALANCE",
        "GARDEN", "PLANET", "RHYTHM", "WISDOM", "HARMONY", "COURAGE", "GRATEFUL", "SUNSHINE",
        "JOURNEY", "VICTORY", "PURPOSE", "PATIENCE", "MINDFUL", "ENERGY", "STEADY", "BRIGHT",
    )

    /** A shuffled arrangement of [word]'s letters that differs from the word when possible. */
    fun scramble(word: String, random: Random = Random.Default): String {
        if (word.toSet().size < 2) return word
        repeat(32) {
            val shuffled = word.toList().shuffled(random).joinToString("")
            if (shuffled != word) return shuffled
        }
        return word.reversed().takeIf { it != word } ?: word.drop(1) + word.first()
    }

    /** Same letters, same counts. */
    fun isPermutation(a: String, b: String): Boolean =
        a.length == b.length && a.uppercase().toList().sorted() == b.uppercase().toList().sorted()

    /** A valid scramble uses exactly the word's letters in a different order. */
    fun isValidScramble(word: String, scrambled: String): Boolean =
        isPermutation(word, scrambled) && (scrambled.uppercase() != word.uppercase() || word.toSet().size < 2)

    fun check(word: String, attempt: String): Boolean = attempt.trim().equals(word, ignoreCase = true)
}

enum class MotionGesture { FLIP, SHAKE }

/**
 * Recognises a face-down flip or a firm shake from accelerometer samples (m/s², timestamp ms).
 * Pure logic: the ringing service feeds it only while an alarm is ringing.
 *
 * Flip: the phone was face up, then stays face down for [flipHoldMs].
 * Shake: [shakePeaks] acceleration peaks above [shakeThresholdG] within [shakeWindowMs].
 */
class MotionGestureDetector(
    private val flipHoldMs: Long = 600,
    private val shakeThresholdG: Float = 2.4f,
    private val shakePeaks: Int = 3,
    private val shakeWindowMs: Long = 1_200,
) {
    private var sawFaceUp = false
    private var faceDownSince: Long? = null
    private val peaks = ArrayDeque<Long>()
    private var lastPeakAt: Long? = null

    fun reset() {
        sawFaceUp = false
        faceDownSince = null
        peaks.clear()
        lastPeakAt = null
    }

    fun onSample(x: Float, y: Float, z: Float, timeMs: Long): MotionGesture? {
        // Flip
        when {
            z > FACE_UP_Z -> {
                sawFaceUp = true
                faceDownSince = null
            }
            z < FACE_DOWN_Z && sawFaceUp -> {
                val since = faceDownSince ?: timeMs.also { faceDownSince = it }
                if (timeMs - since >= flipHoldMs) {
                    reset()
                    return MotionGesture.FLIP
                }
            }
            else -> faceDownSince = null
        }
        // Shake
        val g = sqrt(x * x + y * y + z * z) / GRAVITY
        if (g > shakeThresholdG && (lastPeakAt == null || timeMs - lastPeakAt!! > PEAK_GAP_MS)) {
            lastPeakAt = timeMs
            peaks.addLast(timeMs)
            while (peaks.isNotEmpty() && timeMs - peaks.first() > shakeWindowMs) peaks.removeFirst()
            if (peaks.size >= shakePeaks) {
                reset()
                return MotionGesture.SHAKE
            }
        }
        return null
    }

    private companion object {
        const val GRAVITY = 9.81f
        const val FACE_UP_Z = 6f
        const val FACE_DOWN_Z = -7f
        const val PEAK_GAP_MS = 150L
    }
}
