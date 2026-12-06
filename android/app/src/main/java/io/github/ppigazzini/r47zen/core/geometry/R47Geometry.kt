package io.github.ppigazzini.r47zen.core.geometry

internal object R47ReferenceGeometry {
    // Measured reference-frame geometry shared with the Python contract tests.
    const val LOGICAL_CANVAS_WIDTH = 1820f
    const val LOGICAL_CANVAS_HEIGHT = 3403f

    const val STANDARD_LEFT = 134f
    const val STANDARD_PITCH = 272f
    const val STANDARD_KEY_WIDTH = 192f
    const val MATRIX_FIRST_VISIBLE_LEFT = 465f
    const val MATRIX_PITCH = 331f
    const val MATRIX_KEY_WIDTH = 228f
    const val ENTER_WIDTH = 462f
    const val ROW_HEIGHT = 144f
    const val ROW_STEP = 260f
    const val SOFTKEY_TOUCH_ROW_TOP = 1232f
    const val SOFTKEY_ROW_TOP = 1290f
    const val FIRST_SMALL_ROW_TOP = 1550f
    const val ENTER_ROW_TOP = 2070f
    const val FIRST_LARGE_ROW_TOP = 2330f
}

internal object R47AndroidChromeGeometry {
    // Android-only chrome values, already rebased into reference-space coordinates.
    const val NATIVE_SHELL_DRAW_CORNER_RADIUS = 0f

    const val SCALED_MODE_FIT_TRIM_LEFT = 48f
    const val SCALED_MODE_FIT_TRIM_TOP = 49f
    const val SCALED_MODE_FIT_TRIM_RIGHT = 48f
    const val SCALED_MODE_FIT_TRIM_BOTTOM = 56f

    const val TOP_BEZEL_SETTINGS_TAP_HEIGHT = 242f
    const val NATIVE_LCD_WINDOW_LEFT = 85f
    const val NATIVE_LCD_WINDOW_TOP = 242f
    const val NATIVE_LCD_WINDOW_WIDTH = 1650f
    const val NATIVE_LCD_WINDOW_HEIGHT = 990f
    const val MAIN_MENU_BUTTON_WIDTH = TOP_BEZEL_SETTINGS_TAP_HEIGHT
    const val MAIN_MENU_BUTTON_HEIGHT = TOP_BEZEL_SETTINGS_TAP_HEIGHT
    const val MAIN_MENU_BUTTON_LEFT =
        NATIVE_LCD_WINDOW_LEFT + NATIVE_LCD_WINDOW_WIDTH - MAIN_MENU_BUTTON_WIDTH
    const val MAIN_MENU_BUTTON_TOP = NATIVE_LCD_WINDOW_TOP - MAIN_MENU_BUTTON_HEIGHT

    const val NON_SOFTKEY_VIEW_HEIGHT = 236f
}

// Index packed rows by position. Each row is a dirty byte, the DMCP row id, and
// the pixel bytes, and native LCD_write_line stores it at the display row its id
// names, so the id carries nothing Kotlin needs.
internal object R47LcdContract {
    const val PIXEL_WIDTH = 400
    const val PIXEL_HEIGHT = 240
    const val PIXEL_COUNT = PIXEL_WIDTH * PIXEL_HEIGHT
    const val PACKED_PIXEL_BYTES_PER_ROW = 50
    const val PACKED_ROW_SIZE_BYTES = 52
    const val PACKED_PIXEL_OFFSET = PACKED_ROW_SIZE_BYTES - PACKED_PIXEL_BYTES_PER_ROW
    const val PACKED_BUFFER_SIZE = PIXEL_HEIGHT * PACKED_ROW_SIZE_BYTES
}
