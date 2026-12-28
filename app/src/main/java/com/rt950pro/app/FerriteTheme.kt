package com.rt950pro.app

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

/**
 * FerriteFW-inspired visual identity (matching https://ferritefw.dev/ and Console):
 * clean dark technical aesthetic as default, optional high-contrast light theme.
 */
object FerriteColors {
    val DarkBg = Color(0xFF0A0E13)
    val DarkSurface = Color(0xFF121821)
    val DarkSurfaceVariant = Color(0xFF19222E)
    val DarkOutline = Color(0xFF283546)
    val DarkText = Color(0xFFEAF2F8)
    val DarkSub = Color(0xFF8FA3B8)

    val LightBg = Color(0xFFF3F6FA)
    val LightSurface = Color(0xFFFFFFFF)
    val LightSurfaceVariant = Color(0xFFE6ECF3)
    val LightOutline = Color(0xFFC2CDD9)
    val LightText = Color(0xFF101820)
    val LightSub = Color(0xFF4F5D6B)

    val Blue = Color(0xFF38BDF8)
    val BlueDark = Color(0xFF0284C7)
    val Amber = Color(0xFFF59E0B)
    val Green = Color(0xFF22C55E)
    val Red = Color(0xFFEF4444)
    val Violet = Color(0xFFA78BFA)
}

private val FerriteDarkScheme: ColorScheme = darkColorScheme(
    primary = FerriteColors.Blue,
    onPrimary = Color(0xFF061621),
    secondary = FerriteColors.Amber,
    onSecondary = Color(0xFF1D1200),
    tertiary = FerriteColors.Violet,
    background = FerriteColors.DarkBg,
    onBackground = FerriteColors.DarkText,
    surface = FerriteColors.DarkSurface,
    onSurface = FerriteColors.DarkText,
    surfaceVariant = FerriteColors.DarkSurfaceVariant,
    onSurfaceVariant = FerriteColors.DarkSub,
    outline = FerriteColors.DarkOutline,
    error = FerriteColors.Red,
    onError = Color.White,
)

private val FerriteLightScheme: ColorScheme = lightColorScheme(
    primary = FerriteColors.BlueDark,
    onPrimary = Color.White,
    secondary = Color(0xFFD97706),
    onSecondary = Color.White,
    tertiary = Color(0xFF6D28D9),
    background = FerriteColors.LightBg,
    onBackground = FerriteColors.LightText,
    surface = FerriteColors.LightSurface,
    onSurface = FerriteColors.LightText,
    surfaceVariant = FerriteColors.LightSurfaceVariant,
    onSurfaceVariant = FerriteColors.LightSub,
    outline = FerriteColors.LightOutline,
    error = Color(0xFFDC2626),
    onError = Color.White,
)

@Composable
fun FerriteTheme(
    themeMode: AppThemeMode,
    content: @Composable () -> Unit,
) {
    MaterialTheme(
        colorScheme = if (themeMode == AppThemeMode.LIGHT) FerriteLightScheme else FerriteDarkScheme,
        content = content,
    )
}
