package io.github.ppigazzini.r47zen.ui

import android.annotation.SuppressLint
import android.content.Context
import android.view.MotionEvent
import android.view.View
import io.github.ppigazzini.r47zen.core.geometry.R47AndroidChromeGeometry
import io.github.ppigazzini.r47zen.core.geometry.R47ReferenceGeometry
import io.github.ppigazzini.r47zen.core.geometry.TopLabelLaneLayout
import io.github.ppigazzini.r47zen.core.geometry.TopLabelLanePlacement
import io.github.ppigazzini.r47zen.core.model.KeyCode
import io.github.ppigazzini.r47zen.core.model.KeyInput
import io.github.ppigazzini.r47zen.core.model.KeypadKeyFamily
import io.github.ppigazzini.r47zen.core.model.KeypadLane
import io.github.ppigazzini.r47zen.core.model.KeypadSlotSpec
import io.github.ppigazzini.r47zen.core.model.KeypadSnapshot
import io.github.ppigazzini.r47zen.core.model.KeypadTopology
import io.github.ppigazzini.r47zen.core.model.MenuLabelMarkerStyle
import io.github.ppigazzini.r47zen.render.KeypadFontSet
import io.github.ppigazzini.r47zen.render.KeypadFonts

internal object ReplicaKeypadLayout {
    private const val SOFTKEY_WIDTH = R47ReferenceGeometry.STANDARD_KEY_WIDTH
    private const val SOFTKEY_HEIGHT = R47ReferenceGeometry.ROW_HEIGHT
    private const val NON_SOFTKEY_VIEW_HEIGHT = R47AndroidChromeGeometry.NON_SOFTKEY_VIEW_HEIGHT
    private val topLabelPlacementLanes = listOf(
        KeypadLane.SMALL_ROW_1,
        KeypadLane.SMALL_ROW_2,
        KeypadLane.ENTER_ROW,
        KeypadLane.MATRIX_ROW_1,
        KeypadLane.MATRIX_ROW_2,
        KeypadLane.MATRIX_ROW_3,
        KeypadLane.MATRIX_ROW_4,
    )
    private val UPPER_COLUMN_BOUNDARIES = floatArrayOf(94.0f, 366.0f, 638.0f, 910.0f, 1182.0f, 1454.0f, 1726.0f)
    private val UPPER_ROW_BOUNDARIES = floatArrayOf(
        R47ReferenceGeometry.SOFTKEY_TOUCH_ROW_TOP,
        1492.0f,
        1752.0f,
        2012.0f,
        2272.0f,
    )
    private val LOWER_COLUMN_BOUNDARIES = floatArrayOf(82.5f, 413.5f, 744.5f, 1075.5f, 1406.5f, 1737.5f)
    private val LOWER_ROW_BOUNDARIES = floatArrayOf(2272.0f, 2532.0f, 2792.0f, 3052.0f, 3312.0f)

    private data class TouchZoneSpec(
        val code: Int,
        val x: Float,
        val y: Float,
        val width: Float,
        val height: Float,
    )

    private val baseTouchZones = buildBaseTouchZones()
    private val baseTouchZonesByCode = baseTouchZones.associateBy { it.code }

    fun rebuild(
        context: Context,
        overlay: ReplicaOverlay,
        performHapticClick: (View) -> Unit,
        dispatchKey: (KeyInput) -> Unit,
        initialSnapshotProvider: () -> KeypadSnapshot,
    ) {
        overlay.clearReplicaViews()
        addDynamicKeypad(
            context,
            overlay,
            performHapticClick,
            dispatchKey,
            initialSnapshotProvider,
        )
    }

    // Give every key the font set, in place: a font set changes how a standard
    // face label is drawn, never its metrics or placement, so a swap moves no
    // label and needs no rebuild, only the scene replay the caller runs.
    fun applyFonts(context: Context, overlay: ReplicaOverlay, smoothLabels: Boolean) {
        val fonts = KeypadFonts.load(context, smoothLabels)
        for (index in 0 until overlay.childCount) {
            (overlay.getChildAt(index) as? CalculatorKeyView)?.setFontSet(fonts)
        }
    }

    fun updateDynamicKeys(
        overlay: ReplicaOverlay,
        snapshot: KeypadSnapshot,
    ) {
        if (!snapshot.hasScene) {
            return
        }

        for (index in 0 until overlay.childCount) {
            val child = overlay.getChildAt(index)
            if (child is CalculatorKeyView) {
                child.updateLabels(snapshot)
            }
        }
        overlay.requestLayout()
    }

    private fun addDynamicKeypad(
        context: Context,
        overlay: ReplicaOverlay,
        performHapticClick: (View) -> Unit,
        dispatchKey: (KeyInput) -> Unit,
        initialSnapshotProvider: () -> KeypadSnapshot,
    ) {
        val fonts = KeypadFonts.load(context, smoothLabels = false)
        val initialSnapshot = initialSnapshotProvider().takeIf { it.hasScene }

        KeypadTopology.orderedSlots().forEach { slot ->
            val y = when (slot.lane) {
                KeypadLane.SOFTKEY_ROW -> R47ReferenceGeometry.SOFTKEY_ROW_TOP
                KeypadLane.SMALL_ROW_1 -> R47ReferenceGeometry.FIRST_SMALL_ROW_TOP
                KeypadLane.SMALL_ROW_2 -> R47ReferenceGeometry.FIRST_SMALL_ROW_TOP + R47ReferenceGeometry.ROW_STEP
                KeypadLane.ENTER_ROW -> R47ReferenceGeometry.ENTER_ROW_TOP
                KeypadLane.MATRIX_ROW_1 -> R47ReferenceGeometry.FIRST_LARGE_ROW_TOP
                KeypadLane.MATRIX_ROW_2 -> R47ReferenceGeometry.FIRST_LARGE_ROW_TOP + R47ReferenceGeometry.ROW_STEP
                KeypadLane.MATRIX_ROW_3 -> R47ReferenceGeometry.FIRST_LARGE_ROW_TOP + R47ReferenceGeometry.ROW_STEP * 2f
                KeypadLane.MATRIX_ROW_4 -> R47ReferenceGeometry.FIRST_LARGE_ROW_TOP + R47ReferenceGeometry.ROW_STEP * 3f
            }
            val x = when (slot.family) {
                KeypadKeyFamily.SOFTKEY,
                KeypadKeyFamily.STANDARD,
                KeypadKeyFamily.ENTER,
                KeypadKeyFamily.BASE_OPERATOR -> R47ReferenceGeometry.STANDARD_LEFT + R47ReferenceGeometry.STANDARD_PITCH * slot.column

                KeypadKeyFamily.NUMERIC_MATRIX ->
                    R47ReferenceGeometry.MATRIX_FIRST_VISIBLE_LEFT +
                        R47ReferenceGeometry.MATRIX_PITCH * (slot.column - 1)
            }
            val width = when (slot.family) {
                KeypadKeyFamily.SOFTKEY -> SOFTKEY_WIDTH
                KeypadKeyFamily.STANDARD -> R47ReferenceGeometry.STANDARD_PITCH
                KeypadKeyFamily.ENTER -> R47ReferenceGeometry.ENTER_WIDTH
                KeypadKeyFamily.BASE_OPERATOR -> R47ReferenceGeometry.STANDARD_KEY_WIDTH
                KeypadKeyFamily.NUMERIC_MATRIX -> R47ReferenceGeometry.MATRIX_PITCH
            }
            val height = if (slot.family == KeypadKeyFamily.SOFTKEY) {
                SOFTKEY_HEIGHT
            } else {
                NON_SOFTKEY_VIEW_HEIGHT
            }
            addKey(
                context = context,
                overlay = overlay,
                fonts = fonts,
                initialSnapshot = initialSnapshot,
                slot = slot,
                x = x,
                y = y,
                width = width,
                height = height,
                performHapticClick = performHapticClick,
                dispatchKey = dispatchKey,
            )
        }

        if (initialSnapshot != null) {
            overlay.requestLayout()
        }
    }

    // Restyle every key's menu-label markers. A box changes its label's width,
    // so a change to or from one lays the overlay out again, which re-runs the
    // lane solver through onGeometryLaidOut.
    internal fun applyMenuLabelMarkerStyle(
        overlay: ReplicaOverlay,
        style: MenuLabelMarkerStyle,
        previous: MenuLabelMarkerStyle,
    ) {
        for (index in 0 until overlay.childCount) {
            val child = overlay.getChildAt(index)
            if (child is CalculatorKeyView) {
                child.setMenuLabelMarkerStyle(style)
            }
        }
        if (style.boxed || previous.boxed) {
            overlay.requestLayout()
        }
    }

    internal fun applyTopLabelPlacementsAfterLayout(overlay: ReplicaOverlay) {
        val keyViewsByCode = mutableMapOf<Int, CalculatorKeyView>()
        for (index in 0 until overlay.childCount) {
            val child = overlay.getChildAt(index)
            if (child is CalculatorKeyView && child.keyCode in 1..37) {
                keyViewsByCode[child.keyCode] = child
            }
        }

        if (keyViewsByCode.isEmpty()) {
            return
        }

        val placementsByCode = mutableMapOf<Int, TopLabelLanePlacement>()
        for (lane in topLabelPlacementLanes) {
            val laneSlots = KeypadTopology.slotsForLane(lane)
            val laneGroups = laneSlots.mapNotNull { slot ->
                val keyView = keyViewsByCode[slot.code] ?: return@mapNotNull null
                val slotIndex = laneSlots.indexOf(slot)
                keyView.buildTopLabelLaneInput(
                    minLeftEdge = if (slotIndex == 0) 0f else Float.NEGATIVE_INFINITY,
                    maxRightEdge = if (slotIndex == laneSlots.lastIndex) overlay.width.toFloat() else Float.POSITIVE_INFINITY,
                )
            }
            if (laneGroups.isEmpty()) {
                continue
            }
            placementsByCode.putAll(TopLabelLaneLayout.solve(laneGroups))
        }

        keyViewsByCode.values.forEach { keyView ->
            keyView.applyTopLabelPlacement(placementsByCode[keyView.keyCode])
        }
    }

    // Key views route input through dispatchKey and the native core, not click
    // semantics, so performClick is not the interaction model.
    @SuppressLint("ClickableViewAccessibility")
    private fun addKey(
        context: Context,
        overlay: ReplicaOverlay,
        fonts: KeypadFontSet,
        initialSnapshot: KeypadSnapshot?,
        slot: KeypadSlotSpec,
        x: Float,
        y: Float,
        width: Float,
        height: Float,
        performHapticClick: (View) -> Unit,
        dispatchKey: (KeyInput) -> Unit,
    ) {
        val keyView = CalculatorKeyView(context)
        keyView.setKey(slot, fonts)
        keyView.isClickable = true
        keyView.isFocusable = true
        keyView.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
        keyView.setOnClickListener {
            if (!it.isEnabled) {
                return@setOnClickListener
            }
            performHapticClick(it)
            dispatchKey(KeyInput.Press(KeyCode(slot.code)))
            dispatchKey(KeyInput.Release)
        }
        initialSnapshot?.let { keyView.updateLabels(it) }
        addTouchZone(
            context = context,
            overlay = overlay,
            code = slot.code,
            performHapticClick = performHapticClick,
            dispatchKey = dispatchKey,
            pressedView = keyView,
        )
        keyView.setOnTouchListener(
            createTouchListener(
                code = slot.code,
                performHapticClick = performHapticClick,
                dispatchKey = dispatchKey,
                pressedView = keyView,
            )
        )
        overlay.addReplicaView(keyView, x, y, width, height)
    }

    private fun addTouchZone(
        context: Context,
        overlay: ReplicaOverlay,
        code: Int,
        performHapticClick: (View) -> Unit,
        dispatchKey: (KeyInput) -> Unit,
        pressedView: View? = null,
    ) {
        val touchZoneSpec = touchZoneFor(code)
        val touchZone = View(context).apply {
            isFocusable = false
            isFocusableInTouchMode = false
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            background = null
            setOnTouchListener(
                createTouchListener(
                    code = code,
                    performHapticClick = performHapticClick,
                    dispatchKey = dispatchKey,
                    pressedView = pressedView,
                )
            )
        }

        overlay.addReplicaView(
            touchZone,
            touchZoneSpec.x,
            touchZoneSpec.y,
            touchZoneSpec.width,
            touchZoneSpec.height,
            showTouchZone = true,
        )
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun createTouchListener(
        code: Int,
        performHapticClick: (View) -> Unit,
        dispatchKey: (KeyInput) -> Unit,
        pressedView: View? = null,
    ): View.OnTouchListener {
        return View.OnTouchListener { view, event ->
            val feedbackView = pressedView ?: view
            if (!feedbackView.isEnabled) {
                feedbackView.isPressed = false
                return@OnTouchListener true
            }

            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    feedbackView.isPressed = true
                    performHapticClick(feedbackView)
                    dispatchKey(KeyInput.Press(KeyCode(code)))
                }

                MotionEvent.ACTION_UP -> {
                    feedbackView.isPressed = false
                    dispatchKey(KeyInput.Release)
                }

                MotionEvent.ACTION_CANCEL -> {
                    feedbackView.isPressed = false
                    dispatchKey(KeyInput.Cancel)
                }
            }
            true
        }
    }

    private fun touchZoneFor(code: Int): TouchZoneSpec {
        return baseTouchZonesByCode.getValue(code)
    }

    private fun buildBaseTouchZones(): List<TouchZoneSpec> {
        return KeypadTopology.orderedSlots().map { slot ->
            val rowBounds = if (slot.lane.usesUpperTouchGrid) {
                UPPER_ROW_BOUNDARIES
            } else {
                LOWER_ROW_BOUNDARIES
            }
            val columnBounds = if (slot.lane.usesUpperTouchGrid) {
                UPPER_COLUMN_BOUNDARIES
            } else {
                LOWER_COLUMN_BOUNDARIES
            }
            TouchZoneSpec(
                code = slot.code,
                x = columnBounds[slot.column],
                y = rowBounds[slot.lane.touchRowIndex],
                width = columnBounds[slot.column + slot.columnSpan] - columnBounds[slot.column],
                height = rowBounds[slot.lane.touchRowIndex + 1] - rowBounds[slot.lane.touchRowIndex],
            )
        }
    }
}
