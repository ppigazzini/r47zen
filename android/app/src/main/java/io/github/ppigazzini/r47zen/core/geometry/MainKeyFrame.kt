package io.github.ppigazzini.r47zen.core.geometry

// A main key's frame: the view's width, its body's size, and the design widths
// of its family. cellScale takes design units to pixels for the labels, and
// bodyScale for the body's own chrome.
internal data class MainKeyFrame(
    val viewWidth: Float,
    val bodyWidth: Float,
    val bodyHeight: Float,
    val designCellWidth: Float,
    val designButtonWidth: Float,
) {
    val isMeasured: Boolean
        get() = viewWidth > 0f && bodyWidth > 0f && bodyHeight > 0f

    val cellScale: Float
        get() = if (designCellWidth > 0f) viewWidth / designCellWidth else 1f

    val bodyScale: Float
        get() = if (designButtonWidth > 0f) bodyWidth / designButtonWidth else 1f

    // The painted body: the body inset by one design unit on each side, each
    // edge pushed out by half the optical width delta but kept one unit inside
    // the body's left edge and the view's right one.
    val surface: RectSpec
        get() {
            val inset = bodyScale
            val widthBonus = R47KeySurfacePolicy.MAIN_KEY_BODY_OPTICAL_WIDTH_DELTA * bodyScale
            val halfWidthBonus = widthBonus * 0.5f
            return RectSpec(
                left = (inset - halfWidthBonus).coerceAtLeast(inset),
                top = inset,
                right = (bodyWidth - inset + halfWidthBonus).coerceAtMost(viewWidth - inset),
                bottom = bodyHeight - inset,
            )
        }

    // The width the primary label may fill: the painted body's, less the
    // legend's horizontal padding.
    val primaryMaxWidth: Float
        get() = (surface.width - R47LabelLayoutPolicy.PRIMARY_LEGEND_HORIZONTAL_PADDING * bodyScale)
            .coerceAtLeast(0f)
}

// One main-key label as the key holds it: what the spec builder reads.
internal data class MainKeyLabelInput(
    val text: String,
    val textSize: Float,
    val color: Int,
    val alpha: Float,
    val visible: Boolean,
) {
    val shows: Boolean
        get() = visible && text.isNotBlank()
}

internal data class MainKeyLabels(
    val primary: MainKeyLabelInput,
    val f: MainKeyLabelInput,
    val g: MainKeyLabelInput,
    val letter: MainKeyLabelInput,
)
