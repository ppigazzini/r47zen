package io.github.ppigazzini.r47zen

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import kotlin.math.roundToInt

// A label is measured, aligned, and fitted by its ink span, as upstream
// measures a string to center or align it: stringWidth with neither the
// leading nor the ending empty columns, its advance less the first glyph's
// leading blank and the last glyph's trailing blank. The standard font puts
// each glyph's letter gap after its ink, so a label centered on its advance
// would sit a design pixel left of center. Main thread only: the glyph cache and
// its paint are shared.
internal object C47TextRenderer {
    private data class ResolvedTextMetrics(
        val textSize: Float,
        val span: InkSpan,
        val ascent: Float,
        val descent: Float,
    )

    // Where a label's ink starts past its pen origin, how wide it is, and the
    // advance the paint gives the whole label, at the paint's size and
    // horizontal scale.
    internal class InkSpan(val lead: Float, val width: Float, val advance: Float)

    // One glyph's ink, from its pen origin, in ems of horizontal size.
    private class GlyphInk(val left: Float, val right: Float, val hasInk: Boolean)

    private data class GlyphKey(val typeface: Typeface, val codePoint: Int)

    // Outlines are read at this size, unhinted, so the bearings are exact.
    private const val INK_REFERENCE_SIZE = 100f
    private const val CENTER_SHARE = 0.5f
    private val inkPaint = Paint().apply {
        hinting = Paint.HINTING_OFF
        isLinearText = true
        textSize = INK_REFERENCE_SIZE
    }
    private val inkPath = Path()
    private val inkRect = RectF()
    private val glyphInks = HashMap<GlyphKey, GlyphInk>()

    const val TEXT_ANCHOR_CENTER = 0
    const val TEXT_ANCHOR_TOP = 1
    const val TEXT_ANCHOR_BOTTOM = 2

    // Every key paint: a label is measured and drawn with the font's own
    // advances. Hinted, each advance rounds to whole pixels, and along a label
    // the letters leave the design.
    fun newTextPaint(align: Paint.Align = Paint.Align.LEFT): Paint {
        return Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG or Paint.LINEAR_TEXT_FLAG).apply {
            textAlign = align
        }
    }

    fun configureTextPaint(
        paint: Paint,
        typeface: Typeface?,
        textSize: Float,
        align: Paint.Align,
        color: Int,
        alpha: Float = 1f,
        textScaleX: Float = 1f,
    ) {
        paint.typeface = typeface
        paint.textSize = textSize
        paint.textAlign = align
        paint.color = applyAlpha(color, alpha)
        paint.textScaleX = textScaleX
    }

    // The label's ink span with the paint as it is set: the last glyph's place
    // from the paint's own advances, and each end's ink from the glyph's
    // unhinted outline. Skia places a glyph at a quarter pixel, so a drawn edge
    // may sit a fraction of a pixel off the span. A first or last glyph with no
    // ink, a space, trims nothing on its side.
    fun inkSpan(text: String, paint: Paint): InkSpan {
        if (text.isEmpty()) {
            return InkSpan(0f, 0f, 0f)
        }
        val end = text.length
        val advance = paint.getRunAdvance(text, 0, end, 0, end, false, end)
        // Only a label too wide for its key is condensed, so the cached glyph ink
        // stays the hot path.
        return if (paint.textScaleX != 1f) {
            outlineInkSpan(text, paint, advance)
        } else {
            glyphInkSpan(text, paint, advance)
        }
    }

    // A condensed label's ink, from its own outline: the glyphs' reference ink,
    // scaled, strays from it by up to a hundredth of a pixel.
    private fun outlineInkSpan(text: String, paint: Paint, advance: Float): InkSpan {
        inkPath.reset()
        paint.getTextPath(text, 0, text.length, 0f, 0f, inkPath)
        inkPath.computeBounds(inkRect, true)
        val pen = alignShare(paint.textAlign) * advance
        return InkSpan(lead = inkRect.left + pen, width = inkRect.width(), advance = advance)
    }

    private fun glyphInkSpan(text: String, paint: Paint, advance: Float): InkSpan {
        val end = text.length
        val lastStart = text.offsetByCodePoints(end, -1)
        val em = paint.textSize * paint.textScaleX
        val first = glyphInk(paint.typeface, text.codePointAt(0))
        val last = glyphInk(paint.typeface, text.codePointAt(lastStart))
        val lead = if (first.hasInk) first.left * em else 0f
        val right = if (last.hasInk) {
            paint.getRunAdvance(text, 0, end, 0, end, false, lastStart) + last.right * em
        } else {
            advance
        }
        return InkSpan(lead = lead, width = (right - lead).coerceAtLeast(0f), advance = advance)
    }

    // How much of a label's span lies before its anchor.
    fun alignShare(align: Paint.Align): Float = when (align) {
        Paint.Align.LEFT -> 0f
        Paint.Align.CENTER -> CENTER_SHARE
        Paint.Align.RIGHT -> 1f
    }

    private fun glyphInk(typeface: Typeface?, codePoint: Int): GlyphInk {
        val key = GlyphKey(typeface ?: Typeface.DEFAULT, codePoint)
        return glyphInks.getOrPut(key) {
            val glyph = String(Character.toChars(codePoint))
            inkPaint.typeface = key.typeface
            inkPath.reset()
            inkPaint.getTextPath(glyph, 0, glyph.length, 0f, 0f, inkPath)
            inkPath.computeBounds(inkRect, true)
            GlyphInk(
                left = inkRect.left / INK_REFERENCE_SIZE,
                right = inkRect.right / INK_REFERENCE_SIZE,
                hasInk = inkRect.width() > 0f,
            )
        }
    }

    fun fittedTextSize(
        text: String,
        paint: Paint,
        baseSize: Float,
        maxWidth: Float,
        minScale: Float,
    ): Float {
        if (text.isBlank() || maxWidth <= 0f) {
            return baseSize
        }

        paint.textSize = baseSize
        val measured = inkSpan(text, paint).width
        if (measured <= maxWidth || measured <= 0f) {
            return baseSize
        }

        return (baseSize * (maxWidth / measured)).coerceAtLeast(baseSize * minScale)
    }

    fun buildLabelSpec(
        id: String,
        text: String,
        paint: Paint,
        typeface: Typeface?,
        textSize: Float,
        x: Float,
        anchorY: Float,
        color: Int,
        align: Paint.Align = Paint.Align.CENTER,
        verticalAnchor: Int = TEXT_ANCHOR_CENTER,
        alpha: Float = 1f,
        textScaleX: Float = 1f,
        visible: Boolean = true,
    ): LabelSpec? {
        val resolvedMetrics = resolveTextMetrics(
            text = text,
            paint = paint,
            typeface = typeface,
            baseSize = textSize,
            align = align,
            textScaleX = textScaleX,
        ) ?: return null

        return LabelSpec(
            id = id,
            text = text,
            visible = visible,
            anchor = PointSpec(x, anchorY),
            bounds = boundsFromResolvedMetrics(
                resolvedMetrics = resolvedMetrics,
                x = x,
                anchorY = anchorY,
                align = align,
                verticalAnchor = verticalAnchor,
            ),
            penOffsetX = penOffset(resolvedMetrics.span, align),
            typeface = typeface,
            textSize = resolvedMetrics.textSize,
            color = color,
            align = align,
            verticalAnchor = verticalAnchor,
            alpha = alpha,
            textScaleX = textScaleX,
        )
    }

    fun buildFittedLabelSpec(
        id: String,
        text: String,
        paint: Paint,
        typeface: Typeface?,
        baseSize: Float,
        maxWidth: Float,
        x: Float,
        anchorY: Float,
        color: Int,
        minScale: Float,
        align: Paint.Align = Paint.Align.CENTER,
        verticalAnchor: Int = TEXT_ANCHOR_CENTER,
        alpha: Float = 1f,
        textScaleX: Float = 1f,
        visible: Boolean = true,
    ): LabelSpec? {
        val resolvedMetrics = resolveTextMetrics(
            text = text,
            paint = paint,
            typeface = typeface,
            baseSize = baseSize,
            align = align,
            textScaleX = textScaleX,
            maxWidth = maxWidth,
            minScale = minScale,
        ) ?: return null

        return LabelSpec(
            id = id,
            text = text,
            visible = visible,
            anchor = PointSpec(x, anchorY),
            bounds = boundsFromResolvedMetrics(
                resolvedMetrics = resolvedMetrics,
                x = x,
                anchorY = anchorY,
                align = align,
                verticalAnchor = verticalAnchor,
            ),
            penOffsetX = penOffset(resolvedMetrics.span, align),
            typeface = typeface,
            textSize = resolvedMetrics.textSize,
            color = color,
            align = align,
            verticalAnchor = verticalAnchor,
            alpha = alpha,
            textScaleX = textScaleX,
        )
    }

    fun fontMetricsHeight(
        paint: Paint,
        typeface: Typeface?,
        textSize: Float,
    ): Float {
        paint.typeface = typeface
        paint.textSize = textSize
        val metrics = paint.fontMetrics
        return metrics.descent - metrics.ascent
    }

    fun textBottomOffset(
        paint: Paint,
        typeface: Typeface?,
        textSize: Float,
    ): Float {
        paint.typeface = typeface
        paint.textSize = textSize
        val metrics = paint.fontMetrics
        return -metrics.ascent + metrics.descent
    }

    fun drawText(
        canvas: Canvas,
        text: String,
        paint: Paint,
        typeface: Typeface?,
        textSize: Float,
        x: Float,
        anchorY: Float,
        color: Int,
        align: Paint.Align = Paint.Align.CENTER,
        verticalAnchor: Int = TEXT_ANCHOR_CENTER,
        alpha: Float = 1f,
        textScaleX: Float = 1f,
    ) {
        if (text.isBlank() || textSize <= 0f) {
            return
        }

        configureTextPaint(
            paint,
            typeface = typeface,
            textSize = textSize,
            align = align,
            color = color,
            alpha = alpha,
            textScaleX = textScaleX,
        )
        canvas.drawText(text, x, baselineY(paint.fontMetrics, anchorY, verticalAnchor), paint)
    }

    // Find the baseline drawText puts a label on: its anchor is the top, the
    // bottom, or the center of the font's line box.
    fun baselineY(
        metrics: Paint.FontMetrics,
        anchorY: Float,
        verticalAnchor: Int,
    ): Float {
        return when (verticalAnchor) {
            TEXT_ANCHOR_TOP -> anchorY - metrics.ascent
            TEXT_ANCHOR_BOTTOM -> anchorY - metrics.descent
            else -> anchorY - ((metrics.ascent + metrics.descent) / 2f)
        }
    }

    fun baselineY(
        label: LabelSpec,
        paint: Paint,
    ): Float {
        paint.typeface = label.typeface
        paint.textSize = label.textSize
        return baselineY(paint.fontMetrics, label.anchor.y, label.verticalAnchor)
    }

    fun colorWithAlpha(color: Int, alpha: Float): Int {
        return applyAlpha(color, alpha)
    }

    private fun resolveTextMetrics(
        text: String,
        paint: Paint,
        typeface: Typeface?,
        baseSize: Float,
        align: Paint.Align,
        textScaleX: Float,
        maxWidth: Float? = null,
        minScale: Float? = null,
    ): ResolvedTextMetrics? {
        if (text.isBlank() || baseSize <= 0f) {
            return null
        }

        configureTextPaint(
            paint = paint,
            typeface = typeface,
            textSize = baseSize,
            align = align,
            color = Color.WHITE,
            textScaleX = textScaleX,
        )
        val baseSpan = inkSpan(text, paint)
        val baseWidth = baseSpan.width
        val resolvedTextSize = if (maxWidth != null && minScale != null && maxWidth > 0f) {
            if (baseWidth <= maxWidth || baseWidth <= 0f) {
                baseSize
            } else {
                (baseSize * (maxWidth / baseWidth)).coerceAtLeast(baseSize * minScale)
            }
        } else {
            baseSize
        }

        if (resolvedTextSize != baseSize) {
            paint.textSize = resolvedTextSize
        }
        val metrics = paint.fontMetrics
        val resolvedSpan = if (resolvedTextSize == baseSize || baseSize <= 0f) {
            baseSpan
        } else {
            inkSpan(text, paint)
        }
        return ResolvedTextMetrics(
            textSize = resolvedTextSize,
            span = resolvedSpan,
            ascent = metrics.ascent,
            descent = metrics.descent,
        )
    }

    // Where to put the pen, from the anchor, so the paint, aligning the whole
    // advance, aligns the ink span on the anchor instead.
    private fun penOffset(span: InkSpan, align: Paint.Align): Float =
        -span.lead + alignShare(align) * (span.advance - span.width)

    private fun boundsFromResolvedMetrics(
        resolvedMetrics: ResolvedTextMetrics,
        x: Float,
        anchorY: Float,
        align: Paint.Align,
        verticalAnchor: Int,
    ): RectSpec {
        val width = resolvedMetrics.span.width
        val left = x - alignShare(align) * width
        val top = when (verticalAnchor) {
            TEXT_ANCHOR_TOP -> anchorY
            TEXT_ANCHOR_BOTTOM -> anchorY - (-resolvedMetrics.ascent + resolvedMetrics.descent)
            else -> anchorY - ((resolvedMetrics.descent - resolvedMetrics.ascent) * 0.5f)
        }
        return RectSpec(
            left = left,
            top = top,
            right = left + width,
            bottom = top + (resolvedMetrics.descent - resolvedMetrics.ascent),
        )
    }

    private fun applyAlpha(color: Int, alpha: Float): Int {
        val clampedAlpha = alpha.coerceIn(0f, 1f)
        val resolvedAlpha = (Color.alpha(color) * clampedAlpha).roundToInt()
        return Color.argb(
            resolvedAlpha,
            Color.red(color),
            Color.green(color),
            Color.blue(color),
        )
    }
}
