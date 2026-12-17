package com.universalmt5.app.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val DarkScheme = darkColorScheme(
    primary = UmtColors.Brand,
    onPrimary = Color.White,
    primaryContainer = UmtColors.BrandContainer,
    onPrimaryContainer = UmtColors.BrandSoft,
    secondary = UmtColors.Accent,
    onSecondary = Color(0xFF04252B),
    secondaryContainer = Color(0xFF0E2F36),
    onSecondaryContainer = UmtColors.Accent,
    tertiary = UmtColors.Profit,
    onTertiary = Color(0xFF04240F),
    tertiaryContainer = UmtColors.ProfitContainer,
    onTertiaryContainer = Color(0xFF86EFAC),
    error = UmtColors.Loss,
    onError = Color.White,
    errorContainer = UmtColors.LossContainer,
    onErrorContainer = Color(0xFFFECDD3),
    background = UmtColors.Background,
    onBackground = UmtColors.TextPrimary,
    surface = UmtColors.Surface,
    onSurface = UmtColors.TextPrimary,
    surfaceVariant = UmtColors.SurfaceHigh,
    onSurfaceVariant = UmtColors.TextSecondary,
    surfaceContainer = UmtColors.Surface,
    surfaceContainerLow = Color(0xFF0E1420),
    surfaceContainerHigh = UmtColors.SurfaceHigh,
    surfaceContainerHighest = UmtColors.SurfaceHighest,
    outline = UmtColors.Border,
    outlineVariant = UmtColors.Border,
    inverseSurface = UmtColors.TextPrimary,
    inverseOnSurface = UmtColors.Background,
)

@Composable
fun UniversalMt5Theme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    // The product is designed as a dark fintech interface; light theme maps to the same dark surfaces
    // with slightly lifted containers so it never renders as a washed-out default Material app.
    val scheme = if (darkTheme) DarkScheme else DarkScheme.copy(surfaceContainerHigh = UmtColors.SurfaceHighest)
    MaterialTheme(colorScheme = scheme, typography = UmtTypography, content = content)
}
