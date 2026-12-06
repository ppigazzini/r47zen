package io.github.ppigazzini.r47zen.core.geometry

import io.github.ppigazzini.r47zen.core.model.KeyRenderLabelSlot

// A label's horizontal alignment on its anchor, the painter's to map to Android.
internal enum class TextAlign { LEFT, CENTER, RIGHT }

// How a stroked line ends, the painter's to map to Android.
internal enum class StrokeCap { BUTT, ROUND, SQUARE }

internal data class PointSpec(
    val x: Float,
    val y: Float,
)

internal data class RectSpec(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
) {
    val width: Float
        get() = right - left

    val height: Float
        get() = bottom - top

    val centerX: Float
        get() = (left + right) * 0.5f

    val centerY: Float
        get() = (top + bottom) * 0.5f
}

internal data class LineSpec(
    val start: PointSpec,
    val end: PointSpec,
)

internal data class KeyChromeSpec(
    val bounds: RectSpec,
    val fillColor: Int,
    val cornerRadius: Float,
    val pressedAccents: List<LineAdornmentSpec> = emptyList(),
)

internal data class LabelSpec(
    val id: String,
    val text: String,
    val visible: Boolean,
    val anchor: PointSpec,
    val bounds: RectSpec?,
    val textSize: Float,
    val color: Int,
    val align: TextAlign,
    val verticalAnchor: Int,
    val alpha: Float = 1f,
    val textScaleX: Float = 1f,
    // The pen's place from the anchor that aligns the label's ink span, not
    // its advance, on the anchor; bounds is that span.
    val penOffsetX: Float = 0f,
)

internal data class AccessibilitySpec(
    val contentDescription: String,
)

internal sealed interface AdornmentSpec {
    val id: String
}

internal sealed interface KeyRenderAdornmentSlot {
    val id: String
}

internal enum class MainKeyAdornmentSlot(override val id: String) : KeyRenderAdornmentSlot {
    PRESSED_HIGHLIGHT("main-pressed-highlight"),
    PRESSED_SHADOW("main-pressed-shadow"),
    F_MENU_MARKER("main-f-menu-marker"),
    G_MENU_MARKER("main-g-menu-marker"),
}

internal enum class SoftkeyAdornmentSlot(override val id: String) : KeyRenderAdornmentSlot {
    PREVIEW("preview-line"),
    OVERLAY("overlay"),
    OVERLAY_UNDERLINE("overlay-underline"),
    STRIKE_THROUGH("strike-through"),
    STRIKE_OUT("strike-out"),
    TICK("tick"),
    HATCH("hatch"),
    RIVETS("rivets"),
    DIVIDER("divider"),
    PRESSED_HIGHLIGHT("pressed-highlight"),
    PRESSED_SHADOW("pressed-shadow"),
}

internal data class LineAdornmentSpec(
    override val id: String,
    val line: LineSpec,
    val color: Int,
    val strokeWidth: Float,
    val strokeCap: StrokeCap = StrokeCap.ROUND,
) : AdornmentSpec

// Several lines of one color and width, such as a hatch.
internal data class LinesAdornmentSpec(
    override val id: String,
    val lines: List<LineSpec>,
    val color: Int,
    val strokeWidth: Float,
) : AdornmentSpec

// Filled circles of one radius and color, such as ASSIGN's rivets.
internal data class DotsAdornmentSpec(
    override val id: String,
    val centers: List<PointSpec>,
    val radius: Float,
    val color: Int,
) : AdornmentSpec

// The mark that says an f or g label opens a menu: a vector shape in the
// label's color, never part of its text. MenuLabelMarkerGeometry builds it.
internal data class MenuLabelMarkerSpec(
    override val id: String,
    val bounds: RectSpec,
    val color: Int,
    val shape: MenuLabelMarkerShape = MenuLabelMarkerShape.BAR,
    val cornerRadius: Float = 0f,
    val strokeWidth: Float = 0f,
) : AdornmentSpec

// BAR and OUTLINE are drawn after the label; FILL before it, so the label sits
// inside it.
internal enum class MenuLabelMarkerShape {
    BAR,
    OUTLINE,
    FILL,
}

internal enum class SoftkeyOverlayKind {
    RADIO_FALSE,
    RADIO_TRUE,
    CHECKBOX_FALSE,
    CHECKBOX_TRUE,
    MENU_BADGE_FALSE,
    MENU_BADGE_TRUE,
}

internal data class SoftkeyOverlayAdornmentSpec(
    override val id: String,
    val kind: SoftkeyOverlayKind,
    val center: PointSpec,
    val color: Int,
    val frameBounds: RectSpec? = null,
    val label: LabelSpec? = null,
    val underline: LineAdornmentSpec? = null,
) : AdornmentSpec

internal sealed interface GeometrySpec

internal data class TopLabelGroupSpec(
    val bounds: RectSpec,
    val groupCenterX: Float,
    val groupLeft: Float,
    val corridorLeft: Float,
    val corridorRight: Float,
    val gapWidth: Float,
    val fLeft: Float,
    val gRight: Float?,
    val baselineY: Float,
    val fScale: Float,
    val gScale: Float,
)

internal data class MainKeyGeometrySpec(
    val bodyBounds: RectSpec,
    val primaryAnchor: PointSpec,
    val topLabelGroup: TopLabelGroupSpec?,
    val fourthLabelAnchor: PointSpec?,
) : GeometrySpec

internal data class SoftkeyGeometrySpec(
    val bodyBounds: RectSpec,
    val overlayCenter: PointSpec? = null,
    val previewLine: LineSpec? = null,
) : GeometrySpec

internal data class KeyRenderSpec(
    val chrome: KeyChromeSpec?,
    val labels: List<LabelSpec>,
    val adornments: List<AdornmentSpec>,
    val accessibility: AccessibilitySpec,
    val geometry: GeometrySpec? = null,
)

// The lookups run on every draw, so they are index loops: an iterator would
// allocate wherever the runtime does not elide it.
internal fun KeyRenderSpec.label(id: String): LabelSpec? {
    for (index in labels.indices) {
        val label = labels[index]
        if (label.id == id) {
            return label
        }
    }
    return null
}

internal fun KeyRenderSpec.label(slot: KeyRenderLabelSlot): LabelSpec? {
    return label(slot.id)
}

internal fun KeyRenderSpec.adornment(id: String): AdornmentSpec? {
    for (index in adornments.indices) {
        val adornment = adornments[index]
        if (adornment.id == id) {
            return adornment
        }
    }
    return null
}

internal fun KeyRenderSpec.adornment(slot: KeyRenderAdornmentSlot): AdornmentSpec? {
    return adornment(slot.id)
}
