package io.github.ppigazzini.r47zen

import androidx.core.graphics.ColorUtils
import io.github.ppigazzini.r47zen.core.model.DEFAULT_LCD_THEME_STORAGE_VALUE
import io.github.ppigazzini.r47zen.core.model.LcdTheme
import io.github.ppigazzini.r47zen.core.model.ShellSettings
import io.github.ppigazzini.r47zen.render.LcdThemePolicy
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Locks unknown theme fallback to the default display theme and keeps every shipped normal and
 * inverse LCD palette above its declared contrast floor and WCAG's 4.5:1 at every value of the
 * luminance slider, measured with `WcagContrast`'s own formula, not the `ColorUtils` call the
 * policy uses; and holds the luminance the slider sets, the background's in the normal palette and
 * the text's in the inverse one, on the line between its two ends at every value, so a slider stuck
 * at one end in between fails.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "notnight")
class LcdThemePolicyTest {

    @Test
    fun normalizeStorageValue_fallsBackToDefaultTheme() {
        assertEquals(
            DEFAULT_LCD_THEME_STORAGE_VALUE,
            LcdTheme.normalizeStorageValue("paper_white"),
        )
    }

    // Every value the slider can take, not its ends and default only, measured
    // with WcagContrast's own formula rather than the ColorUtils call the
    // policy itself uses.
    @Test
    fun resolve_preservesReadableContrastAtEverySliderValue() {
        for (theme in LcdTheme.entries) {
            for (isNegative in listOf(false, true)) {
                for (luminance in SLIDER) {
                    val palette = LcdThemePolicy.resolve(theme.storageValue, luminance, isNegative)
                    val contrast = WcagContrast.ratio(palette.text, palette.background)

                    assertTrue(
                        "${theme.storageValue} negative=$isNegative at $luminance% contrast was $contrast",
                        contrast >= theme.minimumContrast,
                    )
                    // Independent of the enum, so lowering a theme's own floor
                    // cannot weaken this check with it.
                    assertTrue(
                        "${theme.storageValue} negative=$isNegative at $luminance% contrast $contrast is below WCAG AA",
                        contrast >= WcagContrast.SMALL_TEXT_MINIMUM,
                    )
                }
            }
        }
    }

    // The slider sets one luminance linearly between its two ends: the
    // background's in the normal palette, the text's in the negative one. A
    // value between the ends lands on the line between them, within what the
    // tone search and 8-bit color can reach.
    @Test
    fun resolve_tracksTheSliderLinearly_atEveryValue() {
        for (theme in LcdTheme.entries) {
            for (isNegative in listOf(false, true)) {
                val tracked = { luminance: Int ->
                    val palette = LcdThemePolicy.resolve(theme.storageValue, luminance, isNegative)
                    ColorUtils.calculateLuminance(if (isNegative) palette.text else palette.background)
                }
                val low = tracked(SLIDER.first)
                val high = tracked(SLIDER.last)
                for (luminance in SLIDER) {
                    val fraction = (luminance - SLIDER.first).toDouble() / (SLIDER.last - SLIDER.first)
                    val expected = low + (high - low) * fraction
                    val actual = tracked(luminance)
                    assertEquals(
                        "${theme.storageValue} negative=$isNegative at $luminance%",
                        expected,
                        actual,
                        LINEAR_TOLERANCE,
                    )
                }
            }
        }
    }

    @Test
    fun resolve_negativeModeKeepsBackgroundDarkerThanText() {
        for (theme in LcdTheme.entries) {
            val palette = LcdThemePolicy.resolve(
                theme.storageValue,
                ShellSettings.DEFAULT_LCD_LUMINANCE,
                true,
            )

            assertTrue(
                "${theme.storageValue} negative palette should keep text brighter than background",
                ColorUtils.calculateLuminance(palette.text) > ColorUtils.calculateLuminance(palette.background),
            )
        }
    }

    @Test
    fun resolve_lightModeChangesBackgroundLuminanceAcrossRange() {
        for (theme in LcdTheme.entries) {
            val minimumPalette = LcdThemePolicy.resolve(
                theme.storageValue,
                ShellSettings.MIN_LCD_LUMINANCE,
                false,
            )
            val maximumPalette = LcdThemePolicy.resolve(
                theme.storageValue,
                ShellSettings.MAX_LCD_LUMINANCE,
                false,
            )
            val luminanceDelta = abs(
                ColorUtils.calculateLuminance(maximumPalette.background) -
                    ColorUtils.calculateLuminance(minimumPalette.background),
            )

            assertTrue(
                "${theme.storageValue} background luminance delta was $luminanceDelta",
                luminanceDelta >= 0.5,
            )
            assertTrue(
                "${theme.storageValue} minimum palette should keep the background lighter than the text",
                ColorUtils.calculateLuminance(minimumPalette.background) >
                    ColorUtils.calculateLuminance(minimumPalette.text),
            )
        }
    }

    private companion object {
        val SLIDER =
            ShellSettings.MIN_LCD_LUMINANCE..ShellSettings.MAX_LCD_LUMINANCE
        // The tone search lands a luminance within this of its target in every
        // theme; amber's light background near the top lands farthest.
        const val LINEAR_TOLERANCE = 0.03
    }
}
