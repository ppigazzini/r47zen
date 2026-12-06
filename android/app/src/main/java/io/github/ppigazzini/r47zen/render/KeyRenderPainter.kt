package io.github.ppigazzini.r47zen.render

import android.graphics.Canvas
import android.graphics.Paint
import io.github.ppigazzini.r47zen.core.geometry.DotsAdornmentSpec
import io.github.ppigazzini.r47zen.core.geometry.KeyChromeSpec
import io.github.ppigazzini.r47zen.core.geometry.LabelSpec
import io.github.ppigazzini.r47zen.core.geometry.LineAdornmentSpec
import io.github.ppigazzini.r47zen.core.geometry.LinesAdornmentSpec
import io.github.ppigazzini.r47zen.core.geometry.MenuLabelMarkerShape
import io.github.ppigazzini.r47zen.core.geometry.MenuLabelMarkerSpec

internal object KeyRenderPainter {
    fun drawChrome(
        canvas: Canvas,
        chrome: KeyChromeSpec,
        fillPaint: Paint,
        strokePaint: Paint,
    ) {
        fillPaint.style = Paint.Style.FILL
        fillPaint.color = chrome.fillColor
        canvas.drawRoundRect(
            chrome.bounds.left,
            chrome.bounds.top,
            chrome.bounds.right,
            chrome.bounds.bottom,
            chrome.cornerRadius,
            chrome.cornerRadius,
            fillPaint,
        )
        chrome.pressedAccents.forEach { accent ->
            drawLine(canvas, accent, strokePaint)
        }
    }

    // A label of a font set that smooths its labels is drawn from the standard
    // face's pixels by ScaledPixelText; a set whose standard face failed to load
    // has no pixels to draw, so its labels, set in the tiny face, are vector
    // text, as is every label of a set that does not smooth.
    fun drawLabel(
        canvas: Canvas,
        label: LabelSpec,
        paint: Paint,
        fontSet: KeypadFontSet,
        scaledPixels: Boolean = fontSet.smoothLabels,
    ) {
        if (!label.visible) {
            return
        }
        val standard = fontSet.standard
        if (scaledPixels && standard != null) {
            ScaledPixelText.draw(canvas, label, standard, KeypadFonts.STANDARD_NATIVE_EM_PX)
            return
        }

        C47TextRenderer.drawText(
            canvas = canvas,
            text = label.text,
            paint = paint,
            typeface = fontSet.labelFace,
            textSize = label.textSize,
            x = label.anchor.x + label.penOffsetX,
            anchorY = label.anchor.y,
            color = label.color,
            align = label.align,
            verticalAnchor = label.verticalAnchor,
            alpha = label.alpha,
            textScaleX = label.textScaleX,
        )
    }

    // Draw with the float overloads, so the draw pass allocates nothing.
    fun drawMenuLabelMarker(
        canvas: Canvas,
        marker: MenuLabelMarkerSpec,
        paint: Paint,
    ) {
        val bounds = marker.bounds
        paint.color = marker.color
        when (marker.shape) {
            MenuLabelMarkerShape.BAR -> {
                paint.style = Paint.Style.FILL
                canvas.drawRect(bounds.left, bounds.top, bounds.right, bounds.bottom, paint)
            }
            MenuLabelMarkerShape.OUTLINE, MenuLabelMarkerShape.FILL -> {
                paint.style = if (marker.shape == MenuLabelMarkerShape.OUTLINE) Paint.Style.STROKE else Paint.Style.FILL
                paint.strokeWidth = marker.strokeWidth
                canvas.drawRoundRect(
                    bounds.left,
                    bounds.top,
                    bounds.right,
                    bounds.bottom,
                    marker.cornerRadius,
                    marker.cornerRadius,
                    paint,
                )
            }
        }
    }

    fun drawLine(
        canvas: Canvas,
        line: LineAdornmentSpec,
        paint: Paint,
    ) {
        paint.style = Paint.Style.STROKE
        paint.strokeCap = line.strokeCap.toPaintCap()
        paint.strokeWidth = line.strokeWidth
        paint.color = line.color
        canvas.drawLine(
            line.line.start.x,
            line.line.start.y,
            line.line.end.x,
            line.line.end.y,
            paint,
        )
    }

    fun drawLines(
        canvas: Canvas,
        lines: LinesAdornmentSpec,
        paint: Paint,
    ) {
        paint.style = Paint.Style.STROKE
        paint.strokeCap = Paint.Cap.BUTT
        paint.strokeWidth = lines.strokeWidth
        paint.color = lines.color
        // Index loops here and in drawDots: an iterator would allocate on every draw.
        for (index in lines.lines.indices) {
            val line = lines.lines[index]
            canvas.drawLine(line.start.x, line.start.y, line.end.x, line.end.y, paint)
        }
    }

    fun drawDots(
        canvas: Canvas,
        dots: DotsAdornmentSpec,
        paint: Paint,
    ) {
        paint.style = Paint.Style.FILL
        paint.color = dots.color
        for (index in dots.centers.indices) {
            val center = dots.centers[index]
            canvas.drawCircle(center.x, center.y, dots.radius, paint)
        }
    }
}
