package io.github.ppigazzini.r47zen.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.util.AttributeSet
import android.util.TypedValue
import android.view.View
import android.widget.TextView
import androidx.core.graphics.toColorInt
import io.github.ppigazzini.r47zen.core.geometry.MainKeyFrame
import io.github.ppigazzini.r47zen.core.geometry.R47KeySurfacePolicy
import io.github.ppigazzini.r47zen.core.geometry.R47LabelLayoutPolicy
import io.github.ppigazzini.r47zen.core.geometry.R47ReferenceGeometry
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
import io.github.ppigazzini.r47zen.render.C47TextRenderer
import io.github.ppigazzini.r47zen.render.CalculatorSoftkeyPainter
import io.github.ppigazzini.r47zen.render.KeyRenderPainter
import io.github.ppigazzini.r47zen.core.geometry.KeyRenderSpec
import io.github.ppigazzini.r47zen.render.KeypadFontSet
import io.github.ppigazzini.r47zen.render.MainKeySpecBuilder
import io.github.ppigazzini.r47zen.render.MainKeySpecInput
import io.github.ppigazzini.r47zen.render.MainKeyTextMeasure
import io.github.ppigazzini.r47zen.core.geometry.MenuLabelMarkerShape
import io.github.ppigazzini.r47zen.core.geometry.MenuLabelMarkerSpec
import io.github.ppigazzini.r47zen.core.geometry.RectSpec
import io.github.ppigazzini.r47zen.core.geometry.label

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
) : View(context, attrs, defStyleAttr) {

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

    // The key's body: the share of its width the fourth-label strip leaves and
    // the body's share of its height, from the top-left corner, each rounded to
    // the nearest pixel.
    private var bodyWidthFraction = 1f
    private val bodyWidth: Int
        get() = (bodyWidthFraction * width + 0.5f).toInt()
    private val bodyHeight: Int
        get() = (R47KeySurfacePolicy.MAIN_KEY_BODY_HEIGHT_FRACTION_OF_VIEW * height + 0.5f).toInt()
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
    private var designCellWidth = R47ReferenceGeometry.STANDARD_PITCH
    private var designButtonWidth = R47ReferenceGeometry.STANDARD_KEY_WIDTH
    private val mainKeyFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val mainKeyLabelPaint = C47TextRenderer.newTextPaint()
    private val mainKeyMarkerPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val textMeasure = MainKeyTextMeasure()
    private val specBuilder = MainKeySpecBuilder(textMeasure)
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
        primaryLabel.setTextColor(Color.WHITE)
        isClickable = false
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

        val frame = mainKeyFrame()
        val cellScale = frame.cellScale
        val primarySize = mainKeyStyleSpec(mainKeyState.styleRole).fontSize * cellScale
        val topLabelTextSize = R47LabelLayoutPolicy.TOP_F_G_LABEL_TEXT_SIZE * cellScale
        primaryLabel.setTextSize(
            TypedValue.COMPLEX_UNIT_PX,
            textMeasure.fittedSize(mainKeyLabelMirrors.snapshot().primary, primarySize, frame.primaryMaxWidth),
        )
        fLabel.setTextSize(TypedValue.COMPLEX_UNIT_PX, topLabelTextSize * topLabelPlacement.fScale)
        gLabel.setTextSize(TypedValue.COMPLEX_UNIT_PX, topLabelTextSize * topLabelPlacement.gScale)
        letterLabel.setTextSize(
            TypedValue.COMPLEX_UNIT_PX,
            R47LabelLayoutPolicy.FOURTH_LABEL_TEXT_SIZE * cellScale,
        )
        refreshMainKeyRenderSpec()
    }

    private fun resetLabelLayout() {
        mainKeyLabelMirrors.resetGeometry()
    }

    private fun updateFaceplateOffsets() {
        refreshMainKeyRenderSpec()
    }

    // The key's frame for the spec builder: its width, its body, and its
    // family's design widths.
    private fun mainKeyFrame() = MainKeyFrame(
        viewWidth = width.toFloat(),
        bodyWidth = bodyWidth.toFloat(),
        bodyHeight = bodyHeight.toFloat(),
        designCellWidth = designCellWidth,
        designButtonWidth = designButtonWidth,
    )

    private fun mainKeySpecInput(): MainKeySpecInput {
        val style = mainKeyStyleSpec(mainKeyState.styleRole)
        return MainKeySpecInput(
            frame = mainKeyFrame(),
            labels = mainKeyLabelMirrors.snapshot(),
            keyState = mainKeyState,
            placement = topLabelPlacement,
            fillColor = if (isPressed) style.pressedFillColor else style.idleFillColor,
            pressed = isPressed,
        )
    }

    // The painted body, null on a softkey or before the key has a size.
    private fun measuredMainKeySurface(): RectSpec? =
        mainKeyFrame().takeIf { !isFnKey && it.isMeasured }?.surface

    internal fun currentMainKeyBodyWidthForTest(): Float = measuredMainKeySurface()?.width ?: 0f

    // Swap the fonts of a key already set. The labels take the new typefaces on
    // the next updateLabels, which reapplies every label's role.
    internal fun setFontSet(fonts: KeypadFontSet) {
        fontSet = fonts
        textMeasure.fontSet = fonts
        mainKeyLabelMirrors.applyFonts(fonts)
        invalidate()
    }

    internal fun setKey(slot: KeypadSlotSpec, fonts: KeypadFontSet) {
        this.keyCode = slot.code
        this.isFnKey = slot.isFunctionKey
        this.fontSet = fonts
        textMeasure.fontSet = fonts
        mainKeyLabelMirrors.applyFonts(fonts)

        if (slot.isFunctionKey) {
            softkeyState = KeypadKeySnapshot.EMPTY
            mainKeyState = KeypadKeySnapshot.EMPTY
            fLabel.visibility = View.GONE
            gLabel.visibility = View.GONE
            letterLabel.visibility = View.GONE
            primaryLabel.visibility = View.GONE
            mainKeyRenderSpec = null
            invalidate()
        } else {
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

        bodyWidthFraction = (1f - letterRatio).coerceIn(0f, 1f)
        // A new body asks for a layout, whose onLayout rebuilds the render spec.
        requestLayout()
    }

    private fun applyLabelRole(
        labelView: TextView,
        role: Int,
        defaultColor: Int,
        forcedColor: Int? = null,
    ) {
        labelView.typeface = fontSet.labelFace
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
        primaryLabel.typeface = fontSet.labelFace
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
    ): TopLabelLaneGroupInput? = if (isFnKey) {
        null
    } else {
        specBuilder.laneInput(mainKeySpecInput(), keyCode, left.toFloat(), minLeftEdge, maxRightEdge)
    }

    internal fun currentMainKeyBodyHorizontalBounds(): Pair<Float, Float>? =
        measuredMainKeySurface()?.let { (left + it.left) to (left + it.right) }

    internal fun hasMeasuredTopLabelAnchors(): Boolean = mainKeyFrame().isMeasured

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

    private fun buildMainKeyRenderSpec(): KeyRenderSpec? = specBuilder.build(mainKeySpecInput())

    private fun syncLabelMirrorGeometry(renderSpec: KeyRenderSpec?) {
        mainKeyLabelMirrors.syncGeometry(
            primarySpec = renderSpec?.label(MainKeyLabelSlot.PRIMARY),
            fSpec = renderSpec?.label(MainKeyLabelSlot.F),
            gSpec = renderSpec?.label(MainKeyLabelSlot.G),
            letterSpec = renderSpec?.label(MainKeyLabelSlot.LETTER),
        )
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
        if (specBuilder.markerStyle == style) {
            return
        }
        specBuilder.markerStyle = style
        if (!isFnKey) {
            refreshMainKeyRenderSpec()
        }
        invalidate()
    }
}
