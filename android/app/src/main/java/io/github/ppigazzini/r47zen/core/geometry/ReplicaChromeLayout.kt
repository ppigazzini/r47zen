package io.github.ppigazzini.r47zen.core.geometry

import kotlin.math.min

internal data class ReplicaProjection(val scale: Float, val offsetX: Float, val offsetY: Float)

internal data class ReplicaChromeSpec(
    val shellWidth: Float,
    val shellHeight: Float,
    val topBezelSettingsTapHeight: Float,
    val lcdWindowLeft: Float,
    val lcdWindowTop: Float,
    val lcdWindowWidth: Float,
    val lcdWindowHeight: Float,
    val scaledModeFitTrimLeft: Float = 0f,
    val scaledModeFitTrimTop: Float = 0f,
    val scaledModeFitTrimRight: Float = 0f,
    val scaledModeFitTrimBottom: Float = 0f,
)

internal class ReplicaChromeLayout {
    private val nativeChromeSpec = ReplicaChromeSpec(
        shellWidth = R47ReferenceGeometry.LOGICAL_CANVAS_WIDTH,
        shellHeight = R47ReferenceGeometry.LOGICAL_CANVAS_HEIGHT,
        topBezelSettingsTapHeight = R47AndroidChromeGeometry.TOP_BEZEL_SETTINGS_TAP_HEIGHT,
        lcdWindowLeft = R47AndroidChromeGeometry.NATIVE_LCD_WINDOW_LEFT,
        lcdWindowTop = R47AndroidChromeGeometry.NATIVE_LCD_WINDOW_TOP,
        lcdWindowWidth = R47AndroidChromeGeometry.NATIVE_LCD_WINDOW_WIDTH,
        lcdWindowHeight = R47AndroidChromeGeometry.NATIVE_LCD_WINDOW_HEIGHT,
        scaledModeFitTrimLeft = R47AndroidChromeGeometry.SCALED_MODE_FIT_TRIM_LEFT,
        scaledModeFitTrimTop = R47AndroidChromeGeometry.SCALED_MODE_FIT_TRIM_TOP,
        scaledModeFitTrimRight = R47AndroidChromeGeometry.SCALED_MODE_FIT_TRIM_RIGHT,
        scaledModeFitTrimBottom = R47AndroidChromeGeometry.SCALED_MODE_FIT_TRIM_BOTTOM,
    )

    // The last projection and what it was computed for: every frame asks for
    // the same one, and reusing it keeps a redraw from allocating.
    private var lastProjection: ReplicaProjection? = null
    private var lastSpec: ReplicaChromeSpec? = null
    private var lastWidth = 0f
    private var lastHeight = 0f

    fun currentChromeSpec(): ReplicaChromeSpec {
        return nativeChromeSpec
    }

    fun computeProjection(availableWidth: Float, availableHeight: Float): ReplicaProjection {
        return computeProjection(currentChromeSpec(), availableWidth, availableHeight)
    }

    fun computeProjection(
        spec: ReplicaChromeSpec,
        availableWidth: Float,
        availableHeight: Float,
    ): ReplicaProjection {
        lastProjection
            ?.takeIf { spec === lastSpec && availableWidth == lastWidth && availableHeight == lastHeight }
            ?.let { return it }
        val fitLeft = spec.scaledModeFitTrimLeft
        val fitTop = spec.scaledModeFitTrimTop
        val fitWidth = spec.shellWidth - spec.scaledModeFitTrimLeft - spec.scaledModeFitTrimRight
        val fitHeight = spec.shellHeight - spec.scaledModeFitTrimTop - spec.scaledModeFitTrimBottom
        val fitScale = min(availableWidth / fitWidth, availableHeight / fitHeight)
        val offsetX = (availableWidth - fitWidth * fitScale) / 2f - fitLeft * fitScale
        val offsetY = (availableHeight - fitHeight * fitScale) / 2f - fitTop * fitScale
        return ReplicaProjection(fitScale, offsetX, offsetY).also {
            lastProjection = it
            lastSpec = spec
            lastWidth = availableWidth
            lastHeight = availableHeight
        }
    }
}
