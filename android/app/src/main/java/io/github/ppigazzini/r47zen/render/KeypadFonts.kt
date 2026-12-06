package io.github.ppigazzini.r47zen.render

import android.content.Context
import android.graphics.Typeface

// Load the keypad's font set from the staged runtime fonts. Any font that fails
// to load is null, which KeypadFontSet.labelFace falls past.
internal object KeypadFonts {
    // The size at which one design-grid cell of C47__StandardFont.ttf is one
    // pixel: its unitsPerEm over its grid pitch. ScaledPixelText rasterizes
    // labels at this size; derive_key_font_policy.py holds the constant to the
    // hydrated font, which upstream owns.
    const val STANDARD_NATIVE_EM_PX = 20f

    fun load(context: Context, smoothLabels: Boolean): KeypadFontSet {
        return KeypadFontSet(
            standard = loadTypeface(context, "fonts/C47__StandardFont.ttf"),
            numeric = loadTypeface(context, "fonts/C47__NumericFont.ttf"),
            tiny = loadTypeface(context, "fonts/C47__TinyFont.ttf"),
            smoothLabels = smoothLabels,
        )
    }

    private fun loadTypeface(context: Context, assetPath: String): Typeface? {
        return try {
            Typeface.createFromAsset(context.assets, assetPath)
        } catch (_: Exception) {
            null
        }
    }
}

internal data class KeypadFontSet(
    val standard: Typeface?,
    val numeric: Typeface?,
    val tiny: Typeface?,
    val smoothLabels: Boolean = false,
) {
    // Every key label is set in the standard face; a set whose standard face
    // failed to load sets them in the tiny one.
    val labelFace: Typeface?
        get() = standard ?: tiny
}
