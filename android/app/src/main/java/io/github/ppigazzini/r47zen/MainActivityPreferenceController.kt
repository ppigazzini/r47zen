package io.github.ppigazzini.r47zen

import android.content.SharedPreferences
import android.view.Window
import android.view.WindowManager
import androidx.core.content.edit

internal class MainActivityPreferenceController(
    private val preferences: SharedPreferences,
    private val window: Window,
    private val hapticFeedbackController: HapticFeedbackController,
    private val windowModeController: WindowModeController,
    private val syncAudioSettings: (Boolean, Int) -> Unit,
    private val applyLcdTheme: (String, Int, Boolean) -> Unit,
    private val applyLcdGraphTouchEnabled: (Boolean) -> Unit,
    private val applyShowTouchZones: (Boolean) -> Unit,
    private val applyShowDeveloperPerformanceHud: (Boolean) -> Unit,
    private val applyKeypadLabelModes: (MainKeyDynamicMode, SoftkeyDynamicMode) -> Unit,
    private val applyMenuLabelMarkerStyle: (MenuLabelMarkerStyle) -> Unit,
    private val applySmoothLabels: (Boolean) -> Unit,
) {
    companion object {
        const val DEFAULT_BEEPER_VOLUME = 20
        const val DEFAULT_BEEPER_ENABLED = true
        const val DEFAULT_FULLSCREEN_MODE = true
        const val DEFAULT_KEEP_SCREEN_ON = false
        const val DEFAULT_AUTO_SAVE_MINIMIZE = true
        const val DEFAULT_FORCE_CLOSE_ON_EXIT = false
        const val DEFAULT_SHOW_DEVELOPER_PERFORMANCE_HUD = false
        const val DEFAULT_SHOW_TOUCH_ZONES = false
        const val DEFAULT_SMOOTH_LABELS = true
        const val MIN_BEEPER_VOLUME = 0
        const val MAX_BEEPER_VOLUME = 100
        const val DEFAULT_LCD_NEGATIVE = LcdThemePolicy.DEFAULT_NEGATIVE
        const val DEFAULT_LCD_THEME = DEFAULT_LCD_THEME_STORAGE_VALUE
        const val DEFAULT_LCD_LUMINANCE = LcdThemePolicy.DEFAULT_LUMINANCE_PERCENT
        const val DEFAULT_LCD_GRAPH_TOUCH_ENABLED = true
        const val DEFAULT_DEVELOPER_PERFORMANCE_HUD_WINDOW_MILLIS = 500
        val DEFAULT_MAIN_KEY_DYNAMIC_MODE = MainKeyDynamicMode.DEFAULT
        const val MIN_DEVELOPER_PERFORMANCE_HUD_WINDOW_MILLIS = 100
        const val MIN_LCD_LUMINANCE = LcdThemePolicy.MIN_LUMINANCE_PERCENT
        const val MAX_DEVELOPER_PERFORMANCE_HUD_WINDOW_MILLIS = 1000
        const val MAX_LCD_LUMINANCE = LcdThemePolicy.MAX_LUMINANCE_PERCENT
        val DEFAULT_SOFTKEY_DYNAMIC_MODE = SoftkeyDynamicMode.DEFAULT
        val DEFAULT_MENU_LABEL_MARKER_STYLE = MenuLabelMarkerStyle.DEFAULT

        internal const val KEY_AUTO_SAVE_MINIMIZE = "auto_save_minimize"
        internal const val KEY_FORCE_CLOSE_ON_EXIT = "force_close_on_exit"
        internal const val KEY_BEEPER_ENABLED = "beeper_enabled"
        internal const val KEY_BEEPER_VOLUME = "beeper_volume"
        internal const val KEY_FULLSCREEN_MODE = "fullscreen_mode"
        internal const val KEY_LCD_NEGATIVE = "lcd_negative"
        internal const val KEY_LCD_GRAPH_TOUCH_ENABLED = "lcd_graph_touch_enabled"
        internal const val KEY_KEEP_SCREEN_ON = "keep_screen_on"
        internal const val KEY_LCD_THEME = "lcd_theme"
        internal const val KEY_LCD_LUMINANCE = "lcd_luminance"
        internal const val KEY_MAIN_KEY_DYNAMIC_MODE = "main_key_dynamic_mode"
        internal const val KEY_DEVELOPER_PERFORMANCE_HUD_WINDOW_MILLIS = "developer_performance_hud_window_millis"
        internal const val KEY_SHOW_DEVELOPER_PERFORMANCE_HUD = "show_developer_performance_hud"
        internal const val KEY_SHOW_TOUCH_ZONES = "show_touch_zones"
        internal const val KEY_SMOOTH_LABELS = "smooth_labels"
        internal const val KEY_SOFTKEY_DYNAMIC_MODE = "softkey_dynamic_mode"
        internal const val KEY_MENU_LABEL_MARKER = "menu_label_marker"
    }

    // Every setting the shell applies, read in one pass by ShellSettings.read;
    // the properties below are views of it.
    private var settings: ShellSettings = ShellSettings.read(EmptySettingsSource).value

    val beeperVolume get() = settings.beeperVolume
    val isBeeperEnabled get() = settings.beeperEnabled
    val lcdTheme get() = settings.lcdTheme
    val lcdLuminance get() = settings.lcdLuminance
    val isLcdNegative get() = settings.lcdNegative
    val isLcdGraphTouchEnabled get() = settings.lcdGraphTouchEnabled
    val developerPerformanceHudWindowMillis get() = settings.developerPerformanceHudWindowMillis
    val mainKeyDynamicMode get() = settings.mainKeyDynamicMode
    val showDeveloperPerformanceHud get() = settings.showDeveloperPerformanceHud
    val showTouchZones get() = settings.showTouchZones
    val softkeyDynamicMode get() = settings.softkeyDynamicMode
    val menuLabelMarkerStyle get() = settings.menuLabelMarkerStyle
    val smoothLabels get() = settings.smoothLabels

    fun applyInitialPreferences() {
        hapticFeedbackController.syncFromPreferences(preferences)
        settings = preferences.readShellSettings()

        applyKeepScreenOn(settings.keepScreenOn)
        windowModeController.applyFullscreenMode(settings.fullscreenMode)
        syncAudioSettings(settings.beeperEnabled, settings.beeperVolume)
        applyKeypadLabelModes(settings.mainKeyDynamicMode, settings.softkeyDynamicMode)
        applyMenuLabelMarkerStyle(settings.menuLabelMarkerStyle)
        applySmoothLabels(settings.smoothLabels)
        // Here, not in the deferred overlay pass: MainActivity runs this before
        // the overlay's first draw, so no frame shows the default palette under
        // another stored theme.
        applyLcdTheme(settings.lcdTheme, settings.lcdLuminance, settings.lcdNegative)
    }

    fun applyDeferredOverlayPreferences() {
        applyShowTouchZones(settings.showTouchZones)
        applyShowDeveloperPerformanceHud(settings.showDeveloperPerformanceHud)
        applyLcdGraphTouchEnabled(settings.lcdGraphTouchEnabled)
    }

    fun onPreferenceChanged(key: String): Boolean {
        if (hapticFeedbackController.onPreferenceChanged(preferences, key)) {
            return true
        }
        val effect = effectOf(key) ?: return false
        settings = preferences.readShellSettings()
        effect()
        return true
    }

    // What a change to KEY applies, from the settings read after it; null for a
    // key the controller does not apply.
    private fun effectOf(key: String): (() -> Unit)? = when (key) {
        KEY_BEEPER_VOLUME, KEY_BEEPER_ENABLED -> {
            { syncAudioSettings(settings.beeperEnabled, settings.beeperVolume) }
        }
        KEY_KEEP_SCREEN_ON -> {
            { applyKeepScreenOn(settings.keepScreenOn) }
        }
        KEY_LCD_THEME, ShellSettings.LEGACY_KEY_LCD_MODE, KEY_LCD_LUMINANCE, KEY_LCD_NEGATIVE -> {
            { applyLcdTheme(settings.lcdTheme, settings.lcdLuminance, settings.lcdNegative) }
        }
        KEY_LCD_GRAPH_TOUCH_ENABLED -> {
            { applyLcdGraphTouchEnabled(settings.lcdGraphTouchEnabled) }
        }
        // Read where the HUD draws; nothing to apply.
        KEY_DEVELOPER_PERFORMANCE_HUD_WINDOW_MILLIS -> {
            {}
        }
        KEY_SHOW_DEVELOPER_PERFORMANCE_HUD -> {
            { applyShowDeveloperPerformanceHud(settings.showDeveloperPerformanceHud) }
        }
        KEY_SHOW_TOUCH_ZONES -> {
            { applyShowTouchZones(settings.showTouchZones) }
        }
        KEY_FULLSCREEN_MODE -> {
            { windowModeController.applyFullscreenMode(settings.fullscreenMode) }
        }
        KEY_MAIN_KEY_DYNAMIC_MODE, KEY_SOFTKEY_DYNAMIC_MODE -> {
            { applyKeypadLabelModes(settings.mainKeyDynamicMode, settings.softkeyDynamicMode) }
        }
        KEY_MENU_LABEL_MARKER -> {
            { applyMenuLabelMarkerStyle(settings.menuLabelMarkerStyle) }
        }
        KEY_SMOOTH_LABELS -> {
            { applySmoothLabels(settings.smoothLabels) }
        }
        else -> null
    }

    private fun applyKeepScreenOn(enabled: Boolean) {
        if (enabled) {
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        } else {
            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }
}

// SharedPreferences as the source ShellSettings reads. The names avoid the
// key/default spelling a settings read takes, so this adapter is not one.
internal fun SharedPreferences.asSettingsSource(): SettingsSource = object : SettingsSource {
    override fun contains(name: String) = this@asSettingsSource.contains(name)

    override fun getBoolean(name: String, fallback: Boolean) = this@asSettingsSource.getBoolean(name, fallback)

    override fun getInt(name: String, fallback: Int) = this@asSettingsSource.getInt(name, fallback)

    override fun getString(name: String, fallback: String?) = this@asSettingsSource.getString(name, fallback)
}

// What SETTING reads now, with no fix stored: for a reader that only looks.
internal fun <T> Setting<T>.valueIn(preferences: SharedPreferences): T = read(preferences.asSettingsSource()).value

// Read every setting and store the fixes the read found, in one edit.
private fun SharedPreferences.readShellSettings(): ShellSettings {
    val read = ShellSettings.read(asSettingsSource())
    if (read.fixes.isNotEmpty()) {
        edit {
            read.fixes.forEach { fix ->
                when (fix) {
                    is StoredFix.Remove -> remove(fix.key)
                    is StoredFix.Put -> when (val value = fix.value) {
                        is Int -> putInt(fix.key, value)
                        is Boolean -> putBoolean(fix.key, value)
                        else -> putString(fix.key, value.toString())
                    }
                }
            }
        }
    }
    return read.value
}

// Nothing stored: the defaults, before the first read.
private object EmptySettingsSource : SettingsSource {
    override fun contains(name: String) = false

    override fun getBoolean(name: String, fallback: Boolean) = fallback

    override fun getInt(name: String, fallback: Int) = fallback

    override fun getString(name: String, fallback: String?) = fallback
}
