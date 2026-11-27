package com.mindpill.app.ui.theme

import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.mindpill.app.domain.UsageStatus

object MindColors {
    val Background = Color(0xFF0E0D0B)
    val Card = Color(0xFF1A1815)
    val CardHigh = Color(0xFF24211C)
    val Track = Color(0xFF2C2822)
    val Outline = Color(0xFF34302A)
    val Gold = Color(0xFFF6D29B)
    val Amber = Color(0xFFF3B768)
    val OnAmber = Color(0xFF2A1A05)
    val TextPrimary = Color(0xFFF5EFE6)
    val TextSecondary = Color(0xFFA89F92)
    val TextMuted = Color(0xFF6F675C)
    val Good = Color(0xFF7BC67E)
    val Caution = Color(0xFFF3B768)
    val Over = Color(0xFFE5675B)
    val Instagram = Color(0xFFE77FA8)
    val YouTube = Color(0xFFE5675B)
    val Night = Color(0xFF8C7BD8)
}

fun UsageStatus.color(): Color = when (this) {
    UsageStatus.GOOD -> MindColors.Good
    UsageStatus.CAUTION -> MindColors.Caution
    UsageStatus.OVER -> MindColors.Over
}

private val scheme = darkColorScheme(
    primary = MindColors.Amber,
    onPrimary = MindColors.OnAmber,
    primaryContainer = Color(0xFF3A2A12),
    onPrimaryContainer = MindColors.Gold,
    secondary = MindColors.Gold,
    onSecondary = MindColors.OnAmber,
    secondaryContainer = Color(0xFF33291A),
    onSecondaryContainer = MindColors.Gold,
    tertiary = MindColors.Good,
    background = MindColors.Background,
    onBackground = MindColors.TextPrimary,
    surface = MindColors.Background,
    onSurface = MindColors.TextPrimary,
    surfaceVariant = MindColors.CardHigh,
    onSurfaceVariant = MindColors.TextSecondary,
    surfaceContainerLowest = MindColors.Background,
    surfaceContainerLow = Color(0xFF141310),
    surfaceContainer = Color(0xFF151411),
    surfaceContainerHigh = MindColors.Card,
    surfaceContainerHighest = MindColors.CardHigh,
    outline = MindColors.Outline,
    outlineVariant = MindColors.Outline,
    error = MindColors.Over,
    onError = Color.White,
)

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

@Composable
fun MindPillTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = scheme, typography = typography) {
        // Default to light text everywhere, even outside a Surface.
        CompositionLocalProvider(LocalContentColor provides MindColors.TextPrimary, content = content)
    }
}
