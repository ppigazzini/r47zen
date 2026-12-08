package io.github.ppigazzini.r47zen.render

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Typeface
import android.util.LruCache
import androidx.core.graphics.createBitmap
import io.github.ppigazzini.r47zen.core.geometry.DesignPixels
import io.github.ppigazzini.r47zen.core.geometry.LabelSpec
import io.github.ppigazzini.r47zen.core.geometry.PixelLabelScaler
import java.nio.ByteBuffer
import kotlin.math.floor
import kotlin.math.roundToInt

// Draw a key label from the calculator font's own pixels, smoothed at the size
// it is shown. The label is rasterized at the font's native size, where one
// design-grid cell is one pixel, into an alpha bitmap built in memory;
// PixelLabelScaler then builds those pixels four times larger by triangulation,
// cuts them hard at the outline, and reduces the result to the label's device
// size, into a second bitmap drawn 1:1.
//
// The native raster is the glyph's own pixels: antialiasing and hinting are off,
// and every outline edge of the pixel font lies on a pixel boundary at that
// size. The scaler keeps every stroke of a glyph and bevels the stairs bilinear
// scaling leaves. The line metrics are the vector path's, scaled from the
// native size. The raster's ink, from its first inked column to its last, is
// aligned on the label's anchor as the vector path aligns its ink span: the
// design's own pixels, where the platform measures advances only to 1/256 px.
// The bitmap is then snapped to whole device pixels.
// A menu label's marker is not text: KeyRenderPainter draws it as a vector
// shape beside the label, never into the raster.
//
// A key label changes only with the calculator's state, so each raster and each
// scaled bitmap is cached and built once. A draw looks a label up through one
// held probe key per cache, so a label drawn again allocates nothing; a miss
// stores a copy of the probe. Main thread only: the paints, the probes, and the
// caches are shared.
internal object ScaledPixelText {
    internal class Raster(
        val bitmap: Bitmap,
        // Where the text origin, on the baseline, falls in the bitmap.
        val originX: Int,
        val baselineY: Int,
        val advance: Float,
        val ascent: Float,
        val descent: Float,
    ) {
        private val ink = inkColumns(inkOf(bitmap))

        // Where the raster's ink starts past the text origin, and its width, in
        // native pixels.
        val inkLead: Float = if (ink.isEmpty()) 0f else (ink.first - originX).toFloat()
        val inkWidth: Float = ink.count().toFloat()
    }

    // The keys are mutable only so one instance can probe its cache; a key in
    // a cache is a copy no one changes.
    private data class RasterKey(
        var text: String = "",
        var typeface: Typeface? = null,
        var nativeEm: Float = 0f,
    )

    private data class ScaledKey(
        var text: String = "",
        var typeface: Typeface? = null,
        var nativeEm: Float = 0f,
        var textSize: Float = 0f,
        var textScaleX: Float = 0f,
    )

    // A label scaled to its size, with the raster whose metrics place it.
    private class Scaled(val raster: Raster, val bitmap: Bitmap)

    // Enough for every label on the keypad and a few menus' worth of softkeys.
    private const val RASTER_ENTRIES = 512
    private const val SCALED_ENTRIES = 512

    // A transparent pixel on every side, so the scaled edge fades to nothing
    // inside the bitmap instead of being cut at its border.
    private const val PAD = 1

    private val rasters = LruCache<RasterKey, Raster>(RASTER_ENTRIES)
    private val scaledLabels = LruCache<ScaledKey, Scaled>(SCALED_ENTRIES)
    private val rasterProbe = RasterKey()
    private val scaledProbe = ScaledKey()
    private val rasterPaint = Paint().apply {
        isAntiAlias = false
        isSubpixelText = false
        isLinearText = false
        hinting = Paint.HINTING_OFF
    }
    private val bitmapPaint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val inkBounds = Rect()

    fun draw(canvas: Canvas, label: LabelSpec, typeface: Typeface, nativeEm: Float) {
        if (!isDrawable(label, nativeEm)) {
            return
        }
        val scaled = scaledLabel(label, typeface, nativeEm)
        val raster = scaled.raster
        val scaleY = label.textSize / nativeEm
        val scaleX = scaleY * label.textScaleX
        val baseline = when (label.verticalAnchor) {
            C47TextRenderer.TEXT_ANCHOR_TOP -> label.anchor.y - raster.ascent * scaleY
            C47TextRenderer.TEXT_ANCHOR_BOTTOM -> label.anchor.y - raster.descent * scaleY
            else -> label.anchor.y - (raster.ascent + raster.descent) / 2f * scaleY
        }
        val inkLeft = label.anchor.x - C47TextRenderer.alignShare(label.align) * raster.inkWidth * scaleX
        val originX = inkLeft - raster.inkLead * scaleX
        val bitmap = scaled.bitmap
        // An alpha-only bitmap draws in the paint's color.
        bitmapPaint.color = C47TextRenderer.colorWithAlpha(label.color, label.alpha)
        canvas.drawBitmap(
            bitmap,
            (originX - raster.originX * scaleX).roundToInt().toFloat(),
            (baseline - raster.baselineY * scaleY).roundToInt().toFloat(),
            bitmapPaint,
        )
    }

    // The scaled bitmap is the label's size times its horizontal scale, so a
    // label at no positive, finite size or scale has no pixels to scale: it
    // draws nothing, as vector text at a zero scale does, rather than ask for a
    // bitmap of no width or of an unbounded one.
    private fun isDrawable(label: LabelSpec, nativeEm: Float): Boolean =
        nativeEm > 0f && isPositiveFinite(label.textSize) && isPositiveFinite(label.textScaleX) &&
            label.text.isNotBlank()

    private fun isPositiveFinite(value: Float): Boolean = value > 0f && value.isFinite()

    internal fun raster(label: LabelSpec, typeface: Typeface, nativeEm: Float): Raster {
        rasterProbe.text = label.text
        rasterProbe.typeface = typeface
        rasterProbe.nativeEm = nativeEm
        return rasters.get(rasterProbe) ?: rasterProbe.copy().let { key -> render(key).also { rasters.put(key, it) } }
    }

    internal fun scaled(label: LabelSpec, typeface: Typeface, nativeEm: Float): Bitmap =
        scaledLabel(label, typeface, nativeEm).bitmap

    private fun scaledLabel(label: LabelSpec, typeface: Typeface, nativeEm: Float): Scaled {
        scaledProbe.text = label.text
        scaledProbe.typeface = typeface
        scaledProbe.nativeEm = nativeEm
        scaledProbe.textSize = label.textSize
        scaledProbe.textScaleX = label.textScaleX
        scaledLabels.get(scaledProbe)?.let { return it }
        val key = scaledProbe.copy()
        val raster = raster(label, typeface, nativeEm)
        return Scaled(raster, scale(key, raster)).also { scaledLabels.put(key, it) }
    }

    private fun render(key: RasterKey): Raster {
        rasterPaint.typeface = key.typeface
        rasterPaint.textSize = key.nativeEm
        val metrics = rasterPaint.fontMetrics
        val advance = rasterPaint.measureText(key.text)
        rasterPaint.getTextBounds(key.text, 0, key.text.length, inkBounds)
        // The bitmap covers the ink, and its top is the line box's unless the
        // ink reaches higher, so every label of one face and size puts its
        // baseline on the same row and lands on the same device-pixel phase.
        val left = inkBounds.left - PAD
        val right = inkBounds.right + PAD
        val top = minOf(floor(metrics.ascent).toInt(), inkBounds.top) - PAD
        val bottom = inkBounds.bottom + PAD
        val bitmap = createBitmap(right - left, bottom - top, Bitmap.Config.ALPHA_8)
        Canvas(bitmap).drawText(key.text, -left.toFloat(), -top.toFloat(), rasterPaint)
        return Raster(
            bitmap = bitmap,
            originX = -left,
            baselineY = -top,
            advance = advance,
            ascent = metrics.ascent,
            descent = metrics.descent,
        )
    }

    private fun scale(key: ScaledKey, raster: Raster): Bitmap {
        val scaleY = key.textSize / key.nativeEm
        val scaleX = scaleY * key.textScaleX
        val coverage = PixelLabelScaler.scale(inkOf(raster.bitmap), scaleX, scaleY)
        val bitmap = createBitmap(coverage.width, coverage.height, Bitmap.Config.ALPHA_8)
        val rows = ByteBuffer.allocate(bitmap.rowBytes * coverage.height)
        for (row in 0 until coverage.height) {
            rows.position(row * bitmap.rowBytes)
            rows.put(coverage.alpha, row * coverage.width, coverage.width)
        }
        rows.rewind()
        bitmap.copyPixelsFromBuffer(rows)
        return bitmap
    }

    // The columns from the first that holds ink to the last.
    private fun inkColumns(pixels: DesignPixels): IntRange {
        val first = (0 until pixels.width).firstOrNull { column -> hasInk(pixels, column) }
            ?: return IntRange.EMPTY
        val last = (pixels.width - 1 downTo first).first { column -> hasInk(pixels, column) }
        return first..last
    }

    private fun hasInk(pixels: DesignPixels, column: Int): Boolean =
        (0 until pixels.height).any { row -> pixels.inkAt(column, row) }

    private fun inkOf(bitmap: Bitmap): DesignPixels {
        val rows = ByteBuffer.allocate(bitmap.rowBytes * bitmap.height)
        bitmap.copyPixelsToBuffer(rows)
        val ink = BooleanArray(bitmap.width * bitmap.height) { index ->
            val row = index / bitmap.width
            val column = index % bitmap.width
            rows.get(row * bitmap.rowBytes + column).toInt() != 0
        }
        return DesignPixels(ink, bitmap.width, bitmap.height)
    }
}
