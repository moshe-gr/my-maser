package com.example.mymaser.gui.theme

import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color

internal val LightColors = lightColorScheme(
    primary = Color(0xFF00695C),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFB2DFDB),
    onPrimaryContainer = Color(0xFF00201C),
    inversePrimary = Color(0xFF4FD8C4),
    secondary = Color(0xFF3E635C),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFCFE9E3),
    onSecondaryContainer = Color(0xFF06201B),
    tertiary = Color(0xFF7A5900),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFFFDF9E),
    onTertiaryContainer = Color(0xFF261900),
    background = Color(0xFFEEF4F2),
    onBackground = Color(0xFF191C1C),
    surface = Color(0xFFFFFFFF),
    onSurface = Color(0xFF191C1C),
    surfaceVariant = Color(0xFFDAE5E2),
    onSurfaceVariant = Color(0xFF3F4947),
    surfaceTint = Color(0xFF00695C),
    inverseSurface = Color(0xFF2D3131),
    inverseOnSurface = Color(0xFFEFF1F0),
    outline = Color(0xFF6F7977),
    outlineVariant = Color(0xFFBEC9C6),
    surfaceBright = Color(0xFFFFFFFF),
    surfaceDim = Color(0xFFD3DBD9),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFF6FAF9),
    surfaceContainer = Color(0xFFE6EEEB),
    surfaceContainerHigh = Color(0xFFDFE8E5),
    surfaceContainerHighest = Color(0xFFD8E2DF)
)

internal val DarkColors = darkColorScheme(
    primary = Color(0xFF4FD8C4),
    onPrimary = Color(0xFF00382F),
    primaryContainer = Color(0xFF00504A),
    onPrimaryContainer = Color(0xFFA7F3E6),
    inversePrimary = Color(0xFF00695C),
    secondary = Color(0xFFA9CEC6),
    onSecondary = Color(0xFF12352F),
    secondaryContainer = Color(0xFF2A4C46),
    onSecondaryContainer = Color(0xFFCFE9E3),
    tertiary = Color(0xFFF0C048),
    onTertiary = Color(0xFF402D00),
    tertiaryContainer = Color(0xFF5C4300),
    onTertiaryContainer = Color(0xFFFFDF9E),
    background = Color(0xFF0C1211),
    onBackground = Color(0xFFE0E3E2),
    surface = Color(0xFF18201F),
    onSurface = Color(0xFFE0E3E2),
    surfaceVariant = Color(0xFF3F4947),
    onSurfaceVariant = Color(0xFFBEC9C6),
    surfaceTint = Color(0xFF4FD8C4),
    inverseSurface = Color(0xFFE0E3E2),
    inverseOnSurface = Color(0xFF2D3131),
    outline = Color(0xFF899391),
    outlineVariant = Color(0xFF3F4947),
    surfaceBright = Color(0xFF363A3A),
    surfaceDim = Color(0xFF0C1211),
    surfaceContainerLowest = Color(0xFF080D0C),
    surfaceContainerLow = Color(0xFF151C1B),
    surfaceContainer = Color(0xFF1C2524),
    surfaceContainerHigh = Color(0xFF26302E),
    surfaceContainerHighest = Color(0xFF313B39)
)

@Immutable
data class MaserColors(
    val income: Color,
    val incomeContainer: Color,
    val donation: Color,
    val donationContainer: Color,
    /** Bars drawn side by side, in shades that stay apart for color-blind readers. */
    val incomeMark: Color,
    val donationMark: Color,
    /** The filled part of a bar with a target. */
    val target: Color,
    /** The balance card, from its top corner to the opposite one. */
    val hero: Color,
    val heroEnd: Color,
    val onHero: Color,
    val heroAccent: Color,
    val heroTrack: Color
)

internal val LightMaserColors = MaserColors(
    income = Color(0xFF1B6E3C),
    incomeContainer = Color(0xFFD7F2DF),
    donation = Color(0xFF9C4221),
    donationContainer = Color(0xFFFFDBD0),
    incomeMark = Color(0xFF2A9D6A),
    donationMark = Color(0xFF9C4221),
    target = Color(0xFFA87400),
    hero = Color(0xFF00695C),
    heroEnd = Color(0xFF004D43),
    onHero = Color(0xFFFFFFFF),
    heroAccent = Color(0xFFFFD98A),
    heroTrack = Color(0xFF003A32)
)

internal val DarkMaserColors = MaserColors(
    income = Color(0xFF7BDB9C),
    incomeContainer = Color(0xFF0F3D22),
    donation = Color(0xFFFFB59E),
    donationContainer = Color(0xFF5C2410),
    incomeMark = Color(0xFF4DB383),
    donationMark = Color(0xFFC95F3C),
    target = Color(0xFFF0C048),
    hero = Color(0xFF00554B),
    heroEnd = Color(0xFF003831),
    onHero = Color(0xFFE6F7F3),
    heroAccent = Color(0xFFFFD98A),
    heroTrack = Color(0xFF002620)
)
