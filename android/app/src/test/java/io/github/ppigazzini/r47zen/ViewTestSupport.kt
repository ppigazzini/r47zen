package io.github.ppigazzini.r47zen

import android.content.Context
import android.graphics.Typeface
import android.view.View
import io.github.ppigazzini.r47zen.core.model.KeypadTopology
import io.github.ppigazzini.r47zen.render.KeypadFontSet
import io.github.ppigazzini.r47zen.render.KeypadFonts
import io.github.ppigazzini.r47zen.ui.CalculatorKeyView
import kotlin.math.ceil

// What the view and pixel tests share, so each fact here has one spelling.
//
// It holds `layOut`, which measures a view at an exact size and lays it out at the origin; the
// FHD+, HD+, and QHD+ phone screens the keypad tests lay out on; the font set in which no face
// loaded; a key view for one key code; the standard face, loaded from the asset path `KeypadFonts`
// owns; and the device pixels a scaled source pixel covers. A test that needs one of these calls it
// here instead of keeping a copy.

// FHD+, HD+, and QHD+ portrait phones, the screens the keypad layout tests
// lay out on.
internal val PHONE_SCREENS = listOf(1080 to 2400, 720 to 1600, 1440 to 3120)

// A font set in which every face failed to load, so labels fall back to the
// default face.
internal val NO_FONTS = KeypadFontSet(standard = null, numeric = null, tiny = null)

internal fun exactly(size: Int): Int = View.MeasureSpec.makeMeasureSpec(size, View.MeasureSpec.EXACTLY)

// Measure the view at exactly width by height and lay it out at the origin,
// as a parent of that size would.
internal fun View.layOut(width: Int, height: Int) {
    measure(exactly(width), exactly(height))
    layout(0, 0, width, height)
}

// A key view for the key with this code, set in these fonts.
internal fun keyViewFor(context: Context, code: Int, fonts: KeypadFontSet = NO_FONTS): CalculatorKeyView =
    CalculatorKeyView(context).apply { setKey(KeypadTopology.slotFor(code), fonts) }

// The standard face, from the asset KeypadFonts loads it from.
internal fun standardTypeface(context: Context): Typeface =
    Typeface.createFromAsset(context.assets, KeypadFonts.STANDARD_FONT_ASSET)

// The device pixels, along one axis, whose centers fall inside source pixel
// `index` scaled by `scale`, clipped to a bitmap `size` pixels long; the scaled
// bitmap's pixel 0 starts at the raster's pixel 0.
internal fun footprint(index: Int, scale: Float, size: Int): IntRange {
    val first = ceil(index * scale - PIXEL_CENTER).toInt().coerceAtLeast(0)
    val last = (ceil((index + 1) * scale - PIXEL_CENTER).toInt() - 1).coerceAtMost(size - 1)
    return first..last
}

private const val PIXEL_CENTER = 0.5f
