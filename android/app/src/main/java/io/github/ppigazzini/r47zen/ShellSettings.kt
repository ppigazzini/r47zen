package io.github.ppigazzini.r47zen

// The stored settings the shell applies, read by one pure function from one
// descriptor per key. Reading is pure: a value outside what a setting allows
// reads as the value the shell applies, and the read returns the fix that
// stores it back, so Settings shows what the shell does. The shell stores the
// fixes; this file names no Android type, so a test reads a map.
//
// The haptic settings are HapticFeedbackController's: whether the Android
// default applies depends on the stored strength, so it reads them together.

// The slice of SharedPreferences a reader needs.
internal interface SettingsSource {
    fun contains(name: String): Boolean

    fun getBoolean(name: String, fallback: Boolean): Boolean

    fun getInt(name: String, fallback: Int): Int

    fun getString(name: String, fallback: String?): String?
}

// A change to the stored settings that brings them in line with what was read.
internal sealed interface StoredFix {
    val key: String

    data class Put(override val key: String, val value: Any) : StoredFix

    data class Remove(override val key: String) : StoredFix
}

// What a read gives: the value, and the fixes to store.
internal data class SettingRead<out T>(val value: T, val fixes: List<StoredFix> = emptyList())

// One stored setting: its key, the value it reads as while nothing is stored,
// and that default as root_preferences.xml writes it.
internal sealed class Setting<T>(val key: String, val default: T) {
    abstract val storageDefault: Any

    abstract fun read(source: SettingsSource): SettingRead<T>
}

internal class BooleanSetting(key: String, default: Boolean) : Setting<Boolean>(key, default) {
    override val storageDefault: Any get() = default

    override fun read(source: SettingsSource) = SettingRead(source.getBoolean(key, default))
}

// A stored number outside the range reads as its nearest bound.
internal class IntSetting(
    key: String,
    default: Int,
    private val range: IntRange,
) : Setting<Int>(key, default) {
    override val storageDefault: Any get() = default

    override fun read(source: SettingsSource): SettingRead<Int> {
        val stored = source.getInt(key, default)
        val value = stored.coerceIn(range)
        return SettingRead(value, if (value == stored) emptyList() else listOf(StoredFix.Put(key, value)))
    }
}

// A stored string no choice has reads as the parse's fallback. With a legacy
// key, a value stored only there is read from it and moved to the key.
internal class ChoiceSetting<T>(
    key: String,
    default: T,
    private val parse: (String?) -> T,
    private val storageValue: (T) -> String,
    private val legacyKey: String? = null,
) : Setting<T>(key, default) {
    override val storageDefault: Any get() = storageValue(default)

    override fun read(source: SettingsSource): SettingRead<T> {
        val from = if (legacyKey != null && !source.contains(key)) legacyKey else key
        val stored = source.getString(from, storageValue(default))
        val value = parse(stored)
        val canonical = storageValue(value)
        val stale = from != key || stored != canonical || (legacyKey != null && source.contains(legacyKey))
        if (!stale) {
            return SettingRead(value)
        }
        return SettingRead(value, listOfNotNull(StoredFix.Put(key, canonical), legacyKey?.let(StoredFix::Remove)))
    }
}

internal data class ShellSettings(
    val beeperEnabled: Boolean,
    val beeperVolume: Int,
    val fullscreenMode: Boolean,
    val keepScreenOn: Boolean,
    val autoSaveMinimize: Boolean,
    val forceCloseOnExit: Boolean,
    val lcdTheme: String,
    val lcdLuminance: Int,
    val lcdNegative: Boolean,
    val lcdGraphTouchEnabled: Boolean,
    val developerPerformanceHudWindowMillis: Int,
    val showDeveloperPerformanceHud: Boolean,
    val showTouchZones: Boolean,
    val smoothLabels: Boolean,
    val mainKeyDynamicMode: MainKeyDynamicMode,
    val softkeyDynamicMode: SoftkeyDynamicMode,
    val menuLabelMarkerStyle: MenuLabelMarkerStyle,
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

        // The key the LCD theme was stored under before; a change to it is a
        // change to the theme.
        const val LEGACY_KEY_LCD_MODE = "lcd_mode"

        val BEEPER_ENABLED = BooleanSetting(
            KEY_BEEPER_ENABLED,
            DEFAULT_BEEPER_ENABLED,
        )
        val BEEPER_VOLUME = IntSetting(
            KEY_BEEPER_VOLUME,
            DEFAULT_BEEPER_VOLUME,
            MIN_BEEPER_VOLUME..MAX_BEEPER_VOLUME,
        )
        val FULLSCREEN_MODE = BooleanSetting(
            KEY_FULLSCREEN_MODE,
            DEFAULT_FULLSCREEN_MODE,
        )
        val KEEP_SCREEN_ON = BooleanSetting(
            KEY_KEEP_SCREEN_ON,
            DEFAULT_KEEP_SCREEN_ON,
        )
        val AUTO_SAVE_MINIMIZE = BooleanSetting(
            KEY_AUTO_SAVE_MINIMIZE,
            DEFAULT_AUTO_SAVE_MINIMIZE,
        )
        val FORCE_CLOSE_ON_EXIT = BooleanSetting(
            KEY_FORCE_CLOSE_ON_EXIT,
            DEFAULT_FORCE_CLOSE_ON_EXIT,
        )

        // The parse is a lambda, so reading the descriptor list does not load the
        // theme table and its colors.
        val LCD_THEME = ChoiceSetting(
            KEY_LCD_THEME,
            DEFAULT_LCD_THEME,
            parse = { LcdThemePolicy.normalizeStorageValue(it) },
            storageValue = { it },
            legacyKey = LEGACY_KEY_LCD_MODE,
        )
        val LCD_LUMINANCE = IntSetting(
            KEY_LCD_LUMINANCE,
            DEFAULT_LCD_LUMINANCE,
            MIN_LCD_LUMINANCE..MAX_LCD_LUMINANCE,
        )
        val LCD_NEGATIVE = BooleanSetting(
            KEY_LCD_NEGATIVE,
            DEFAULT_LCD_NEGATIVE,
        )
        val LCD_GRAPH_TOUCH_ENABLED = BooleanSetting(
            KEY_LCD_GRAPH_TOUCH_ENABLED,
            DEFAULT_LCD_GRAPH_TOUCH_ENABLED,
        )
        val DEVELOPER_PERFORMANCE_HUD_WINDOW_MILLIS = IntSetting(
            KEY_DEVELOPER_PERFORMANCE_HUD_WINDOW_MILLIS,
            DEFAULT_DEVELOPER_PERFORMANCE_HUD_WINDOW_MILLIS,
            MIN_DEVELOPER_PERFORMANCE_HUD_WINDOW_MILLIS..
                MAX_DEVELOPER_PERFORMANCE_HUD_WINDOW_MILLIS,
        )
        val SHOW_DEVELOPER_PERFORMANCE_HUD = BooleanSetting(
            KEY_SHOW_DEVELOPER_PERFORMANCE_HUD,
            DEFAULT_SHOW_DEVELOPER_PERFORMANCE_HUD,
        )
        val SHOW_TOUCH_ZONES = BooleanSetting(
            KEY_SHOW_TOUCH_ZONES,
            DEFAULT_SHOW_TOUCH_ZONES,
        )
        val SMOOTH_LABELS = BooleanSetting(
            KEY_SMOOTH_LABELS,
            DEFAULT_SMOOTH_LABELS,
        )
        val MAIN_KEY_DYNAMIC_MODE = ChoiceSetting(
            KEY_MAIN_KEY_DYNAMIC_MODE,
            DEFAULT_MAIN_KEY_DYNAMIC_MODE,
            MainKeyDynamicMode::fromStorageValue,
            MainKeyDynamicMode::storageValue,
        )
        val SOFTKEY_DYNAMIC_MODE = ChoiceSetting(
            KEY_SOFTKEY_DYNAMIC_MODE,
            DEFAULT_SOFTKEY_DYNAMIC_MODE,
            SoftkeyDynamicMode::fromStorageValue,
            SoftkeyDynamicMode::storageValue,
        )
        val MENU_LABEL_MARKER = ChoiceSetting(
            KEY_MENU_LABEL_MARKER,
            DEFAULT_MENU_LABEL_MARKER_STYLE,
            MenuLabelMarkerStyle::fromStorageValue,
            MenuLabelMarkerStyle::storageValue,
        )

        // Every setting this file reads; SettingsPreferenceSummaryTest holds it,
        // with the haptic ones, to the settings root_preferences.xml stores.
        val ALL: List<Setting<*>> = listOf(
            BEEPER_ENABLED, BEEPER_VOLUME, FULLSCREEN_MODE, KEEP_SCREEN_ON, AUTO_SAVE_MINIMIZE,
            FORCE_CLOSE_ON_EXIT, LCD_THEME, LCD_LUMINANCE, LCD_NEGATIVE, LCD_GRAPH_TOUCH_ENABLED,
            DEVELOPER_PERFORMANCE_HUD_WINDOW_MILLIS, SHOW_DEVELOPER_PERFORMANCE_HUD, SHOW_TOUCH_ZONES,
            SMOOTH_LABELS, MAIN_KEY_DYNAMIC_MODE, SOFTKEY_DYNAMIC_MODE, MENU_LABEL_MARKER,
        )

        fun read(source: SettingsSource): SettingRead<ShellSettings> {
            val fixes = mutableListOf<StoredFix>()
            fun <T> Setting<T>.take(): T = read(source).also { fixes += it.fixes }.value
            val settings = ShellSettings(
                beeperEnabled = BEEPER_ENABLED.take(),
                beeperVolume = BEEPER_VOLUME.take(),
                fullscreenMode = FULLSCREEN_MODE.take(),
                keepScreenOn = KEEP_SCREEN_ON.take(),
                autoSaveMinimize = AUTO_SAVE_MINIMIZE.take(),
                forceCloseOnExit = FORCE_CLOSE_ON_EXIT.take(),
                lcdTheme = LCD_THEME.take(),
                lcdLuminance = LCD_LUMINANCE.take(),
                lcdNegative = LCD_NEGATIVE.take(),
                lcdGraphTouchEnabled = LCD_GRAPH_TOUCH_ENABLED.take(),
                developerPerformanceHudWindowMillis = DEVELOPER_PERFORMANCE_HUD_WINDOW_MILLIS.take(),
                showDeveloperPerformanceHud = SHOW_DEVELOPER_PERFORMANCE_HUD.take(),
                showTouchZones = SHOW_TOUCH_ZONES.take(),
                smoothLabels = SMOOTH_LABELS.take(),
                mainKeyDynamicMode = MAIN_KEY_DYNAMIC_MODE.take(),
                softkeyDynamicMode = SOFTKEY_DYNAMIC_MODE.take(),
                menuLabelMarkerStyle = MENU_LABEL_MARKER.take(),
            )
            return SettingRead(settings, fixes)
        }
    }
}
