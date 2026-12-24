package com.example.mymaser.gui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import org.junit.Assert.assertTrue
import org.junit.Test

/** WCAG AA contrast: 4.5 for text, 3 for bars and icons. */
private const val TEXT = 4.5f
private const val GRAPHIC = 3f

class ThemeContrastTest {

    @Test
    fun `light theme is readable`() = check(LightColors, LightMaserColors)

    @Test
    fun `dark theme is readable`() = check(DarkColors, DarkMaserColors)

    private fun check(scheme: ColorScheme, maser: MaserColors) {
        with(scheme) {
            readable("onPrimary", onPrimary, primary)
            readable("onPrimaryContainer", onPrimaryContainer, primaryContainer)
            readable("onSecondary", onSecondary, secondary)
            readable("onSecondaryContainer", onSecondaryContainer, secondaryContainer)
            readable("onTertiary", onTertiary, tertiary)
            readable("onTertiaryContainer", onTertiaryContainer, tertiaryContainer)
            val grounds = listOf(
                background,
                surface,
                surfaceContainerLow,
                surfaceContainer,
                surfaceContainerHigh
            )
            grounds.forEach { ground ->
                readable("onSurface", onSurface, ground)
                readable("onSurfaceVariant", onSurfaceVariant, ground)
                readable("primary", primary, ground)
                readable("error", error, ground)
                readable("income", maser.income, ground)
                readable("donation", maser.donation, ground)
            }
        }
        with(maser) {
            readable("income badge", income, incomeContainer)
            readable("donation badge", donation, donationContainer)
            listOf(hero, heroEnd).forEach {
                readable("onHero", onHero, it)
                readable("heroAccent", heroAccent, it)
            }
            visible("hero bar", heroAccent, heroTrack)
            visible("target bar", target, scheme.surfaceContainerLow)
            visible("target bar on its track", target, scheme.surfaceContainerHighest)
            visible("income bar", incomeMark, scheme.surfaceContainerLow)
            visible("donation bar", donationMark, scheme.surfaceContainerLow)
        }
    }

    private fun readable(name: String, text: Color, ground: Color) =
        assertContrast(name, text, ground, TEXT)

    private fun visible(name: String, mark: Color, ground: Color) =
        assertContrast(name, mark, ground, GRAPHIC)

    private fun assertContrast(name: String, front: Color, back: Color, minimum: Float) {
        val lighter = maxOf(front.luminance(), back.luminance())
        val darker = minOf(front.luminance(), back.luminance())
        val ratio = (lighter + 0.05f) / (darker + 0.05f)
        assertTrue("$name is $ratio, below $minimum", ratio >= minimum)
    }
}
