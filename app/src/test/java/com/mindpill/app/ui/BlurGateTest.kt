package com.mindpill.app.ui

import androidx.compose.runtime.mutableStateOf
import com.mindpill.app.ui.components.BlurGate
import com.mindpill.app.ui.components.MotionTracker
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BlurGateTest {
    @Test fun `a child gate pauses for its own condition or any parent's`() {
        val sliding = mutableStateOf(false)
        val swiping = mutableStateOf(false)
        val root = BlurGate(null) { sliding.value }
        val pager = BlurGate(root) { swiping.value }
        assertFalse(pager.paused)
        swiping.value = true
        assertTrue(pager.paused)
        assertFalse(root.paused)
        swiping.value = false
        sliding.value = true
        assertTrue(pager.paused)
    }

    @Test fun `scrolls and idle animations are counted so overlapping motions don't resume blur early`() {
        val motion = MotionTracker()
        assertFalse(motion.moving)
        motion.scrollStarted()
        motion.animationStarted()
        motion.scrollStopped()
        assertTrue(motion.moving)        // the mascot is still bobbing
        assertFalse(motion.scrolling)    // but nothing scrolls, so the mascot itself may move
        motion.animationStopped()
        assertFalse(motion.moving)
        motion.scrollStopped()           // never below zero
        motion.animationStopped()
        motion.scrollStarted()
        assertTrue(motion.moving && motion.scrolling)
    }
}
