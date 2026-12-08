package io.github.ppigazzini.r47zen.render

import android.graphics.Canvas
import android.graphics.Paint
import io.github.ppigazzini.r47zen.core.geometry.AccessibilitySpec
import io.github.ppigazzini.r47zen.core.geometry.AdornmentSpec
import io.github.ppigazzini.r47zen.core.geometry.KeyChromeSpec
import io.github.ppigazzini.r47zen.core.geometry.KeyRenderSpec
import io.github.ppigazzini.r47zen.core.geometry.KeyVisualPolicy
import io.github.ppigazzini.r47zen.core.geometry.LabelSpec
import io.github.ppigazzini.r47zen.core.geometry.LineAdornmentSpec
import io.github.ppigazzini.r47zen.core.geometry.LineSpec
import io.github.ppigazzini.r47zen.core.geometry.PointSpec
import io.github.ppigazzini.r47zen.core.geometry.R47KeySurfacePolicy
import io.github.ppigazzini.r47zen.core.geometry.R47LabelLayoutPolicy
import io.github.ppigazzini.r47zen.core.geometry.R47ReferenceGeometry
import io.github.ppigazzini.r47zen.core.geometry.RectSpec
import io.github.ppigazzini.r47zen.core.geometry.SoftkeyAdornmentSlot
import io.github.ppigazzini.r47zen.core.geometry.SoftkeyGeometrySpec
import io.github.ppigazzini.r47zen.core.geometry.SoftkeyOverlayAdornmentSpec
import io.github.ppigazzini.r47zen.core.geometry.SoftkeyOverlayKind
import io.github.ppigazzini.r47zen.core.geometry.TextAlign
import io.github.ppigazzini.r47zen.core.geometry.adornment
import io.github.ppigazzini.r47zen.core.geometry.label
import io.github.ppigazzini.r47zen.core.model.KeySpeech
import io.github.ppigazzini.r47zen.core.model.KeypadKeySnapshot
import io.github.ppigazzini.r47zen.core.model.KeypadSceneContract
import io.github.ppigazzini.r47zen.core.model.SoftkeyLabelSlot
import io.github.ppigazzini.r47zen.core.model.SoftkeyMark
import io.github.ppigazzini.r47zen.core.model.hasSceneFlag

internal class CalculatorSoftkeyPainter(
    private val defaultPrimaryColor: Int,
    private val mainKeyFillColor: Int,
    private val mainKeyPressedColor: Int,
    private val softkeyEmptyColor: Int,
    private val softkeyReverseColor: Int,
    private val softkeyReversePressedColor: Int,
    private val softkeyLightTextColor: Int,
    private val softkeyValueLightColor: Int,
    private val softkeyPreviewColor: Int,
) {
    private val softkeyFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val softkeyTextPaint = C47TextRenderer.newTextPaint(Paint.Align.CENTER)
    private val softkeyAuxPaint = C47TextRenderer.newTextPaint(Paint.Align.CENTER)
    private val softkeyDecorPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeWidth = KeyVisualPolicy.SOFTKEY_DECOR_STROKE_WIDTH
    }
    private val softkeyDotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val overlayPainter = SoftkeyOverlayPainter(softkeyDecorPaint, softkeyDotPaint, softkeyAuxPaint)

    // Upstream's tick, hatch, rivets, and divider: each draw sets its width, cap, and
    // style here, so it leaves the paints above, which SoftkeyOverlayPainter takes as
    // set up, as they were.
    private val softkeyMarkPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    // Flags an empty slot may carry and stay empty: upstream draws ASSIGN's rivets over
    // an empty MyAlpha slot an item can go to.
    private val emptySoftkeyDecorationFlags =
        KeypadSceneContract.SCENE_FLAG_PREVIEW_TARGET or
            KeypadSceneContract.SCENE_FLAG_DOTTED_ROW or
            KeypadSceneContract.SCENE_FLAG_TICK or
            KeypadSceneContract.SCENE_FLAG_HATCH or
            KeypadSceneContract.SCENE_FLAG_RIVETS or
            KeypadSceneContract.SCENE_FLAG_PAIR_LEFT or
            KeypadSceneContract.SCENE_FLAG_PAIR_RIGHT or
            KeypadSceneContract.SCENE_FLAG_DOUBLE_DIVIDER
    // The inputs the cached spec was built from, compared in place, so a draw
    // that reuses the spec allocates nothing.
    private var cachedKeyState: KeypadKeySnapshot? = null
    private var cachedFontSet: KeypadFontSet? = null
    private var cachedWidth = 0
    private var cachedHeight = 0
    private var cachedPressed = false
    private var cachedRenderSpec: KeyRenderSpec? = null

    fun draw(
        canvas: Canvas,
        keyState: KeypadKeySnapshot,
        fontSet: KeypadFontSet,
        width: Int,
        height: Int,
        isPressed: Boolean,
    ) {
        val renderSpec = buildRenderSpec(
            keyState = keyState,
            fontSet = fontSet,
            width = width,
            height = height,
            isPressed = isPressed,
        )
        drawRenderSpec(canvas, renderSpec, fontSet)
    }

    internal fun buildRenderSpec(
        keyState: KeypadKeySnapshot,
        fontSet: KeypadFontSet,
        width: Int,
        height: Int,
        isPressed: Boolean,
    ): KeyRenderSpec {
        val cached = cachedRenderSpec
        val fits = keyState == cachedKeyState && fontSet == cachedFontSet &&
            width == cachedWidth && height == cachedHeight && isPressed == cachedPressed
        if (cached != null && fits) {
            return cached
        }

        val renderSpec = buildRenderSpecUncached(
            keyState = keyState,
            fontSet = fontSet,
            width = width,
            height = height,
            isPressed = isPressed,
        )
        cachedKeyState = keyState
        cachedFontSet = fontSet
        cachedWidth = width
        cachedHeight = height
        cachedPressed = isPressed
        cachedRenderSpec = renderSpec
        return renderSpec
    }

    private fun buildRenderSpecUncached(
        keyState: KeypadKeySnapshot,
        fontSet: KeypadFontSet,
        width: Int,
        height: Int,
        isPressed: Boolean,
    ): KeyRenderSpec {
        val reverseVideo = keyState.hasSceneFlag(KeypadSceneContract.SCENE_FLAG_REVERSE_VIDEO)
        // An UNKNOWN mark, a code upstream numbers and this app does not, draws
        // nothing and reserves no room, rather than a guessed mark.
        val shownMark = keyState.mark?.takeIf {
            it != SoftkeyMark.UNKNOWN && keyState.hasSceneFlag(KeypadSceneContract.SCENE_FLAG_SHOW_CB)
        }
        val showOverlay = shownMark != null
        val emptySoftkeySlot = keyState.isEmptySoftkeySlot()

        val softkeyBounds = RectSpec(
            left = KeyVisualPolicy.SOFTKEY_OUTER_INSET,
            top = KeyVisualPolicy.SOFTKEY_OUTER_INSET,
            right = width - KeyVisualPolicy.SOFTKEY_OUTER_INSET,
            bottom = height - KeyVisualPolicy.SOFTKEY_OUTER_INSET,
        )

        // A blank softkey takes the press like any other, so it shows it.
        val fillColor = when {
            emptySoftkeySlot && !isPressed -> softkeyEmptyColor
            reverseVideo && isPressed -> softkeyReversePressedColor
            reverseVideo -> softkeyReverseColor
            isPressed -> mainKeyPressedColor
            else -> mainKeyFillColor
        }
        val decorColor = if (reverseVideo) softkeyLightTextColor else defaultPrimaryColor
        val primaryTextColor = if (reverseVideo) softkeyLightTextColor else defaultPrimaryColor

        softkeyDecorPaint.color = decorColor
        softkeyDotPaint.color = decorColor

        val softkeySurfaceScale = width / R47ReferenceGeometry.STANDARD_KEY_WIDTH
        val cornerRadius = R47KeySurfacePolicy.SOFTKEY_DRAW_CORNER_RADIUS * softkeySurfaceScale
        val chrome = KeyChromeSpec(
            bounds = softkeyBounds,
            fillColor = fillColor,
            cornerRadius = cornerRadius,
            pressedAccents = if (isPressed) {
                buildPressedAccentSpecs(
                    bounds = softkeyBounds,
                    width = width,
                    reverseVideo = reverseVideo,
                )
            } else {
                emptyList()
            },
        )

        val labels = mutableListOf<LabelSpec>()
        val adornments = mutableListOf<AdornmentSpec>()

        val previewLine = if (keyState.hasSceneFlag(KeypadSceneContract.SCENE_FLAG_PREVIEW_TARGET)) {
            LineSpec(
                start = PointSpec(
                    softkeyBounds.left + KeyVisualPolicy.SOFTKEY_PREVIEW_LINE_SIDE_INSET,
                    softkeyBounds.bottom - KeyVisualPolicy.SOFTKEY_PREVIEW_LINE_BOTTOM_INSET,
                ),
                end = PointSpec(
                    softkeyBounds.right - KeyVisualPolicy.SOFTKEY_PREVIEW_LINE_SIDE_INSET,
                    softkeyBounds.bottom - KeyVisualPolicy.SOFTKEY_PREVIEW_LINE_BOTTOM_INSET,
                ),
            )
        } else {
            null
        }
        previewLine?.let { line ->
            adornments += LineAdornmentSpec(
                id = SoftkeyAdornmentSlot.PREVIEW.id,
                line = line,
                color = softkeyPreviewColor,
                strokeWidth = KeyVisualPolicy.SOFTKEY_DECOR_STROKE_WIDTH,
            )
        }

        val overlayCenter = if (showOverlay) {
            PointSpec(
                softkeyBounds.right - KeyVisualPolicy.SOFTKEY_OVERLAY_CENTER_RIGHT_INSET,
                softkeyBounds.bottom - KeyVisualPolicy.SOFTKEY_OVERLAY_CENTER_BOTTOM_INSET,
            )
        } else {
            null
        }
        if (overlayCenter != null && shownMark != null) {
            buildSoftkeyOverlaySpec(
                mark = shownMark,
                fontSet = fontSet,
                height = height,
                center = overlayCenter,
                color = decorColor,
            )?.let { adornments += it }
        }

        // A key too narrow to leave its label any room between the side inset
        // and the right reserve, as a window too small for the keypad lays a
        // softkey out, draws no label, as upstream trims a label to the room
        // it has. With room, every condense pass below narrows the label.
        val reservedRight = if (showOverlay) {
            KeyVisualPolicy.SOFTKEY_PRIMARY_RIGHT_RESERVE_WITH_OVERLAY
        } else {
            KeyVisualPolicy.SOFTKEY_PRIMARY_SIDE_INSET
        }
        val primaryMaxWidth = softkeyBounds.width - reservedRight - KeyVisualPolicy.SOFTKEY_PRIMARY_SIDE_INSET
        if (keyState.primaryLabel.isNotBlank() && primaryMaxWidth > 0f) {
            val primaryCenterY = softkeyBounds.centerY
            // Upstream draws a conversion pair as one key over two slots, its halves
            // meeting at the divider; on two keys each half sits against the edge
            // they share, so "kg ->" and "<- lbs" still read as one pair.
            val primaryAlign = when {
                keyState.hasSceneFlag(KeypadSceneContract.SCENE_FLAG_PAIR_LEFT) -> TextAlign.RIGHT
                keyState.hasSceneFlag(KeypadSceneContract.SCENE_FLAG_PAIR_RIGHT) -> TextAlign.LEFT
                else -> TextAlign.CENTER
            }
            val primaryX = when (primaryAlign) {
                TextAlign.RIGHT -> softkeyBounds.right - reservedRight
                TextAlign.LEFT -> softkeyBounds.left + KeyVisualPolicy.SOFTKEY_PRIMARY_SIDE_INSET
                else -> softkeyBounds.centerX
            }
            fun primarySpec(size: Float, minScale: Float, textScaleX: Float) = C47TextRenderer.buildFittedLabelSpec(
                id = SoftkeyLabelSlot.PRIMARY.id,
                text = keyState.primaryLabel,
                paint = softkeyTextPaint,
                typeface = fontSet.labelFace,
                baseSize = size,
                maxWidth = primaryMaxWidth,
                x = primaryX,
                anchorY = primaryCenterY,
                color = primaryTextColor,
                minScale = minScale,
                align = primaryAlign,
                textScaleX = textScaleX,
            )
            // On the LCD upstream sets a wide label's glyphs a pixel closer together
            // (softmenus.c, compressString) and trims one that does not fit even so; the
            // text here is what it drew. This key is proportioned otherwise, so a label
            // still wider than it at the size the fit chose condenses horizontally at
            // that size, rather than run over the key's edge.
            var primary = primarySpec(
                size = R47LabelLayoutPolicy.DEFAULT_PRIMARY_LEGEND_TEXT_SIZE * softkeySurfaceScale,
                minScale = R47LabelLayoutPolicy.FITTED_TEXT_MIN_SCALE,
                textScaleX = 1f,
            )
            repeat(CONDENSE_PASSES) {
                val spec = primary ?: return@repeat
                val drawnWidth = spec.bounds?.width ?: return@repeat
                if (drawnWidth > primaryMaxWidth + CONDENSE_SLACK) {
                    primary = primarySpec(spec.textSize, 1f, spec.textScaleX * primaryMaxWidth / drawnWidth)
                }
            }
            primary?.let(labels::add)
        }

        adornments += SoftkeyMarks.specs(
            keyState = keyState,
            bounds = softkeyBounds,
            em = R47LabelLayoutPolicy.DEFAULT_PRIMARY_LEGEND_TEXT_SIZE * softkeySurfaceScale,
            textColor = decorColor,
            fillColor = fillColor,
        )

        return KeyRenderSpec(
            chrome = chrome,
            labels = labels,
            adornments = adornments,
            accessibility = buildAccessibilitySpec(keyState),
            geometry = SoftkeyGeometrySpec(
                bodyBounds = softkeyBounds,
                overlayCenter = overlayCenter,
                previewLine = previewLine,
            ),
        )
    }

    fun buildContentDescription(keyState: KeypadKeySnapshot): String {
        return buildAccessibilitySpec(keyState).contentDescription
    }

    private fun buildAccessibilitySpec(keyState: KeypadKeySnapshot): AccessibilitySpec {
        return AccessibilitySpec(KeySpeech.softkey(keyState.primaryLabel))
    }

    private fun buildPressedAccentSpecs(
        bounds: RectSpec,
        width: Int,
        reverseVideo: Boolean,
    ): List<LineAdornmentSpec> {
        val edgeInset = width * 0.055f
        val topY = bounds.top + width * 0.045f
        val bottomY = bounds.bottom - width * 0.04f
        val highlightColor = if (reverseVideo) {
            C47TextRenderer.colorWithAlpha(softkeyLightTextColor, 84f / 255f)
        } else {
            C47TextRenderer.colorWithAlpha(softkeyValueLightColor, 112f / 255f)
        }
        val shadowColor = C47TextRenderer.colorWithAlpha(mainKeyFillColor, 132f / 255f)

        return listOf(
            LineAdornmentSpec(
                id = SoftkeyAdornmentSlot.PRESSED_HIGHLIGHT.id,
                line = LineSpec(
                    start = PointSpec(bounds.left + edgeInset, topY),
                    end = PointSpec(bounds.right - edgeInset, topY),
                ),
                color = highlightColor,
                strokeWidth = width * 0.012f,
            ),
            LineAdornmentSpec(
                id = SoftkeyAdornmentSlot.PRESSED_SHADOW.id,
                line = LineSpec(
                    start = PointSpec(bounds.left + edgeInset, bottomY),
                    end = PointSpec(bounds.right - edgeInset, bottomY),
                ),
                color = shadowColor,
                strokeWidth = width * 0.014f,
            ),
        )
    }

    private fun buildSoftkeyOverlaySpec(
        mark: SoftkeyMark,
        fontSet: KeypadFontSet,
        height: Int,
        center: PointSpec,
        color: Int,
    ): SoftkeyOverlayAdornmentSpec? {
        val size = KeyVisualPolicy.SOFTKEY_OVERLAY_SIZE
        return when (mark) {
            SoftkeyMark.RADIO_FALSE -> SoftkeyOverlayAdornmentSpec(
                id = SoftkeyAdornmentSlot.OVERLAY.id,
                kind = SoftkeyOverlayKind.RADIO_FALSE,
                center = center,
                color = color,
            )

            SoftkeyMark.RADIO_TRUE -> SoftkeyOverlayAdornmentSpec(
                id = SoftkeyAdornmentSlot.OVERLAY.id,
                kind = SoftkeyOverlayKind.RADIO_TRUE,
                center = center,
                color = color,
            )

            SoftkeyMark.CHECK_FALSE -> SoftkeyOverlayAdornmentSpec(
                id = SoftkeyAdornmentSlot.OVERLAY.id,
                kind = SoftkeyOverlayKind.CHECKBOX_FALSE,
                center = center,
                color = color,
                frameBounds = overlayMarkBounds(center, size),
            )

            SoftkeyMark.CHECK_TRUE -> SoftkeyOverlayAdornmentSpec(
                id = SoftkeyAdornmentSlot.OVERLAY.id,
                kind = SoftkeyOverlayKind.CHECKBOX_TRUE,
                center = center,
                color = color,
                frameBounds = overlayMarkBounds(center, size),
            )

            SoftkeyMark.MENU_FALSE -> buildMenuBadgeSpec(on = false, fontSet, height, center, color)
            SoftkeyMark.MENU_TRUE -> buildMenuBadgeSpec(on = true, fontSet, height, center, color)
            SoftkeyMark.UNKNOWN -> null
        }
    }

    private fun buildMenuBadgeSpec(
        on: Boolean,
        fontSet: KeypadFontSet,
        height: Int,
        center: PointSpec,
        color: Int,
    ): SoftkeyOverlayAdornmentSpec {
        val frameBounds = RectSpec(
            left = center.x - KeyVisualPolicy.SOFTKEY_OVERLAY_MB_HALF_WIDTH,
            top = center.y - KeyVisualPolicy.SOFTKEY_OVERLAY_MB_HALF_HEIGHT,
            right = center.x + KeyVisualPolicy.SOFTKEY_OVERLAY_MB_HALF_WIDTH,
            bottom = center.y + KeyVisualPolicy.SOFTKEY_OVERLAY_MB_HALF_HEIGHT,
        )
        val label = C47TextRenderer.buildFittedLabelSpec(
            id = SoftkeyLabelSlot.OVERLAY_MENU.id,
            text = "M",
            paint = softkeyAuxPaint,
            typeface = fontSet.labelFace,
            baseSize = height * KeyVisualPolicy.SOFTKEY_OVERLAY_MB_TEXT_SIZE_RATIO,
            maxWidth = KeyVisualPolicy.SOFTKEY_OVERLAY_MB_TEXT_MAX_WIDTH,
            x = center.x,
            anchorY = center.y - KeyVisualPolicy.SOFTKEY_OVERLAY_MB_TEXT_BASELINE_OFFSET,
            color = color,
            minScale = R47LabelLayoutPolicy.FITTED_TEXT_MIN_SCALE,
        )
        val underline = if (on) {
            LineAdornmentSpec(
                id = SoftkeyAdornmentSlot.OVERLAY_UNDERLINE.id,
                line = LineSpec(
                    start = PointSpec(
                        center.x + KeyVisualPolicy.SOFTKEY_OVERLAY_MB_UNDERLINE_START_X,
                        center.y + KeyVisualPolicy.SOFTKEY_OVERLAY_MB_UNDERLINE_Y,
                    ),
                    end = PointSpec(
                        center.x + KeyVisualPolicy.SOFTKEY_OVERLAY_MB_UNDERLINE_END_X,
                        center.y + KeyVisualPolicy.SOFTKEY_OVERLAY_MB_UNDERLINE_Y,
                    ),
                ),
                color = color,
                strokeWidth = KeyVisualPolicy.SOFTKEY_DECOR_STROKE_WIDTH,
            )
        } else {
            null
        }
        return SoftkeyOverlayAdornmentSpec(
            id = SoftkeyAdornmentSlot.OVERLAY.id,
            kind = if (on) SoftkeyOverlayKind.MENU_BADGE_TRUE else SoftkeyOverlayKind.MENU_BADGE_FALSE,
            center = center,
            color = color,
            frameBounds = frameBounds,
            label = label,
            underline = underline,
        )
    }

    private fun overlayMarkBounds(center: PointSpec, size: Float): RectSpec {
        val extent = size * KeyVisualPolicy.SOFTKEY_OVERLAY_MARK_HALF_EXTENT_RATIO
        return RectSpec(
            left = center.x - extent,
            top = center.y - extent,
            right = center.x + extent,
            bottom = center.y + extent,
        )
    }

    private fun KeypadKeySnapshot.isEmptySoftkeySlot(): Boolean {
        val contentSceneFlags = sceneFlags and emptySoftkeyDecorationFlags.inv()
        return contentSceneFlags == KeypadSceneContract.SCENE_FLAG_SOFTKEY &&
            !isEnabled &&
            primaryLabel.isBlank() &&
            mark == null
    }

    private fun drawRenderSpec(
        canvas: Canvas,
        renderSpec: KeyRenderSpec,
        fontSet: KeypadFontSet,
    ) {
        renderSpec.chrome?.let { chrome ->
            KeyRenderPainter.drawChrome(
                canvas = canvas,
                chrome = chrome,
                fillPaint = softkeyFillPaint,
                strokePaint = softkeyDecorPaint,
            )
        }

        renderSpec.adornment(SoftkeyAdornmentSlot.PREVIEW)?.let { preview ->
            if (preview is LineAdornmentSpec) {
                KeyRenderPainter.drawLine(canvas, preview, softkeyDecorPaint)
            }
        }

        renderSpec.adornment(SoftkeyAdornmentSlot.OVERLAY)?.let { overlay ->
            if (overlay is SoftkeyOverlayAdornmentSpec) {
                overlayPainter.draw(canvas, overlay, fontSet)
            }
        }

        renderSpec.label(SoftkeyLabelSlot.PRIMARY)?.let { primaryLabel ->
            KeyRenderPainter.drawLabel(canvas, primaryLabel, softkeyTextPaint, fontSet)
        }

        SoftkeyMarks.draw(canvas, renderSpec, strikePaint = softkeyDecorPaint, markPaint = softkeyMarkPaint)
    }

    private companion object {
        // A label is condensed only past a pixel over its room, a pixel that falls
        // inside the key's side inset, so one the fit sized a hair over keeps its
        // scale; each pass takes up what the last left.
        const val CONDENSE_SLACK = 1f
        const val CONDENSE_PASSES = 4
    }
}
