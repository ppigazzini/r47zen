package io.github.ppigazzini.r47zen

import androidx.test.core.app.ApplicationProvider
import io.github.ppigazzini.r47zen.core.model.KeyboardStateSnapshot
import io.github.ppigazzini.r47zen.core.model.KeypadKeySnapshot
import io.github.ppigazzini.r47zen.core.model.KeypadSceneContract
import io.github.ppigazzini.r47zen.core.model.KeypadSnapshot
import io.github.ppigazzini.r47zen.core.model.KeypadTopology
import io.github.ppigazzini.r47zen.render.KeypadFontSet
import io.github.ppigazzini.r47zen.ui.CalculatorKeyView
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class CalculatorSoftkeyPainterContractTest {
    @Test
    fun softkeyContentDescriptionIsItsLabel() {
        val view = createSoftkeyView(38)
        val snapshot = snapshotWith(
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
        val snapshot = snapshotWith(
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
        return CalculatorKeyView(ApplicationProvider.getApplicationContext()).apply {
            setKey(
                KeypadTopology.slotFor(code),
                KeypadFontSet(standard = null, numeric = null, tiny = null),
            )
        }
    }

    private fun snapshotWith(vararg states: Pair<Int, KeypadKeySnapshot>): KeypadSnapshot {
        val keyStates = MutableList(KeypadSnapshot.KEY_COUNT) { KeypadKeySnapshot.EMPTY }
        states.forEach { (code, keyState) ->
            keyStates[code - 1] = keyState
        }

        return KeypadSnapshot(
            keyboardState = KeyboardStateSnapshot.EMPTY,
            hasScene = true,
            softmenuId = 0,
            softmenuFirstItem = 0,
            softmenuItemCount = 0,
            softmenuVisibleRowOffset = 0,
            softmenuPage = 0,
            softmenuPageCount = 0,
            softmenuHasPreviousPage = false,
            softmenuHasNextPage = false,
            softmenuDottedRow = -1,
            functionPreviewActive = false,
            functionPreviewKeyCode = 0,
            functionPreviewRow = -1,
            functionPreviewState = 0,
            functionPreviewTimeoutActive = false,
            functionPreviewReleaseExec = false,
            functionPreviewNopOrExecuted = false,
            keyStates = keyStates,
        )
    }
}
