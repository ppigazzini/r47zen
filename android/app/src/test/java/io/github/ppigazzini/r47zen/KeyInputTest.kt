package io.github.ppigazzini.r47zen

import io.github.ppigazzini.r47zen.core.model.KeyCode
import io.github.ppigazzini.r47zen.core.model.KeyInput
import io.github.ppigazzini.r47zen.core.model.KeypadTopology
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Every keypad slot's code is a valid `KeyCode` and no two slots share one; `KeyCode` refuses 0,
 * -1, and `Int.MIN_VALUE`; and no press equals a release or a cancel, which are not keys.
 */
class KeyInputTest {
    @Test
    fun everyKeypadSlotIsADistinctKey() {
        val codes = KeypadTopology.orderedSlots().map { KeyCode(it.code).value }

        assertTrue("the topology lists no slot", codes.isNotEmpty())
        assertEquals("two slots share a key code", codes.size, codes.toSet().size)
    }

    @Test
    fun noKeyCodeIsZeroOrBelow() {
        for (value in listOf(0, -1, Int.MIN_VALUE)) {
            assertThrows("KeyCode($value)", IllegalArgumentException::class.java) { KeyCode(value) }
        }
    }

    @Test
    fun aReleaseAndACancelAreNoPress() {
        val presses = KeypadTopology.orderedSlots().map { KeyInput.Press(KeyCode(it.code)) }

        assertFalse(presses.any { it == KeyInput.Release || it == KeyInput.Cancel })
        assertTrue(KeyInput.Release != KeyInput.Cancel)
    }
}
