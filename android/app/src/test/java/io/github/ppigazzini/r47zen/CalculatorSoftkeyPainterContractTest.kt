package io.github.ppigazzini.r47zen

import androidx.test.core.app.ApplicationProvider
import io.github.ppigazzini.r47zen.core.model.KeypadKeySnapshot
import io.github.ppigazzini.r47zen.core.model.KeypadSceneContract
import io.github.ppigazzini.r47zen.ui.CalculatorKeyView
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Locks what a softkey says to a screen reader: its content description is its label, and a blank
 * softkey is spoken as "blank".
 */
@RunWith(RobolectricTestRunner::class)
class CalculatorSoftkeyPainterContractTest {
    @Test
    fun softkeyContentDescriptionIsItsLabel() {
        val view = createSoftkeyView(38)
        val snapshot = keypadSnapshotWith(
            38 to KeypadKeySnapshot.EMPTY.copy(
                primaryLabel = "FILE",
                sceneFlags = KeypadSceneContract.SCENE_FLAG_SOFTKEY,
                isEnabled = true,
            ),
        )

        view.updateLabels(snapshot)

        assertEquals("FILE", view.contentDescription.toString())
    }

    @Test
    fun blankSoftkeyIsNamedBlank() {
        val view = createSoftkeyView(40)
        val snapshot = keypadSnapshotWith(
            40 to KeypadKeySnapshot.EMPTY.copy(
                primaryLabel = "",
                sceneFlags = 0,
                isEnabled = true,
            ),
        )

        view.updateLabels(snapshot)

        assertEquals("blank", view.contentDescription.toString())
    }

    private fun createSoftkeyView(code: Int): CalculatorKeyView {
        return keyViewFor(ApplicationProvider.getApplicationContext(), code)
    }
}
