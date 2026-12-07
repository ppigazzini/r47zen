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

    // Each face's asset path. derive_key_font_policy.py holds each to the face
    // it loads and to the hydrated font it derives from; the tests that set
    // labels in the standard face load it from its path as well.
    const val STANDARD_FONT_ASSET = "fonts/C47__StandardFont.ttf"
    const val NUMERIC_FONT_ASSET = "fonts/C47__NumericFont.ttf"
    const val TINY_FONT_ASSET = "fonts/C47__TinyFont.ttf"

    fun load(context: Context, smoothLabels: Boolean): KeypadFontSet {
        return KeypadFontSet(
            standard = loadTypeface(context, STANDARD_FONT_ASSET),
            numeric = loadTypeface(context, NUMERIC_FONT_ASSET),
            tiny = loadTypeface(context, TINY_FONT_ASSET),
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
