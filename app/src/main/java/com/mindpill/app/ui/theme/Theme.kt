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
 * Naming: *Amber* and *Gold* are brand fills (rings, bars, switches, indicators); *Accent* is
 * the readable brand colour for text and icons; *Glass…* colours build the frosted surfaces.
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
    Background = Color(0xFF0E0D0B),
    OrbAmber = Color(0xFFF3B768).copy(alpha = 0.20f),
    OrbRose = Color(0xFFE86F5A).copy(alpha = 0.12f),
    OrbViolet = Color(0xFF6F5BD6).copy(alpha = 0.17f),
    OrbSky = Color(0xFF4F86D9).copy(alpha = 0.10f),
    GlassTop = Color(0xFFFFF3E3).copy(alpha = 0.085f),
    GlassBottom = Color(0xFFFFF3E3).copy(alpha = 0.04f),
    GlassStrong = Color(0xFF29251F).copy(alpha = 0.94f),
    BlurTint = Color(0xFF2B2620).copy(alpha = 0.30f),
    BlurTintStrong = Color(0xFF27231E).copy(alpha = 0.58f),
    Shadow = Color.Black.copy(alpha = 0.55f),
    GlassSheen = Color.White.copy(alpha = 0.13f),
    GlassRimTop = Color.White.copy(alpha = 0.34f),
    GlassRimBottom = Color.White.copy(alpha = 0.06f),
    Dialog = Color(0xFF1E1B17),
    Card = Color(0xFF1A1815),
    CardHigh = Color.White.copy(alpha = 0.06f),
    Track = Color.White.copy(alpha = 0.10f),
    Outline = Color.White.copy(alpha = 0.10f),
    OutlineStrong = Color.White.copy(alpha = 0.30f),
    Gold = Color(0xFFF6D29B),
    Amber = Color(0xFFF3B768),
    OnAmber = Color(0xFF2A1A05),
    Accent = Color(0xFFF3B768),
    AccentContainer = Color(0xFF3A2A12),
    OnAccentContainer = Color(0xFFF6D29B),
    TextPrimary = Color(0xFFF5EFE6),
    TextSecondary = Color(0xFFB5AC9F),
    TextMuted = Color(0xFF978E81),
    Good = Color(0xFF7BC67E),
    Caution = Color(0xFFF3B768),
    Over = Color(0xFFEF7A6D),
    Instagram = Color(0xFFE77FA8),
    YouTube = Color(0xFFE5675B),
    Night = Color(0xFF9A8AE6),
)

val DayPalette = MindPalette(
    IsDark = false,
    Background = Color(0xFFF5EFE6),
    OrbAmber = Color(0xFFF3B768).copy(alpha = 0.58f),
    OrbRose = Color(0xFFF28C7A).copy(alpha = 0.42f),
    OrbViolet = Color(0xFFA89BEF).copy(alpha = 0.46f),
    OrbSky = Color(0xFF8EC5F5).copy(alpha = 0.40f),
    GlassTop = Color.White.copy(alpha = 0.48f),
    GlassBottom = Color.White.copy(alpha = 0.38f),
    GlassStrong = Color(0xFFFFFCF7).copy(alpha = 0.95f),
    BlurTint = Color.White.copy(alpha = 0.34f),
    BlurTintStrong = Color(0xFFFFFCF7).copy(alpha = 0.52f),
    Shadow = Color(0xFF5A3A10).copy(alpha = 0.22f),
    GlassSheen = Color.White.copy(alpha = 0.75f),
    GlassRimTop = Color.White,
    GlassRimBottom = Color(0xFF1E1913).copy(alpha = 0.07f),
    Dialog = Color(0xFFFFFCF7),
    Card = Color(0xFFFFFCF7),
    CardHigh = Color(0xFF1E1913).copy(alpha = 0.05f),
    Track = Color(0xFF1E1913).copy(alpha = 0.08f),
    Outline = Color(0xFF1E1913).copy(alpha = 0.10f),
    OutlineStrong = Color(0xFF1E1913).copy(alpha = 0.32f),
    Gold = Color(0xFFA86400),
    Amber = Color(0xFFEBA040),
    OnAmber = Color(0xFF2A1A05),
    Accent = Color(0xFF955700),
    AccentContainer = Color(0xFFF6DDB4),
    OnAccentContainer = Color(0xFF4A2E00),
    TextPrimary = Color(0xFF1E1913),
    TextSecondary = Color(0xFF574D42),
    TextMuted = Color(0xFF6F6559),
    Good = Color(0xFF2B7A4B),
    Caution = Color(0xFF9A5C00),
    Over = Color(0xFFBF3B2C),
    Instagram = Color(0xFFBE3F74),
    YouTube = Color(0xFFC9372B),
    Night = Color(0xFF6650C4),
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
