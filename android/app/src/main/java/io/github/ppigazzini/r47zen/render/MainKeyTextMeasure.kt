package io.github.ppigazzini.r47zen.render

import io.github.ppigazzini.r47zen.core.geometry.LabelSpec
import io.github.ppigazzini.r47zen.core.geometry.MainKeyLabelInput
import io.github.ppigazzini.r47zen.core.geometry.PointSpec
import io.github.ppigazzini.r47zen.core.geometry.R47LabelLayoutPolicy
import io.github.ppigazzini.r47zen.core.geometry.TextAlign
import io.github.ppigazzini.r47zen.core.model.KeyRenderLabelSlot

// Measures a main key's labels, and builds their specs, in its font set's
// label face through one held paint. Main thread only, as the key is.
internal class MainKeyTextMeasure {
    private val paint = C47TextRenderer.newTextPaint()
    var fontSet = KeypadFontSet(null, null, null)

    // The label's ink span, at its size or the one given.
    fun inkWidth(label: MainKeyLabelInput, textSize: Float = label.textSize): Float {
        if (label.text.isBlank()) {
            return 0f
        }
        configure(label, textSize)
        return C47TextRenderer.inkSpan(label.text, paint).width
    }

    // The face's line height, descent minus ascent, at a size.
    fun lineHeight(label: MainKeyLabelInput, textSize: Float): Float {
        configure(label, textSize)
        return C47TextRenderer.fontMetricsHeight(paint, typeface = fontSet.labelFace, textSize = textSize)
    }

    // The size at which the label fits maxWidth, down to the fitted minimum.
    fun fittedSize(label: MainKeyLabelInput, baseSize: Float, maxWidth: Float): Float {
        if (label.text.isBlank() || maxWidth <= 0f) {
            return baseSize
        }
        configure(label, baseSize)
        return C47TextRenderer.fittedTextSize(
            label.text,
            paint,
            baseSize = baseSize,
            maxWidth = maxWidth,
            minScale = R47LabelLayoutPolicy.FITTED_TEXT_MIN_SCALE,
        )
    }

    fun labelSpec(
        slot: KeyRenderLabelSlot,
        label: MainKeyLabelInput,
        anchor: PointSpec,
        align: TextAlign,
        verticalAnchor: Int,
    ): LabelSpec? = C47TextRenderer.buildLabelSpec(
        id = slot.id,
        text = label.text,
        paint = paint,
        typeface = fontSet.labelFace,
        textSize = label.textSize,
        x = anchor.x,
        anchorY = anchor.y,
        color = label.color,
        align = align,
        verticalAnchor = verticalAnchor,
        alpha = label.alpha,
        visible = label.visible,
    )

    fun baselineY(spec: LabelSpec): Float = C47TextRenderer.baselineY(spec, fontSet.labelFace, paint)

    private fun configure(label: MainKeyLabelInput, textSize: Float) {
        C47TextRenderer.configureTextPaint(
            paint,
            typeface = fontSet.labelFace,
            textSize = textSize,
            align = TextAlign.LEFT,
            color = label.color,
        )
    }
}
