package io.github.ppigazzini.r47zen

import io.github.ppigazzini.r47zen.core.model.MainKeyDynamicMode
import io.github.ppigazzini.r47zen.core.model.MenuLabelMarkerStyle
import io.github.ppigazzini.r47zen.core.model.SettingsSource
import io.github.ppigazzini.r47zen.core.model.ShellSettings
import io.github.ppigazzini.r47zen.core.model.StoredFix
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

// ShellSettings.read is pure, so a map stands in for SharedPreferences. Robolectric
// runs it only because the LCD theme's table resolves colors when it loads.
//
// Nothing stored reads every default and stores only the LCD theme; values in range read as stored
// with no fix; a number out of range reads as its bound and an unknown choice as its default, each
// with the fix that stores it; a theme stored only under the `lcd_mode` key moves to `lcd_theme`,
// and an `lcd_mode` beside it is removed; each key has one descriptor.
@RunWith(RobolectricTestRunner::class)
class ShellSettingsTest {
    private class MapSource(private val stored: Map<String, Any>) : SettingsSource {
        override fun contains(name: String) = name in stored

        override fun getBoolean(name: String, fallback: Boolean) = stored[name] as? Boolean ?: fallback

        override fun getInt(name: String, fallback: Int) = stored[name] as? Int ?: fallback

        override fun getString(name: String, fallback: String?) = stored[name] as? String ?: fallback
    }

    private fun read(vararg stored: Pair<String, Any>) = ShellSettings.read(MapSource(stored.toMap()))

    private val main = ShellSettings

    @Test
    fun nothingStored_readsEveryDefault_andStoresOnlyTheTheme() {
        val read = read()

        assertEquals(
            ShellSettings(
                beeperEnabled = main.DEFAULT_BEEPER_ENABLED,
                beeperVolume = main.DEFAULT_BEEPER_VOLUME,
                fullscreenMode = main.DEFAULT_FULLSCREEN_MODE,
                keepScreenOn = main.DEFAULT_KEEP_SCREEN_ON,
                autoSaveMinimize = main.DEFAULT_AUTO_SAVE_MINIMIZE,
                forceCloseOnExit = main.DEFAULT_FORCE_CLOSE_ON_EXIT,
                lcdTheme = main.DEFAULT_LCD_THEME,
                lcdLuminance = main.DEFAULT_LCD_LUMINANCE,
                lcdNegative = main.DEFAULT_LCD_NEGATIVE,
                lcdGraphTouchEnabled = main.DEFAULT_LCD_GRAPH_TOUCH_ENABLED,
                developerPerformanceHudWindowMillis = main.DEFAULT_DEVELOPER_PERFORMANCE_HUD_WINDOW_MILLIS,
                showDeveloperPerformanceHud = main.DEFAULT_SHOW_DEVELOPER_PERFORMANCE_HUD,
                showTouchZones = main.DEFAULT_SHOW_TOUCH_ZONES,
                smoothLabels = main.DEFAULT_SMOOTH_LABELS,
                mainKeyDynamicMode = main.DEFAULT_MAIN_KEY_DYNAMIC_MODE,
                softkeyDynamicMode = main.DEFAULT_SOFTKEY_DYNAMIC_MODE,
                menuLabelMarkerStyle = main.DEFAULT_MENU_LABEL_MARKER_STYLE,
            ),
            read.value,
        )
        // The theme is stored on first read, so a later legacy value cannot win.
        assertEquals(
            listOf(
                StoredFix.Put(main.KEY_LCD_THEME, main.DEFAULT_LCD_THEME),
                StoredFix.Remove(ShellSettings.LEGACY_KEY_LCD_MODE),
            ),
            read.fixes,
        )
    }

    @Test
    fun valuesInRange_readAsStored_withNoFix() {
        val read = read(
            main.KEY_LCD_THEME to "amber",
            main.KEY_BEEPER_VOLUME to 55,
            main.KEY_LCD_LUMINANCE to 40,
            main.KEY_BEEPER_ENABLED to false,
            main.KEY_MAIN_KEY_DYNAMIC_MODE to MainKeyDynamicMode.VIRTUOSO.storageValue,
            main.KEY_MENU_LABEL_MARKER to MenuLabelMarkerStyle.TAB.storageValue,
        )

        assertEquals("amber", read.value.lcdTheme)
        assertEquals(55, read.value.beeperVolume)
        assertEquals(40, read.value.lcdLuminance)
        assertEquals(false, read.value.beeperEnabled)
        assertEquals(MainKeyDynamicMode.VIRTUOSO, read.value.mainKeyDynamicMode)
        assertEquals(MenuLabelMarkerStyle.TAB, read.value.menuLabelMarkerStyle)
        assertEquals(emptyList<StoredFix>(), read.fixes)
    }

    @Test
    fun numbersOutOfRange_readAsTheNearestBound_andAreStoredBack() {
        val read = read(
            main.KEY_LCD_THEME to main.DEFAULT_LCD_THEME,
            main.KEY_BEEPER_VOLUME to main.MAX_BEEPER_VOLUME + 1,
            main.KEY_LCD_LUMINANCE to main.MIN_LCD_LUMINANCE - 1,
            main.KEY_DEVELOPER_PERFORMANCE_HUD_WINDOW_MILLIS to main.MAX_DEVELOPER_PERFORMANCE_HUD_WINDOW_MILLIS + 1,
        )

        assertEquals(main.MAX_BEEPER_VOLUME, read.value.beeperVolume)
        assertEquals(main.MIN_LCD_LUMINANCE, read.value.lcdLuminance)
        assertEquals(main.MAX_DEVELOPER_PERFORMANCE_HUD_WINDOW_MILLIS, read.value.developerPerformanceHudWindowMillis)
        assertEquals(
            listOf(
                StoredFix.Put(main.KEY_BEEPER_VOLUME, main.MAX_BEEPER_VOLUME),
                StoredFix.Put(main.KEY_LCD_LUMINANCE, main.MIN_LCD_LUMINANCE),
                StoredFix.Put(
                    main.KEY_DEVELOPER_PERFORMANCE_HUD_WINDOW_MILLIS,
                    main.MAX_DEVELOPER_PERFORMANCE_HUD_WINDOW_MILLIS,
                ),
            ),
            read.fixes,
        )
    }

    @Test
    fun unknownChoices_readAsTheirDefault_andAreStoredBack() {
        val read = read(
            main.KEY_LCD_THEME to "neon",
            main.KEY_SOFTKEY_DYNAMIC_MODE to "sideways",
        )

        assertEquals(main.DEFAULT_LCD_THEME, read.value.lcdTheme)
        assertEquals(main.DEFAULT_SOFTKEY_DYNAMIC_MODE, read.value.softkeyDynamicMode)
        assertEquals(
            listOf(
                StoredFix.Put(main.KEY_LCD_THEME, main.DEFAULT_LCD_THEME),
                StoredFix.Remove(ShellSettings.LEGACY_KEY_LCD_MODE),
                StoredFix.Put(main.KEY_SOFTKEY_DYNAMIC_MODE, main.DEFAULT_SOFTKEY_DYNAMIC_MODE.storageValue),
            ),
            read.fixes,
        )
    }

    @Test
    fun aThemeStoredOnlyUnderTheLegacyKey_movesToTheThemeKey() {
        val read = read(ShellSettings.LEGACY_KEY_LCD_MODE to "vintage")

        assertEquals("vintage", read.value.lcdTheme)
        assertEquals(
            listOf(
                StoredFix.Put(main.KEY_LCD_THEME, "vintage"),
                StoredFix.Remove(ShellSettings.LEGACY_KEY_LCD_MODE),
            ),
            read.fixes,
        )
    }

    @Test
    fun aLegacyKeyBesideTheThemeKey_isRemoved_andTheThemeKeyWins() {
        val read = read(
            main.KEY_LCD_THEME to "blue",
            ShellSettings.LEGACY_KEY_LCD_MODE to "vintage",
        )

        assertEquals("blue", read.value.lcdTheme)
        assertEquals(
            listOf(StoredFix.Put(main.KEY_LCD_THEME, "blue"), StoredFix.Remove(ShellSettings.LEGACY_KEY_LCD_MODE)),
            read.fixes,
        )
    }

    @Test
    fun everySettingHasOneDescriptor() {
        assertEquals(ShellSettings.ALL.size, ShellSettings.ALL.map { it.key }.toSet().size)
    }
}
