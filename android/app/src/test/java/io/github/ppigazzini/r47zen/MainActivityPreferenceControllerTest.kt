package io.github.ppigazzini.r47zen

import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.appcompat.app.AppCompatActivity
import androidx.test.core.app.ApplicationProvider
import io.github.ppigazzini.r47zen.core.model.AppPreferences
import io.github.ppigazzini.r47zen.core.model.LcdTheme
import io.github.ppigazzini.r47zen.core.model.MenuLabelMarkerStyle
import io.github.ppigazzini.r47zen.core.model.ShellSettings
import io.github.ppigazzini.r47zen.shell.HapticFeedbackController
import io.github.ppigazzini.r47zen.shell.MainActivityPreferenceController
import io.github.ppigazzini.r47zen.shell.WindowModeController
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Locks persisted `beeper_volume` normalization against the XML-declared `0..100` range, plus
 * `lcd_theme` fallback to the supported display-theme set, legacy `lcd_mode` migration,
 * `lcd_luminance` clamp to `MIN_LCD_LUMINANCE..MAX_LCD_LUMINANCE`, `lcd_negative` dispatch,
 * `show_developer_performance_hud` dispatch, `menu_label_marker` normalization of an unknown value
 * to the default and its dispatch, `smooth_labels` dispatch, and deferred overlay apply and
 * preference-change dispatch.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "notnight")
class MainActivityPreferenceControllerTest {

    private val context = ApplicationProvider.getApplicationContext<Context>()

    @Before
    fun clearPreferencesBeforeTest() {
        context.getSharedPreferences(AppPreferences.NAME, Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()
    }

    @After
    fun clearPreferencesAfterTest() {
        context.getSharedPreferences(AppPreferences.NAME, Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()
    }

    @Test
    fun applyInitialPreferences_clampsBeeperVolumeBeforeAudioDispatch() {
        val preferences = context.getSharedPreferences(AppPreferences.NAME, Context.MODE_PRIVATE)
        preferences.edit()
            .putInt("beeper_volume", 999)
            .commit()

        val controllerState = buildController(preferences)

        controllerState.controller.applyInitialPreferences()

        assertEquals(100, controllerState.controller.beeperVolume)
        assertEquals(100, preferences.getInt("beeper_volume", -1))
        assertEquals(listOf(true to 100), controllerState.audioSettingsCalls)
    }

    @Test
    fun onPreferenceChanged_clampsNegativeBeeperVolumeAndDispatchesNormalizedAudioState() {
        val preferences = context.getSharedPreferences(AppPreferences.NAME, Context.MODE_PRIVATE)
        val controllerState = buildController(preferences)

        controllerState.controller.applyInitialPreferences()
        controllerState.audioSettingsCalls.clear()

        preferences.edit()
            .putInt("beeper_volume", -4)
            .commit()

        assertTrue(controllerState.controller.onPreferenceChanged("beeper_volume"))

        assertEquals(0, controllerState.controller.beeperVolume)
        assertEquals(0, preferences.getInt("beeper_volume", -1))
        assertEquals(listOf(true to 0), controllerState.audioSettingsCalls)
    }

    @Test
    fun applyInitialPreferences_appliesTheStoredLcdTheme_beforeTheDeferredOverlayPass() {
        // MainActivity runs the initial pass in onCreate and posts the deferred
        // one, which runs after the overlay's first draw: a palette applied only
        // there leaves that first frame in the default palette.
        val preferences = context.getSharedPreferences(AppPreferences.NAME, Context.MODE_PRIVATE)
        preferences.edit()
            .putString("lcd_theme", LcdTheme.VINTAGE.storageValue)
            .putInt("lcd_luminance", 60)
            .putBoolean("lcd_negative", true)
            .commit()

        val controllerState = buildController(preferences)

        controllerState.controller.applyInitialPreferences()
        assertEquals(
            listOf(LcdThemeCall(LcdTheme.VINTAGE.storageValue, 60, true)),
            controllerState.lcdThemeCalls,
        )

        controllerState.controller.applyDeferredOverlayPreferences()
        assertEquals(
            "the deferred pass must not apply the palette a second time",
            1,
            controllerState.lcdThemeCalls.size,
        )
    }

    @Test
    fun applyInitialPreferences_normalizesUnknownLcdThemeBeforeDeferredOverlayDispatch() {
        val preferences = context.getSharedPreferences(AppPreferences.NAME, Context.MODE_PRIVATE)
        preferences.edit()
            .putString("lcd_theme", "unknown")
            .commit()

        val controllerState = buildController(preferences)

        controllerState.controller.applyInitialPreferences()
        controllerState.controller.applyDeferredOverlayPreferences()

        assertEquals(ShellSettings.DEFAULT_LCD_THEME, controllerState.controller.lcdTheme)
        assertEquals(
            ShellSettings.DEFAULT_LCD_THEME,
            preferences.getString("lcd_theme", null),
        )
        assertEquals(
            listOf(
                LcdThemeCall(
                    ShellSettings.DEFAULT_LCD_THEME,
                    ShellSettings.DEFAULT_LCD_LUMINANCE,
                    ShellSettings.DEFAULT_LCD_NEGATIVE,
                ),
            ),
            controllerState.lcdThemeCalls,
        )
    }

    @Test
    fun onPreferenceChanged_normalizesUnknownLcdThemeAndDispatchesDefaultTheme() {
        val preferences = context.getSharedPreferences(AppPreferences.NAME, Context.MODE_PRIVATE)
        val controllerState = buildController(preferences)

        controllerState.controller.applyInitialPreferences()
        controllerState.lcdThemeCalls.clear()

        preferences.edit()
            .putString("lcd_theme", "retro_blue")
            .commit()

        assertTrue(controllerState.controller.onPreferenceChanged("lcd_theme"))

        assertEquals(ShellSettings.DEFAULT_LCD_THEME, controllerState.controller.lcdTheme)
        assertEquals(
            ShellSettings.DEFAULT_LCD_THEME,
            preferences.getString("lcd_theme", null),
        )
        assertEquals(
            listOf(
                LcdThemeCall(
                    ShellSettings.DEFAULT_LCD_THEME,
                    ShellSettings.DEFAULT_LCD_LUMINANCE,
                    ShellSettings.DEFAULT_LCD_NEGATIVE,
                ),
            ),
            controllerState.lcdThemeCalls,
        )
    }

    @Test
    fun applyInitialPreferences_clampsLowLcdLuminanceAndDispatchesNormalizedValue() {
        val preferences = context.getSharedPreferences(AppPreferences.NAME, Context.MODE_PRIVATE)
        preferences.edit()
            .putInt("lcd_luminance", -10)
            .commit()

        val controllerState = buildController(preferences)

        controllerState.controller.applyInitialPreferences()
        controllerState.controller.applyDeferredOverlayPreferences()

        assertEquals(ShellSettings.MIN_LCD_LUMINANCE, controllerState.controller.lcdLuminance)
        assertEquals(
            ShellSettings.MIN_LCD_LUMINANCE,
            preferences.getInt("lcd_luminance", -1),
        )
        assertEquals(
            listOf(
                LcdThemeCall(
                    ShellSettings.DEFAULT_LCD_THEME,
                    ShellSettings.MIN_LCD_LUMINANCE,
                    ShellSettings.DEFAULT_LCD_NEGATIVE,
                ),
            ),
            controllerState.lcdThemeCalls,
        )
    }

    @Test
    fun onPreferenceChanged_dispatchesNegativeLcdState() {
        val preferences = context.getSharedPreferences(AppPreferences.NAME, Context.MODE_PRIVATE)
        val controllerState = buildController(preferences)

        controllerState.controller.applyInitialPreferences()
        controllerState.lcdThemeCalls.clear()

        preferences.edit()
            .putBoolean("lcd_negative", true)
            .commit()

        assertTrue(controllerState.controller.onPreferenceChanged("lcd_negative"))

        assertEquals(true, controllerState.controller.isLcdNegative)
        assertEquals(
            listOf(
                LcdThemeCall(
                    ShellSettings.DEFAULT_LCD_THEME,
                    ShellSettings.DEFAULT_LCD_LUMINANCE,
                    true,
                ),
            ),
            controllerState.lcdThemeCalls,
        )
    }

    @Test
    fun applyInitialPreferences_migratesLegacyLcdModeKeyToLcdTheme() {
        val preferences = context.getSharedPreferences(AppPreferences.NAME, Context.MODE_PRIVATE)
        preferences.edit()
            .putString("lcd_mode", "amber")
            .commit()

        val controllerState = buildController(preferences)

        controllerState.controller.applyInitialPreferences()

        assertEquals("amber", controllerState.controller.lcdTheme)
        assertEquals("amber", preferences.getString("lcd_theme", null))
        assertEquals(false, preferences.contains("lcd_mode"))
    }

    @Test
    fun applyDeferredOverlayPreferences_dispatchesDeveloperPerformanceHudPreference() {
        val preferences = context.getSharedPreferences(AppPreferences.NAME, Context.MODE_PRIVATE)
        preferences.edit()
            .putBoolean("show_developer_performance_hud", true)
            .commit()

        val controllerState = buildController(preferences)

        controllerState.controller.applyInitialPreferences()
        controllerState.controller.applyDeferredOverlayPreferences()

        assertEquals(true, controllerState.controller.showDeveloperPerformanceHud)
        assertEquals(listOf(true), controllerState.developerPerformanceHudCalls)
    }

    @Test
    fun onPreferenceChanged_dispatchesDeveloperPerformanceHudPreference() {
        val preferences = context.getSharedPreferences(AppPreferences.NAME, Context.MODE_PRIVATE)
        val controllerState = buildController(preferences)

        controllerState.controller.applyInitialPreferences()
        controllerState.controller.applyDeferredOverlayPreferences()
        controllerState.developerPerformanceHudCalls.clear()

        preferences.edit()
            .putBoolean("show_developer_performance_hud", true)
            .commit()

        assertTrue(controllerState.controller.onPreferenceChanged("show_developer_performance_hud"))

        assertEquals(true, controllerState.controller.showDeveloperPerformanceHud)
        assertEquals(listOf(true), controllerState.developerPerformanceHudCalls)
    }

    @Test
    fun applyInitialPreferences_clampsDeveloperPerformanceHudWindowMillis() {
        val preferences = context.getSharedPreferences(AppPreferences.NAME, Context.MODE_PRIVATE)
        preferences.edit()
            .putInt("developer_performance_hud_window_millis", 50)
            .commit()

        val controllerState = buildController(preferences)

        controllerState.controller.applyInitialPreferences()

        assertEquals(
            ShellSettings.MIN_DEVELOPER_PERFORMANCE_HUD_WINDOW_MILLIS,
            controllerState.controller.developerPerformanceHudWindowMillis,
        )
        assertEquals(
            ShellSettings.MIN_DEVELOPER_PERFORMANCE_HUD_WINDOW_MILLIS,
            preferences.getInt("developer_performance_hud_window_millis", -1),
        )
    }

    @Test
    fun onPreferenceChanged_clampsDeveloperPerformanceHudWindowMillis() {
        val preferences = context.getSharedPreferences(AppPreferences.NAME, Context.MODE_PRIVATE)
        val controllerState = buildController(preferences)

        controllerState.controller.applyInitialPreferences()

        preferences.edit()
            .putInt("developer_performance_hud_window_millis", 9_999)
            .commit()

        assertTrue(controllerState.controller.onPreferenceChanged("developer_performance_hud_window_millis"))

        assertEquals(
            ShellSettings.MAX_DEVELOPER_PERFORMANCE_HUD_WINDOW_MILLIS,
            controllerState.controller.developerPerformanceHudWindowMillis,
        )
        assertEquals(
            ShellSettings.MAX_DEVELOPER_PERFORMANCE_HUD_WINDOW_MILLIS,
            preferences.getInt("developer_performance_hud_window_millis", -1),
        )
    }

    @Test
    fun applyDeferredOverlayPreferences_dispatchesLcdGraphTouchPreference() {
        val preferences = context.getSharedPreferences(AppPreferences.NAME, Context.MODE_PRIVATE)
        preferences.edit()
            .putBoolean("lcd_graph_touch_enabled", false)
            .commit()

        val controllerState = buildController(preferences)

        controllerState.controller.applyInitialPreferences()
        controllerState.controller.applyDeferredOverlayPreferences()

        assertEquals(false, controllerState.controller.isLcdGraphTouchEnabled)
        assertEquals(listOf(false), controllerState.lcdGraphTouchEnabledCalls)
    }

    @Test
    fun onPreferenceChanged_dispatchesLcdGraphTouchPreference() {
        val preferences = context.getSharedPreferences(AppPreferences.NAME, Context.MODE_PRIVATE)
        val controllerState = buildController(preferences)

        controllerState.controller.applyInitialPreferences()
        controllerState.controller.applyDeferredOverlayPreferences()
        controllerState.lcdGraphTouchEnabledCalls.clear()

        preferences.edit()
            .putBoolean("lcd_graph_touch_enabled", false)
            .commit()

        assertTrue(controllerState.controller.onPreferenceChanged("lcd_graph_touch_enabled"))

        assertEquals(false, controllerState.controller.isLcdGraphTouchEnabled)
        assertEquals(listOf(false), controllerState.lcdGraphTouchEnabledCalls)
    }

    @Test
    fun applyInitialPreferences_normalizesAnUnknownMenuLabelMarkerAndDispatchesTheDefault() {
        val preferences = context.getSharedPreferences(AppPreferences.NAME, Context.MODE_PRIVATE)
        preferences.edit().clear().putString("menu_label_marker", "dotted").commit()
        val controllerState = buildController(preferences)

        controllerState.controller.applyInitialPreferences()

        assertEquals(MenuLabelMarkerStyle.DEFAULT, controllerState.controller.menuLabelMarkerStyle)
        assertEquals(MenuLabelMarkerStyle.DEFAULT.storageValue, preferences.getString("menu_label_marker", null))
        assertEquals(listOf(MenuLabelMarkerStyle.DEFAULT), controllerState.menuLabelMarkerStyleCalls)
    }

    @Test
    fun onPreferenceChanged_dispatchesTheMenuLabelMarker() {
        val preferences = context.getSharedPreferences(AppPreferences.NAME, Context.MODE_PRIVATE)
        preferences.edit().clear().commit()
        val controllerState = buildController(preferences)
        controllerState.controller.applyInitialPreferences()
        controllerState.menuLabelMarkerStyleCalls.clear()

        preferences.edit().putString("menu_label_marker", "reverse").commit()

        assertTrue(controllerState.controller.onPreferenceChanged("menu_label_marker"))
        assertEquals(MenuLabelMarkerStyle.REVERSE, controllerState.controller.menuLabelMarkerStyle)
        assertEquals(listOf(MenuLabelMarkerStyle.REVERSE), controllerState.menuLabelMarkerStyleCalls)
    }

    @Test
    fun applyInitialPreferences_appliesSmoothLabels_atItsDefault() {
        val preferences = context.getSharedPreferences(AppPreferences.NAME, Context.MODE_PRIVATE)
        val controllerState = buildController(preferences)

        controllerState.controller.applyInitialPreferences()

        assertEquals(listOf(true), controllerState.smoothLabelsCalls)
    }

    @Test
    fun smoothLabelsChange_reachesItsOwner() {
        val preferences = context.getSharedPreferences(AppPreferences.NAME, Context.MODE_PRIVATE)
        val controllerState = buildController(preferences)
        controllerState.controller.applyInitialPreferences()
        controllerState.smoothLabelsCalls.clear()

        preferences.edit()
            .putBoolean(ShellSettings.KEY_SMOOTH_LABELS, false)
            .commit()

        val controller = controllerState.controller
        assertTrue(controller.onPreferenceChanged(ShellSettings.KEY_SMOOTH_LABELS))
        assertEquals(listOf(false), controllerState.smoothLabelsCalls)
        assertEquals(false, controller.smoothLabels)
    }

    private fun buildController(preferences: android.content.SharedPreferences): ControllerState {
        val activity = Robolectric.buildActivity(PreferenceControllerActivity::class.java)
            .setup()
            .get()
        val audioSettingsCalls = mutableListOf<Pair<Boolean, Int>>()
        val developerPerformanceHudCalls = mutableListOf<Boolean>()
        val lcdGraphTouchEnabledCalls = mutableListOf<Boolean>()
        val lcdThemeCalls = mutableListOf<LcdThemeCall>()
        val menuLabelMarkerStyleCalls = mutableListOf<MenuLabelMarkerStyle>()
        val smoothLabelsCalls = mutableListOf<Boolean>()

        val controller = MainActivityPreferenceController(
            preferences = preferences,
            window = activity.window,
            hapticFeedbackController = HapticFeedbackController(activity),
            windowModeController = WindowModeController(
                activity = activity,
                mainHandler = Handler(Looper.getMainLooper()),
                onPiPModeChanged = {},
            ),
            syncAudioSettings = { enabled, volume -> audioSettingsCalls += enabled to volume },
            applyLcdTheme = { theme, luminance, isNegative ->
                lcdThemeCalls += LcdThemeCall(theme, luminance, isNegative)
            },
            applyLcdGraphTouchEnabled = { enabled ->
                lcdGraphTouchEnabledCalls += enabled
            },
            applyShowTouchZones = {},
            applyShowDeveloperPerformanceHud = { enabled ->
                developerPerformanceHudCalls += enabled
            },
            applyKeypadLabelModes = { _, _ -> },
            applyMenuLabelMarkerStyle = { style -> menuLabelMarkerStyleCalls += style },
            applySmoothLabels = { enabled -> smoothLabelsCalls += enabled },
        )

        return ControllerState(
            controller = controller,
            audioSettingsCalls = audioSettingsCalls,
            developerPerformanceHudCalls = developerPerformanceHudCalls,
            lcdGraphTouchEnabledCalls = lcdGraphTouchEnabledCalls,
            lcdThemeCalls = lcdThemeCalls,
            menuLabelMarkerStyleCalls = menuLabelMarkerStyleCalls,
            smoothLabelsCalls = smoothLabelsCalls,
        )
    }

    private data class ControllerState(
        val controller: MainActivityPreferenceController,
        val audioSettingsCalls: MutableList<Pair<Boolean, Int>>,
        val developerPerformanceHudCalls: MutableList<Boolean>,
        val lcdGraphTouchEnabledCalls: MutableList<Boolean>,
        val lcdThemeCalls: MutableList<LcdThemeCall>,
        val menuLabelMarkerStyleCalls: MutableList<MenuLabelMarkerStyle>,
        val smoothLabelsCalls: MutableList<Boolean>,
    )

    private data class LcdThemeCall(
        val theme: String,
        val luminance: Int,
        val isNegative: Boolean,
    )

    private class PreferenceControllerActivity : AppCompatActivity()
}
