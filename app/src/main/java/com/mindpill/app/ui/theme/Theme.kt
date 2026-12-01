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
 * (a cool white veil at night, milky white by day) that lets the backdrop glow through,
 * *GlassSheen* and *GlassRimTop* are the bright top light and specular edge, and *BlurTint* is the
 * tint laid over live-blurred content. *GlassStrong* is the dense body for the nav bar and dialogs.
 *
 * Palette: Midnight Obsidian (#0B0F14) with Cyan (#38BDF8) as the brand colour and Mint
 * (#2DD4BF) as its highlight (Night), and a cool-mist Day with the same cyan/mint identity.
 *
 * Naming (kept from earlier versions so every screen reads the same roles): *Amber* and *Gold*
 * are the brand fills (cyan and mint: rings, bars, switches, indicators); *Accent* is the readable brand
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

/** Brand colours of the Midnight Obsidian theme. */
object Brand {
    val Cyan = Color(0xFF38BDF8)
    val Mint = Color(0xFF2DD4BF)
    val Obsidian = Color(0xFF0B0F14)
}

val NightPalette = MindPalette(
    IsDark = true,
    // Midnight Obsidian: a blue-black night lit by pools of cyan and mint.
    Background = Brand.Obsidian,
    OrbAmber = Brand.Cyan.copy(alpha = 0.12f),
    OrbRose = Color(0xFF6366F1).copy(alpha = 0.07f),
    OrbViolet = Brand.Mint.copy(alpha = 0.10f),
    OrbSky = Color(0xFF0EA5E9).copy(alpha = 0.08f),
    GlassTop = Color.White.copy(alpha = 0.07f),
    GlassBottom = Color.White.copy(alpha = 0.035f),
    GlassStrong = Color(0xFF121A24).copy(alpha = 0.95f),
    BlurTint = Color(0xFF111827).copy(alpha = 0.30f),
    BlurTintStrong = Color(0xFF0F172A).copy(alpha = 0.60f),
    Shadow = Color.Black.copy(alpha = 0.60f),
    GlassSheen = Color.White.copy(alpha = 0.10f),
    GlassRimTop = Color(0xFFCFF3FF).copy(alpha = 0.30f),
    GlassRimBottom = Color.White.copy(alpha = 0.05f),
    Dialog = Color(0xFF121A24),
    Card = Color(0xFF10161E),
    CardHigh = Color.White.copy(alpha = 0.06f),
    Track = Color.White.copy(alpha = 0.10f),
    Outline = Color.White.copy(alpha = 0.10f),
    OutlineStrong = Color.White.copy(alpha = 0.28f),
    Gold = Brand.Mint,
    Amber = Brand.Cyan,
    OnAmber = Color(0xFF04121C),
    Accent = Brand.Cyan,
    AccentContainer = Color(0xFF0C2A3A),
    OnAccentContainer = Color(0xFFBAE6FD),
    TextPrimary = Color(0xFFE6EDF3),
    TextSecondary = Color(0xFFA3B3C2),
    TextMuted = Color(0xFF8A9AAB),
    Good = Color(0xFF34D399),
    Caution = Color(0xFFFBBF24),
    Over = Color(0xFFF87171),
    Instagram = Color(0xFFF472B6),
    YouTube = Color(0xFFFF6B6B),
    Night = Color(0xFFA78BFA),
)

val DayPalette = MindPalette(
    IsDark = false,
    // The same identity by day: a cool mist with soft cyan and mint light; deeper ink for text.
    Background = Color(0xFFEEF4F8),
    OrbAmber = Brand.Cyan.copy(alpha = 0.30f),
    OrbRose = Color(0xFF6366F1).copy(alpha = 0.12f),
    OrbViolet = Brand.Mint.copy(alpha = 0.28f),
    OrbSky = Color(0xFF7DD3FC).copy(alpha = 0.30f),
    GlassTop = Color.White.copy(alpha = 0.55f),
    GlassBottom = Color.White.copy(alpha = 0.42f),
    GlassStrong = Color(0xFFF8FBFD).copy(alpha = 0.95f),
    BlurTint = Color.White.copy(alpha = 0.36f),
    BlurTintStrong = Color(0xFFF8FBFD).copy(alpha = 0.55f),
    Shadow = Color(0xFF0F172A).copy(alpha = 0.16f),
    GlassSheen = Color.White.copy(alpha = 0.75f),
    GlassRimTop = Color.White,
    GlassRimBottom = Color(0xFF0F172A).copy(alpha = 0.07f),
    Dialog = Color(0xFFF8FBFD),
    Card = Color(0xFFF8FBFD),
    CardHigh = Color(0xFF0F172A).copy(alpha = 0.05f),
    Track = Color(0xFF0F172A).copy(alpha = 0.08f),
    Outline = Color(0xFF0F172A).copy(alpha = 0.10f),
    OutlineStrong = Color(0xFF0F172A).copy(alpha = 0.30f),
    Gold = Color(0xFF0F766E),
    Amber = Color(0xFF0EA5E9),
    OnAmber = Color(0xFF04121C),
    Accent = Color(0xFF0369A1),
    AccentContainer = Color(0xFFD6EEFB),
    OnAccentContainer = Color(0xFF0C4A6E),
    TextPrimary = Color(0xFF0F172A),
    TextSecondary = Color(0xFF334155),
    TextMuted = Color(0xFF475569),
    Good = Color(0xFF047857),
    Caution = Color(0xFF92400E),
    Over = Color(0xFFB91C1C),
    Instagram = Color(0xFFBE185D),
    YouTube = Color(0xFFB42318),
    Night = Color(0xFF5B21B6),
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
