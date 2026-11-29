package com.mindpill.app.ui

import androidx.compose.runtime.mutableStateOf
import com.mindpill.app.ui.components.BlurGate
import com.mindpill.app.ui.components.FlingTracker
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

    @Test fun `flings are counted so overlapping lists don't resume blur early`() {
        val flings = FlingTracker()
        assertFalse(flings.flinging)
        flings.started()
        flings.started()
        flings.stopped()
        assertTrue(flings.flinging)
        flings.stopped()
        assertFalse(flings.flinging)
        flings.stopped() // never below zero
        flings.started()
        assertTrue(flings.flinging)
    }
}
