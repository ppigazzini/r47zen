package io.github.ppigazzini.r47zen

import android.content.Context
import android.graphics.Typeface
import androidx.test.core.app.ApplicationProvider
import io.github.ppigazzini.r47zen.core.model.KeypadKeySnapshot
import io.github.ppigazzini.r47zen.core.model.KeypadSceneContract
import io.github.ppigazzini.r47zen.render.KeypadFontSet
import io.github.ppigazzini.r47zen.ui.CalculatorKeyView
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Locks the Android-local standard-first policy so primary, top-label, and fourth-label text stay
 * on the standard calculator font and only fall back to the tiny font when the standard face is
 * unavailable; the Python font-policy contract keeps the shipped font data, lane fallback chains,
 * and keypad corpus in sync with that JVM proof surface. It also holds a font-set swap on a key
 * already set: the next label update gives every label the new standard typeface.
 */
@RunWith(RobolectricTestRunner::class)
class CalculatorKeyViewFontSelectionTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val fontSet = KeypadFontSet(
        standard = Typeface.SERIF,
        numeric = Typeface.MONOSPACE,
        tiny = Typeface.SANS_SERIF,
    )

    @Test
    fun setFontSet_givesEveryLabelTheNewStandardTypeface_onTheNextUpdate() {
        val view = createMainKeyView(19)
        val smooth = fontSet.copy(standard = Typeface.DEFAULT_BOLD)
        val state = numericMatrixKeyState(primaryLabel = "7", fLabel = "LASTx", gLabel = "STK", letterLabel = "A")
        view.updateLabels(keypadSnapshotWith(19 to state))

        view.setFontSet(smooth)
        view.updateLabels(keypadSnapshotWith(19 to state))

        assertSame(smooth.standard, view.primaryLabel.typeface)
        assertSame(smooth.standard, view.fLabel.typeface)
        assertSame(smooth.standard, view.gLabel.typeface)
        assertSame(smooth.standard, view.letterLabel.typeface)
    }

    @Test
    fun numericStyleUsesStandardTypefaceWhenLabelIsCovered() {
        val view = createMainKeyView(19)

        view.updateLabels(keypadSnapshotWith(19 to numericMatrixKeyState(primaryLabel = "7")))

        assertSame(fontSet.standard, view.primaryLabel.typeface)
    }

    @Test
    fun numericStyleKeepsStandardTypefaceWhenNumericFontMissesGlyph() {
        val view = createMainKeyView(19)

        view.updateLabels(keypadSnapshotWith(19 to numericMatrixKeyState(primaryLabel = "⎌")))

        assertSame(fontSet.standard, view.primaryLabel.typeface)
    }

    @Test
    fun defaultStyleKeepsStandardTypefaceWhenLabelIsCovered() {
        val view = createMainKeyView(19)

        view.updateLabels(
            keypadSnapshotWith(
                19 to numericMatrixKeyState(
                    primaryLabel = "7",
                    styleRole = KeypadSceneContract.STYLE_DEFAULT,
                ),
            ),
        )

        assertSame(fontSet.standard, view.primaryLabel.typeface)
    }

    @Test
    fun topAndLetterLabelsUseStandardTypefaceWhenCovered() {
        val view = createMainKeyView(19)

        view.updateLabels(
            keypadSnapshotWith(
                19 to numericMatrixKeyState(
                    primaryLabel = "7",
                    fLabel = "LASTx",
                    gLabel = "STK",
                    letterLabel = "A",
                ),
            ),
        )

        assertSame(fontSet.standard, view.fLabel.typeface)
        assertSame(fontSet.standard, view.gLabel.typeface)
        assertSame(fontSet.standard, view.letterLabel.typeface)
    }

    @Test
    fun topLabelsKeepStandardTypefaceWhenNumericFontMissesGlyph() {
        val view = createMainKeyView(19)

        view.updateLabels(
            keypadSnapshotWith(
                19 to numericMatrixKeyState(
                    primaryLabel = "7",
                    fLabel = "⎌",
                    gLabel = "↵",
                ),
            ),
        )

        assertSame(fontSet.standard, view.fLabel.typeface)
        assertSame(fontSet.standard, view.gLabel.typeface)
    }

    @Test
    fun coveredNumericTypefaceDoesNotInflateConfiguredLabelSizes() {
        val standardOnlyView = createMainKeyView(
            code = 19,
            fonts = KeypadFontSet(
                standard = Typeface.SERIF,
                numeric = null,
                tiny = Typeface.SANS_SERIF,
            ),
        )
        standardOnlyView.updateLabels(
            keypadSnapshotWith(
                19 to numericMatrixKeyState(
                    primaryLabel = "7",
                    fLabel = "LASTx",
                    gLabel = "STK",
                    letterLabel = "A",
                ),
            ),
        )
        standardOnlyView.layOut(MEASURED_WIDTH, MEASURED_HEIGHT)

        val numericView = createMainKeyView(19)
        numericView.updateLabels(
            keypadSnapshotWith(
                19 to numericMatrixKeyState(
                    primaryLabel = "7",
                    fLabel = "LASTx",
                    gLabel = "STK",
                    letterLabel = "A",
                ),
            ),
        )
        numericView.layOut(MEASURED_WIDTH, MEASURED_HEIGHT)

        assertTrue(numericView.primaryLabel.textSize <= standardOnlyView.primaryLabel.textSize + 0.01f)
        assertTrue(numericView.fLabel.textSize <= standardOnlyView.fLabel.textSize + 0.01f)
        assertTrue(numericView.gLabel.textSize <= standardOnlyView.gLabel.textSize + 0.01f)
        assertTrue(numericView.letterLabel.textSize <= standardOnlyView.letterLabel.textSize + 0.01f)
    }

    @Test
    fun tinyTypefaceIsUsedWhenStandardTypefaceIsUnavailable() {
        val tinyFallbackFontSet = KeypadFontSet(
            standard = null,
            numeric = Typeface.MONOSPACE,
            tiny = Typeface.SANS_SERIF,
        )
        val view = createMainKeyView(code = 19, fonts = tinyFallbackFontSet)

        view.updateLabels(
            keypadSnapshotWith(
                19 to numericMatrixKeyState(
                    primaryLabel = "7",
                    fLabel = "LASTx",
                    gLabel = "STK",
                    letterLabel = "A",
                ),
            ),
        )

        assertSame(tinyFallbackFontSet.tiny, view.primaryLabel.typeface)
        assertSame(tinyFallbackFontSet.tiny, view.fLabel.typeface)
        assertSame(tinyFallbackFontSet.tiny, view.gLabel.typeface)
        assertSame(tinyFallbackFontSet.tiny, view.letterLabel.typeface)
    }

    private fun createMainKeyView(
        code: Int,
        fonts: KeypadFontSet = fontSet,
    ): CalculatorKeyView = keyViewFor(context, code, fonts).apply { layOut(MEASURED_WIDTH, MEASURED_HEIGHT) }

    private fun numericMatrixKeyState(
        primaryLabel: String,
        fLabel: String = "LASTx",
        gLabel: String = "STK",
        letterLabel: String = "A",
        styleRole: Int = KeypadSceneContract.STYLE_NUMERIC,
    ): KeypadKeySnapshot {
        return KeypadKeySnapshot.EMPTY.copy(
            primaryLabel = primaryLabel,
            fLabel = fLabel,
            gLabel = gLabel,
            letterLabel = letterLabel,
            styleRole = styleRole,
            isEnabled = true,
        )
    }

    private companion object {
        private const val MEASURED_WIDTH = 331
        private const val MEASURED_HEIGHT = 260
    }
}
