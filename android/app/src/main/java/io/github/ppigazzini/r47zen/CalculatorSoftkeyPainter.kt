package io.github.ppigazzini.r47zen

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import kotlin.math.abs

internal class CalculatorSoftkeyPainter(
    private val defaultPrimaryColor: Int,
    private val letterColor: Int,
    private val mainKeyFillColor: Int,
    private val mainKeyPressedColor: Int,
    private val softkeyEmptyColor: Int,
    private val softkeyReverseColor: Int,
    private val softkeyReversePressedColor: Int,
    private val softkeyLightTextColor: Int,
    private val softkeyMetaLightColor: Int,
    private val softkeyValueLightColor: Int,
    private val softkeyValueTextColor: Int,
    private val softkeyPreviewColor: Int,
) {
    private data class SoftkeyRenderSpecCacheKey(
        val keyState: KeypadKeySnapshot,
        val fontSet: KeypadFontSet,
        val width: Int,
        val height: Int,
        val isPressed: Boolean,
    )

    private val softkeyFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val softkeyTextPaint = C47TextRenderer.newTextPaint(Paint.Align.CENTER)
    private val softkeyAuxPaint = C47TextRenderer.newTextPaint(Paint.Align.CENTER)
    private val softkeyValuePaint = C47TextRenderer.newTextPaint(Paint.Align.RIGHT)
    private val softkeyDecorPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeWidth = KeyVisualPolicy.SOFTKEY_DECOR_STROKE_WIDTH
    }
    private val softkeyDotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }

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
    private var cachedRenderSpecKey: SoftkeyRenderSpecCacheKey? = null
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
        drawRenderSpec(canvas, renderSpec)
    }

    internal fun buildRenderSpec(
        keyState: KeypadKeySnapshot,
        fontSet: KeypadFontSet,
        width: Int,
        height: Int,
        isPressed: Boolean,
    ): KeyRenderSpec {
        val cacheKey = SoftkeyRenderSpecCacheKey(
            keyState = keyState,
            fontSet = fontSet,
            width = width,
            height = height,
            isPressed = isPressed,
        )
        val cachedSpec = if (cacheKey == cachedRenderSpecKey) {
            cachedRenderSpec
        } else {
            null
        }
        if (cachedSpec != null) {
            return cachedSpec
        }

        val renderSpec = buildRenderSpecUncached(
            keyState = keyState,
            fontSet = fontSet,
            width = width,
            height = height,
            isPressed = isPressed,
        )
        cachedRenderSpecKey = cacheKey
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
        val showText = keyState.hasSceneFlag(KeypadSceneContract.SCENE_FLAG_SHOW_TEXT) &&
            keyState.auxLabel.isNotBlank()
        val showValue = keyState.hasSceneFlag(KeypadSceneContract.SCENE_FLAG_SHOW_VALUE) &&
            keyState.showValue != KeypadKeySnapshot.NO_VALUE
        val showOverlay = keyState.hasSceneFlag(KeypadSceneContract.SCENE_FLAG_SHOW_CB) &&
            keyState.overlayState >= 0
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
        val metaTextColor = if (reverseVideo) softkeyMetaLightColor else letterColor
        val valueTextColor = softkeyValueTextColor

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

        val valueFieldBounds = if (showValue) {
            val valueFieldRight = softkeyBounds.right - KeyVisualPolicy.SOFTKEY_VALUE_RIGHT_INSET
            val valueFieldWidth = softkeyBounds.width * KeyVisualPolicy.SOFTKEY_VALUE_WIDTH_RATIO
            RectSpec(
                left = valueFieldRight - valueFieldWidth,
                top = softkeyBounds.top + KeyVisualPolicy.SOFTKEY_VALUE_TOP_INSET,
                right = valueFieldRight,
                bottom = softkeyBounds.top + KeyVisualPolicy.SOFTKEY_VALUE_TOP_INSET +
                    (height * KeyVisualPolicy.SOFTKEY_VALUE_TEXT_SIZE_RATIO),
            )
        } else {
            null
        }
        val valueText = formatSoftkeyValue(keyState.showValue)
        if (showValue && valueText.isNotBlank()) {
            C47TextRenderer.buildFittedLabelSpec(
                id = SoftkeyLabelSlot.VALUE.id,
                text = valueText,
                paint = softkeyValuePaint,
                typeface = C47TypefacePolicy.standardFirst(
                    text = valueText,
                    fontSet = fontSet,
                ),
                baseSize = height * KeyVisualPolicy.SOFTKEY_VALUE_TEXT_SIZE_RATIO,
                maxWidth = softkeyBounds.width * KeyVisualPolicy.SOFTKEY_VALUE_WIDTH_RATIO,
                x = softkeyBounds.right - KeyVisualPolicy.SOFTKEY_VALUE_RIGHT_INSET,
                anchorY = softkeyBounds.top + KeyVisualPolicy.SOFTKEY_VALUE_TOP_INSET,
                color = valueTextColor,
                minScale = R47LabelLayoutPolicy.FITTED_TEXT_MIN_SCALE,
                align = Paint.Align.RIGHT,
                verticalAnchor = C47TextRenderer.TEXT_ANCHOR_TOP,
            )?.let(labels::add)
        }

        val overlayCenter = if (showOverlay) {
            PointSpec(
                softkeyBounds.right - KeyVisualPolicy.SOFTKEY_OVERLAY_CENTER_RIGHT_INSET,
                softkeyBounds.bottom - KeyVisualPolicy.SOFTKEY_OVERLAY_CENTER_BOTTOM_INSET,
            )
        } else {
            null
        }
        overlayCenter?.let { center ->
            adornments += buildSoftkeyOverlaySpec(
                overlayState = keyState.overlayState,
                fontSet = fontSet,
                height = height,
                center = center,
                color = decorColor,
            )
        }

        if (keyState.primaryLabel.isNotBlank()) {
            val primaryCenterY = if (showText) {
                softkeyBounds.top + (softkeyBounds.height * KeyVisualPolicy.SOFTKEY_PRIMARY_TOP_RATIO)
            } else {
                softkeyBounds.centerY
            }
            val reservedRight = if (showOverlay) {
                KeyVisualPolicy.SOFTKEY_PRIMARY_RIGHT_RESERVE_WITH_OVERLAY
            } else {
                KeyVisualPolicy.SOFTKEY_PRIMARY_SIDE_INSET
            }
            // Upstream draws a conversion pair as one key over two slots, its halves
            // meeting at the divider; on two keys each half sits against the edge
            // they share, so "kg ->" and "<- lbs" still read as one pair.
            val primaryAlign = when {
                keyState.hasSceneFlag(KeypadSceneContract.SCENE_FLAG_PAIR_LEFT) -> Paint.Align.RIGHT
                keyState.hasSceneFlag(KeypadSceneContract.SCENE_FLAG_PAIR_RIGHT) -> Paint.Align.LEFT
                else -> Paint.Align.CENTER
            }
            val primaryMaxWidth = softkeyBounds.width - reservedRight - KeyVisualPolicy.SOFTKEY_PRIMARY_SIDE_INSET
            val primaryX = when (primaryAlign) {
                Paint.Align.RIGHT -> softkeyBounds.right - reservedRight
                Paint.Align.LEFT -> softkeyBounds.left + KeyVisualPolicy.SOFTKEY_PRIMARY_SIDE_INSET
                else -> softkeyBounds.centerX
            }
            val primaryTypeface = C47TypefacePolicy.standardFirst(text = keyState.primaryLabel, fontSet = fontSet)
            fun primarySpec(size: Float, minScale: Float, textScaleX: Float) = C47TextRenderer.buildFittedLabelSpec(
                id = SoftkeyLabelSlot.PRIMARY.id,
                text = keyState.primaryLabel,
                paint = softkeyTextPaint,
                typeface = primaryTypeface,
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
                if (drawnWidth > primaryMaxWidth) {
                    primary = primarySpec(spec.textSize, 1f, spec.textScaleX * primaryMaxWidth / drawnWidth)
                }
            }
            primary?.let(labels::add)
        }

        if (showText) {
            C47TextRenderer.buildFittedLabelSpec(
                id = SoftkeyLabelSlot.AUX.id,
                text = keyState.auxLabel,
                paint = softkeyAuxPaint,
                typeface = C47TypefacePolicy.standardFirst(
                    text = keyState.auxLabel,
                    fontSet = fontSet,
                ),
                baseSize = height * KeyVisualPolicy.SOFTKEY_AUX_TEXT_SIZE_RATIO,
                maxWidth = softkeyBounds.width - KeyVisualPolicy.SOFTKEY_AUX_SIDE_INSET,
                x = softkeyBounds.centerX,
                anchorY = softkeyBounds.bottom - KeyVisualPolicy.SOFTKEY_AUX_BOTTOM_INSET,
                color = metaTextColor,
                minScale = R47LabelLayoutPolicy.FITTED_TEXT_MIN_SCALE,
                verticalAnchor = C47TextRenderer.TEXT_ANCHOR_BOTTOM,
            )?.let(labels::add)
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
                valueFieldBounds = valueFieldBounds,
                overlayCenter = overlayCenter,
                previewLine = previewLine,
            ),
        )
    }

    fun buildContentDescription(keyState: KeypadKeySnapshot): String {
        return buildAccessibilitySpec(keyState).contentDescription
    }

    private fun buildAccessibilitySpec(keyState: KeypadKeySnapshot): AccessibilitySpec {
        val aux = keyState.auxLabel.takeIf { keyState.hasSceneFlag(KeypadSceneContract.SCENE_FLAG_SHOW_TEXT) }
        return AccessibilitySpec(buildString {
            append(KeySpeech.softkey(keyState.primaryLabel, aux))
            val valueText = formatSoftkeyValue(keyState.showValue)
            if (valueText.isNotBlank()) {
                append(", ")
                append(valueText)
            }
        })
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
        overlayState: Int,
        fontSet: KeypadFontSet,
        height: Int,
        center: PointSpec,
        color: Int,
    ): SoftkeyOverlayAdornmentSpec {
        val size = KeyVisualPolicy.SOFTKEY_OVERLAY_SIZE
        return when (overlayState) {
            KeypadSceneContract.OVERLAY_RB_FALSE -> SoftkeyOverlayAdornmentSpec(
                id = SoftkeyAdornmentSlot.OVERLAY.id,
                kind = SoftkeyOverlayKind.RADIO_FALSE,
                center = center,
                color = color,
            )

            KeypadSceneContract.OVERLAY_RB_TRUE -> SoftkeyOverlayAdornmentSpec(
                id = SoftkeyAdornmentSlot.OVERLAY.id,
                kind = SoftkeyOverlayKind.RADIO_TRUE,
                center = center,
                color = color,
            )

            KeypadSceneContract.OVERLAY_CB_FALSE -> SoftkeyOverlayAdornmentSpec(
                id = SoftkeyAdornmentSlot.OVERLAY.id,
                kind = SoftkeyOverlayKind.CHECKBOX_FALSE,
                center = center,
                color = color,
                frameBounds = overlayMarkBounds(center, size),
            )

            KeypadSceneContract.OVERLAY_CB_TRUE -> SoftkeyOverlayAdornmentSpec(
                id = SoftkeyAdornmentSlot.OVERLAY.id,
                kind = SoftkeyOverlayKind.CHECKBOX_TRUE,
                center = center,
                color = color,
                frameBounds = overlayMarkBounds(center, size),
            )

            KeypadSceneContract.OVERLAY_MB_FALSE,
            KeypadSceneContract.OVERLAY_MB_TRUE -> {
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
                    typeface = C47TypefacePolicy.standardFirst(
                        text = "M",
                        fontSet = fontSet,
                    ),
                    baseSize = height * KeyVisualPolicy.SOFTKEY_OVERLAY_MB_TEXT_SIZE_RATIO,
                    maxWidth = KeyVisualPolicy.SOFTKEY_OVERLAY_MB_TEXT_MAX_WIDTH,
                    x = center.x,
                    anchorY = center.y - KeyVisualPolicy.SOFTKEY_OVERLAY_MB_TEXT_BASELINE_OFFSET,
                    color = color,
                    minScale = R47LabelLayoutPolicy.FITTED_TEXT_MIN_SCALE,
                )
                val underline = if (overlayState == KeypadSceneContract.OVERLAY_MB_TRUE) {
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
                SoftkeyOverlayAdornmentSpec(
                    id = SoftkeyAdornmentSlot.OVERLAY.id,
                    kind = if (overlayState == KeypadSceneContract.OVERLAY_MB_TRUE) {
                        SoftkeyOverlayKind.MENU_BADGE_TRUE
                    } else {
                        SoftkeyOverlayKind.MENU_BADGE_FALSE
                    },
                    center = center,
                    color = color,
                    frameBounds = frameBounds,
                    label = label,
                    underline = underline,
                )
            }

            else -> SoftkeyOverlayAdornmentSpec(
                id = SoftkeyAdornmentSlot.OVERLAY.id,
                kind = SoftkeyOverlayKind.RADIO_FALSE,
                center = center,
                color = color,
            )
        }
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
            auxLabel.isBlank() &&
            overlayState == KeypadKeySnapshot.NO_VALUE &&
            showValue == KeypadKeySnapshot.NO_VALUE
    }

    private fun drawRenderSpec(
        canvas: Canvas,
        renderSpec: KeyRenderSpec,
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

        renderSpec.label(SoftkeyLabelSlot.VALUE)?.let { valueLabel ->
            KeyRenderPainter.drawLabel(canvas, valueLabel, softkeyValuePaint)
        }

        renderSpec.adornment(SoftkeyAdornmentSlot.OVERLAY)?.let { overlay ->
            if (overlay is SoftkeyOverlayAdornmentSpec) {
                SoftkeyOverlayPainter.draw(
                    canvas = canvas,
                    overlay = overlay,
                    decorPaint = softkeyDecorPaint,
                    dotPaint = softkeyDotPaint,
                    auxPaint = softkeyAuxPaint,
                )
            }
        }

        renderSpec.label(SoftkeyLabelSlot.PRIMARY)?.let { primaryLabel ->
            KeyRenderPainter.drawLabel(canvas, primaryLabel, softkeyTextPaint)
        }

        renderSpec.label(SoftkeyLabelSlot.AUX)?.let { auxLabel ->
            KeyRenderPainter.drawLabel(canvas, auxLabel, softkeyAuxPaint)
        }

        SoftkeyMarks.draw(canvas, renderSpec, strikePaint = softkeyDecorPaint, markPaint = softkeyMarkPaint)
    }

    private fun formatSoftkeyValue(showValue: Int): String {
        return when (showValue) {
            KeypadKeySnapshot.NO_VALUE,
            -127 -> ""
            else -> {
                val prefix = if (showValue < 0) "-" else ""
                prefix + abs(showValue).toString()
            }
        }
    }

    private companion object {
        // A condensed label can still measure up to a pixel wide; a second pass takes
        // up most of that, and what remains falls inside the key's side inset.
        const val CONDENSE_PASSES = 2
    }
}
