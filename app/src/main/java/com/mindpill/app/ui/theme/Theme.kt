package com.mindpill.app.ui.theme

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.mindpill.app.domain.UsageStatus

/**
 * MindPill's colour system. Day and Night share the same roles so every screen reads the
 * current palette through [MindColors] and switches themes without code changes.
 *
 * Glass is a luminous, iOS-style material: *GlassTop/GlassBottom* are a light, translucent body
 * (a warm white veil at night, milky white by day) that lets the backdrop glow through,
 * *GlassSheen* and *GlassRimTop* are the bright top light and specular edge, and *BlurTint* is the
 * tint laid over live-blurred content. *GlassStrong* is the dense body for the nav bar and dialogs.
 *
 * Palette: calm Soft Beige surfaces with Sage Green as the brand colour (Day), and a deep
 * olive-charcoal Night with soft sage light.
 *
 * Naming (kept from earlier versions so every screen reads the same roles): *Amber* and *Gold*
 * are the brand fills (sage: rings, bars, switches, indicators); *Accent* is the readable brand
 * colour for text and icons; *Glass…* colours build the frosted surfaces.
 */
@Immutable
data class MindPalette(
    val IsDark: Boolean,
    val Background: Color,
    val OrbAmber: Color,
    val OrbRose: Color,
    val OrbViolet: Color,
    val OrbSky: Color,
    val GlassTop: Color,
    val GlassBottom: Color,
    val GlassStrong: Color,
    val BlurTint: Color,
    val BlurTintStrong: Color,
    val Shadow: Color,
    val GlassSheen: Color,
    val GlassRimTop: Color,
    val GlassRimBottom: Color,
    val Dialog: Color,
    val Card: Color,
    val CardHigh: Color,
    val Track: Color,
    val Outline: Color,
    val OutlineStrong: Color,
    val Gold: Color,
    val Amber: Color,
    val OnAmber: Color,
    val Accent: Color,
    val AccentContainer: Color,
    val OnAccentContainer: Color,
    val TextPrimary: Color,
    val TextSecondary: Color,
    val TextMuted: Color,
    val Good: Color,
    val Caution: Color,
    val Over: Color,
    val Instagram: Color,
    val YouTube: Color,
    val Night: Color,
) {
    /** Text/icon colour on solid status or brand fills (dark ink at night, white by day). */
    val OnStatus: Color get() = if (IsDark) OnAmber else Color.White

    /** The colour a regular glass card actually shows over the plain background (used for contrast checks). */
    val GlassOnBackground: Color get() = GlassBottom.compositeOver(Background)

    /** A blurred glass card over the (blurred, near-uniform) backdrop. */
    val BlurGlassOnBackground: Color get() = BlurTint.compositeOver(Background)
}

val NightPalette = MindPalette(
    IsDark = true,
    // Deep olive-charcoal night, lit by soft sage and sand.
    Background = Color(0xFF141813),
    OrbAmber = Color(0xFFC9B48E).copy(alpha = 0.10f),
    OrbRose = Color(0xFFB89C86).copy(alpha = 0.07f),
    OrbViolet = Color(0xFF7FA676).copy(alpha = 0.16f),
    OrbSky = Color(0xFF6E9A92).copy(alpha = 0.10f),
    GlassTop = Color(0xFFF1F5EC).copy(alpha = 0.085f),
    GlassBottom = Color(0xFFF1F5EC).copy(alpha = 0.04f),
    GlassStrong = Color(0xFF22281F).copy(alpha = 0.94f),
    BlurTint = Color(0xFF252B22).copy(alpha = 0.30f),
    BlurTintStrong = Color(0xFF222820).copy(alpha = 0.58f),
    Shadow = Color.Black.copy(alpha = 0.55f),
    GlassSheen = Color.White.copy(alpha = 0.13f),
    GlassRimTop = Color.White.copy(alpha = 0.34f),
    GlassRimBottom = Color.White.copy(alpha = 0.06f),
    Dialog = Color(0xFF1C211B),
    Card = Color(0xFF191E18),
    CardHigh = Color.White.copy(alpha = 0.06f),
    Track = Color.White.copy(alpha = 0.10f),
    Outline = Color.White.copy(alpha = 0.10f),
    OutlineStrong = Color.White.copy(alpha = 0.30f),
    Gold = Color(0xFFC4DCB8),
    Amber = Color(0xFFA3C69A),
    OnAmber = Color(0xFF142114),
    Accent = Color(0xFFA9CBA0),
    AccentContainer = Color(0xFF2A3A28),
    OnAccentContainer = Color(0xFFCFE4C6),
    TextPrimary = Color(0xFFEEF1E7),
    TextSecondary = Color(0xFFB6BCAD),
    TextMuted = Color(0xFF98A092),
    Good = Color(0xFF8CCB8E),
    Caution = Color(0xFFE0B46A),
    Over = Color(0xFFEC8A7C),
    Instagram = Color(0xFFE58AAE),
    YouTube = Color(0xFFE9786C),
    Night = Color(0xFFA79DEB),
)

val DayPalette = MindPalette(
    IsDark = false,
    // Soft beige paper with pools of sand, peach and sage.
    Background = Color(0xFFF3EEE3),
    OrbAmber = Color(0xFFE7D3B0).copy(alpha = 0.60f),
    OrbRose = Color(0xFFEBCFB8).copy(alpha = 0.40f),
    OrbViolet = Color(0xFFA9C5A0).copy(alpha = 0.50f),
    OrbSky = Color(0xFFBFD5CC).copy(alpha = 0.45f),
    GlassTop = Color.White.copy(alpha = 0.48f),
    GlassBottom = Color.White.copy(alpha = 0.38f),
    GlassStrong = Color(0xFFFBF8F1).copy(alpha = 0.95f),
    BlurTint = Color.White.copy(alpha = 0.34f),
    BlurTintStrong = Color(0xFFFBF8F1).copy(alpha = 0.52f),
    Shadow = Color(0xFF4A4A30).copy(alpha = 0.20f),
    GlassSheen = Color.White.copy(alpha = 0.75f),
    GlassRimTop = Color.White,
    GlassRimBottom = Color(0xFF2A2923).copy(alpha = 0.07f),
    Dialog = Color(0xFFFBF8F1),
    Card = Color(0xFFFBF8F1),
    CardHigh = Color(0xFF2A2923).copy(alpha = 0.05f),
    Track = Color(0xFF2A2923).copy(alpha = 0.08f),
    Outline = Color(0xFF2A2923).copy(alpha = 0.10f),
    OutlineStrong = Color(0xFF2A2923).copy(alpha = 0.32f),
    Gold = Color(0xFF5E7F5A),
    Amber = Color(0xFF8DAF86),
    OnAmber = Color(0xFF1B2A1C),
    Accent = Color(0xFF4A6B48),
    AccentContainer = Color(0xFFDCE8D4),
    OnAccentContainer = Color(0xFF2B4229),
    TextPrimary = Color(0xFF2A2923),
    TextSecondary = Color(0xFF57554A),
    TextMuted = Color(0xFF6A675B),
    Good = Color(0xFF357046),
    Caution = Color(0xFF8A5C17),
    Over = Color(0xFFB4453A),
    Instagram = Color(0xFFB24A75),
    YouTube = Color(0xFFBE4136),
    Night = Color(0xFF6A60B8),
)

val LocalMindPalette = staticCompositionLocalOf { NightPalette }

/** The active palette. Read it in composition; inside draw lambdas, hoist it to a local first. */
val MindColors: MindPalette
    @Composable @ReadOnlyComposable get() = LocalMindPalette.current

@Composable
@ReadOnlyComposable
fun UsageStatus.color(): Color = when (this) {
    UsageStatus.GOOD -> MindColors.Good
    UsageStatus.CAUTION -> MindColors.Caution
    UsageStatus.OVER -> MindColors.Over
}

private fun MindPalette.toColorScheme(): ColorScheme {
    val base = if (IsDark) darkColorScheme() else lightColorScheme()
    return base.copy(
        primary = Accent,
        onPrimary = if (IsDark) OnAmber else Color.White,
        primaryContainer = AccentContainer,
        onPrimaryContainer = OnAccentContainer,
        secondary = Gold,
        onSecondary = if (IsDark) OnAmber else Color.White,
        secondaryContainer = AccentContainer,
        onSecondaryContainer = OnAccentContainer,
        tertiary = Good,
        background = Background,
        onBackground = TextPrimary,
        surface = Background,
        onSurface = TextPrimary,
        surfaceVariant = CardHigh.compositeOver(Background),
        onSurfaceVariant = TextSecondary,
        surfaceContainerLowest = Background,
        surfaceContainerLow = Dialog,
        surfaceContainer = Dialog,
        surfaceContainerHigh = Dialog,
        surfaceContainerHighest = Dialog,
        surfaceTint = Color.Transparent,
        outline = OutlineStrong,
        outlineVariant = Outline,
        error = Over,
        onError = Color.White,
    )
}

private val typography = Typography().run {
    copy(
        displaySmall = displaySmall.copy(fontWeight = FontWeight.Bold),
        headlineMedium = headlineMedium.copy(fontWeight = FontWeight.Bold),
        headlineSmall = headlineSmall.copy(fontWeight = FontWeight.Bold),
        titleLarge = titleLarge.copy(fontWeight = FontWeight.SemiBold),
        titleMedium = titleMedium.copy(fontWeight = FontWeight.SemiBold),
        labelSmall = TextStyle(fontSize = 11.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 1.2.sp),
    )
}

/**
 * Day/Night switch in a single step: the palette flips at once (one recomposition, instead of
 * springing ~35 colours and recomposing the whole app on every frame), and a veil of the old
 * background dissolves away on top (a layer-alpha change only), so the change still glides.
 */
@Composable
fun MindPillTheme(dark: Boolean = true, content: @Composable () -> Unit) {
    val palette = if (dark) NightPalette else DayPalette
    val scheme = remember(palette) { palette.toColorScheme() }
    val shown = remember { arrayOf(palette) }
    val veil = remember(palette) {
        val from = shown[0]
        shown[0] = palette
        ThemeVeil(from.Background, Animatable(if (from === palette) 0f else VEIL_START))
    }
    LaunchedEffect(veil) { veil.alpha.animateTo(0f, tween(VEIL_MS, easing = LinearOutSlowInEasing)) }

    CompositionLocalProvider(LocalMindPalette provides palette) {
        MaterialTheme(colorScheme = scheme, typography = typography) {
            // Default to the palette's text colour everywhere, even outside a Surface.
            CompositionLocalProvider(LocalContentColor provides palette.TextPrimary) {
                Box {
                    content()
                    // Its own layer: the fade only changes the layer's alpha, nothing is redrawn.
                    Box(Modifier.matchParentSize().graphicsLayer { alpha = veil.alpha.value }.background(veil.color))
                }
            }
        }
    }
}

private class ThemeVeil(val color: Color, val alpha: Animatable<Float, AnimationVector1D>)

private const val VEIL_START = 0.9f
private const val VEIL_MS = 340
