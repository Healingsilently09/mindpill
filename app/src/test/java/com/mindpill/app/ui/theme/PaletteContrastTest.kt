package com.mindpill.app.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/**
 * Readability guard for both themes: every text/icon colour must meet WCAG contrast on the
 * surfaces it is drawn on: frosted glass cards, the strong glass nav bar/dialogs and the plain
 * background. Body text needs 4.5:1 (AA); large numbers and non-text marks need 3:1.
 */
class PaletteContrastTest {

    private fun channel(c: Float): Double = if (c <= 0.03928f) c / 12.92 else ((c + 0.055) / 1.055).pow(2.4)
    private fun luminance(c: Color) = 0.2126 * channel(c.red) + 0.7152 * channel(c.green) + 0.0722 * channel(c.blue)
    private fun contrast(fg: Color, bg: Color): Double {
        val a = luminance(fg); val b = luminance(bg)
        return (max(a, b) + 0.05) / (min(a, b) + 0.05)
    }

    private fun MindPalette.surfaces() = mapOf(
        "background" to Background,
        "glass card" to GlassOnBackground,
        "glass card top" to GlassTop.compositeOver(Background),
        "blurred glass card" to BlurGlassOnBackground,
        "blurred strong glass" to BlurTintStrong.compositeOver(Background),
        "strong glass" to GlassStrong.compositeOver(Background),
        "dialog" to Dialog,
    )

    private fun check(name: String, p: MindPalette, min: Double, vararg colors: Pair<String, Color>) {
        val failures = mutableListOf<String>()
        for ((label, fg) in colors) for ((surface, bg) in p.surfaces()) {
            val ratio = contrast(fg, bg)
            if (ratio < min) failures += "$label on $surface = ${"%.2f".format(ratio)} (< $min)"
        }
        assertTrue("$name palette:\n" + failures.joinToString("\n"), failures.isEmpty())
    }

    private fun pair(name: String, fg: Color, bg: Color, min: Double): String? {
        val r = contrast(fg, bg)
        return if (r < min) "$name = ${"%.2f".format(r)} (< $min)" else null
    }

    private fun verify(name: String, p: MindPalette) {
        check(name, p, 7.0, "TextPrimary" to p.TextPrimary)
        check(
            name, p, 4.5,
            "TextSecondary" to p.TextSecondary, "TextMuted" to p.TextMuted, "Accent" to p.Accent,
            "Good" to p.Good, "Caution" to p.Caution, "Over" to p.Over,
        )
        check(name, p, 3.0, "Gold" to p.Gold, "Night" to p.Night, "Instagram" to p.Instagram, "YouTube" to p.YouTube)
        val onFills = listOfNotNull(
            pair("OnAmber on Amber", p.OnAmber, p.Amber, 4.5),
            pair("Button text on Accent", if (p.IsDark) p.OnAmber else Color.White, p.Accent, 4.5),
            pair("OnStatus on Good", p.OnStatus, p.Good, 4.5),
            pair("OnStatus on Over", p.OnStatus, p.Over, 4.5),
            pair("OnAccentContainer on AccentContainer", p.OnAccentContainer, p.AccentContainer, 4.5),
            pair("Accent on AccentContainer-tinted chip", p.Accent, p.AccentContainer.compositeOver(p.GlassOnBackground), 3.0),
        )
        assertTrue("$name palette:\n" + onFills.joinToString("\n"), onFills.isEmpty())
    }

    @Test fun `night palette is readable`() = verify("Night", NightPalette)

    @Test fun `day palette is readable`() = verify("Day", DayPalette)

    @Test fun `palettes are marked with the right mode`() {
        assertTrue(NightPalette.IsDark)
        assertTrue(!DayPalette.IsDark)
    }
}
