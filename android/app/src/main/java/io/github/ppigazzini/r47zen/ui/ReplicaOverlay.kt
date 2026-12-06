package io.github.ppigazzini.r47zen.ui

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.*
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.util.AttributeSet
import android.util.TypedValue
import android.view.InputDevice
import android.view.MotionEvent
import android.view.PointerIcon
import android.view.ScaleGestureDetector
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.accessibility.AccessibilityManager
import android.view.accessibility.AccessibilityNodeInfo
import androidx.core.graphics.withTranslation
import io.github.ppigazzini.r47zen.R
import io.github.ppigazzini.r47zen.core.geometry.R47LcdContract
import io.github.ppigazzini.r47zen.core.geometry.ReplicaChromeLayout
import io.github.ppigazzini.r47zen.core.geometry.ReplicaChromeSpec
import io.github.ppigazzini.r47zen.core.model.DeveloperPerformanceSnapshot
import io.github.ppigazzini.r47zen.core.model.LcdPalette
import io.github.ppigazzini.r47zen.render.LcdThemePolicy
import io.github.ppigazzini.r47zen.render.PackedLcdRaster
import io.github.ppigazzini.r47zen.render.SettingsMenuGlyph
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

internal object SettingsDiscoveryHintVisualPolicy {
    const val SURFACE_COLOR_ARGB = 0xEC12151A.toInt()
    const val ON_SURFACE_COLOR_ARGB = 0xFFF7F3EA.toInt()
    const val STROKE_COLOR_ARGB = 0xFF8EDAFE.toInt()
    const val MENU_ORANGE_FALLBACK_COLOR_ARGB = 0xFFFFC36F.toInt()
    const val MENU_BLUE_FALLBACK_COLOR_ARGB = 0xFF8EDAFE.toInt()

    const val CARD_OUTER_MARGIN_DP = 24f
    const val CARD_MIN_WIDTH_DP = 220f
    const val CARD_MAX_WIDTH_DP = 360f
    const val CARD_WIDTH_RATIO = 0.72f
    const val CARD_HORIZONTAL_PADDING_DP = 18f
    const val CARD_VERTICAL_PADDING_DP = 16f
    const val CARD_CORNER_RADIUS_DP = 22f
    const val CARD_LINE_SPACING_DP = 4f
    const val CARD_GLYPH_TEXT_GAP_DP = 12f

    const val CARD_STROKE_WIDTH_DP = 2.5f
    const val CARD_STROKE_EXTRA_WIDTH_DP = 1.5f
    // In sp, so the hint follows the system font size; the card's height is
    // the text's, so the card grows with it.
    const val INFO_TEXT_SIZE_SP = 14f

    const val FILL_ALPHA_BASE = 220
    const val FILL_ALPHA_DELTA = 16f
    const val CARD_STROKE_ALPHA_BASE = 150
    const val CARD_STROKE_ALPHA_DELTA = 105f
    const val PULSE_PERIOD_MS = 1400L

    val FULL_PULSE_RADIANS = 2.0 * PI
}

internal object DeveloperPerformanceHudVisualPolicy {
    const val TEXT_SIZE_DP = 12f
    const val MIN_AVAILABLE_HEIGHT_DP = 24f
    const val TEXT_HEIGHT_RATIO = 0.09f
    const val MIN_TEXT_SIZE_DP = 10f
    const val MAX_TEXT_SIZE_DP = 16f
    const val MIN_LABEL_WIDTH_DP = 48f
    const val MAX_LABEL_HORIZONTAL_MARGIN_DP = 8f
    const val BASELINE_BOTTOM_INSET_DP = 6f
    const val LEADING_INSET_DP = 2f
    const val SHADOW_RADIUS_DP = 2f
    const val SHADOW_COLOR_ARGB = 0xD0000000.toInt()
}

internal object TouchZoneDebugVisualPolicy {
    const val ZONE_STROKE_WIDTH_DP = 2f
    const val STROKE_ALPHA = 180
}

internal object GraphTouchVisualPolicy {
    const val PINCH_EPSILON = 0.0001f
    const val PAN_CONTINUATION_SLOP_FRACTION = 0.25f
    const val PAN_CONTINUATION_MIN_SLOP_PX = 1f

    // A pinch scale factor only drives the LCD zoom when it is finite and
    // differs from 1 by at least PINCH_EPSILON; tiny or non-finite factors are
    // no-ops that must not dispatch a zoom.
    fun isSignificantPinch(scaleFactor: Float): Boolean {
        return scaleFactor.isFinite() && abs(scaleFactor - 1f) >= PINCH_EPSILON
    }

    // One mouse-wheel notch scales the graph as a pinch of this factor does: up, the
    // positive AXIS_VSCROLL, zooms in, as a pinch spreading apart does.
    const val WHEEL_NOTCH_SCALE = 1.1f

    // How long the LCD's frames must hold still before the display's text is read for
    // a screen reader: one read for a typed number, not one per digit.
    const val DISPLAY_DESCRIPTION_SETTLE_MS = 300L

    fun wheelScaleFactor(notches: Float): Float = WHEEL_NOTCH_SCALE.pow(notches)
}

class ReplicaOverlay @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null, defStyleAttr: Int = 0
) : ViewGroup(context, attrs, defStyleAttr) {

    private data class SettingsHintLayoutCache(
        val infoCardRect: RectF,
        val infoCornerRadius: Float,
        val infoGlyphTop: Float,
        val infoGlyphRight: Float,
        val infoGlyphTabHeight: Float,
        val infoGlyphGap: Float,
        val infoPaddingHorizontal: Float,
        val infoPaddingVertical: Float,
        val infoTextTop: Float,
        val infoLayout: StaticLayout,
    )

    private var isPiPMode = false
    private var showTouchZones = false
    private val chromeLayout = ReplicaChromeLayout()

    // Starts in the policy's default palette; MainActivity sets the stored
    // theme in onCreate, before the first draw.
    private val lcd = PackedLcdRaster(LcdThemePolicy.DEFAULT_PALETTE)
    private val lcdRect = Rect(0, 0, R47LcdContract.PIXEL_WIDTH, R47LcdContract.PIXEL_HEIGHT)
    private val lcdDestRect = RectF()

    // The redraw request for a changed LCD. It names no rectangle: from API 21 the
    // platform ignores one and computes the area itself (View.invalidate(Rect)).
    // A test swaps it to see each request, which a view outside a window would
    // otherwise drop.
    internal var requestLcdRedraw: () -> Unit = { postInvalidateOnAnimation() }

    // The next frame of the first-run hint's pulse, and whether the system runs
    // animations; a test swaps both.
    internal var requestHintFrame: () -> Unit = { postInvalidateOnAnimation() }
    internal var areAnimationsEnabled: () -> Boolean = { systemAnimationsEnabled() }
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val shellRect = RectF()
    private val zonePaint = Paint().apply {
        color = Color.RED
        style = Paint.Style.STROKE
        strokeWidth = TouchZoneDebugVisualPolicy.ZONE_STROKE_WIDTH_DP * resources.displayMetrics.density
        alpha = TouchZoneDebugVisualPolicy.STROKE_ALPHA
    }
    private val settingsHintSurfaceColor = SettingsDiscoveryHintVisualPolicy.SURFACE_COLOR_ARGB
    private val settingsHintOnSurfaceColor = SettingsDiscoveryHintVisualPolicy.ON_SURFACE_COLOR_ARGB
    private val settingsHintInfoFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = settingsHintSurfaceColor
    }
    private val settingsHintInfoStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = SettingsDiscoveryHintVisualPolicy.STROKE_COLOR_ARGB
        style = Paint.Style.STROKE
        strokeWidth = dp(SettingsDiscoveryHintVisualPolicy.CARD_STROKE_WIDTH_DP)
    }
    private val settingsHintMenuOrangePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = resolveThemeColor(
            androidx.appcompat.R.attr.colorPrimary,
            SettingsDiscoveryHintVisualPolicy.MENU_ORANGE_FALLBACK_COLOR_ARGB,
        )
        style = Paint.Style.FILL
    }
    private val settingsHintMenuBluePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = resolveThemeColor(
            com.google.android.material.R.attr.colorSecondary,
            SettingsDiscoveryHintVisualPolicy.MENU_BLUE_FALLBACK_COLOR_ARGB,
        )
        style = Paint.Style.FILL
    }
    private val settingsHintInfoTextPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = settingsHintOnSurfaceColor
        textSize = TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_SP,
            SettingsDiscoveryHintVisualPolicy.INFO_TEXT_SIZE_SP,
            resources.displayMetrics,
        )
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.NORMAL)
    }
    private val developerPerformanceTextPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.RED
        textAlign = Paint.Align.LEFT
        textSize = dp(DeveloperPerformanceHudVisualPolicy.TEXT_SIZE_DP)
        typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        setShadowLayer(
            dp(DeveloperPerformanceHudVisualPolicy.SHADOW_RADIUS_DP),
            0f,
            0f,
            DeveloperPerformanceHudVisualPolicy.SHADOW_COLOR_ARGB,
        )
    }
    private var showDeveloperPerformanceHud = false
    private var showSettingsDiscoveryHint = false
    private var lcdGraphTouchEnabled = true
    private var developerPerformanceSnapshot = DeveloperPerformanceSnapshot.EMPTY
    private var developerPerformanceLabel = developerPerformanceSnapshot.overlayLabel()
    private var settingsHintLayoutCache: SettingsHintLayoutCache? = null

    var onLcdPanListener: ((Float, Float) -> Unit)? = null
    var onLcdPinchListener: ((Float) -> Unit)? = null
    var onLcdResetListener: (() -> Unit)? = null

    // The LCD is a bitmap, so a screen reader finds the display through this view laid
    // over it: its description is the display's text, a polite live region
    // speaks a new one, and an error is also the node's error. The text comes from
    // onDisplayDescriptionWanted, asked once the frames settle for
    // DISPLAY_DESCRIPTION_SETTLE_MS and only while an accessibility service runs; the
    // calculator answers when it is at rest, so a running program is read once, at stop.
    internal val lcdAccessibilityNode: View = View(context).apply {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
        accessibilityLiveRegion = ACCESSIBILITY_LIVE_REGION_POLITE
        contentDescription = context.getString(R.string.lcd_accessibility_label)
        accessibilityDelegate = object : AccessibilityDelegate() {
            override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfo) {
                super.onInitializeAccessibilityNodeInfo(host, info)
                if (displayIsError) {
                    info.isContentInvalid = true
                    info.error = host.contentDescription
                }
            }
        }
    }
    private var displayIsError = false
    var onDisplayDescriptionWanted: (() -> Unit)? = null
    private val describeDisplay = Runnable { onDisplayDescriptionWanted?.invoke() }

    // A mouse's secondary click, anywhere on the replica: the app's context menu,
    // where Android's large-screen guidance puts a right click.
    var onSecondaryClick: (() -> Unit)? = null
    private var secondaryClickActive = false
    var onSettingsDiscoveryCompleted: (() -> Unit)? = null

    // Whether the first-run hint shows, each time that changes. The card is
    // painted, so a screen reader cannot see it; the menu button says it instead.
    var onSettingsDiscoveryHintShown: ((Boolean) -> Unit)? = null
    var onGeometryLaidOut: (() -> Unit)? = null

    private val scaleGestureDetector: ScaleGestureDetector
    private val viewConfiguration: ViewConfiguration = ViewConfiguration.get(context)
    private val panTouchSlopPx: Float = viewConfiguration.scaledTouchSlop.toFloat()
    private val doubleTapTimeoutMs: Long = ViewConfiguration.getDoubleTapTimeout().toLong()
    private val doubleTapSlopPx: Float = viewConfiguration.scaledDoubleTapSlop.toFloat()
    private var lcdGestureActive = false
    private var lcdPanStarted = false
    private var lcdScalingActive = false
    // Manual double-tap detection for the graph reset. GestureDetector's
    // onDoubleTap misreads the down/up transitions of pinch gestures as taps, so
    // a tap episode here is disqualified the moment a second pointer touches down
    // or the finger moves. Only two clean single-finger taps trigger a reset.
    private var lcdTapEpisodeInLcd = false
    private var lcdTapEpisodeDisqualified = false
    private var lcdLastTapUpTimeMs = 0L
    private var lcdLastTapX = 0f
    private var lcdLastTapY = 0f
    private var activeLcdPointerId = MotionEvent.INVALID_POINTER_ID
    private var lcdLastTouchX = 0f
    private var lcdLastTouchY = 0f
    private var lcdLastPanDispatchX = 0f
    private var lcdLastPanDispatchY = 0f
    private var lcdPanStartX = 0f
    private var lcdPanStartY = 0f

    init {
        setBackgroundColor(Color.BLACK)
        // Hardware keys are routed by the shell, so descendant focus must not
        // consume the first directional key press on large-screen keyboards.
        isFocusable = true
        isFocusableInTouchMode = true
        descendantFocusability = FOCUS_BLOCK_DESCENDANTS
        setTouchscreenBlocksFocus(false)
        // One key at a time, as the hardware scans it: native input keeps one
        // pressed-key slot, so a second finger must not deliver an ACTION_DOWN
        // of its own to another key. Extra pointers reach the first touched
        // view as ACTION_POINTER_*, which the key listeners ignore.
        isMotionEventSplittingEnabled = false
        // The replica is the calculator's fixed physical layout, placed by
        // absolute position, so it stays left to right in an RTL language: a
        // key view that inherited RTL would mirror its body inside its cell and
        // split the rows.
        layoutDirection = LAYOUT_DIRECTION_LTR
        // Allow drawing outside individual key boundaries
        clipChildren = false
        clipToPadding = false

        addView(lcdAccessibilityNode, LayoutParams(0f, 0f, 0f, 0f))

        scaleGestureDetector = ScaleGestureDetector(
            context,
            object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
                override fun onScaleBegin(detector: ScaleGestureDetector): Boolean {
                    // Do not require the pinch focal point to be inside the LCD.
                    // lcdGestureActive already proves the first finger landed in
                    // the LCD (set on ACTION_DOWN in onInterceptTouchEvent), so
                    // the second finger may go anywhere, including off the LCD
                    // onto the keyboard. This makes a wide pinch valid from the
                    // start, so zoom-out can begin spread apart just like zoom-in
                    // can spread out mid-gesture (super-zoom in both directions).
                    val shouldScale = lcdGraphTouchEnabled && lcdGestureActive
                    lcdScalingActive = shouldScale
                    if (shouldScale) {
                        lcdPanStarted = false
                    }
                    return shouldScale
                }

                override fun onScale(detector: ScaleGestureDetector): Boolean {
                    if (!lcdScalingActive) {
                        return false
                    }

                    val scaleFactor = detector.scaleFactor
                    if (!GraphTouchVisualPolicy.isSignificantPinch(scaleFactor)) {
                        return false
                    }

                    onLcdPinchListener?.invoke(scaleFactor)
                    return true
                }

                override fun onScaleEnd(detector: ScaleGestureDetector) {
                    lcdScalingActive = false
                }
            },
        )
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (!hasFocus()) {
            post {
                if (isAttachedToWindow && !hasFocus()) {
                    requestFocus()
                }
            }
        }
    }

    private fun dp(value: Float): Float {
        return TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            value,
            resources.displayMetrics,
        )
    }

    // Whether the system runs animations: off when the user removes them, the
    // accessibility setting, or sets the animator duration scale to 0.
    private fun systemAnimationsEnabled(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            ValueAnimator.areAnimatorsEnabled()
        } else {
            Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) != 0f
        }
    }

    private fun resolveThemeColor(attributeResId: Int, fallbackColor: Int): Int {
        val typedValue = TypedValue()
        val resolved = context.theme?.resolveAttribute(attributeResId, typedValue, true) == true
        if (!resolved) {
            return fallbackColor
        }

        return if (typedValue.resourceId != 0) {
            resources.getColor(typedValue.resourceId, context.theme)
        } else {
            typedValue.data
        }
    }

    private fun resetPanAnchor(pointerId: Int, x: Float, y: Float) {
        activeLcdPointerId = pointerId
        lcdLastTouchX = x
        lcdLastTouchY = y
        lcdLastPanDispatchX = x
        lcdLastPanDispatchY = y
        lcdPanStartX = x
        lcdPanStartY = y
        lcdPanStarted = false
    }

    private fun effectivePanStartSlopPx(event: MotionEvent): Float {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            return panTouchSlopPx
        }

        val ambiguousMultiplier = if (
            event.classification == MotionEvent.CLASSIFICATION_AMBIGUOUS_GESTURE
        ) {
            viewConfiguration.scaledAmbiguousGestureMultiplier
        } else {
            1f
        }
        return panTouchSlopPx * ambiguousMultiplier
    }

    private fun effectivePanContinuationSlopPx(event: MotionEvent): Float {
        return max(
            GraphTouchVisualPolicy.PAN_CONTINUATION_MIN_SLOP_PX,
            effectivePanStartSlopPx(event) * GraphTouchVisualPolicy.PAN_CONTINUATION_SLOP_FRACTION,
        )
    }

    private fun movementExceedsSlop(dxPixels: Float, dyPixels: Float, slopPx: Float): Boolean {
        val movementSquared = dxPixels * dxPixels + dyPixels * dyPixels
        val slopSquared = slopPx * slopPx
        return movementSquared >= slopSquared
    }

    fun setPiPMode(enabled: Boolean) {
        isPiPMode = enabled
        settingsHintLayoutCache = null
        requestLayout()
        invalidate()
    }

    fun setShowTouchZones(show: Boolean) {
        showTouchZones = show
        invalidate()
    }

    fun setShowDeveloperPerformanceHud(show: Boolean) {
        if (showDeveloperPerformanceHud == show) {
            return
        }

        showDeveloperPerformanceHud = show
        invalidate()
    }

    fun setLcdGraphTouchEnabled(enabled: Boolean) {
        if (lcdGraphTouchEnabled == enabled) {
            return
        }

        lcdGraphTouchEnabled = enabled
        lcdGestureActive = false
        lcdScalingActive = false
        activeLcdPointerId = MotionEvent.INVALID_POINTER_ID
    }

    internal fun updateDeveloperPerformanceSnapshot(snapshot: DeveloperPerformanceSnapshot) {
        if (developerPerformanceSnapshot == snapshot) {
            return
        }

        developerPerformanceSnapshot = snapshot
        developerPerformanceLabel = snapshot.overlayLabel()
        if (showDeveloperPerformanceHud && !showSettingsDiscoveryHint) {
            postInvalidateOnAnimation()
        }
    }

    fun setShowSettingsDiscoveryHint(show: Boolean) {
        if (showSettingsDiscoveryHint == show) {
            return
        }

        showSettingsDiscoveryHint = show
        updateSettingsHintLayoutCache()
        invalidate()
        onSettingsDiscoveryHintShown?.invoke(show)
    }

    fun dismissSettingsDiscoveryHint() {
        setShowSettingsDiscoveryHint(false)
    }

    private fun completeSettingsDiscoveryHint() {
        if (!showSettingsDiscoveryHint) {
            return
        }

        dismissSettingsDiscoveryHint()
        onSettingsDiscoveryCompleted?.invoke()
    }

    internal fun setLcdPalette(palette: LcdPalette) {
        lcd.setPalette(palette)
        requestLcdRedraw()
    }

    private fun currentChromeSpec(): ReplicaChromeSpec = chromeLayout.currentChromeSpec()

    fun isPointInLcd(x: Float, y: Float): Boolean {
        if (width <= 0 || height <= 0) {
            return false
        }

        val spec = currentChromeSpec()
        val projection = chromeLayout.computeProjection(spec, width.toFloat(), height.toFloat())
        val localX = (x - projection.offsetX) / projection.scale
        val localY = (y - projection.offsetY) / projection.scale

        return localX >= spec.lcdWindowLeft &&
            localX <= spec.lcdWindowLeft + spec.lcdWindowWidth &&
            localY >= spec.lcdWindowTop &&
            localY <= spec.lcdWindowTop + spec.lcdWindowHeight
    }

    fun updatePackedLcd(buffer: ByteArray): Boolean {
        if (!lcd.applyFrame(buffer)) {
            return false
        }
        requestLcdRedraw()
        scheduleDisplayDescription()
        return true
    }

    // Every frame restarts the wait, so a burst of frames, a typed number or a running
    // program, asks once after it.
    private fun scheduleDisplayDescription() {
        val accessibility = context.getSystemService(Context.ACCESSIBILITY_SERVICE) as? AccessibilityManager
        if (accessibility?.isEnabled != true) {
            return
        }
        removeCallbacks(describeDisplay)
        postDelayed(describeDisplay, GraphTouchVisualPolicy.DISPLAY_DESCRIPTION_SETTLE_MS)
    }

    fun setDisplayDescription(text: String, isError: Boolean) {
        val description = text.trim().ifEmpty { context.getString(R.string.lcd_accessibility_label) }
        if (description == lcdAccessibilityNode.contentDescription?.toString() && isError == displayIsError) {
            return
        }
        displayIsError = isError
        lcdAccessibilityNode.contentDescription = description
    }

    // Removes the replica's keys, zones, and button, and keeps the LCD's node.
    fun clearReplicaViews() {
        for (index in childCount - 1 downTo 0) {
            if (getChildAt(index) !== lcdAccessibilityNode) {
                removeViewAt(index)
            }
        }
    }

    // The LCD node takes the LCD window of the current chrome; every other child its own.
    private fun logicalParamsOf(child: View): LayoutParams {
        if (child !== lcdAccessibilityNode) {
            return child.layoutParams as LayoutParams
        }
        val spec = currentChromeSpec()
        return LayoutParams(spec.lcdWindowLeft, spec.lcdWindowTop, spec.lcdWindowWidth, spec.lcdWindowHeight)
    }

    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
        if (isPiPMode) return false
        // A right click presses no key: the overlay takes the whole click, down to up.
        if (ev.actionMasked == MotionEvent.ACTION_DOWN && isSecondaryMouseClick(ev)) {
            secondaryClickActive = true
            return true
        }
        if (!lcdGraphTouchEnabled) {
            lcdGestureActive = false
            lcdPanStarted = false
            lcdScalingActive = false
            activeLcdPointerId = MotionEvent.INVALID_POINTER_ID
            return false
        }
        if (showSettingsDiscoveryHint && ev.actionMasked == MotionEvent.ACTION_DOWN) {
            completeSettingsDiscoveryHint()
        }

        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                lcdGestureActive = isPointInLcd(ev.x, ev.y)
                lcdPanStarted = false
                lcdScalingActive = false
                lcdTapEpisodeInLcd = lcdGestureActive
                lcdTapEpisodeDisqualified = false
                resetPanAnchor(ev.getPointerId(0), ev.x, ev.y)
            }

            MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_UP -> {
                lcdGestureActive = false
                lcdPanStarted = false
                lcdScalingActive = false
                activeLcdPointerId = MotionEvent.INVALID_POINTER_ID
            }
        }

        if (lcdGestureActive) {
            return true
        }
        return false
    }

    // LCD pan and pinch drive gesture detectors and the native core, not click
    // semantics, so performClick is not the interaction model. A PiP window
    // gets no touch: the system takes them all for its own controls.
    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (secondaryClickActive) {
            when (event.actionMasked) {
                MotionEvent.ACTION_UP -> {
                    secondaryClickActive = false
                    onSecondaryClick?.invoke()
                }
                MotionEvent.ACTION_CANCEL -> secondaryClickActive = false
            }
            return true
        }
        if (!lcdGraphTouchEnabled) {
            lcdGestureActive = false
            lcdPanStarted = false
            lcdScalingActive = false
            activeLcdPointerId = MotionEvent.INVALID_POINTER_ID
            return super.onTouchEvent(event)
        }

        if (!lcdGestureActive) {
            return super.onTouchEvent(event)
        }

        scaleGestureDetector.onTouchEvent(event)

        when (event.actionMasked) {
            MotionEvent.ACTION_MOVE -> {
                if (!lcdScalingActive && event.pointerCount == 1) {
                    val pointerIndex = event.findPointerIndex(activeLcdPointerId)
                    if (pointerIndex < 0) {
                        resetPanAnchor(event.getPointerId(0), event.getX(0), event.getY(0))
                        return true
                    }

                    val currentX = event.getX(pointerIndex)
                    val currentY = event.getY(pointerIndex)

                    if (!lcdPanStarted) {
                        val totalDxPixels = currentX - lcdPanStartX
                        val totalDyPixels = currentY - lcdPanStartY
                        if (movementExceedsSlop(totalDxPixels, totalDyPixels, effectivePanStartSlopPx(event))) {
                            lcdPanStarted = true
                            lcdTapEpisodeDisqualified = true
                            lcdLastPanDispatchX = lcdLastTouchX
                            lcdLastPanDispatchY = lcdLastTouchY
                        }
                    }

                    lcdLastTouchX = currentX
                    lcdLastTouchY = currentY

                    if (lcdPanStarted) {
                        // Keep a separate dispatch anchor so stationary finger jitter
                        // accumulates and cancels naturally instead of nudging the graph
                        // on every noisy ACTION_MOVE sample.
                        val dxPixels = currentX - lcdLastPanDispatchX
                        val dyPixels = currentY - lcdLastPanDispatchY
                        val lcdWidth = lcdDestRect.width()
                        val lcdHeight = lcdDestRect.height()
                        if (
                            lcdWidth > 0f &&
                            lcdHeight > 0f &&
                            movementExceedsSlop(
                                dxPixels,
                                dyPixels,
                                effectivePanContinuationSlopPx(event),
                            )
                        ) {
                            onLcdPanListener?.invoke(dxPixels / lcdWidth, dyPixels / lcdHeight)
                            lcdLastPanDispatchX = currentX
                            lcdLastPanDispatchY = currentY
                        }
                    }
                }
            }

            MotionEvent.ACTION_POINTER_DOWN,
            MotionEvent.ACTION_POINTER_UP -> {
                if (event.actionMasked == MotionEvent.ACTION_POINTER_DOWN) {
                    // A second finger means this is a pinch, never a tap.
                    lcdTapEpisodeDisqualified = true
                }
                if (event.actionMasked == MotionEvent.ACTION_POINTER_UP) {
                    val actionIndex = event.actionIndex
                    // Transitioning from pinch to one-finger drag needs a fresh pan anchor
                    // to avoid a jump from stale coordinates.
                    val remainingPointerCount = event.pointerCount - 1
                    if (remainingPointerCount == 1) {
                        lcdScalingActive = false
                        val remainingPointerIndex = if (actionIndex == 0) 1 else 0
                        if (remainingPointerIndex < event.pointerCount) {
                            resetPanAnchor(
                                event.getPointerId(remainingPointerIndex),
                                event.getX(remainingPointerIndex),
                                event.getY(remainingPointerIndex),
                            )
                        } else {
                            activeLcdPointerId = MotionEvent.INVALID_POINTER_ID
                            lcdPanStarted = false
                        }
                    } else if (event.getPointerId(actionIndex) == activeLcdPointerId) {
                        val newPointerIndex = if (actionIndex == 0) 1 else 0
                        if (newPointerIndex < event.pointerCount) {
                            resetPanAnchor(
                                event.getPointerId(newPointerIndex),
                                event.getX(newPointerIndex),
                                event.getY(newPointerIndex),
                            )
                        } else {
                            activeLcdPointerId = MotionEvent.INVALID_POINTER_ID
                            lcdPanStarted = false
                        }
                    }
                } else if (activeLcdPointerId == MotionEvent.INVALID_POINTER_ID) {
                    val actionIndex = event.actionIndex
                    resetPanAnchor(
                        event.getPointerId(actionIndex),
                        event.getX(actionIndex),
                        event.getY(actionIndex),
                    )
                } else {
                    lcdPanStarted = false
                }
            }

            MotionEvent.ACTION_UP -> {
                evaluateLcdDoubleTap(event)
                lcdGestureActive = false
                lcdPanStarted = false
                lcdScalingActive = false
                activeLcdPointerId = MotionEvent.INVALID_POINTER_ID
            }

            MotionEvent.ACTION_CANCEL -> {
                lcdLastTapUpTimeMs = 0L
                lcdGestureActive = false
                lcdPanStarted = false
                lcdScalingActive = false
                activeLcdPointerId = MotionEvent.INVALID_POINTER_ID
            }
        }

        return true
    }

    // Manual double-tap: only two clean, single-finger, near-stationary taps
    // inside the LCD within the platform double-tap window fire a graph reset.
    // Any second pointer or pan during the episode disqualifies it, so a pinch
    // can never be mistaken for a tap.
    private fun evaluateLcdDoubleTap(event: MotionEvent) {
        val cleanTap = lcdGraphTouchEnabled &&
            lcdTapEpisodeInLcd &&
            !lcdTapEpisodeDisqualified &&
            (event.eventTime - event.downTime) <= doubleTapTimeoutMs
        if (!cleanTap) {
            lcdLastTapUpTimeMs = 0L
            return
        }

        val x = event.x
        val y = event.y
        val withinTime = (event.downTime - lcdLastTapUpTimeMs) <= doubleTapTimeoutMs
        val withinSlop = abs(x - lcdLastTapX) <= doubleTapSlopPx && abs(y - lcdLastTapY) <= doubleTapSlopPx
        if (lcdLastTapUpTimeMs != 0L && withinTime && withinSlop) {
            onLcdResetListener?.invoke()
            lcdLastTapUpTimeMs = 0L
        } else {
            lcdLastTapUpTimeMs = event.eventTime
            lcdLastTapX = x
            lcdLastTapY = y
        }
    }

    class LayoutParams(
        val logicalX: Float,
        val logicalY: Float,
        val logicalWidth: Float,
        val logicalHeight: Float,
        val showTouchZone: Boolean = false,
    ) : ViewGroup.LayoutParams(0, 0)

    // Every view placed here is a key, a key's touch zone, or the menu button, so a
    // mouse over one shows the hand a button takes; the LCD and the case keep the
    // arrow.
    fun addReplicaView(
        view: View,
        x: Float,
        y: Float,
        w: Float,
        h: Float,
        showTouchZone: Boolean = false,
    ) {
        view.pointerIcon = PointerIcon.getSystemIcon(context, PointerIcon.TYPE_HAND)
        addView(view, LayoutParams(x, y, w, h, showTouchZone))
    }

    // A mouse wheel or a trackpad's two-finger scroll over the LCD zooms the graph as
    // a pinch does, under the same switch, so a desktop user without touch can zoom.
    // A PiP window takes no input of its own.
    override fun onGenericMotionEvent(event: MotionEvent): Boolean {
        if (isLcdWheelScroll(event)) {
            val scaleFactor = GraphTouchVisualPolicy.wheelScaleFactor(event.getAxisValue(MotionEvent.AXIS_VSCROLL))
            if (GraphTouchVisualPolicy.isSignificantPinch(scaleFactor)) {
                onLcdPinchListener?.invoke(scaleFactor)
                return true
            }
        }
        return super.onGenericMotionEvent(event)
    }

    private fun isLcdWheelScroll(event: MotionEvent): Boolean {
        val isPointerScroll = event.actionMasked == MotionEvent.ACTION_SCROLL &&
            event.isFromSource(InputDevice.SOURCE_CLASS_POINTER)
        return isPointerScroll && !isPiPMode && lcdGraphTouchEnabled && isPointInLcd(event.x, event.y)
    }

    private fun isSecondaryMouseClick(event: MotionEvent): Boolean {
        val buttons = event.buttonState
        return event.isFromSource(InputDevice.SOURCE_MOUSE) &&
            buttons and MotionEvent.BUTTON_SECONDARY != 0 &&
            buttons and MotionEvent.BUTTON_PRIMARY == 0
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        val h = MeasureSpec.getSize(heightMeasureSpec)
        setMeasuredDimension(w, h)

        if (!isPiPMode) {
            val projection = chromeLayout.computeProjection(w.toFloat(), h.toFloat())
            for (i in 0 until childCount) {
                val child = getChildAt(i)
                val lp = logicalParamsOf(child)
                val childWidth = (lp.logicalWidth * projection.scale).roundToInt().coerceAtLeast(0)
                val childHeight = (lp.logicalHeight * projection.scale).roundToInt().coerceAtLeast(0)
                child.measure(
                    MeasureSpec.makeMeasureSpec(childWidth, MeasureSpec.EXACTLY),
                    MeasureSpec.makeMeasureSpec(childHeight, MeasureSpec.EXACTLY)
                )
            }
        }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        updateSettingsHintLayoutCache()
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        if (isPiPMode) {
            for (i in 0 until childCount) {
                getChildAt(i).layout(0, 0, 0, 0)
            }
            return
        }

        val w = (r - l).toFloat()
        val h = (b - t).toFloat()
        val projection = chromeLayout.computeProjection(w, h)

        for (i in 0 until childCount) {
            val child = getChildAt(i)
            val lp = logicalParamsOf(child)
            val left = (projection.offsetX + lp.logicalX * projection.scale).roundToInt()
            val top = (projection.offsetY + lp.logicalY * projection.scale).roundToInt()
            child.layout(left, top, left + child.measuredWidth, top + child.measuredHeight)
        }

        updateSettingsHintLayoutCache()
        onGeometryLaidOut?.invoke()
    }

    private fun updateSettingsHintLayoutCache() {
        if (!showSettingsDiscoveryHint || isPiPMode || width <= 0 || height <= 0) {
            settingsHintLayoutCache = null
            return
        }

        val layoutSpec = currentChromeSpec()
        val projection = chromeLayout.computeProjection(layoutSpec, width.toFloat(), height.toFloat())
        val localShellRect = RectF(
            projection.offsetX,
            projection.offsetY,
            projection.offsetX + layoutSpec.shellWidth * projection.scale,
            projection.offsetY + layoutSpec.shellHeight * projection.scale,
        )
        val localLcdDestRect = RectF(
            projection.offsetX + layoutSpec.lcdWindowLeft * projection.scale,
            projection.offsetY + layoutSpec.lcdWindowTop * projection.scale,
            projection.offsetX + (layoutSpec.lcdWindowLeft + layoutSpec.lcdWindowWidth) * projection.scale,
            projection.offsetY + (layoutSpec.lcdWindowTop + layoutSpec.lcdWindowHeight) * projection.scale,
        )

        val overlayDensity = resources.displayMetrics.density
        val maxInfoCardWidth =
            localShellRect.width() - dp(SettingsDiscoveryHintVisualPolicy.CARD_OUTER_MARGIN_DP)
        val desiredInfoCardWidth = min(
            dp(SettingsDiscoveryHintVisualPolicy.CARD_MAX_WIDTH_DP),
            localShellRect.width() * SettingsDiscoveryHintVisualPolicy.CARD_WIDTH_RATIO,
        )
        val infoCardWidth = min(
            maxInfoCardWidth,
            max(dp(SettingsDiscoveryHintVisualPolicy.CARD_MIN_WIDTH_DP), desiredInfoCardWidth),
        )
        val onboardingGlyphGeometry = SettingsMenuGlyph.ONBOARDING_GEOMETRY
        val infoGlyphTabHeight = onboardingGlyphGeometry.tabHeightPx(overlayDensity)
        val infoGlyphGap = onboardingGlyphGeometry.gapPx(overlayDensity)
        val infoGlyphTextGap = dp(SettingsDiscoveryHintVisualPolicy.CARD_GLYPH_TEXT_GAP_DP)

        val infoPaddingHorizontal = dp(SettingsDiscoveryHintVisualPolicy.CARD_HORIZONTAL_PADDING_DP)
        val infoPaddingVertical = dp(SettingsDiscoveryHintVisualPolicy.CARD_VERTICAL_PADDING_DP)
        val infoMessage = resources.getString(R.string.settings_entry_hint_message)
        val infoTextWidth = (infoCardWidth - infoPaddingHorizontal * 2f).roundToInt().coerceAtLeast(1)
        val infoLayout = StaticLayout.Builder
            .obtain(infoMessage, 0, infoMessage.length, settingsHintInfoTextPaint, infoTextWidth)
            .setAlignment(Layout.Alignment.ALIGN_CENTER)
            .setIncludePad(false)
            .setLineSpacing(dp(SettingsDiscoveryHintVisualPolicy.CARD_LINE_SPACING_DP), 1f)
            .build()
        val infoCardHeight = infoLayout.height + infoPaddingVertical * 2f + infoGlyphTabHeight + infoGlyphTextGap
        val infoCardOuterMargin = dp(SettingsDiscoveryHintVisualPolicy.CARD_OUTER_MARGIN_DP)
        val minInfoTop = max(localShellRect.top + infoCardOuterMargin, localLcdDestRect.bottom + infoCardOuterMargin)
        val maxInfoTop = localShellRect.bottom - infoCardHeight - infoCardOuterMargin
        val preferredInfoTop = localShellRect.centerY() - infoCardHeight / 2f
        val infoTop = if (maxInfoTop > minInfoTop) {
            preferredInfoTop.coerceIn(minInfoTop, maxInfoTop)
        } else {
            minInfoTop
        }
        val infoCardRect = RectF(
            localShellRect.centerX() - infoCardWidth / 2f,
            infoTop,
            localShellRect.centerX() + infoCardWidth / 2f,
            infoTop + infoCardHeight,
        )
        val infoGlyphTop = infoCardRect.top + infoPaddingVertical
        val infoGlyphRight =
            infoCardRect.centerX() + onboardingGlyphGeometry.totalWidthPx(overlayDensity) / 2f
        val infoTextTop = infoGlyphTop + infoGlyphTabHeight + infoGlyphTextGap

        settingsHintLayoutCache = SettingsHintLayoutCache(
            infoCardRect = RectF(infoCardRect),
            infoCornerRadius = dp(SettingsDiscoveryHintVisualPolicy.CARD_CORNER_RADIUS_DP),
            infoGlyphTop = infoGlyphTop,
            infoGlyphRight = infoGlyphRight,
            infoGlyphTabHeight = infoGlyphTabHeight,
            infoGlyphGap = infoGlyphGap,
            infoPaddingHorizontal = infoPaddingHorizontal,
            infoPaddingVertical = infoPaddingVertical,
            infoTextTop = infoTextTop,
            infoLayout = infoLayout,
        )
    }

    override fun dispatchDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()

        if (isPiPMode) {
            lcdDestRect.set(0f, 0f, w, h)
            canvas.drawBitmap(lcd.bitmap, lcdRect, lcdDestRect, paint)
            return
        }

        val layoutSpec = currentChromeSpec()
        val projection = chromeLayout.computeProjection(layoutSpec, w, h)

        // Native-only chrome paints no shell: the shell rect only anchors the
        // LCD, the touch strip, and the discovery hint.
        shellRect.set(
            projection.offsetX,
            projection.offsetY,
            projection.offsetX + layoutSpec.shellWidth * projection.scale,
            projection.offsetY + layoutSpec.shellHeight * projection.scale,
        )

        lcdDestRect.set(
            projection.offsetX + layoutSpec.lcdWindowLeft * projection.scale,
            projection.offsetY + layoutSpec.lcdWindowTop * projection.scale,
            projection.offsetX + (layoutSpec.lcdWindowLeft + layoutSpec.lcdWindowWidth) * projection.scale,
            projection.offsetY + (layoutSpec.lcdWindowTop + layoutSpec.lcdWindowHeight) * projection.scale
        )
        canvas.drawBitmap(lcd.bitmap, lcdRect, lcdDestRect, paint)

        if (showTouchZones) {
            canvas.drawRect(lcdDestRect, zonePaint)

            for (i in 0 until childCount) {
                val child = getChildAt(i)
                val lp = child.layoutParams as? LayoutParams ?: continue
                if (!lp.showTouchZone) {
                    continue
                }
                canvas.drawRect(
                    child.left.toFloat(), child.top.toFloat(),
                    child.right.toFloat(), child.bottom.toFloat(),
                    zonePaint
                )
            }
        }

        super.dispatchDraw(canvas)

        if (showDeveloperPerformanceHud && !showSettingsDiscoveryHint) {
            drawDeveloperPerformanceHud(canvas)
        }

        if (showSettingsDiscoveryHint) {
            drawSettingsDiscoveryHint(canvas)
        }
    }

    private fun drawSettingsDiscoveryHint(canvas: Canvas) {
        if (settingsHintLayoutCache == null) {
            updateSettingsHintLayoutCache()
        }
        val hintLayoutCache = settingsHintLayoutCache ?: return

        // With animations off the card is drawn still, at the pulse's rest, and
        // asks for no next frame.
        val pulsing = areAnimationsEnabled()
        val infoPulse = if (pulsing) {
            oscillatingUnitPulse(
                nowMillis = SystemClock.uptimeMillis(),
                periodMillis = SettingsDiscoveryHintVisualPolicy.PULSE_PERIOD_MS,
            )
        } else {
            0f
        }
        settingsHintInfoFillPaint.alpha = (
            SettingsDiscoveryHintVisualPolicy.FILL_ALPHA_BASE +
                infoPulse * SettingsDiscoveryHintVisualPolicy.FILL_ALPHA_DELTA
            ).roundToInt()
        settingsHintInfoStrokePaint.alpha = (
            SettingsDiscoveryHintVisualPolicy.CARD_STROKE_ALPHA_BASE +
                infoPulse * SettingsDiscoveryHintVisualPolicy.CARD_STROKE_ALPHA_DELTA
            ).roundToInt()
        settingsHintInfoStrokePaint.strokeWidth =
            dp(SettingsDiscoveryHintVisualPolicy.CARD_STROKE_WIDTH_DP) +
                infoPulse * dp(SettingsDiscoveryHintVisualPolicy.CARD_STROKE_EXTRA_WIDTH_DP)
        canvas.drawRoundRect(
            hintLayoutCache.infoCardRect,
            hintLayoutCache.infoCornerRadius,
            hintLayoutCache.infoCornerRadius,
            settingsHintInfoFillPaint,
        )
        canvas.drawRoundRect(
            hintLayoutCache.infoCardRect,
            hintLayoutCache.infoCornerRadius,
            hintLayoutCache.infoCornerRadius,
            settingsHintInfoStrokePaint,
        )
        SettingsMenuGlyph.drawRightAligned(
            canvas = canvas,
            right = hintLayoutCache.infoGlyphRight,
            top = hintLayoutCache.infoGlyphTop,
            tabHeight = hintLayoutCache.infoGlyphTabHeight,
            gap = hintLayoutCache.infoGlyphGap,
            orangePaint = settingsHintMenuOrangePaint,
            bluePaint = settingsHintMenuBluePaint,
        )
        canvas.withTranslation(
            hintLayoutCache.infoCardRect.left + hintLayoutCache.infoPaddingHorizontal,
            hintLayoutCache.infoTextTop,
        ) {
            hintLayoutCache.infoLayout.draw(this)
        }

        if (pulsing) {
            requestHintFrame()
        }
    }

    private fun oscillatingUnitPulse(nowMillis: Long, periodMillis: Long): Float {
        return (((sin((nowMillis % periodMillis) / periodMillis.toDouble() * SettingsDiscoveryHintVisualPolicy.FULL_PULSE_RADIANS) + 1.0) * 0.5)).toFloat()
    }

    private fun drawDeveloperPerformanceHud(canvas: Canvas) {
        val label = developerPerformanceLabel
        if (label.isEmpty()) {
            return
        }

        val availableHeight = (lcdDestRect.top - shellRect.top)
            .coerceAtLeast(dp(DeveloperPerformanceHudVisualPolicy.MIN_AVAILABLE_HEIGHT_DP))
        developerPerformanceTextPaint.textSize = (availableHeight * DeveloperPerformanceHudVisualPolicy.TEXT_HEIGHT_RATIO)
            .coerceIn(
                dp(DeveloperPerformanceHudVisualPolicy.MIN_TEXT_SIZE_DP),
                dp(DeveloperPerformanceHudVisualPolicy.MAX_TEXT_SIZE_DP),
            )

        val maxLabelWidth = (lcdDestRect.width() - dp(DeveloperPerformanceHudVisualPolicy.MAX_LABEL_HORIZONTAL_MARGIN_DP))
            .coerceAtLeast(dp(DeveloperPerformanceHudVisualPolicy.MIN_LABEL_WIDTH_DP))
        val measuredWidth = developerPerformanceTextPaint.measureText(label)
        if (measuredWidth > maxLabelWidth && measuredWidth > 0f) {
            developerPerformanceTextPaint.textSize *= maxLabelWidth / measuredWidth
        }

        val baseline = (lcdDestRect.top - dp(DeveloperPerformanceHudVisualPolicy.BASELINE_BOTTOM_INSET_DP))
            .coerceAtLeast(shellRect.top + developerPerformanceTextPaint.textSize)
        canvas.drawText(
            label,
            lcdDestRect.left + dp(DeveloperPerformanceHudVisualPolicy.LEADING_INSET_DP),
            baseline,
            developerPerformanceTextPaint,
        )
    }
}
