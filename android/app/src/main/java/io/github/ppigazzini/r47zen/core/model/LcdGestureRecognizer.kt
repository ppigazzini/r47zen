package io.github.ppigazzini.r47zen.core.model

/** One pointer of a touch, as the recognizer reads it. */
internal data class LcdPointer(val id: Int, val x: Float, val y: Float)

/** The touch actions the recognizer reads after the overlay took the gesture. */
internal enum class LcdTouchAction { MOVE, POINTER_DOWN, POINTER_UP, UP, CANCEL }

/**
 * One touch event, free of Android's MotionEvent: its action, every pointer in
 * index order, the pointer the action names, its times, and the slops the
 * platform gives for it.
 */
internal data class LcdTouch(
    val action: LcdTouchAction,
    val pointers: List<LcdPointer>,
    val actionIndex: Int = 0,
    val eventTime: Long = 0L,
    val downTime: Long = 0L,
    val panStartSlopPx: Float = 0f,
    val panContinuationSlopPx: Float = 0f,
)

/** What a touch on the LCD asks of the graph. */
internal sealed interface LcdGesture {
    /** A pan by a fraction of the LCD's width and height. */
    data class Pan(val dxFraction: Float, val dyFraction: Float) : LcdGesture

    /** Two clean taps: reset the graph's view. */
    data object Reset : LcdGesture
}

/**
 * The LCD's graph gestures, a pan, a pinch's phase, and a double tap, as a pure
 * state machine. The overlay feeds it the touches it intercepted and the scale
 * detector's begin and end; the pinch's scale factor stays the detector's.
 *
 * A double tap is two clean single-finger taps inside the LCD within the
 * platform's double-tap window and slop; a second pointer or a pan disqualifies
 * the episode, so a pinch is never read as a tap.
 */
internal class LcdGestureRecognizer(
    private val doubleTapTimeoutMs: Long,
    private val doubleTapSlopPx: Float,
) {
    sealed interface Phase {
        /** No gesture: the first finger did not land in the LCD. */
        data object Idle : Phase

        /** A finger is down in the LCD and has not moved past the slop. */
        data object Tracking : Phase

        /** One finger moved past the slop and pans the graph. */
        data object Panning : Phase

        /** Two fingers pinch; the scale detector reports the factor. */
        data object Scaling : Phase
    }

    // The pointer a pan follows, and where it was: last seen, last dispatched
    // as a pan, and where the pan began.
    private class Anchor(val id: Int, x: Float, y: Float) {
        var lastX = x
        var lastY = y
        var dispatchX = x
        var dispatchY = y
        val startX = x
        val startY = y
    }

    var phase: Phase = Phase.Idle
        private set

    private var anchor: Anchor? = null
    private var tapEpisodeClean = false
    private var lastTapUpTimeMs = 0L
    private var lastTapX = 0f
    private var lastTapY = 0f

    val isActive: Boolean
        get() = phase != Phase.Idle

    /** The pointer a pan follows, at where it was last seen; null with none. */
    val anchoredAt: LcdPointer?
        get() = anchor?.let { LcdPointer(it.id, it.lastX, it.lastY) }

    /** The first finger touched down at [pointer]; [inLcd] says whether on the LCD. */
    fun begin(inLcd: Boolean, pointer: LcdPointer) {
        phase = if (inLcd) Phase.Tracking else Phase.Idle
        tapEpisodeClean = inLcd
        anchorAt(pointer)
    }

    /** The gesture ended, or the overlay stopped reading the LCD. */
    fun end() {
        phase = Phase.Idle
        anchor = null
    }

    /** The scale detector began a pinch; returns whether the pinch is the LCD's. */
    fun beginScale(enabled: Boolean): Boolean {
        val scales = enabled && isActive
        if (scales) {
            phase = Phase.Scaling
        } else if (phase == Phase.Scaling) {
            phase = Phase.Tracking
        }
        return scales
    }

    fun endScale() {
        if (phase == Phase.Scaling) {
            phase = Phase.Tracking
        }
    }

    /** Reads one touch of an active gesture; returns what it asks of the graph. */
    fun onTouch(touch: LcdTouch, lcdWidth: Float, lcdHeight: Float): LcdGesture? = when (touch.action) {
        LcdTouchAction.MOVE -> onMove(touch, lcdWidth, lcdHeight)
        LcdTouchAction.POINTER_DOWN, LcdTouchAction.POINTER_UP -> onPointerChange(touch).let { null }
        LcdTouchAction.UP -> {
            val gesture = tapEnded(touch)
            end()
            gesture
        }
        LcdTouchAction.CANCEL -> {
            lastTapUpTimeMs = 0L
            end()
            null
        }
    }

    private fun onMove(touch: LcdTouch, lcdWidth: Float, lcdHeight: Float): LcdGesture? {
        val held = anchor
        val current = held?.let { anchored -> touch.pointers.firstOrNull { it.id == anchored.id } }
        return when {
            phase == Phase.Scaling || touch.pointers.size != 1 -> null
            held == null || current == null -> {
                anchorAt(touch.pointers[0])
                null
            }
            else -> follow(held, current, touch, lcdWidth, lcdHeight)
        }
    }

    // Moves the anchor with the finger; past the start slop the move is a pan,
    // dispatched each time it crosses the continuation slop. A separate
    // dispatch anchor lets a resting finger's jitter cancel out instead of
    // nudging the graph on every sample.
    private fun follow(
        held: Anchor,
        current: LcdPointer,
        touch: LcdTouch,
        lcdWidth: Float,
        lcdHeight: Float,
    ): LcdGesture? {
        if (phase != Phase.Panning &&
            exceedsSlop(current.x - held.startX, current.y - held.startY, touch.panStartSlopPx)
        ) {
            phase = Phase.Panning
            tapEpisodeClean = false
            held.dispatchX = held.lastX
            held.dispatchY = held.lastY
        }
        held.lastX = current.x
        held.lastY = current.y
        val dx = current.x - held.dispatchX
        val dy = current.y - held.dispatchY
        val pans = phase == Phase.Panning && lcdWidth > 0f && lcdHeight > 0f &&
            exceedsSlop(dx, dy, touch.panContinuationSlopPx)
        if (pans) {
            held.dispatchX = current.x
            held.dispatchY = current.y
        }
        return if (pans) LcdGesture.Pan(dx / lcdWidth, dy / lcdHeight) else null
    }

    private fun onPointerChange(touch: LcdTouch) {
        val index = touch.actionIndex
        if (touch.action == LcdTouchAction.POINTER_DOWN) {
            // A second finger means a pinch, never a tap.
            tapEpisodeClean = false
            if (anchor == null) {
                anchorAt(touch.pointers[index])
            } else if (phase == Phase.Panning) {
                phase = Phase.Tracking
            }
            return
        }
        // Going from a pinch to a one-finger drag needs a fresh anchor, or the
        // graph would jump from stale coordinates.
        val remaining = touch.pointers.size - 1
        val other = if (index == 0) 1 else 0
        if (remaining == 1) {
            if (phase == Phase.Scaling) {
                phase = Phase.Tracking
            }
            reanchor(touch, other)
        } else if (touch.pointers[index].id == anchor?.id) {
            reanchor(touch, other)
        }
    }

    private fun reanchor(touch: LcdTouch, index: Int) {
        if (index < touch.pointers.size) {
            anchorAt(touch.pointers[index])
        } else {
            anchor = null
            if (phase == Phase.Panning) {
                phase = Phase.Tracking
            }
        }
    }

    private fun anchorAt(pointer: LcdPointer) {
        anchor = Anchor(pointer.id, pointer.x, pointer.y)
        if (phase == Phase.Panning) {
            phase = Phase.Tracking
        }
    }

    private fun tapEnded(touch: LcdTouch): LcdGesture? {
        val pointer = touch.pointers[0]
        val clean = tapEpisodeClean && touch.eventTime - touch.downTime <= doubleTapTimeoutMs
        val second = clean && lastTapUpTimeMs != 0L &&
            touch.downTime - lastTapUpTimeMs <= doubleTapTimeoutMs &&
            kotlin.math.abs(pointer.x - lastTapX) <= doubleTapSlopPx &&
            kotlin.math.abs(pointer.y - lastTapY) <= doubleTapSlopPx
        if (clean && !second) {
            lastTapUpTimeMs = touch.eventTime
            lastTapX = pointer.x
            lastTapY = pointer.y
        } else {
            lastTapUpTimeMs = 0L
        }
        return if (second) LcdGesture.Reset else null
    }
}

private fun exceedsSlop(dx: Float, dy: Float, slop: Float): Boolean = dx * dx + dy * dy >= slop * slop
