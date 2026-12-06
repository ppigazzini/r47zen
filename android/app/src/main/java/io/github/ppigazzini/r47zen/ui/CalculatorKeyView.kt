package io.github.ppigazzini.r47zen.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.util.AttributeSet
import android.util.TypedValue
import android.view.View
import android.widget.TextView
import androidx.constraintlayout.widget.ConstraintLayout
import androidx.core.graphics.toColorInt
import androidx.core.view.isVisible
import io.github.ppigazzini.r47zen.core.geometry.R47KeySurfacePolicy
import io.github.ppigazzini.r47zen.core.geometry.R47LabelLayoutPolicy
import io.github.ppigazzini.r47zen.core.geometry.R47ReferenceGeometry
import io.github.ppigazzini.r47zen.core.geometry.R47TopLabelSolverPolicy
import io.github.ppigazzini.r47zen.core.geometry.TopLabelLaneGroupInput
import io.github.ppigazzini.r47zen.core.geometry.TopLabelLanePlacement
import io.github.ppigazzini.r47zen.core.model.KeySpeech
import io.github.ppigazzini.r47zen.core.model.KeypadKeyFamily
import io.github.ppigazzini.r47zen.core.model.KeypadKeySnapshot
import io.github.ppigazzini.r47zen.core.model.KeypadSceneContract
import io.github.ppigazzini.r47zen.core.model.KeypadSlotSpec
import io.github.ppigazzini.r47zen.core.model.KeypadSnapshot
import io.github.ppigazzini.r47zen.core.model.MainKeyLabelSlot
import io.github.ppigazzini.r47zen.core.model.MenuLabelMarkerStyle
import io.github.ppigazzini.r47zen.core.model.labelRole
import io.github.ppigazzini.r47zen.core.model.opensMenu
import io.github.ppigazzini.r47zen.render.AccessibilitySpec
import io.github.ppigazzini.r47zen.render.C47TextRenderer
import io.github.ppigazzini.r47zen.render.C47TypefacePolicy
import io.github.ppigazzini.r47zen.render.CalculatorSoftkeyPainter
import io.github.ppigazzini.r47zen.render.KeyChromeSpec
import io.github.ppigazzini.r47zen.render.KeyRenderPainter
import io.github.ppigazzini.r47zen.render.KeyRenderSpec
import io.github.ppigazzini.r47zen.render.KeypadFontSet
import io.github.ppigazzini.r47zen.render.LabelSpec
import io.github.ppigazzini.r47zen.render.LineAdornmentSpec
import io.github.ppigazzini.r47zen.render.LineSpec
import io.github.ppigazzini.r47zen.render.MainKeyAdornmentSlot
import io.github.ppigazzini.r47zen.render.MainKeyGeometrySpec
import io.github.ppigazzini.r47zen.render.MarkedLabel
import io.github.ppigazzini.r47zen.render.MenuLabelMarkerGeometry
import io.github.ppigazzini.r47zen.render.MenuLabelMarkerShape
import io.github.ppigazzini.r47zen.render.MenuLabelMarkerSpec
import io.github.ppigazzini.r47zen.render.PointSpec
import io.github.ppigazzini.r47zen.render.RectSpec
import io.github.ppigazzini.r47zen.render.TextAlign
import io.github.ppigazzini.r47zen.render.TopLabelGroupSpec
import io.github.ppigazzini.r47zen.render.label
import kotlin.math.max

// With smoothLabels, every label set in the standard face is drawn through
// ScaledPixelText, from the font's pixels, its stairs straightened by
// triangulation; without it, as vector text, the font's design pixels
// hard-edged.

private data class MainKeyStyleSpec(
    val fontSize: Float,
    val primaryTextColor: Int,
    val idleFillColor: Int,
    val pressedFillColor: Int,
)

class CalculatorKeyView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null, defStyleAttr: Int = 0
) : ConstraintLayout(context, attrs, defStyleAttr) {

    companion object {
        internal val defaultPrimaryColor = Color.WHITE
        private val defaultPrimaryDarkColor = Color.BLACK
        private val fAccentColor = Color.rgb(255, 195, 111)
        private val fPressedColor = Color.rgb(255, 216, 162)
        private val gAccentColor = Color.rgb(142, 218, 254)
        private val gPressedColor = Color.rgb(193, 235, 254)
        private val fgAccentColor = fAccentColor
        private val fgPressedColor = fPressedColor
        private val alphaAccentColor = "#E36C50".toColorInt()
        private val letterColor = "#A5A5A5".toColorInt()
        private val fourthLabelColor = Color.rgb(223, 223, 223)
        private val longPressColor = "#D4D8DD".toColorInt()
        internal val mainKeyFillColor = Color.rgb(64, 64, 64)
        internal val mainKeyPressedColor = "#744A2E".toColorInt()
        private val softkeyEmptyColor = Color.rgb(32, 32, 32)
        internal val softkeyReverseColor = Color.rgb(96, 96, 96)
        private val softkeyReversePressedColor = mainKeyPressedColor
        internal val softkeyLightTextColor = "#F4F7F9".toColorInt()
        private val softkeyValueLightColor = Color.rgb(240, 191, 122)
        private val softkeyPreviewColor = Color.rgb(229, 171, 90)
    }

    private val buttonView = View(context)
    private val mainKeyLabelMirrors = MainKeyLabelMirrors(
        context = context,
        fourthLabelColor = fourthLabelColor,
        fAccentColor = fAccentColor,
        gAccentColor = gAccentColor,
    )
    val primaryLabel: TextView
        get() = mainKeyLabelMirrors.primaryLabel
    val fLabel: TextView
        get() = mainKeyLabelMirrors.fLabel
    val gLabel: TextView
        get() = mainKeyLabelMirrors.gLabel
    val alphaLabel = TextView(context)
    val letterLabel: TextView
        get() = mainKeyLabelMirrors.letterLabel

    var keyCode: Int = 0
    private var isFnKey: Boolean = false
    private var usesLetterSpacer = true
    private var keepLetterSpacerInvisible = false
    private var fontSet = KeypadFontSet(null, null, null)
    private var softkeyState = KeypadKeySnapshot.EMPTY
    private var mainKeyState = KeypadKeySnapshot.EMPTY
    private var mainKeyRenderSpec: KeyRenderSpec? = null
    private var currentShiftFOn = false
    private var currentShiftGOn = false
    private var topLabelPlacement = TopLabelLanePlacement.DEFAULT
    private var menuLabelMarkerStyle = MenuLabelMarkerStyle.DEFAULT
    private var designCellWidth = R47ReferenceGeometry.STANDARD_PITCH
    private var designButtonWidth = R47ReferenceGeometry.STANDARD_KEY_WIDTH
    private val mainKeyRect = RectF()
    private val mainKeyFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val mainKeyLabelPaint = C47TextRenderer.newTextPaint()
    private val mainKeyMarkerPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val mainKeyMeasurementPaint = C47TextRenderer.newTextPaint()
    private val mainKeyPressedHighlightPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val softkeyPainter = CalculatorSoftkeyPainter(
        defaultPrimaryColor = defaultPrimaryColor,
        mainKeyFillColor = mainKeyFillColor,
        mainKeyPressedColor = mainKeyPressedColor,
        softkeyEmptyColor = softkeyEmptyColor,
        softkeyReverseColor = softkeyReverseColor,
        softkeyReversePressedColor = softkeyReversePressedColor,
        softkeyLightTextColor = softkeyLightTextColor,
        softkeyValueLightColor = softkeyValueLightColor,
        softkeyPreviewColor = softkeyPreviewColor,
    )
    init {
        // Critical: Allow drawing outside bounds
        clipChildren = false
        clipToPadding = false
        setWillNotDraw(false)

        buttonView.id = View.generateViewId()
        val btnParams = LayoutParams(0, 0)
        btnParams.topToTop = LayoutParams.PARENT_ID
        btnParams.bottomToBottom = LayoutParams.PARENT_ID
        btnParams.startToStart = LayoutParams.PARENT_ID
        btnParams.endToEnd = LayoutParams.PARENT_ID
        btnParams.horizontalBias = 0f
        btnParams.verticalBias = 0f
        btnParams.matchConstraintPercentHeight = R47KeySurfacePolicy.MAIN_KEY_BODY_HEIGHT_FRACTION_OF_VIEW
        buttonView.setBackgroundColor(Color.TRANSPARENT)
        addView(buttonView, btnParams)

        primaryLabel.setTextColor(Color.WHITE)

        alphaLabel.id = View.generateViewId()
        alphaLabel.visibility = View.GONE

        isClickable = false
        buttonView.isClickable = false
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        updateFontSize(currentShiftFOn, currentShiftGOn)
        updateFaceplateOffsets()
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        super.onLayout(changed, left, top, right, bottom)
        updateFaceplateOffsets()
    }

    private fun updateFontSize(fOn: Boolean, gOn: Boolean) {
        currentShiftFOn = fOn
        currentShiftGOn = gOn

        if (isFnKey || width <= 0) {
            return
        }

        val referenceCellToViewWidthScale = if (designCellWidth > 0f) width.toFloat() / designCellWidth else 1f
        val primarySize = mainKeyStyleSpec(mainKeyState.styleRole).fontSize * referenceCellToViewWidthScale
        val topLabelTextSize = R47LabelLayoutPolicy.TOP_F_G_LABEL_TEXT_SIZE * referenceCellToViewWidthScale
        val primaryMaxWidth = primaryLabelMaxWidthPx(referenceCellToViewWidthScale)
        val resolvedPrimarySize = normalizedTextSizePx(primaryLabel, primarySize)
        val resolvedFLabelTextSize = normalizedTextSizePx(fLabel, topLabelTextSize * topLabelPlacement.fScale)
        val resolvedGLabelTextSize = normalizedTextSizePx(gLabel, topLabelTextSize * topLabelPlacement.gScale)
        val resolvedLetterLabelTextSize = normalizedTextSizePx(
            letterLabel,
            R47LabelLayoutPolicy.FOURTH_LABEL_TEXT_SIZE * referenceCellToViewWidthScale,
        )

        primaryLabel.setTextSize(
            TypedValue.COMPLEX_UNIT_PX,
            fittedTextSizePx(primaryLabel, resolvedPrimarySize, primaryMaxWidth),
        )
        primaryLabel.textScaleX = 1f
        fLabel.setTextSize(TypedValue.COMPLEX_UNIT_PX, resolvedFLabelTextSize)
        gLabel.setTextSize(TypedValue.COMPLEX_UNIT_PX, resolvedGLabelTextSize)
        letterLabel.setTextSize(TypedValue.COMPLEX_UNIT_PX, resolvedLetterLabelTextSize)
        refreshMainKeyRenderSpec()
    }

    private fun fittedTextSizePx(labelView: TextView, baseSize: Float, maxWidth: Float): Float {
        val text = labelView.text?.toString().orEmpty()
        if (text.isBlank() || maxWidth <= 0f) {
            return baseSize
        }

        configureMeasurementPaint(
            labelView = labelView,
            typeface = labelView.typeface,
            textSize = baseSize,
        )
        return C47TextRenderer.fittedTextSize(
            text,
            mainKeyMeasurementPaint,
            baseSize = baseSize,
            maxWidth = maxWidth,
            minScale = R47LabelLayoutPolicy.FITTED_TEXT_MIN_SCALE,
        )
    }

    private fun normalizedTextSizePx(labelView: TextView, requestedSize: Float): Float {
        if (requestedSize <= 0f) {
            return requestedSize
        }

        val referenceTypeface = fontSet.standard ?: return requestedSize
        val targetTypeface = labelView.typeface ?: return requestedSize
        if (targetTypeface == referenceTypeface) {
            return requestedSize
        }

        val referenceHeight = fontMetricsHeight(labelView, referenceTypeface, requestedSize)
        val targetHeight = fontMetricsHeight(labelView, targetTypeface, requestedSize)
        if (referenceHeight <= 0f || targetHeight <= 0f) {
            return requestedSize
        }

        // Preserve the configured label-size envelope when a taller font is selected.
        return (requestedSize * (referenceHeight / targetHeight))
            .coerceAtMost(requestedSize)
    }

    private fun configureMeasurementPaint(
        labelView: TextView,
        typeface: Typeface?,
        textSize: Float,
    ) {
        C47TextRenderer.configureTextPaint(
            mainKeyMeasurementPaint,
            typeface = typeface,
            textSize = textSize,
            align = TextAlign.LEFT,
            color = labelView.currentTextColor,
            textScaleX = labelView.textScaleX,
        )
    }

    private fun primaryLabelMaxWidthPx(referenceCellToViewWidthScale: Float): Float {
        val buttonWidth = when {
            buttonView.width > 0 -> buttonView.width.toFloat()
            designButtonWidth > 0f -> designButtonWidth * referenceCellToViewWidthScale
            else -> 0f
        }
        if (buttonWidth <= 0f) {
            return 0f
        }

        val referenceBodyToViewWidthScale =
            if (designButtonWidth > 0f) buttonWidth / designButtonWidth else 1f
        val bodyWidth = if (buttonView.width > 0) {
            updateMainKeySurfaceRect(mainKeyRect, referenceBodyToViewWidthScale)
            mainKeyRect.width()
        } else {
            buttonWidth - (2f * referenceBodyToViewWidthScale) +
                (R47KeySurfacePolicy.MAIN_KEY_BODY_OPTICAL_WIDTH_DELTA * referenceBodyToViewWidthScale)
        }
        val horizontalPadding =
            R47LabelLayoutPolicy.PRIMARY_LEGEND_HORIZONTAL_PADDING * referenceBodyToViewWidthScale
        return (bodyWidth - horizontalPadding).coerceAtLeast(0f)
    }

    private fun measureTextWidth(labelView: TextView, textSize: Float = labelView.textSize): Float {
        val text = labelView.text?.toString().orEmpty()
        if (text.isBlank()) {
            return 0f
        }
        configureMeasurementPaint(
            labelView = labelView,
            typeface = labelView.typeface,
            textSize = textSize,
        )
        return C47TextRenderer.inkSpan(text, mainKeyMeasurementPaint).width
    }

    private fun fontMetricsHeight(labelView: TextView, typeface: Typeface?, textSize: Float): Float {
        configureMeasurementPaint(
            labelView = labelView,
            typeface = typeface,
            textSize = textSize,
        )
        return C47TextRenderer.fontMetricsHeight(
            mainKeyMeasurementPaint,
            typeface = typeface,
            textSize = textSize,
        )
    }

    private fun resetLabelLayout() {
        mainKeyLabelMirrors.resetGeometry()
    }

    private fun updateFaceplateOffsets() {
        refreshMainKeyRenderSpec()
    }

    private fun updateMainKeySurfaceRect(targetRect: RectF, referenceBodyToViewWidthScale: Float) {
        val inset = referenceBodyToViewWidthScale
        val widthBonus = R47KeySurfacePolicy.MAIN_KEY_BODY_OPTICAL_WIDTH_DELTA * referenceBodyToViewWidthScale
        val halfWidthBonus = widthBonus * 0.5f
        targetRect.set(
            (buttonView.left.toFloat() + inset - halfWidthBonus).coerceAtLeast(inset),
            buttonView.top.toFloat() + inset,
            (buttonView.right.toFloat() - inset + halfWidthBonus).coerceAtMost(width.toFloat() - inset),
            buttonView.bottom.toFloat() - inset,
        )
    }

    internal fun currentMainKeyBodyWidthForTest(): Float {
        if (isFnKey) {
            return 0f
        }

        val buttonWidth = buttonView.width.toFloat()
        if (buttonWidth <= 0f || buttonView.height <= 0) {
            return 0f
        }

        val referenceBodyToViewWidthScale = if (designButtonWidth > 0f) {
            buttonWidth / designButtonWidth
        } else {
            1f
        }
        updateMainKeySurfaceRect(mainKeyRect, referenceBodyToViewWidthScale)
        return mainKeyRect.width()
    }

    // Swap the fonts of a key already set. The labels take the new typefaces on
    // the next updateLabels, which reapplies every label's role.
    internal fun setFontSet(fonts: KeypadFontSet) {
        fontSet = fonts
        mainKeyLabelMirrors.applyFonts(fonts)
        invalidate()
    }

    internal fun setKey(slot: KeypadSlotSpec, fonts: KeypadFontSet) {
        this.keyCode = slot.code
        this.isFnKey = slot.isFunctionKey
        this.fontSet = fonts
        mainKeyLabelMirrors.applyFonts(fonts)

        if (slot.isFunctionKey) {
            softkeyState = KeypadKeySnapshot.EMPTY
            mainKeyState = KeypadKeySnapshot.EMPTY
            fLabel.visibility = View.GONE
            gLabel.visibility = View.GONE
            letterLabel.visibility = View.GONE
            primaryLabel.visibility = View.GONE
            buttonView.visibility = View.INVISIBLE
            mainKeyRenderSpec = null
            invalidate()
        } else {
            buttonView.visibility = View.VISIBLE
            fLabel.visibility = View.VISIBLE
            gLabel.visibility = View.VISIBLE
            letterLabel.visibility = View.VISIBLE
            primaryLabel.visibility = View.VISIBLE
            resetLabelLayout()
            configureMainKeySurface(slot.family)
            usesLetterSpacer = slot.usesLetterSpacer
            keepLetterSpacerInvisible = slot.keepLetterSpacerInvisible

            if (!slot.usesLetterSpacer) {
                letterLabel.visibility = View.GONE
            } else {
                letterLabel.visibility = if (keepLetterSpacerInvisible) View.INVISIBLE else View.VISIBLE
            }

            primaryLabel.setTextColor(defaultPrimaryColor)
            mainKeyState = KeypadKeySnapshot.EMPTY
            mainKeyRenderSpec = null
        }
    }

    private fun mainKeyStyleSpec(styleRole: Int): MainKeyStyleSpec {
        return when (styleRole) {
            KeypadSceneContract.STYLE_SHIFT_F -> MainKeyStyleSpec(
                fontSize = R47LabelLayoutPolicy.SHIFT_STYLE_PRIMARY_LEGEND_TEXT_SIZE,
                primaryTextColor = defaultPrimaryDarkColor,
                idleFillColor = fAccentColor,
                pressedFillColor = fPressedColor,
            )

            KeypadSceneContract.STYLE_SHIFT_G -> MainKeyStyleSpec(
                fontSize = R47LabelLayoutPolicy.SHIFT_STYLE_PRIMARY_LEGEND_TEXT_SIZE,
                primaryTextColor = defaultPrimaryDarkColor,
                idleFillColor = gAccentColor,
                pressedFillColor = gPressedColor,
            )

            KeypadSceneContract.STYLE_SHIFT_FG -> MainKeyStyleSpec(
                fontSize = R47LabelLayoutPolicy.SHIFT_STYLE_PRIMARY_LEGEND_TEXT_SIZE,
                primaryTextColor = defaultPrimaryDarkColor,
                idleFillColor = fgAccentColor,
                pressedFillColor = fgPressedColor,
            )

            KeypadSceneContract.STYLE_ALPHA -> MainKeyStyleSpec(
                fontSize = R47LabelLayoutPolicy.DEFAULT_PRIMARY_LEGEND_TEXT_SIZE,
                primaryTextColor = defaultPrimaryDarkColor,
                idleFillColor = alphaAccentColor,
                pressedFillColor = alphaAccentColor,
            )

            KeypadSceneContract.STYLE_NUMERIC -> MainKeyStyleSpec(
                fontSize = R47LabelLayoutPolicy.NUMERIC_PRIMARY_LEGEND_TEXT_SIZE,
                primaryTextColor = defaultPrimaryColor,
                idleFillColor = mainKeyFillColor,
                pressedFillColor = mainKeyPressedColor,
            )

            else -> MainKeyStyleSpec(
                fontSize = R47LabelLayoutPolicy.DEFAULT_PRIMARY_LEGEND_TEXT_SIZE,
                primaryTextColor = defaultPrimaryColor,
                idleFillColor = mainKeyFillColor,
                pressedFillColor = mainKeyPressedColor,
            )
        }
    }

    private fun configureMainKeySurface(family: KeypadKeyFamily) {
        val letterRatio: Float
        when (family) {
            KeypadKeyFamily.STANDARD -> {
                designCellWidth = R47ReferenceGeometry.STANDARD_PITCH
                designButtonWidth = R47ReferenceGeometry.STANDARD_KEY_WIDTH
                letterRatio = R47KeySurfacePolicy.STANDARD_KEY_FOURTH_LABEL_STRIP_WIDTH_FRACTION
            }

            KeypadKeyFamily.ENTER -> {
                designCellWidth = R47ReferenceGeometry.ENTER_WIDTH
                designButtonWidth = R47ReferenceGeometry.ENTER_WIDTH
                letterRatio = 0f
            }

            KeypadKeyFamily.NUMERIC_MATRIX -> {
                designCellWidth = R47ReferenceGeometry.MATRIX_PITCH
                designButtonWidth = R47ReferenceGeometry.MATRIX_KEY_WIDTH
                letterRatio = R47KeySurfacePolicy.MATRIX_KEY_FOURTH_LABEL_STRIP_WIDTH_FRACTION
            }

            KeypadKeyFamily.BASE_OPERATOR -> {
                designCellWidth = R47ReferenceGeometry.STANDARD_KEY_WIDTH
                designButtonWidth = R47ReferenceGeometry.STANDARD_KEY_WIDTH
                letterRatio = 0f
            }

            KeypadKeyFamily.SOFTKEY -> error("Softkeys use the dedicated function-key drawing path")
        }

        val buttonParams = buttonView.layoutParams as LayoutParams
        buttonParams.matchConstraintPercentWidth = (1f - letterRatio).coerceIn(0f, 1f)
        buttonParams.horizontalBias = 0f
        buttonParams.endToEnd = LayoutParams.PARENT_ID

        buttonView.layoutParams = buttonParams
    }

    private fun primaryTypefaceFor(): Typeface? {
        return C47TypefacePolicy.standardFirst(
            text = mainKeyState.primaryLabel,
            fontSet = fontSet,
        )
    }

    private fun applyLabelRole(
        labelView: TextView,
        role: Int,
        defaultColor: Int,
        forcedColor: Int? = null,
    ) {
        labelView.typeface = when (labelView) {
            primaryLabel -> primaryTypefaceFor()
            fLabel, gLabel, letterLabel -> C47TypefacePolicy.standardFirst(
                text = labelView.text,
                fontSet = fontSet,
            )
            else -> fontSet.standard
        }
        labelView.setTextColor(
            forcedColor ?: when (role) {
                KeypadSceneContract.TEXT_ROLE_LONGPRESS -> longPressColor
                else -> defaultColor
            },
        )
    }

    private fun usesStaticSingleShiftBadgeColorOverride(keyState: KeypadKeySnapshot): Boolean {
        return keyState.layoutClass == KeypadSceneContract.LAYOUT_CLASS_STATIC_SINGLE &&
            keyCode in 11..12 &&
            keyState.fLabel.isNotBlank() &&
            keyState.gLabel.isBlank()
    }

    private fun applySceneStyling(keyState: KeypadKeySnapshot) {
        primaryLabel.setTextColor(mainKeyStyleSpec(keyState.styleRole).primaryTextColor)
        primaryLabel.typeface = primaryTypefaceFor()
        val forcedStaticSingleShiftBadgeColor = if (usesStaticSingleShiftBadgeColorOverride(keyState)) {
            letterColor
        } else {
            null
        }
        applyLabelRole(
            fLabel,
            keyState.labelRole(KeypadSceneContract.LABEL_F),
            if (keyState.layoutClass == KeypadSceneContract.LAYOUT_CLASS_STATIC_SINGLE) letterColor else fAccentColor,
            forcedStaticSingleShiftBadgeColor,
        )
        applyLabelRole(
            gLabel,
            keyState.labelRole(KeypadSceneContract.LABEL_G),
            gAccentColor,
        )
        applyLabelRole(
            letterLabel,
            keyState.labelRole(KeypadSceneContract.LABEL_LETTER),
            fourthLabelColor,
        )
    }

    private fun applyLabelVisibility(keyState: KeypadKeySnapshot) {
        primaryLabel.visibility = View.VISIBLE
        val hasFLabel = keyState.fLabel.isNotBlank()
        fLabel.visibility = if (hasFLabel) View.VISIBLE else View.INVISIBLE
        gLabel.visibility = if (hasFLabel && keyState.gLabel.isNotBlank()) View.VISIBLE else View.INVISIBLE
        if (!usesLetterSpacer) {
            letterLabel.visibility = View.GONE
        } else if (
            keyState.layoutClass == KeypadSceneContract.LAYOUT_CLASS_ALPHA ||
                keepLetterSpacerInvisible ||
                keyState.letterLabel.isBlank()
        ) {
            letterLabel.visibility = View.INVISIBLE
        } else {
            letterLabel.visibility = View.VISIBLE
        }

        if (keyState.layoutClass == KeypadSceneContract.LAYOUT_CLASS_STATIC_SINGLE) {
            gLabel.visibility = View.GONE
        }
    }

    private fun applyEnabledState(enabled: Boolean) {
        // A softkey takes every press, blank or not, as the GTK simulator sends every
        // press: the core decides what it does, from NOP in program entry to closing
        // SHOW or filling a slot in ASSIGN. For a softkey, enabled false only says
        // upstream drew nothing on it, which the painter draws as an empty slot. A held
        // key stays enabled, because Android gives a disabled view's touch listener no
        // release.
        isEnabled = isFnKey || enabled || isPressed
        alpha = if (isFnKey || enabled) 1f else 0.45f
        if (!isFnKey) {
            buttonView.alpha = if (enabled) 1f else 0.45f
            mainKeyLabelMirrors.applyEnabledAlpha(enabled)
        }
    }

    // A screen reader announces a key as a button it can activate.
    override fun getAccessibilityClassName(): CharSequence = android.widget.Button::class.java.name

    internal fun updateLabels(snapshot: KeypadSnapshot) {
        val keyState = snapshot.keyStateFor(keyCode)
        val resolvedShiftFOn = snapshot.shiftF
        val resolvedShiftGOn = snapshot.shiftG || snapshot.alphaOn

        applyEnabledState(keyState.isEnabled)

        if (isFnKey) {
            softkeyState = keyState
            mainKeyState = KeypadKeySnapshot.EMPTY
            contentDescription = keyState.spokenLabel ?: softkeyPainter.buildContentDescription(keyState)
            invalidate()
        } else {
            mainKeyState = keyState
            primaryLabel.text = keyState.primaryLabel
            fLabel.text = keyState.fLabel
            gLabel.text = keyState.gLabel
            letterLabel.text = keyState.letterLabel
            currentShiftFOn = resolvedShiftFOn
            currentShiftGOn = resolvedShiftGOn
            applySceneStyling(keyState)
            applyLabelVisibility(keyState)
            updateFontSize(currentShiftFOn, currentShiftGOn)
            refreshMainKeyRenderSpec()
            requestLayout()
            invalidate()
        }
    }

    internal fun buildTopLabelLaneInput(
        minLeftEdge: Float = Float.NEGATIVE_INFINITY,
        maxRightEdge: Float = Float.POSITIVE_INFINITY,
    ): TopLabelLaneGroupInput? {
        if (isFnKey || width <= 0) {
            return null
        }

        val hasFLabel = fLabel.isVisible && fLabel.text.isNotBlank()
        val hasGLabel = hasFLabel && gLabel.isVisible && gLabel.text.isNotBlank()
        if (!hasFLabel) {
            return null
        }

        val buttonWidth = buttonView.width.toFloat()
        if (buttonWidth <= 0f || buttonView.height <= 0) {
            return null
        }

        val referenceCellToViewWidthScale = if (designCellWidth > 0f) {
            width.toFloat() / designCellWidth
        } else {
            1f
        }
        val referenceBodyToViewWidthScale = if (designButtonWidth > 0f) {
            buttonWidth / designButtonWidth
        } else {
            1f
        }
        updateMainKeySurfaceRect(mainKeyRect, referenceBodyToViewWidthScale)

        val baseTopLabelTextSize = R47LabelLayoutPolicy.TOP_F_G_LABEL_TEXT_SIZE * referenceCellToViewWidthScale
        // A boxed marker's pad scales with its label, so it rides in the text
        // width; the outline's stroke does not, so it is the fixed width.
        val fTextWidth = drawnWidthAt(fLabel, MainKeyLabelSlot.F, baseTopLabelTextSize)(1f)
        val gTextWidth = if (hasGLabel) {
            drawnWidthAt(gLabel, MainKeyLabelSlot.G, baseTopLabelTextSize)(1f)
        } else {
            0f
        }
        val gapWidth = if (hasGLabel) {
            R47LabelLayoutPolicy.TOP_F_G_LABEL_HORIZONTAL_GAP * referenceCellToViewWidthScale
        } else {
            0f
        }
        return TopLabelLaneGroupInput(
            code = keyCode,
            centerX = left + mainKeyRect.centerX(),
            bodyWidth = mainKeyRect.width(),
            fTextWidth = fTextWidth,
            gTextWidth = gTextWidth,
            gapWidth = gapWidth,
            maxShift = mainKeyRect.width() * R47TopLabelSolverPolicy.TOP_F_G_LABEL_MAX_SHIFT_FRACTION,
            minLeftEdge = minLeftEdge,
            maxRightEdge = maxRightEdge,
            fFixedWidth = markerStroke(MainKeyLabelSlot.F, baseTopLabelTextSize),
            gFixedWidth = if (hasGLabel) markerStroke(MainKeyLabelSlot.G, baseTopLabelTextSize) else 0f,
            fWidthAt = drawnWidthAt(fLabel, MainKeyLabelSlot.F, baseTopLabelTextSize),
            gWidthAt = drawnWidthAt(gLabel, MainKeyLabelSlot.G, baseTopLabelTextSize),
        )
    }

    // The width a top label draws at a solver scale, a boxed marker's pads
    // included: measured at the size updateFontSize gives it for that scale, as
    // buildMainKeyRenderSpec measures it, once a scale, since the solver tries
    // the same few scales many times.
    private fun drawnWidthAt(labelView: TextView, slot: MainKeyLabelSlot, baseSize: Float): (Float) -> Float {
        val widths = HashMap<Float, Float>()
        return { scale ->
            widths.getOrPut(scale) {
                val size = normalizedTextSizePx(labelView, baseSize * scale)
                measureTextWidth(labelView, size) + 2f * markerSidePad(slot, size)
            }
        }
    }

    internal fun currentMainKeyBodyHorizontalBounds(): Pair<Float, Float>? {
        if (isFnKey) {
            return null
        }

        val buttonWidth = buttonView.width.toFloat()
        if (buttonWidth <= 0f || buttonView.height <= 0) {
            return null
        }

        val referenceBodyToViewWidthScale = if (designButtonWidth > 0f) {
            buttonWidth / designButtonWidth
        } else {
            1f
        }
        updateMainKeySurfaceRect(mainKeyRect, referenceBodyToViewWidthScale)
        return (left + mainKeyRect.left) to (left + mainKeyRect.right)
    }

    internal fun hasMeasuredTopLabelAnchors(): Boolean {
        return width > 0 && buttonView.width > 0 && buttonView.height > 0
    }

    internal fun applyTopLabelPlacement(placement: TopLabelLanePlacement?) {
        val resolvedPlacement = placement ?: TopLabelLanePlacement.DEFAULT
        if (topLabelPlacement == resolvedPlacement) {
            return
        }
        val scaleChanged =
            topLabelPlacement.fScale != resolvedPlacement.fScale ||
                topLabelPlacement.gScale != resolvedPlacement.gScale
        topLabelPlacement = resolvedPlacement
        if (scaleChanged) {
            updateFontSize(currentShiftFOn, currentShiftGOn)
            requestLayout()
        } else {
            updateFaceplateOffsets()
        }
        invalidate()
    }

    internal fun currentTopLabelPlacementForTest(): TopLabelLanePlacement {
        return topLabelPlacement
    }

    internal fun currentFontSetForTest(): KeypadFontSet {
        return fontSet
    }

    internal fun currentSoftkeyRenderSpecForTest(): KeyRenderSpec? {
        if (!isFnKey) {
            return null
        }
        return softkeyPainter.buildRenderSpec(softkeyState, fontSet, width, height, isPressed)
    }

    internal fun currentMainKeyRenderSpecForTest(): KeyRenderSpec? {
        refreshMainKeyRenderSpec()
        return mainKeyRenderSpec
    }

    override fun setPressed(pressed: Boolean) {
        super.setPressed(pressed)
        if (!isFnKey) {
            refreshMainKeyRenderSpec()
        }
        invalidate()
    }

    private fun refreshMainKeyRenderSpec() {
        if (isFnKey) {
            mainKeyRenderSpec = null
            return
        }
        mainKeyRenderSpec = buildMainKeyRenderSpec()
        syncLabelMirrorGeometry(mainKeyRenderSpec)
        // The only writer of a main key's name. A layout pass and a press rebuild the
        // spec, so a second writer would be overwritten by whichever ran last.
        contentDescription = mainKeyRenderSpec?.accessibility?.contentDescription
            ?: mainKeyState.spokenLabel
            ?: KeySpeech.mainKey(mainKeyState)
    }

    private fun buildMainKeyRenderSpec(): KeyRenderSpec? {
        if (width <= 0) {
            return null
        }

        val buttonWidth = buttonView.width.toFloat()
        if (buttonWidth <= 0f || buttonView.height <= 0) {
            return null
        }

        val referenceCellToViewWidthScale = if (designCellWidth > 0f) {
            width.toFloat() / designCellWidth
        } else {
            1f
        }
        val referenceBodyToViewWidthScale = if (designButtonWidth > 0f) {
            buttonWidth / designButtonWidth
        } else {
            1f
        }
        val cornerRadius = R47KeySurfacePolicy.MAIN_KEY_DRAW_CORNER_RADIUS * referenceBodyToViewWidthScale
        updateMainKeySurfaceRect(mainKeyRect, referenceBodyToViewWidthScale)
        val bodyBounds = RectSpec(
            left = mainKeyRect.left,
            top = mainKeyRect.top,
            right = mainKeyRect.right,
            bottom = mainKeyRect.bottom,
        )
        val styleSpec = mainKeyStyleSpec(mainKeyState.styleRole)
        val chrome = KeyChromeSpec(
            bounds = bodyBounds,
            fillColor = if (isPressed) styleSpec.pressedFillColor else styleSpec.idleFillColor,
            cornerRadius = cornerRadius,
            pressedAccents = if (isPressed) {
                buildMainPressedAccentSpecs(bodyBounds, referenceBodyToViewWidthScale)
            } else {
                emptyList()
            },
        )

        val labels = mutableListOf<LabelSpec>()
        val primarySpec = C47TextRenderer.buildLabelSpec(
            id = MainKeyLabelSlot.PRIMARY.id,
            text = primaryLabel.text?.toString().orEmpty(),
            paint = mainKeyMeasurementPaint,
            typeface = primaryLabel.typeface,
            textSize = primaryLabel.textSize,
            x = bodyBounds.centerX,
            anchorY = bodyBounds.centerY,
            color = primaryLabel.currentTextColor,
            alpha = primaryLabel.alpha,
            textScaleX = primaryLabel.textScaleX,
            visible = primaryLabel.isVisible,
        )
        primarySpec?.let(labels::add)

        val topFgLabelHorizontalGap = R47LabelLayoutPolicy.TOP_F_G_LABEL_HORIZONTAL_GAP * referenceCellToViewWidthScale
        val hasFLabel = fLabel.isVisible && fLabel.text.isNotBlank()
        val hasGLabel = hasFLabel && gLabel.isVisible && gLabel.text.isNotBlank()
        val baseTopLabelTextSize = R47LabelLayoutPolicy.TOP_F_G_LABEL_TEXT_SIZE * referenceCellToViewWidthScale
        // Each label's share of the group: its ink span and, inside a boxed
        // marker, the pad and the outline's stroke on both sides, so the
        // intragap runs between the boxes. The solver sees the same widths.
        val fInset = markerSidePad(MainKeyLabelSlot.F, fLabel.textSize) +
            markerStroke(MainKeyLabelSlot.F, baseTopLabelTextSize) / 2f
        val gInset = markerSidePad(MainKeyLabelSlot.G, gLabel.textSize) +
            markerStroke(MainKeyLabelSlot.G, baseTopLabelTextSize) / 2f
        val fWidth = if (hasFLabel) measureTextWidth(fLabel) + 2f * fInset else 0f
        val gWidth = if (hasGLabel) measureTextWidth(gLabel) + 2f * gInset else 0f
        val groupWidth = when {
            hasGLabel -> fWidth + topFgLabelHorizontalGap + gWidth
            hasFLabel -> fWidth
            else -> 0f
        }
        val groupLeft = bodyBounds.centerX - groupWidth / 2f + topLabelPlacement.centerShift
        val topFgLabelVerticalLift = R47LabelLayoutPolicy.TOP_F_G_LABEL_VERTICAL_LIFT * referenceCellToViewWidthScale
        val topLabelTranslationY = -topFgLabelVerticalLift
        // A line's bottom sits its full height, descent minus ascent, below its top.
        val targetTextBottomY = topLabelTranslationY + fontMetricsHeight(
            fLabel,
            fontSet.standard ?: fLabel.typeface,
            baseTopLabelTextSize,
        )

        val fSpec = if (hasFLabel) {
            C47TextRenderer.buildLabelSpec(
                id = MainKeyLabelSlot.F.id,
                text = fLabel.text?.toString().orEmpty(),
                paint = mainKeyMeasurementPaint,
                typeface = fLabel.typeface,
                textSize = fLabel.textSize,
                x = groupLeft + fInset,
                anchorY = targetTextBottomY,
                color = labelColor(MainKeyLabelSlot.F, fLabel.currentTextColor),
                align = TextAlign.LEFT,
                verticalAnchor = C47TextRenderer.TEXT_ANCHOR_BOTTOM,
                alpha = fLabel.alpha,
                textScaleX = fLabel.textScaleX,
                visible = true,
            )
        } else {
            null
        }
        val gSpec = if (hasGLabel) {
            C47TextRenderer.buildLabelSpec(
                id = MainKeyLabelSlot.G.id,
                text = gLabel.text?.toString().orEmpty(),
                paint = mainKeyMeasurementPaint,
                typeface = gLabel.typeface,
                textSize = gLabel.textSize,
                x = groupLeft + fWidth + topFgLabelHorizontalGap + gWidth - gInset,
                anchorY = targetTextBottomY,
                color = labelColor(MainKeyLabelSlot.G, gLabel.currentTextColor),
                align = TextAlign.RIGHT,
                verticalAnchor = C47TextRenderer.TEXT_ANCHOR_BOTTOM,
                alpha = gLabel.alpha,
                textScaleX = gLabel.textScaleX,
                visible = true,
            )
        } else {
            null
        }
        fSpec?.let(labels::add)
        gSpec?.let(labels::add)
        val menuLabelMarkers = listOfNotNull(
            fSpec?.let { menuLabelMarker(MainKeyLabelSlot.F, it, fLabel.currentTextColor, baseTopLabelTextSize) },
            gSpec?.let { menuLabelMarker(MainKeyLabelSlot.G, it, gLabel.currentTextColor, baseTopLabelTextSize) },
        )

        val topLabelGroup = when {
            fSpec?.bounds != null && gSpec?.bounds != null -> {
                val fBounds = requireNotNull(fSpec.bounds)
                val gBounds = requireNotNull(gSpec.bounds)
                TopLabelGroupSpec(
                    bounds = RectSpec(
                        left = fBounds.left,
                        top = minOf(fBounds.top, gBounds.top),
                        right = gBounds.right,
                        bottom = maxOf(fBounds.bottom, gBounds.bottom),
                    ),
                    groupCenterX = bodyBounds.centerX + topLabelPlacement.centerShift,
                    groupLeft = groupLeft,
                    corridorLeft = bodyBounds.left,
                    corridorRight = bodyBounds.right,
                    gapWidth = topFgLabelHorizontalGap,
                    fLeft = groupLeft,
                    gRight = groupLeft + groupWidth,
                    baselineY = targetTextBottomY,
                    fScale = topLabelPlacement.fScale,
                    gScale = topLabelPlacement.gScale,
                )
            }

            fSpec?.bounds != null -> {
                val fBounds = requireNotNull(fSpec.bounds)
                TopLabelGroupSpec(
                    bounds = fBounds,
                    groupCenterX = bodyBounds.centerX + topLabelPlacement.centerShift,
                    groupLeft = groupLeft,
                    corridorLeft = bodyBounds.left,
                    corridorRight = bodyBounds.right,
                    gapWidth = 0f,
                    fLeft = groupLeft,
                    gRight = null,
                    baselineY = targetTextBottomY,
                    fScale = topLabelPlacement.fScale,
                    gScale = topLabelPlacement.gScale,
                )
            }

            else -> null
        }

        val fourthLabelAnchor = if (letterLabel.isVisible && letterLabel.text.isNotBlank()) {
            PointSpec(
                x = bodyBounds.right +
                    R47LabelLayoutPolicy.FOURTH_LABEL_X_OFFSET_FROM_MAIN_KEY_BODY_RIGHT * referenceCellToViewWidthScale,
                y = R47LabelLayoutPolicy.FOURTH_LABEL_Y_OFFSET_FROM_MAIN_KEY_BODY_TOP * referenceCellToViewWidthScale,
            )
        } else {
            null
        }
        val letterSpec = fourthLabelAnchor?.let { anchor ->
            C47TextRenderer.buildLabelSpec(
                id = MainKeyLabelSlot.LETTER.id,
                text = letterLabel.text?.toString().orEmpty(),
                paint = mainKeyMeasurementPaint,
                typeface = letterLabel.typeface,
                textSize = letterLabel.textSize,
                x = anchor.x,
                anchorY = anchor.y,
                color = letterLabel.currentTextColor,
                align = TextAlign.LEFT,
                verticalAnchor = C47TextRenderer.TEXT_ANCHOR_TOP,
                alpha = letterLabel.alpha,
                textScaleX = letterLabel.textScaleX,
                visible = true,
            )
        }
        letterSpec?.let(labels::add)

        return KeyRenderSpec(
            chrome = chrome,
            labels = labels,
            adornments = menuLabelMarkers,
            accessibility = buildMainKeyAccessibilitySpec(primarySpec, fSpec, gSpec),
            geometry = MainKeyGeometrySpec(
                bodyBounds = bodyBounds,
                primaryAnchor = PointSpec(bodyBounds.centerX, bodyBounds.centerY),
                topLabelGroup = topLabelGroup,
                fourthLabelAnchor = fourthLabelAnchor,
            ),
        )
    }

    private fun menuLabelMarker(
        label: MainKeyLabelSlot,
        spec: LabelSpec,
        labelColor: Int,
        unscaledLabelSize: Float,
    ): MenuLabelMarkerSpec? {
        if (!mainKeyState.opensMenu(label)) {
            return null
        }
        val slot = if (label == MainKeyLabelSlot.F) {
            MainKeyAdornmentSlot.F_MENU_MARKER
        } else {
            MainKeyAdornmentSlot.G_MENU_MARKER
        }
        val marked = MarkedLabel(
            label = spec,
            baselineY = C47TextRenderer.baselineY(spec, mainKeyMeasurementPaint),
            color = C47TextRenderer.colorWithAlpha(labelColor, spec.alpha),
            unscaledLabelSize = unscaledLabelSize,
        )
        return MenuLabelMarkerGeometry.marker(menuLabelMarkerStyle, slot.id, marked)
    }

    private fun markerSidePad(label: MainKeyLabelSlot, labelSize: Float): Float {
        if (!mainKeyState.opensMenu(label)) {
            return 0f
        }
        return MenuLabelMarkerGeometry.sidePad(menuLabelMarkerStyle, labelSize)
    }

    private fun markerStroke(label: MainKeyLabelSlot, unscaledLabelSize: Float): Float {
        if (!mainKeyState.opensMenu(label)) {
            return 0f
        }
        return MenuLabelMarkerGeometry.stroke(menuLabelMarkerStyle, unscaledLabelSize)
    }

    private fun labelColor(label: MainKeyLabelSlot, color: Int): Int {
        if (!mainKeyState.opensMenu(label)) {
            return color
        }
        return MenuLabelMarkerGeometry.textColor(menuLabelMarkerStyle, color)
    }

    private fun buildMainKeyAccessibilitySpec(
        primarySpec: LabelSpec?,
        fSpec: LabelSpec?,
        gSpec: LabelSpec?,
    ): AccessibilitySpec {
        // A label mode that blanks the drawn labels keeps the key's name in spokenLabel.
        return AccessibilitySpec(
            mainKeyState.spokenLabel ?: KeySpeech.mainKey(
                primary = primarySpec?.text.orEmpty(),
                f = fSpec?.text,
                g = gSpec?.text,
                fOpensMenu = mainKeyState.opensMenu(MainKeyLabelSlot.F),
                gOpensMenu = mainKeyState.opensMenu(MainKeyLabelSlot.G),
            ),
        )
    }

    private fun syncLabelMirrorGeometry(renderSpec: KeyRenderSpec?) {
        mainKeyLabelMirrors.syncGeometry(
            primarySpec = renderSpec?.label(MainKeyLabelSlot.PRIMARY),
            fSpec = renderSpec?.label(MainKeyLabelSlot.F),
            gSpec = renderSpec?.label(MainKeyLabelSlot.G),
            letterSpec = renderSpec?.label(MainKeyLabelSlot.LETTER),
        )
    }

    override fun drawChild(canvas: Canvas, child: View, drawingTime: Long): Boolean {
        if (!isFnKey && mainKeyLabelMirrors.isMirrorView(child)) {
            return false
        }
        return super.drawChild(canvas, child, drawingTime)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (isFnKey) {
            softkeyPainter.draw(
                canvas = canvas,
                keyState = softkeyState,
                fontSet = fontSet,
                width = width,
                height = height,
                isPressed = isPressed,
            )
        } else {
            drawMainKey(canvas)
        }
    }

    private fun drawMainKey(canvas: Canvas) {
        val renderSpec = mainKeyRenderSpec ?: run {
            refreshMainKeyRenderSpec()
            mainKeyRenderSpec
        } ?: return

        renderSpec.chrome?.let { chrome ->
            KeyRenderPainter.drawChrome(
                canvas = canvas,
                chrome = chrome,
                fillPaint = mainKeyFillPaint,
                strokePaint = mainKeyPressedHighlightPaint,
            )
        }
        drawMainKeyLabels(canvas)
    }

    private fun drawMainKeyLabels(canvas: Canvas) {
        val renderSpec = mainKeyRenderSpec ?: run {
            refreshMainKeyRenderSpec()
            mainKeyRenderSpec
        } ?: return
        drawMainKeyLabels(canvas, renderSpec)
    }

    private fun drawMainKeyLabels(canvas: Canvas, renderSpec: KeyRenderSpec) {
        // A filled marker goes under its label; a bar or an outline over it.
        drawMenuLabelMarkers(canvas, renderSpec, underLabels = true)
        renderSpec.label(MainKeyLabelSlot.PRIMARY)?.let { label ->
            KeyRenderPainter.drawLabel(canvas, label, mainKeyLabelPaint, fontSet)
        }
        renderSpec.label(MainKeyLabelSlot.F)?.let { label ->
            KeyRenderPainter.drawLabel(canvas, label, mainKeyLabelPaint, fontSet)
        }
        renderSpec.label(MainKeyLabelSlot.G)?.let { label ->
            KeyRenderPainter.drawLabel(canvas, label, mainKeyLabelPaint, fontSet)
        }
        renderSpec.label(MainKeyLabelSlot.LETTER)?.let { label ->
            KeyRenderPainter.drawLabel(canvas, label, mainKeyLabelPaint, fontSet)
        }
        drawMenuLabelMarkers(canvas, renderSpec, underLabels = false)
    }

    private fun drawMenuLabelMarkers(canvas: Canvas, renderSpec: KeyRenderSpec, underLabels: Boolean) {
        // An index loop: an iterator would allocate on every draw.
        for (index in renderSpec.adornments.indices) {
            val adornment = renderSpec.adornments[index]
            if (adornment is MenuLabelMarkerSpec && (adornment.shape == MenuLabelMarkerShape.FILL) == underLabels) {
                KeyRenderPainter.drawMenuLabelMarker(canvas, adornment, mainKeyMarkerPaint)
            }
        }
    }

    internal fun setMenuLabelMarkerStyle(style: MenuLabelMarkerStyle) {
        if (menuLabelMarkerStyle == style) {
            return
        }
        menuLabelMarkerStyle = style
        if (!isFnKey) {
            refreshMainKeyRenderSpec()
        }
        invalidate()
    }

    private fun buildMainPressedAccentSpecs(
        rect: RectSpec,
        referenceBodyToViewWidthScale: Float,
    ): List<LineAdornmentSpec> {
        val edgeInset = max(4f * referenceBodyToViewWidthScale, 2f)
        val topY = rect.top + max(6f * referenceBodyToViewWidthScale, 2f)
        val bottomY = rect.bottom - max(6f * referenceBodyToViewWidthScale, 2f)

        return listOf(
            LineAdornmentSpec(
                id = MainKeyAdornmentSlot.PRESSED_HIGHLIGHT.id,
                line = LineSpec(
                    start = PointSpec(rect.left + edgeInset, topY),
                    end = PointSpec(rect.right - edgeInset, topY),
                ),
                color = Color.argb(112, 255, 244, 224),
                strokeWidth = max(2.2f * referenceBodyToViewWidthScale, 1.5f),
            ),
            LineAdornmentSpec(
                id = MainKeyAdornmentSlot.PRESSED_SHADOW.id,
                line = LineSpec(
                    start = PointSpec(rect.left + edgeInset, bottomY),
                    end = PointSpec(rect.right - edgeInset, bottomY),
                ),
                color = Color.argb(128, 18, 12, 8),
                strokeWidth = max(2.8f * referenceBodyToViewWidthScale, 1.5f),
            ),
        )
    }
}
