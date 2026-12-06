package io.github.ppigazzini.r47zen.render

import android.graphics.Color
import io.github.ppigazzini.r47zen.core.geometry.AccessibilitySpec
import io.github.ppigazzini.r47zen.core.geometry.KeyChromeSpec
import io.github.ppigazzini.r47zen.core.geometry.KeyRenderSpec
import io.github.ppigazzini.r47zen.core.geometry.LabelSpec
import io.github.ppigazzini.r47zen.core.geometry.LineAdornmentSpec
import io.github.ppigazzini.r47zen.core.geometry.LineSpec
import io.github.ppigazzini.r47zen.core.geometry.MainKeyAdornmentSlot
import io.github.ppigazzini.r47zen.core.geometry.MainKeyFrame
import io.github.ppigazzini.r47zen.core.geometry.MainKeyGeometrySpec
import io.github.ppigazzini.r47zen.core.geometry.MainKeyLabelInput
import io.github.ppigazzini.r47zen.core.geometry.MainKeyLabels
import io.github.ppigazzini.r47zen.core.geometry.MenuLabelMarkerSpec
import io.github.ppigazzini.r47zen.core.geometry.PointSpec
import io.github.ppigazzini.r47zen.core.geometry.R47KeySurfacePolicy
import io.github.ppigazzini.r47zen.core.geometry.R47LabelLayoutPolicy
import io.github.ppigazzini.r47zen.core.geometry.R47TopLabelSolverPolicy
import io.github.ppigazzini.r47zen.core.geometry.RectSpec
import io.github.ppigazzini.r47zen.core.geometry.TextAlign
import io.github.ppigazzini.r47zen.core.geometry.TopLabelGroupSpec
import io.github.ppigazzini.r47zen.core.geometry.TopLabelLaneGroupInput
import io.github.ppigazzini.r47zen.core.geometry.TopLabelLanePlacement
import io.github.ppigazzini.r47zen.core.model.KeySpeech
import io.github.ppigazzini.r47zen.core.model.KeypadKeySnapshot
import io.github.ppigazzini.r47zen.core.model.MainKeyLabelSlot
import io.github.ppigazzini.r47zen.core.model.MenuLabelMarkerStyle
import io.github.ppigazzini.r47zen.core.model.opensMenu
import kotlin.math.max

// What a main key's render spec is built from: its frame, its four labels as
// the key holds them, its scene state, the solver's top-label placement, and
// its body's fill for the press state.
internal data class MainKeySpecInput(
    val frame: MainKeyFrame,
    val labels: MainKeyLabels,
    val keyState: KeypadKeySnapshot,
    val placement: TopLabelLanePlacement,
    val fillColor: Int,
    val pressed: Boolean,
)

// The f and g row over the body. Each label's width is its ink span and,
// inside a boxed marker, the pad and the outline's stroke on both sides, so
// the gap runs between the boxes; the lane solver sees the same widths.
private data class TopLabelRow(
    val fWidth: Float,
    val gWidth: Float,
    val fInset: Float,
    val gInset: Float,
    val gap: Float,
    val hasG: Boolean,
    val groupLeft: Float,
    val baselineY: Float,
) {
    val groupWidth: Float
        get() = if (hasG) fWidth + gap + gWidth else fWidth
}

// Builds a main key's render spec, and the top-label lane solver's input, from
// a MainKeySpecInput, with no view: the chrome, the four labels, the f and g
// group with its menu markers, and the spoken name. Main thread only, as the
// measure it holds is.
internal class MainKeySpecBuilder(private val measure: MainKeyTextMeasure) {
    var markerStyle = MenuLabelMarkerStyle.DEFAULT

    fun build(input: MainKeySpecInput): KeyRenderSpec? {
        if (!input.frame.isMeasured) {
            return null
        }
        val bodyBounds = input.frame.surface
        val primarySpec = measure.labelSpec(
            MainKeyLabelSlot.PRIMARY,
            input.labels.primary,
            PointSpec(x = bodyBounds.centerX, y = bodyBounds.centerY),
            TextAlign.CENTER,
            C47TextRenderer.TEXT_ANCHOR_CENTER,
        )
        val row = topLabelRow(input, bodyBounds)
        val fSpec = row?.let {
            topLabelSpec(input, MainKeyLabelSlot.F, PointSpec(it.groupLeft + it.fInset, it.baselineY))
        }
        val gSpec = row?.takeIf { it.hasG }?.let {
            val gRight = it.groupLeft + it.fWidth + it.gap + it.gWidth - it.gInset
            topLabelSpec(input, MainKeyLabelSlot.G, PointSpec(gRight, it.baselineY))
        }
        val fourthLabelAnchor = fourthLabelAnchor(input, bodyBounds)
        val letterSpec = fourthLabelAnchor?.let {
            measure.labelSpec(
                MainKeyLabelSlot.LETTER,
                input.labels.letter,
                it,
                TextAlign.LEFT,
                C47TextRenderer.TEXT_ANCHOR_TOP,
            )
        }
        return KeyRenderSpec(
            chrome = chrome(input, bodyBounds),
            labels = listOfNotNull(primarySpec, fSpec, gSpec, letterSpec),
            adornments = listOfNotNull(
                fSpec?.let { marker(input, MainKeyLabelSlot.F, it) },
                gSpec?.let { marker(input, MainKeyLabelSlot.G, it) },
            ),
            accessibility = accessibility(input.keyState, primarySpec, fSpec, gSpec),
            geometry = MainKeyGeometrySpec(
                bodyBounds = bodyBounds,
                primaryAnchor = PointSpec(bodyBounds.centerX, bodyBounds.centerY),
                topLabelGroup = row?.let { topLabelGroup(it, bodyBounds, input.placement, fSpec, gSpec) },
                fourthLabelAnchor = fourthLabelAnchor,
            ),
        )
    }

    // The lane solver's view of this key's f and g group, its center offset by
    // viewLeft, the key's left edge in the row.
    fun laneInput(
        input: MainKeySpecInput,
        code: Int,
        viewLeft: Float,
        minLeftEdge: Float,
        maxRightEdge: Float,
    ): TopLabelLaneGroupInput? {
        if (!input.frame.isMeasured || !input.labels.f.shows) {
            return null
        }
        val hasG = input.labels.g.shows
        val cellScale = input.frame.cellScale
        val bodyBounds = input.frame.surface
        val baseTopLabelTextSize = R47LabelLayoutPolicy.TOP_F_G_LABEL_TEXT_SIZE * cellScale
        val fWidthAt = drawnWidthAt(input, MainKeyLabelSlot.F, baseTopLabelTextSize)
        val gWidthAt = drawnWidthAt(input, MainKeyLabelSlot.G, baseTopLabelTextSize)
        // A boxed marker's pad scales with its label, so it rides in the text
        // width; the outline's stroke does not, so it is the fixed width.
        return TopLabelLaneGroupInput(
            code = code,
            centerX = viewLeft + bodyBounds.centerX,
            bodyWidth = bodyBounds.width,
            fTextWidth = fWidthAt(1f),
            gTextWidth = if (hasG) gWidthAt(1f) else 0f,
            gapWidth = if (hasG) R47LabelLayoutPolicy.TOP_F_G_LABEL_HORIZONTAL_GAP * cellScale else 0f,
            maxShift = bodyBounds.width * R47TopLabelSolverPolicy.TOP_F_G_LABEL_MAX_SHIFT_FRACTION,
            minLeftEdge = minLeftEdge,
            maxRightEdge = maxRightEdge,
            fFixedWidth = markerStroke(input, MainKeyLabelSlot.F, baseTopLabelTextSize),
            gFixedWidth = if (hasG) markerStroke(input, MainKeyLabelSlot.G, baseTopLabelTextSize) else 0f,
            fWidthAt = fWidthAt,
            gWidthAt = gWidthAt,
        )
    }

    private fun topLabelRow(input: MainKeySpecInput, bodyBounds: RectSpec): TopLabelRow? {
        val labels = input.labels
        if (!labels.f.shows) {
            return null
        }
        val hasG = labels.g.shows
        val cellScale = input.frame.cellScale
        val baseTopLabelTextSize = R47LabelLayoutPolicy.TOP_F_G_LABEL_TEXT_SIZE * cellScale
        val fInset = markerSidePad(input, MainKeyLabelSlot.F, labels.f.textSize) +
            markerStroke(input, MainKeyLabelSlot.F, baseTopLabelTextSize) / 2f
        val gInset = markerSidePad(input, MainKeyLabelSlot.G, labels.g.textSize) +
            markerStroke(input, MainKeyLabelSlot.G, baseTopLabelTextSize) / 2f
        val fWidth = measure.inkWidth(labels.f) + 2f * fInset
        val gWidth = if (hasG) measure.inkWidth(labels.g) + 2f * gInset else 0f
        val gap = R47LabelLayoutPolicy.TOP_F_G_LABEL_HORIZONTAL_GAP * cellScale
        val groupWidth = if (hasG) fWidth + gap + gWidth else fWidth
        val groupLeft = bodyBounds.centerX - groupWidth / 2f + input.placement.centerShift
        val topLabelTranslationY = -R47LabelLayoutPolicy.TOP_F_G_LABEL_VERTICAL_LIFT * cellScale
        // A line's bottom sits its full height, descent minus ascent, below its top.
        val baselineY = topLabelTranslationY + measure.lineHeight(labels.f, baseTopLabelTextSize)
        return TopLabelRow(fWidth, gWidth, fInset, gInset, gap, hasG, groupLeft, baselineY)
    }

    // A label that opens a menu takes its marker's text color.
    private fun topLabelSpec(input: MainKeySpecInput, slot: MainKeyLabelSlot, anchor: PointSpec): LabelSpec? {
        val label = input.labels.top(slot)
        return measure.labelSpec(
            slot,
            if (input.keyState.opensMenu(slot)) {
                label.copy(color = MenuLabelMarkerGeometry.textColor(markerStyle, label.color))
            } else {
                label
            },
            anchor,
            if (slot == MainKeyLabelSlot.F) TextAlign.LEFT else TextAlign.RIGHT,
            C47TextRenderer.TEXT_ANCHOR_BOTTOM,
        )
    }

    private fun marker(input: MainKeySpecInput, slot: MainKeyLabelSlot, spec: LabelSpec): MenuLabelMarkerSpec? {
        if (!input.keyState.opensMenu(slot)) {
            return null
        }
        val marked = MarkedLabel(
            label = spec,
            baselineY = measure.baselineY(spec),
            color = C47TextRenderer.colorWithAlpha(input.labels.top(slot).color, spec.alpha),
            unscaledLabelSize = R47LabelLayoutPolicy.TOP_F_G_LABEL_TEXT_SIZE * input.frame.cellScale,
        )
        val markerSlot = if (slot == MainKeyLabelSlot.F) {
            MainKeyAdornmentSlot.F_MENU_MARKER
        } else {
            MainKeyAdornmentSlot.G_MENU_MARKER
        }
        return MenuLabelMarkerGeometry.marker(markerStyle, markerSlot.id, marked)
    }

    private fun markerSidePad(input: MainKeySpecInput, slot: MainKeyLabelSlot, labelSize: Float): Float =
        if (input.keyState.opensMenu(slot)) MenuLabelMarkerGeometry.sidePad(markerStyle, labelSize) else 0f

    private fun markerStroke(input: MainKeySpecInput, slot: MainKeyLabelSlot, unscaledLabelSize: Float): Float =
        if (input.keyState.opensMenu(slot)) MenuLabelMarkerGeometry.stroke(markerStyle, unscaledLabelSize) else 0f

    // The width a top label draws at a solver scale, a boxed marker's pads
    // included: measured at the size the key gives it for that scale, as build
    // measures it, once a scale, since the solver tries the same few scales
    // many times.
    private fun drawnWidthAt(input: MainKeySpecInput, slot: MainKeyLabelSlot, baseSize: Float): (Float) -> Float {
        val label = input.labels.top(slot)
        val widths = HashMap<Float, Float>()
        return { scale ->
            widths.getOrPut(scale) {
                val size = baseSize * scale
                measure.inkWidth(label, size) + 2f * markerSidePad(input, slot, size)
            }
        }
    }

    private companion object {
        // The pressed body's two lines, a highlight under its top edge and a
        // shadow over its bottom one, in design units scaled by the body.
        const val PRESSED_LINE_SIDE_INSET = 4f
        const val PRESSED_LINE_EDGE_INSET = 6f
        const val PRESSED_LINE_MIN_INSET = 2f
        const val PRESSED_HIGHLIGHT_STROKE = 2.2f
        const val PRESSED_SHADOW_STROKE = 2.8f
        const val PRESSED_LINE_MIN_STROKE = 1.5f
        val PRESSED_HIGHLIGHT_COLOR = Color.argb(112, 255, 244, 224)
        val PRESSED_SHADOW_COLOR = Color.argb(128, 18, 12, 8)

        fun chrome(input: MainKeySpecInput, bodyBounds: RectSpec): KeyChromeSpec {
            val bodyScale = input.frame.bodyScale
            return KeyChromeSpec(
                bounds = bodyBounds,
                fillColor = input.fillColor,
                cornerRadius = R47KeySurfacePolicy.MAIN_KEY_DRAW_CORNER_RADIUS * bodyScale,
                pressedAccents = if (input.pressed) pressedAccents(bodyBounds, bodyScale) else emptyList(),
            )
        }

        fun pressedAccents(rect: RectSpec, bodyScale: Float): List<LineAdornmentSpec> {
            val sideInset = max(PRESSED_LINE_SIDE_INSET * bodyScale, PRESSED_LINE_MIN_INSET)
            val edgeInset = max(PRESSED_LINE_EDGE_INSET * bodyScale, PRESSED_LINE_MIN_INSET)
            val topY = rect.top + edgeInset
            val bottomY = rect.bottom - edgeInset
            return listOf(
                LineAdornmentSpec(
                    id = MainKeyAdornmentSlot.PRESSED_HIGHLIGHT.id,
                    line = LineSpec(
                        start = PointSpec(rect.left + sideInset, topY),
                        end = PointSpec(rect.right - sideInset, topY),
                    ),
                    color = PRESSED_HIGHLIGHT_COLOR,
                    strokeWidth = max(PRESSED_HIGHLIGHT_STROKE * bodyScale, PRESSED_LINE_MIN_STROKE),
                ),
                LineAdornmentSpec(
                    id = MainKeyAdornmentSlot.PRESSED_SHADOW.id,
                    line = LineSpec(
                        start = PointSpec(rect.left + sideInset, bottomY),
                        end = PointSpec(rect.right - sideInset, bottomY),
                    ),
                    color = PRESSED_SHADOW_COLOR,
                    strokeWidth = max(PRESSED_SHADOW_STROKE * bodyScale, PRESSED_LINE_MIN_STROKE),
                ),
            )
        }
    }
}

private fun MainKeyLabels.top(slot: MainKeyLabelSlot): MainKeyLabelInput =
    if (slot == MainKeyLabelSlot.F) f else g

// The fourth label hangs off the body's right edge, at a fixed drop from its top.
private fun fourthLabelAnchor(input: MainKeySpecInput, bodyBounds: RectSpec): PointSpec? {
    if (!input.labels.letter.shows) {
        return null
    }
    val cellScale = input.frame.cellScale
    return PointSpec(
        x = bodyBounds.right +
            R47LabelLayoutPolicy.FOURTH_LABEL_X_OFFSET_FROM_MAIN_KEY_BODY_RIGHT * cellScale,
        y = R47LabelLayoutPolicy.FOURTH_LABEL_Y_OFFSET_FROM_MAIN_KEY_BODY_TOP * cellScale,
    )
}

// The group's ink bounds and the solver's terms, when the f label drew: with g
// when it drew too, else f alone.
private fun topLabelGroup(
    row: TopLabelRow,
    bodyBounds: RectSpec,
    placement: TopLabelLanePlacement,
    fSpec: LabelSpec?,
    gSpec: LabelSpec?,
): TopLabelGroupSpec? {
    val fBounds = fSpec?.bounds ?: return null
    val gBounds = gSpec?.bounds
    return TopLabelGroupSpec(
        bounds = if (gBounds == null) {
            fBounds
        } else {
            RectSpec(
                left = fBounds.left,
                top = minOf(fBounds.top, gBounds.top),
                right = gBounds.right,
                bottom = maxOf(fBounds.bottom, gBounds.bottom),
            )
        },
        groupCenterX = bodyBounds.centerX + placement.centerShift,
        groupLeft = row.groupLeft,
        corridorLeft = bodyBounds.left,
        corridorRight = bodyBounds.right,
        gapWidth = if (gBounds == null) 0f else row.gap,
        fLeft = row.groupLeft,
        gRight = if (gBounds == null) null else row.groupLeft + row.groupWidth,
        baselineY = row.baselineY,
        fScale = placement.fScale,
        gScale = placement.gScale,
    )
}

// A label mode that blanks the drawn labels keeps the key's name in spokenLabel.
private fun accessibility(
    keyState: KeypadKeySnapshot,
    primarySpec: LabelSpec?,
    fSpec: LabelSpec?,
    gSpec: LabelSpec?,
): AccessibilitySpec = AccessibilitySpec(
    keyState.spokenLabel ?: KeySpeech.mainKey(
        primary = primarySpec?.text.orEmpty(),
        f = fSpec?.text,
        g = gSpec?.text,
        fOpensMenu = keyState.opensMenu(MainKeyLabelSlot.F),
        gOpensMenu = keyState.opensMenu(MainKeyLabelSlot.G),
    ),
)
