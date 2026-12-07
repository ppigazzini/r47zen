package io.github.ppigazzini.r47zen

import io.github.ppigazzini.r47zen.core.model.LcdGesture
import io.github.ppigazzini.r47zen.core.model.LcdGestureRecognizer
import io.github.ppigazzini.r47zen.core.model.LcdGestureRecognizer.Phase
import io.github.ppigazzini.r47zen.core.model.LcdPointer
import io.github.ppigazzini.r47zen.core.model.LcdTouch
import io.github.ppigazzini.r47zen.core.model.LcdTouchAction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * On plain touches, two clean taps reset the graph and a second finger or a pan disqualifies the
 * tap; a move past the slop pans by fractions of the LCD and jitter below the continuation slop
 * does not; a pinch is the LCD's only while a gesture is active; a primary finger's lift rebinds
 * the pan to the survivor; a non-last finger's lift during a pinch keeps the pinch; and a cancel
 * forgets the last tap.
 */
class LcdGestureRecognizerTest {
    private val recognizer = LcdGestureRecognizer(doubleTapTimeoutMs = TAP_WINDOW, doubleTapSlopPx = TAP_SLOP)

    @Test
    fun twoCleanTapsInTheLcd_resetTheGraph() {
        assertNull(tap(at = 0L))
        assertEquals(LcdGesture.Reset, tap(at = 100L))
    }

    @Test
    fun aSecondFinger_disqualifiesTheTap() {
        assertNull(tap(at = 0L))
        recognizer.begin(inLcd = true, pointer = LcdPointer(0, X, Y))
        touch(LcdTouchAction.POINTER_DOWN, LcdPointer(0, X, Y), LcdPointer(1, X + 50f, Y), actionIndex = 1)
        touch(LcdTouchAction.POINTER_UP, LcdPointer(0, X, Y), LcdPointer(1, X + 50f, Y), actionIndex = 1)
        assertNull(up(at = 100L))
    }

    @Test
    fun aMovePastTheSlop_pansByFractionsOfTheLcd_andIsNoTap() {
        recognizer.begin(inLcd = true, pointer = LcdPointer(0, X, Y))
        assertNull(move(X + 5f), "a move inside the slop must not pan")
        assertEquals(Phase.Tracking, recognizer.phase)

        val pan = move(X + 40f) as LcdGesture.Pan
        assertEquals(Phase.Panning, recognizer.phase)
        assertEquals(35f / LCD_WIDTH, pan.dxFraction, EPSILON)
        assertEquals(0f, pan.dyFraction, EPSILON)
        assertNull(up(at = 50L))
        assertNull(tap(at = 100L))
    }

    @Test
    fun jitterBelowTheContinuationSlop_doesNotPan() {
        recognizer.begin(inLcd = true, pointer = LcdPointer(0, X, Y))
        assertTrue(move(X + 40f) is LcdGesture.Pan)
        assertNull(move(X + 41f))
    }

    @Test
    fun aPinch_isTheLcdsOnlyWhileAGestureIsActive() {
        assertFalse(recognizer.beginScale(enabled = true))
        recognizer.begin(inLcd = true, pointer = LcdPointer(0, X, Y))
        assertFalse(recognizer.beginScale(enabled = false))
        assertTrue(recognizer.beginScale(enabled = true))
        assertEquals(Phase.Scaling, recognizer.phase)
        assertNull(move(X + 80f), "a pinch must not pan")
        recognizer.endScale()
        assertEquals(Phase.Tracking, recognizer.phase)
    }

    @Test
    fun aPrimaryFingerUp_rebindsThePanToTheSurvivor() {
        recognizer.begin(inLcd = true, pointer = LcdPointer(0, X, Y))
        touch(LcdTouchAction.POINTER_DOWN, LcdPointer(0, X, Y), LcdPointer(1, X + 140f, Y), actionIndex = 1)
        touch(LcdTouchAction.POINTER_UP, LcdPointer(0, X, Y), LcdPointer(1, X + 140f, Y), actionIndex = 0)

        assertEquals(LcdPointer(1, X + 140f, Y), recognizer.anchoredAt)
    }

    @Test
    fun aNonLastFingerUpDuringAPinch_keepsThePinch() {
        recognizer.begin(inLcd = true, pointer = LcdPointer(0, X, Y))
        val three = arrayOf(LcdPointer(0, X, Y), LcdPointer(1, X + 50f, Y), LcdPointer(2, X + 90f, Y))
        touch(LcdTouchAction.POINTER_DOWN, *three, actionIndex = 2)
        assertTrue(recognizer.beginScale(enabled = true))
        touch(LcdTouchAction.POINTER_UP, *three, actionIndex = 0)

        assertEquals(Phase.Scaling, recognizer.phase)
        assertEquals(1, recognizer.anchoredAt?.id)
    }

    @Test
    fun aCancel_forgetsTheLastTap() {
        assertNull(tap(at = 0L))
        recognizer.begin(inLcd = true, pointer = LcdPointer(0, X, Y))
        assertNull(touch(LcdTouchAction.CANCEL, LcdPointer(0, X, Y)))
        assertEquals(Phase.Idle, recognizer.phase)
        assertNull(tap(at = 100L))
    }

    private fun tap(at: Long): LcdGesture? {
        recognizer.begin(inLcd = true, pointer = LcdPointer(0, X, Y))
        return up(at)
    }

    private fun up(at: Long): LcdGesture? =
        touch(LcdTouchAction.UP, LcdPointer(0, X, Y), eventTime = at + TAP_LENGTH, downTime = at)

    private fun move(x: Float): LcdGesture? = touch(LcdTouchAction.MOVE, LcdPointer(0, x, Y))

    private fun touch(
        action: LcdTouchAction,
        vararg pointers: LcdPointer,
        actionIndex: Int = 0,
        eventTime: Long = 0L,
        downTime: Long = 0L,
    ): LcdGesture? = recognizer.onTouch(
        LcdTouch(action, pointers.toList(), actionIndex, eventTime, downTime, START_SLOP, CONTINUATION_SLOP),
        LCD_WIDTH,
        LCD_HEIGHT,
    )

    private fun assertNull(value: Any?, message: String) = org.junit.Assert.assertNull(message, value)

    private companion object {
        const val X = 200f
        const val Y = 100f
        const val LCD_WIDTH = 400f
        const val LCD_HEIGHT = 240f
        const val START_SLOP = 16f
        const val CONTINUATION_SLOP = 4f
        const val TAP_WINDOW = 300L
        const val TAP_SLOP = 50f
        const val TAP_LENGTH = 40L
        const val EPSILON = 1e-6f
    }
}
