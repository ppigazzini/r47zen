package io.github.ppigazzini.r47zen.core.model

// The LCD themes, plain data the settings read: every palette value is written
// once, here, in one notation, and test_lcd_palette_owner_contract.py fails on
// a copy anywhere else. LcdThemePolicy resolves them over the luminance and
// negative settings.

internal const val DEFAULT_LCD_THEME_STORAGE_VALUE = "high_contrast"

private const val LCD_THEME_VINTAGE_STORAGE_VALUE = "vintage"
private const val LCD_THEME_AMBER_STORAGE_VALUE = "amber"
private const val LCD_THEME_BLUE_STORAGE_VALUE = "blue"

internal data class LcdPalette(val text: Int, val background: Int)

internal enum class LcdTheme(
    val storageValue: String,
    val minimumContrast: Double,
    private val lightTextBase: Int,
    private val lightBackgroundBase: Int,
) {
    HIGH_CONTRAST(
        storageValue = DEFAULT_LCD_THEME_STORAGE_VALUE,
        minimumContrast = 5.0,
        lightTextBase = "#000000".toColorInt(),
        lightBackgroundBase = "#E0E0E0".toColorInt(),
    ),
    VINTAGE(
        storageValue = LCD_THEME_VINTAGE_STORAGE_VALUE,
        minimumContrast = 4.5,
        lightTextBase = "#303030".toColorInt(),
        lightBackgroundBase = "#DFF5CC".toColorInt(),
    ),
    AMBER(
        storageValue = LCD_THEME_AMBER_STORAGE_VALUE,
        minimumContrast = 4.5,
        lightTextBase = "#4A2C00".toColorInt(),
        lightBackgroundBase = "#F4DEB0".toColorInt(),
    ),
    BLUE(
        storageValue = LCD_THEME_BLUE_STORAGE_VALUE,
        minimumContrast = 4.5,
        lightTextBase = "#102A43".toColorInt(),
        lightBackgroundBase = "#DCEEFF".toColorInt(),
    );

    fun lightPalette(): LcdPalette {
        return LcdPalette(text = lightTextBase, background = lightBackgroundBase)
    }

    fun inversePalette(): LcdPalette {
        return LcdPalette(text = lightBackgroundBase, background = lightTextBase)
    }

    companion object {
        val DEFAULT = HIGH_CONTRAST

        // The luminance range and defaults the settings read and the palettes
        // are resolved over.
        const val MIN_LUMINANCE_PERCENT = 20
        const val MAX_LUMINANCE_PERCENT = 120
        const val DEFAULT_LUMINANCE_PERCENT = 100
        const val DEFAULT_NEGATIVE = false

        fun normalizeStorageValue(value: String?): String = fromStorageValue(value).storageValue

        fun fromStorageValue(value: String?): LcdTheme {
            return entries.firstOrNull { it.storageValue == value } ?: DEFAULT
        }
    }
}

// "#RRGGBB" as an opaque ARGB color, the notation the palettes keep, without
// Android's parser.
private const val RGB_NOTATION_LENGTH = 7
private const val HEX_RADIX = 16
private const val OPAQUE_ALPHA = 0xFF000000L

private fun String.toColorInt(): Int {
    require(length == RGB_NOTATION_LENGTH && startsWith('#')) { "not #RRGGBB: $this" }
    return (OPAQUE_ALPHA or substring(1).toLong(HEX_RADIX)).toInt()
}
