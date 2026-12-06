package io.github.ppigazzini.r47zen.shell

import android.content.SharedPreferences
import android.view.Window
import android.view.WindowManager
import androidx.core.content.edit
import io.github.ppigazzini.r47zen.core.model.MainKeyDynamicMode
import io.github.ppigazzini.r47zen.core.model.MenuLabelMarkerStyle
import io.github.ppigazzini.r47zen.core.model.Setting
import io.github.ppigazzini.r47zen.core.model.SettingsSource
import io.github.ppigazzini.r47zen.core.model.ShellSettings
import io.github.ppigazzini.r47zen.core.model.SoftkeyDynamicMode
import io.github.ppigazzini.r47zen.core.model.StoredFix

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
        ShellSettings.KEY_BEEPER_VOLUME, ShellSettings.KEY_BEEPER_ENABLED -> {
            { syncAudioSettings(settings.beeperEnabled, settings.beeperVolume) }
        }
        ShellSettings.KEY_KEEP_SCREEN_ON -> {
            { applyKeepScreenOn(settings.keepScreenOn) }
        }
        ShellSettings.KEY_LCD_THEME,
        ShellSettings.LEGACY_KEY_LCD_MODE,
        ShellSettings.KEY_LCD_LUMINANCE,
        ShellSettings.KEY_LCD_NEGATIVE,
        -> {
            { applyLcdTheme(settings.lcdTheme, settings.lcdLuminance, settings.lcdNegative) }
        }
        ShellSettings.KEY_LCD_GRAPH_TOUCH_ENABLED -> {
            { applyLcdGraphTouchEnabled(settings.lcdGraphTouchEnabled) }
        }
        // Read where the HUD draws; nothing to apply.
        ShellSettings.KEY_DEVELOPER_PERFORMANCE_HUD_WINDOW_MILLIS -> {
            {}
        }
        ShellSettings.KEY_SHOW_DEVELOPER_PERFORMANCE_HUD -> {
            { applyShowDeveloperPerformanceHud(settings.showDeveloperPerformanceHud) }
        }
        ShellSettings.KEY_SHOW_TOUCH_ZONES -> {
            { applyShowTouchZones(settings.showTouchZones) }
        }
        ShellSettings.KEY_FULLSCREEN_MODE -> {
            { windowModeController.applyFullscreenMode(settings.fullscreenMode) }
        }
        ShellSettings.KEY_MAIN_KEY_DYNAMIC_MODE, ShellSettings.KEY_SOFTKEY_DYNAMIC_MODE -> {
            { applyKeypadLabelModes(settings.mainKeyDynamicMode, settings.softkeyDynamicMode) }
        }
        ShellSettings.KEY_MENU_LABEL_MARKER -> {
            { applyMenuLabelMarkerStyle(settings.menuLabelMarkerStyle) }
        }
        ShellSettings.KEY_SMOOTH_LABELS -> {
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
