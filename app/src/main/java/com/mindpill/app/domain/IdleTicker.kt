package com.mindpill.app.domain

/**
 * Battery gate for the accessibility service's periodic ticker (watch-time flushes and limit
 * re-checks). It runs only while the screen is on AND Reels/Shorts or a long video is on screen;
 * otherwise the service has no timers and wakes only for system events.
 */
class IdleTickerGate {
    enum class Transition { START, STOP, NONE }

    var running: Boolean = false
        private set

    fun update(screenOn: Boolean, shortFormActive: Boolean, longFormActive: Boolean): Transition {
        val wanted = shouldRun(screenOn, shortFormActive, longFormActive)
        return when {
            wanted && !running -> {
                running = true
                Transition.START
            }
            !wanted && running -> {
                running = false
                Transition.STOP
            }
            else -> Transition.NONE
        }
    }

    fun reset() {
        running = false
    }

    companion object {
        fun shouldRun(screenOn: Boolean, shortFormActive: Boolean, longFormActive: Boolean): Boolean =
            screenOn && (shortFormActive || longFormActive)
    }
}
