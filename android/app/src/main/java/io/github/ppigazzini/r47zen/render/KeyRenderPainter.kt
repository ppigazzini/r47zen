package io.github.ppigazzini.r47zen.render

import android.graphics.Canvas
import android.graphics.Paint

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

    // A label set in the standard face of a font set that smooths its labels is
    // drawn from the font's pixels by ScaledPixelText; every other label, the
    // tiny fallback face included, is vector text.
    fun drawLabel(
        canvas: Canvas,
        label: LabelSpec,
        paint: Paint,
        fontSet: KeypadFontSet? = null,
    ) {
        if (!label.visible) {
            return
        }
        if (fontSet != null && drawsAsScaledPixels(label, fontSet)) {
            ScaledPixelText.draw(canvas, label, KeypadFonts.STANDARD_NATIVE_EM_PX)
            return
        }

        C47TextRenderer.drawText(
            canvas = canvas,
            text = label.text,
            paint = paint,
            typeface = label.typeface,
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

    // A set whose standard face failed to load draws nothing as pixels: a null
    // typeface would otherwise match a null standard face.
    private fun drawsAsScaledPixels(label: LabelSpec, fontSet: KeypadFontSet): Boolean {
        val standard = fontSet.standard ?: return false
        return fontSet.smoothLabels && label.typeface === standard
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
        for (line in lines.lines) {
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
        for (center in dots.centers) {
            canvas.drawCircle(center.x, center.y, dots.radius, paint)
        }
    }
}
